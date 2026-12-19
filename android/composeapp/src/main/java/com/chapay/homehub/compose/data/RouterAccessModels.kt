package com.chapay.homehub.compose.data

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Керування доступом в інтернет на MikroTik: хмара камер і батьківський контроль.
 *
 * Усе зберігається на самому роутері (правила firewall/mangle + scheduler),
 * застосунок лише читає й змінює їх - розклад працює й коли телефон вимкнено.
 */

/** Дозволене вікно доступу: дні тижня + [fromMin, toMin) у хвилинах доби (toMin до 1440). */
data class AccessWindow(
    val days: Set<DayOfWeek>,
    val fromMin: Int,
    val toMin: Int,
) {
    fun contains(day: DayOfWeek, minute: Int): Boolean = day in days && minute >= fromMin && minute < toMin
}

/** Пристрій під батьківським контролем (стан, прочитаний із роутера). */
data class ParentalDevice(
    val mac: String,
    // Розклад увімкнено (є правило-заборона); windows - дозволені вікна.
    val restricted: Boolean = false,
    val windows: List<AccessWindow> = emptyList(),
    val paused: Boolean = false,
    val pauseUntilSec: Long? = null,
    val bonus: Boolean = false,
    val bonusUntilSec: Long? = null,
    // Лічильники mangle (обнуляються щоночі о 00:00 за часом роутера), байти.
    val upBytes: Long = 0,
    val downBytes: Long = 0,
)

/** Стан «хмари» камер: правило cameras-cloud-block + таймер авто-закриття. */
data class CameraCloudState(
    val ruleExists: Boolean = false,
    // Правило вимкнене = камери мають вихід в інтернет.
    val open: Boolean = false,
    val untilSec: Long? = null,
    val cameraIps: Set<String> = emptySet(),
)

/** Годинник роутера (розклад firewall працює саме за ним). */
data class RouterClock(
    val dateTime: LocalDateTime,
    val fetchedAtMs: Long,
    val timeZone: String = "",
) {
    fun now(nowMs: Long = System.currentTimeMillis()): LocalDateTime =
        dateTime.plusSeconds(((nowMs - fetchedAtMs) / 1000).coerceAtLeast(0))

    /** Розбіжність із годинником телефона, хвилини (+ - роутер спішить). */
    fun driftMinutes(nowMs: Long = System.currentTimeMillis()): Long =
        java.time.Duration.between(LocalDateTime.now(), now(nowMs)).toMinutes()
}

/** Усе, що стосується доступу, одним блоком знімка. */
data class RouterAccessState(
    val loaded: Boolean = false,
    val cloud: CameraCloudState = CameraCloudState(),
    val parental: Map<String, ParentalDevice> = emptyMap(),
    val kidsDnsIps: Set<String> = emptySet(),
    val clock: RouterClock? = null,
    // Коли саме прочитано (для швидкостей із дельт лічильників).
    val fetchedAtMs: Long = 0,
    val error: String? = null,
)

/** Статус доступу «зараз» і коли він зміниться. */
data class AccessStatus(
    val allowed: Boolean,
    val reason: Reason,
    // Момент наступної зміни за часом роутера (null - не зміниться найближчий тиждень).
    val changeAt: LocalDateTime? = null,
) {
    enum class Reason { FREE, SCHEDULE, PAUSE, BONUS }
}

object AccessSchedule {
    val WEEKDAYS: Set<DayOfWeek> = setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY)
    val WEEKEND: Set<DayOfWeek> = setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)

    private val ROS_DAYS = mapOf(
        "mon" to DayOfWeek.MONDAY, "tue" to DayOfWeek.TUESDAY, "wed" to DayOfWeek.WEDNESDAY,
        "thu" to DayOfWeek.THURSDAY, "fri" to DayOfWeek.FRIDAY, "sat" to DayOfWeek.SATURDAY, "sun" to DayOfWeek.SUNDAY,
    )
    private val UA_SHORT = mapOf(
        DayOfWeek.MONDAY to "пн", DayOfWeek.TUESDAY to "вт", DayOfWeek.WEDNESDAY to "ср",
        DayOfWeek.THURSDAY to "чт", DayOfWeek.FRIDAY to "пт", DayOfWeek.SATURDAY to "сб", DayOfWeek.SUNDAY to "нд",
    )

    fun dayShort(d: DayOfWeek): String = UA_SHORT[d] ?: ""

    /** Вікно -> значення параметра RouterOS time ("08:00:00-21:00:00,mon,tue"). */
    fun toRosTime(w: AccessWindow): String {
        fun hms(min: Int): String = if (min >= 1440) "23:59:59" else "%02d:%02d:00".format(min / 60, min % 60)
        val days = DayOfWeek.values().filter { it in w.days }
            .joinToString(",") { d -> ROS_DAYS.entries.first { it.value == d }.key }
        return "${hms(w.fromMin)}-${hms(w.toMin)},$days"
    }

    /** Розбір RouterOS time: "08:00:00-21:00:00,mon,tue" або "8h-21h,sat,sun". */
    fun fromRosTime(s: String): AccessWindow? {
        val parts = s.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.isEmpty()) return null
        val range = parts[0].split('-')
        if (range.size != 2) return null
        val from = RouterRepository.parseDurationSec(range[0])?.let { (it / 60).toInt() } ?: return null
        var to = RouterRepository.parseDurationSec(range[1])?.let { kotlin.math.ceil(it / 60.0).toInt() } ?: return null
        if (to >= 1439) to = 1440
        val days = parts.drop(1).mapNotNull { ROS_DAYS[it.lowercase(Locale.ROOT)] }.toSet()
            .ifEmpty { DayOfWeek.values().toSet() }
        return AccessWindow(days, from.coerceIn(0, 1440), to.coerceIn(0, 1440))
    }

    /** Чи дозволено за розкладом (без паузи/бонусу) у момент t. */
    fun scheduleAllows(dev: ParentalDevice, t: LocalDateTime): Boolean =
        !dev.restricted || dev.windows.any { it.contains(t.dayOfWeek, t.hour * 60 + t.minute) }

    fun status(dev: ParentalDevice, now: LocalDateTime, nowEpochSec: Long): AccessStatus {
        fun at(untilSec: Long?): LocalDateTime? = untilSec?.let { now.plusSeconds((it - nowEpochSec).coerceAtLeast(0)) }
        if (dev.bonus) return AccessStatus(true, AccessStatus.Reason.BONUS, at(dev.bonusUntilSec))
        if (dev.paused) return AccessStatus(false, AccessStatus.Reason.PAUSE, at(dev.pauseUntilSec))
        if (!dev.restricted) return AccessStatus(true, AccessStatus.Reason.FREE)
        val cur = scheduleAllows(dev, now)
        // Шукаємо найближчу зміну похвилинно в межах тижня (10080 перевірок - дрібниця).
        var t = now.withSecond(0).withNano(0).plusMinutes(1)
        repeat(7 * 1440) {
            if (scheduleAllows(dev, t) != cur) return AccessStatus(cur, AccessStatus.Reason.SCHEDULE, t)
            t = t.plusMinutes(1)
        }
        return AccessStatus(cur, AccessStatus.Reason.SCHEDULE, null)
    }

    /** "21:00", "завтра 08:00", "пн 08:00". */
    fun whenLabel(at: LocalDateTime, now: LocalDateTime): String {
        val hm = at.format(DateTimeFormatter.ofPattern("HH:mm"))
        val days = java.time.temporal.ChronoUnit.DAYS.between(now.toLocalDate(), at.toLocalDate())
        return when (days) {
            0L -> hm
            1L -> "завтра $hm"
            else -> "${dayShort(at.dayOfWeek)} $hm"
        }
    }

    fun minLabel(min: Int): String = if (min >= 1440) "24:00" else "%02d:%02d".format(min / 60, min % 60)

    /** Короткий опис розкладу для картки: "пн–пт 08:00–21:00 · сб–нд 09:00–22:00". */
    fun describe(dev: ParentalDevice): String {
        if (!dev.restricted) return "без розкладу"
        if (dev.windows.isEmpty()) return "інтернет заборонено"
        return dev.windows.joinToString(" · ") { w ->
            val d = when (w.days) {
                WEEKDAYS -> "пн–пт"
                WEEKEND -> "сб–нд"
                DayOfWeek.values().toSet() -> "щодня"
                else -> DayOfWeek.values().filter { it in w.days }.joinToString(",") { dayShort(it) }
            }
            "$d ${minLabel(w.fromMin)}–${minLabel(w.toMin)}"
        }
    }

    /** Розбір годинника RouterOS 7 ("2026-12-15" / "dec/15/2026" + "14:03:22"). */
    fun parseClock(date: String, time: String): LocalDateTime? {
        val t = runCatching { LocalTime.parse(time.trim()) }.getOrNull() ?: return null
        val d = runCatching { LocalDate.parse(date.trim()) }.getOrNull()
            ?: runCatching {
                LocalDate.parse(date.trim().replaceFirstChar { it.uppercase() }, DateTimeFormatter.ofPattern("MMM/dd/yyyy", Locale.ENGLISH))
            }.getOrNull()
            ?: return null
        return LocalDateTime.of(d, t)
    }
}
