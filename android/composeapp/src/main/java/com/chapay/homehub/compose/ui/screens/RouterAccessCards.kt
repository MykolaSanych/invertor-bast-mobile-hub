package com.chapay.homehub.compose.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ChildCare
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chapay.homehub.compose.data.AccessSchedule
import com.chapay.homehub.compose.data.AccessStatus
import com.chapay.homehub.compose.data.AccessWindow
import com.chapay.homehub.compose.data.ParentalDevice
import com.chapay.homehub.compose.data.RouterAccessState
import com.chapay.homehub.compose.data.RouterClient
import com.chapay.homehub.compose.ui.theme.AccentGate
import com.chapay.homehub.compose.ui.theme.AccentGrid
import com.chapay.homehub.compose.ui.theme.AccentLoad
import com.chapay.homehub.compose.ui.theme.AccentPv
import com.chapay.homehub.compose.ui.theme.StatusGood
import com.chapay.homehub.compose.ui.theme.TextMuted
import com.chapay.homehub.compose.ui.theme.TextPrimary
import kotlinx.coroutines.delay
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs

private val CloudAmber = Color(0xFFFFB020)
private val HM = DateTimeFormatter.ofPattern("HH:mm")

/** Годинник для відліків (оновлюється щосекунди лише поки вкладка видима). */
@Composable
internal fun rememberNowMs(): Long {
    val v by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(1000)
            value = System.currentTimeMillis()
        }
    }
    return v
}

private fun epochToHm(sec: Long): String =
    Instant.ofEpochSecond(sec).atZone(ZoneId.systemDefault()).toLocalTime().format(HM)

private fun fmtLeft(sec: Long): String {
    val s = sec.coerceAtLeast(0)
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, (s % 3600) / 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

// =============================================================================
// Хмара камер
// =============================================================================

@Composable
internal fun CameraCloudCard(
    access: RouterAccessState,
    clients: List<RouterClient>,
    busy: Boolean,
    nowMs: Long,
    onSet: (open: Boolean, minutes: Int?) -> Unit,
) {
    val cloud = access.cloud
    val open = cloud.open
    val accent = if (open) CloudAmber else StatusGood
    val leftSec = cloud.untilSec?.let { it - nowMs / 1000 }
    val cams = cloud.cameraIps.sortedBy { ip -> ip.split('.').mapNotNull { it.toIntOrNull() }.fold(0L) { a, p -> a * 256 + p } }
        .map { ip -> ip to clients.firstOrNull { it.ip == ip } }

    GlassCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(42.dp).clip(CircleShape).background(accent.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) { Icon(if (open) Icons.Filled.Cloud else Icons.Filled.CloudOff, null, tint = accent, modifier = Modifier.size(24.dp)) }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("Хмара камер", color = TextPrimary, fontWeight = FontWeight.Bold)
                Text(
                    when {
                        !access.loaded -> "читаю стан…"
                        !cloud.ruleExists && cams.isEmpty() -> "ще не налаштовано"
                        open && cloud.untilSec != null -> "відкрито до ${epochToHm(cloud.untilSec)}"
                        open -> "відкрито без таймера"
                        else -> "закрито · камери працюють лише локально"
                    },
                    color = if (access.loaded) accent else TextMuted,
                    fontSize = 12.sp,
                )
            }
            when {
                busy -> CircularProgressIndicator(Modifier.size(20.dp), color = accent, strokeWidth = 2.dp)
                open && leftSec != null -> Text(
                    fmtLeft(leftSec), color = CloudAmber, fontWeight = FontWeight.Bold,
                    fontSize = 20.sp, fontFamily = FontFamily.Monospace,
                )
            }
        }

        // Камери.
        Spacer(Modifier.height(12.dp))
        if (cams.isEmpty()) {
            Text(
                "Камери ще не позначено: відкрийте пристрій у списку нижче → «Це камера».",
                color = TextMuted, fontSize = 11.sp,
            )
        } else {
            cams.forEach { (ip, c) ->
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 2.dp)) {
                    Icon(Icons.Filled.Videocam, null, tint = if (c?.online == true) accent else TextMuted, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(c?.displayName ?: "камера", color = TextPrimary, fontSize = 13.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(ip, color = TextMuted, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                    Spacer(Modifier.width(8.dp))
                    Box(Modifier.size(7.dp).clip(CircleShape).background(if (c?.online == true) StatusGood else TextMuted.copy(alpha = 0.5f)))
                }
            }
        }

        // Дії.
        Spacer(Modifier.height(12.dp))
        if (!open) {
            Text("Відкрити доступ для налаштування в застосунку камери:", color = TextMuted, fontSize = 11.sp)
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                listOf(15 to "15 хв", 60 to "1 год", 180 to "3 год", null to "∞").forEach { (m, label) ->
                    Pill(label, CloudAmber, enabled = !busy && access.loaded && cams.isNotEmpty(), modifier = Modifier.weight(1f)) { onSet(true, m) }
                }
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = { onSet(false, null) },
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = StatusGood.copy(alpha = 0.85f)),
                ) {
                    Icon(Icons.Filled.CloudOff, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Закрити зараз")
                }
                OutlinedButton(
                    onClick = { onSet(true, (((leftSec ?: 0L) / 60).toInt() + 15).coerceAtMost(24 * 60)) },
                    enabled = !busy,
                ) { Text("+15 хв", color = CloudAmber) }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "Поки хмару відкрито, камера доступна з застосунку виробника, але може й оновити прошивку. " +
                    "Закриття одразу рве всі її з'єднання з інтернетом.",
                color = TextMuted, fontSize = 10.sp,
            )
        }
    }
}

// =============================================================================
// Батьківський контроль
// =============================================================================

private fun statusColor(st: AccessStatus): Color = when (st.reason) {
    AccessStatus.Reason.PAUSE -> AccentGate
    AccessStatus.Reason.BONUS -> AccentPv
    else -> if (st.allowed) StatusGood else AccentLoad
}

private fun statusText(st: AccessStatus, now: LocalDateTime): String {
    val till = st.changeAt?.let { " до " + AccessSchedule.whenLabel(it, now) }
    return when (st.reason) {
        AccessStatus.Reason.FREE -> "Без обмежень"
        AccessStatus.Reason.PAUSE -> "Пауза" + (till ?: " (поки не знімете)")
        AccessStatus.Reason.BONUS -> "Бонусний час" + (till ?: "")
        AccessStatus.Reason.SCHEDULE ->
            if (st.allowed) "Інтернет є" + (till ?: "")
            else if (till != null) "Інтернет вимкнено$till" else "Інтернет заборонено"
    }
}

@Composable
internal fun ParentalCard(
    access: RouterAccessState,
    clients: List<RouterClient>,
    kidRates: Map<String, Pair<Long, Long>>,
    busy: Boolean,
    nowMs: Long,
    onOpen: (String) -> Unit,
    onAdd: () -> Unit,
    onPause: (String) -> Unit,
    onBonus: (String) -> Unit,
    onResume: (String) -> Unit,
) {
    val routerNow = access.clock?.now(nowMs) ?: LocalDateTime.now()
    val drift = access.clock?.driftMinutes(nowMs) ?: 0L
    val kids = access.parental.values.sortedBy { d -> clients.firstOrNull { it.mac == d.mac }?.displayName ?: d.mac }

    GlassCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(42.dp).clip(CircleShape).background(AccentGate.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Filled.ChildCare, null, tint = AccentGate, modifier = Modifier.size(24.dp)) }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("Батьківський контроль", color = TextPrimary, fontWeight = FontWeight.Bold)
                Text(
                    access.clock?.let { "час роутера ${routerNow.format(HM)}" + (it.timeZone.ifBlank { null }?.let { z -> " · $z" } ?: "") }
                        ?: "час роутера невідомий",
                    color = TextMuted, fontSize = 11.sp,
                )
            }
            if (busy) {
                CircularProgressIndicator(Modifier.size(20.dp), color = AccentGate, strokeWidth = 2.dp)
            } else {
                Pill("Додати", AccentGate, icon = Icons.Filled.Add, enabled = access.loaded) { onAdd() }
            }
        }
        if (access.clock != null && abs(drift) >= 3) {
            Spacer(Modifier.height(8.dp))
            Text(
                "Годинник роутера розходиться з телефоном на ${abs(drift)} хв - розклад спрацьовує за часом роутера. " +
                    "Перевірте NTP і часовий пояс (Europe/Kyiv).",
                color = CloudAmber, fontSize = 11.sp,
            )
        }
        access.error?.let {
            Spacer(Modifier.height(8.dp))
            Text("Не вдалося прочитати правила: $it", color = AccentLoad, fontSize = 11.sp)
        }

        Spacer(Modifier.height(12.dp))
        if (kids.isEmpty()) {
            Text(
                "Додайте дитячі пристрої: розклад доступу в інтернет, пауза одним дотиком, бонусний час. " +
                    "Правила живуть на роутері - працюють, навіть коли телефон вимкнено.",
                color = TextMuted, fontSize = 11.sp,
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                kids.forEach { dev ->
                    val client = clients.firstOrNull { it.mac == dev.mac }
                    KidRow(
                        dev = dev,
                        name = client?.displayName ?: dev.mac,
                        online = client?.online == true,
                        rate = kidRates[dev.mac],
                        routerNow = routerNow,
                        nowEpochSec = nowMs / 1000,
                        busy = busy,
                        onClick = { onOpen(dev.mac) },
                        onPause = { onPause(dev.mac) },
                        onBonus = { onBonus(dev.mac) },
                        onResume = { onResume(dev.mac) },
                    )
                }
            }
        }
    }
}

@Composable
private fun KidRow(
    dev: ParentalDevice,
    name: String,
    online: Boolean,
    rate: Pair<Long, Long>?,
    routerNow: LocalDateTime,
    nowEpochSec: Long,
    busy: Boolean,
    onClick: () -> Unit,
    onPause: () -> Unit,
    onBonus: () -> Unit,
    onResume: () -> Unit,
) {
    val st = AccessSchedule.status(dev, routerNow, nowEpochSec)
    val color = statusColor(st)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Color.White.copy(alpha = 0.045f))
            .border(1.dp, color.copy(alpha = 0.25f), RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            KidAvatar(name, color, online)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(name, color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(statusText(st, routerNow), color = color, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(AccessSchedule.describe(dev), color = TextMuted, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.width(8.dp))
            Column(horizontalAlignment = Alignment.End) {
                val active = rate != null && (rate.first > 1024 || rate.second > 1024)
                if (active) {
                    Text("↓ ${fmtRate(rate!!.first)}", color = StatusGood, fontSize = 10.sp)
                    Text("↑ ${fmtRate(rate.second)}", color = AccentPv, fontSize = 10.sp)
                } else {
                    Text("сьогодні", color = TextMuted, fontSize = 9.sp)
                    Text("↓ ${fmtBytes(dev.downBytes)}", color = StatusGood.copy(alpha = 0.8f), fontSize = 10.sp)
                    Text("↑ ${fmtBytes(dev.upBytes)}", color = AccentPv.copy(alpha = 0.8f), fontSize = 10.sp)
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        DayTimeline(
            windows = dev.windows,
            restricted = dev.restricted,
            day = routerNow.dayOfWeek,
            nowMin = routerNow.hour * 60 + routerNow.minute,
        )
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            if (dev.paused || dev.bonus) {
                Pill("Повернути розклад", StatusGood, icon = Icons.Filled.PlayArrow, enabled = !busy, modifier = Modifier.weight(1f)) { onResume() }
            } else {
                Pill("Пауза", AccentGate, icon = Icons.Filled.Pause, enabled = !busy, modifier = Modifier.weight(1f)) { onPause() }
                Pill("+30 хв", AccentPv, icon = Icons.Filled.Add, enabled = !busy, modifier = Modifier.weight(1f)) { onBonus() }
            }
        }
    }
}

@Composable
private fun KidAvatar(name: String, color: Color, online: Boolean) {
    Box(Modifier.size(42.dp)) {
        Box(
            Modifier
                .size(42.dp)
                .clip(CircleShape)
                .background(color.copy(alpha = 0.16f))
                .border(2.dp, color, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                name.trim().firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "?",
                color = color, fontWeight = FontWeight.Bold, fontSize = 17.sp,
            )
        }
        Box(
            Modifier
                .align(Alignment.BottomEnd)
                .size(12.dp)
                .clip(CircleShape)
                .background(Color(0xFF0A0C14))
                .padding(2.dp)
                .clip(CircleShape)
                .background(if (online) StatusGood else TextMuted.copy(alpha = 0.6f)),
        )
    }
}

/** Смуга доби: зелене - дозволено, червонувате - заборонено, біла риска - зараз. */
@Composable
internal fun DayTimeline(
    windows: List<AccessWindow>,
    restricted: Boolean,
    day: DayOfWeek,
    nowMin: Int?,
) {
    Column {
        Canvas(Modifier.fillMaxWidth().height(12.dp)) {
            val w = size.width
            val h = size.height
            val r = CornerRadius(h / 2, h / 2)
            drawRoundRect(color = if (restricted) AccentLoad.copy(alpha = 0.28f) else StatusGood.copy(alpha = 0.55f), cornerRadius = r)
            if (restricted) {
                windows.filter { day in it.days }.forEach { win ->
                    val x0 = w * win.fromMin / 1440f
                    val x1 = w * win.toMin / 1440f
                    drawRoundRect(
                        color = StatusGood.copy(alpha = 0.75f),
                        topLeft = Offset(x0, 0f),
                        size = Size((x1 - x0).coerceAtLeast(2f), h),
                        cornerRadius = r,
                    )
                }
            }
            for (hh in listOf(6, 12, 18)) {
                val x = w * hh / 24f
                drawLine(Color.Black.copy(alpha = 0.35f), Offset(x, 0f), Offset(x, h), strokeWidth = 1.5f)
            }
            nowMin?.let {
                val x = w * it / 1440f
                drawLine(Color.White, Offset(x, -2f), Offset(x, h + 2f), strokeWidth = 4f)
            }
        }
        Spacer(Modifier.height(2.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            listOf("0", "6", "12", "18", "24").forEach { Text(it, color = TextMuted, fontSize = 8.sp) }
        }
    }
}

// ---- Вибір пристрою ---------------------------------------------------------

@Composable
internal fun KidPickerSheet(clients: List<RouterClient>, onPick: (String) -> Unit) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.ChildCare, null, tint = AccentGate, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(10.dp))
            Text("Який пристрій обмежувати?", color = TextPrimary, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleLarge)
        }
        Spacer(Modifier.height(6.dp))
        Text(
            "Порада: дайте пристрою псевдонім (напр. «Планшет Платона») - так його легше впізнати.",
            color = TextMuted, fontSize = 11.sp,
        )
        Spacer(Modifier.height(12.dp))
        if (clients.isEmpty()) {
            Text("Усі відомі пристрої вже під контролем.", color = TextMuted, fontSize = 13.sp)
        }
        clients.forEach { c ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color.White.copy(alpha = 0.045f))
                    .clickable { onPick(c.mac) }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                Box(Modifier.size(9.dp).clip(CircleShape).background(if (c.online) StatusGood else TextMuted.copy(alpha = 0.5f)))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(c.displayName, color = TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${c.ip.ifBlank { "—" }} · ${c.mac}", color = TextMuted, fontSize = 11.sp, fontFamily = FontFamily.Monospace, maxLines = 1)
                }
                Icon(Icons.Filled.Add, null, tint = AccentGate, modifier = Modifier.size(18.dp))
            }
        }
    }
}

// ---- Шторка дитячого пристрою ----------------------------------------------

private enum class GroupMode { WINDOW, ALL, BLOCKED }

private data class GroupSpec(val mode: GroupMode, val from: Int, val to: Int) {
    fun toWindow(days: Set<DayOfWeek>): AccessWindow? = when (mode) {
        GroupMode.WINDOW -> AccessWindow(days, from, to)
        GroupMode.ALL -> AccessWindow(days, 0, 1440)
        GroupMode.BLOCKED -> null
    }
}

private fun initialGroup(dev: ParentalDevice?, days: Set<DayOfWeek>, defFrom: Int, defTo: Int): GroupSpec {
    if (dev == null || !dev.restricted) return GroupSpec(GroupMode.WINDOW, defFrom, defTo)
    val w = dev.windows.firstOrNull { it.days == days } ?: dev.windows.firstOrNull { it.days.containsAll(days) }
    return when {
        w == null -> GroupSpec(GroupMode.BLOCKED, defFrom, defTo)
        w.fromMin == 0 && w.toMin >= 1440 -> GroupSpec(GroupMode.ALL, defFrom, defTo)
        else -> GroupSpec(GroupMode.WINDOW, w.fromMin, w.toMin)
    }
}

@Composable
internal fun ParentalSheet(
    mac: String,
    client: RouterClient?,
    dev: ParentalDevice?,
    kidsDns: Boolean,
    routerNow: LocalDateTime,
    nowEpochSec: Long,
    busy: Boolean,
    onSaveSchedule: (List<AccessWindow>?) -> Unit,
    onPause: (Int?) -> Unit,
    onBonus: (Int) -> Unit,
    onResume: () -> Unit,
    onKidsDns: (Boolean) -> Unit,
    onUnmanage: () -> Unit,
) {
    val name = client?.displayName ?: mac
    val managed = dev != null
    val st = dev?.let { AccessSchedule.status(it, routerNow, nowEpochSec) }
    val color = st?.let { statusColor(it) } ?: TextMuted

    var scheduleOn by remember(mac, dev?.restricted) { mutableStateOf(dev?.restricted ?: true) }
    var wd by remember(mac, dev?.windows, dev?.restricted) { mutableStateOf(initialGroup(dev, AccessSchedule.WEEKDAYS, 8 * 60, 21 * 60)) }
    var we by remember(mac, dev?.windows, dev?.restricted) { mutableStateOf(initialGroup(dev, AccessSchedule.WEEKEND, 9 * 60, 22 * 60)) }
    var confirmRemove by remember(mac) { mutableStateOf(false) }

    val minutesToMidnight = (24 * 60 - (routerNow.hour * 60 + routerNow.minute)).coerceAtLeast(1)

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            KidAvatar(name, color, client?.online == true)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(name, color = TextPrimary, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    "${client?.ip?.ifBlank { null } ?: "—"} · $mac",
                    color = TextMuted, fontSize = 11.sp, fontFamily = FontFamily.Monospace,
                )
                if (st != null) Text(statusText(st, routerNow), color = color, fontSize = 13.sp)
                else Text("ще не під контролем", color = TextMuted, fontSize = 13.sp)
            }
        }

        // ---- Зараз ----
        if (managed) {
            SectionTitle("Зараз", Icons.Filled.Pause, AccentGate)
            if (dev!!.paused || dev.bonus) {
                Button(
                    onClick = onResume,
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = StatusGood.copy(alpha = 0.85f)),
                ) {
                    Icon(Icons.Filled.PlayArrow, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (dev.paused) "Зняти паузу" else "Скасувати бонус")
                }
                Spacer(Modifier.height(10.dp))
            }
            Text("Пауза інтернету", color = TextMuted, fontSize = 11.sp)
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                listOf<Pair<Int?, String>>(30 to "30 хв", 60 to "1 год", minutesToMidnight to "до 24:00", null to "∞").forEach { (m, l) ->
                    Pill(l, AccentGate, enabled = !busy, modifier = Modifier.weight(1f)) { onPause(m) }
                }
            }
            Spacer(Modifier.height(10.dp))
            Text("Додатковий час (понад розклад)", color = TextMuted, fontSize = 11.sp)
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                listOf(15 to "+15 хв", 30 to "+30 хв", 60 to "+1 год", 120 to "+2 год").forEach { (m, l) ->
                    Pill(l, AccentPv, enabled = !busy, modifier = Modifier.weight(1f)) { onBonus(m) }
                }
            }
        }

        // ---- Розклад ----
        SectionTitle("Розклад доступу", Icons.Filled.Schedule, StatusGood)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Обмежувати за розкладом", color = TextPrimary, fontSize = 14.sp)
                Text("поза вікнами інтернет вимкнено (локальна мережа працює)", color = TextMuted, fontSize = 10.sp)
            }
            Switch(
                checked = scheduleOn,
                onCheckedChange = { scheduleOn = it },
                colors = SwitchDefaults.colors(checkedTrackColor = StatusGood.copy(alpha = 0.6f), checkedThumbColor = StatusGood),
            )
        }
        if (scheduleOn) {
            Spacer(Modifier.height(12.dp))
            GroupEditor("Будні · пн–пт", wd, AccessSchedule.WEEKDAYS) { wd = it }
            Spacer(Modifier.height(12.dp))
            GroupEditor("Вихідні · сб–нд", we, AccessSchedule.WEEKEND) { we = it }
        }
        Spacer(Modifier.height(12.dp))
        Button(
            onClick = {
                onSaveSchedule(
                    if (scheduleOn) listOfNotNull(wd.toWindow(AccessSchedule.WEEKDAYS), we.toWindow(AccessSchedule.WEEKEND)) else null,
                )
            },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = StatusGood.copy(alpha = 0.85f)),
        ) { Text(if (managed) "Зберегти розклад" else "Взяти під контроль") }

        // ---- Дитячий DNS ----
        SectionTitle("Безпечний інтернет", Icons.Filled.Shield, AccentGrid)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Дитячий DNS", color = TextPrimary, fontSize = 14.sp)
                Text(
                    "AdGuard Family: фільтр дорослого контенту, безпечний пошук; обхід через DoH/DoT заблоковано",
                    color = TextMuted, fontSize = 10.sp,
                )
            }
            Switch(
                checked = kidsDns,
                onCheckedChange = onKidsDns,
                enabled = !busy && client?.ip?.isNotBlank() == true,
                colors = SwitchDefaults.colors(checkedTrackColor = AccentGrid.copy(alpha = 0.6f), checkedThumbColor = AccentGrid),
            )
        }

        Spacer(Modifier.height(16.dp))
        Text(
            "Пристрій розпізнається за MAC-адресою. На дитячому телефоні для домашнього Wi-Fi вимкніть " +
                "«випадкову MAC-адресу при кожному підключенні» - інакше правила загублять пристрій.",
            color = TextMuted, fontSize = 10.sp,
        )

        if (managed) {
            Spacer(Modifier.height(18.dp))
            HorizontalDivider(color = Color.White.copy(alpha = 0.07f))
            Spacer(Modifier.height(14.dp))
            if (!confirmRemove) {
                OutlinedButton(onClick = { confirmRemove = true }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                    Text("Прибрати з батьківського контролю", color = AccentLoad)
                }
            } else {
                Text("Видалити всі правила цього пристрою з роутера?", color = TextPrimary, fontSize = 13.sp)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { onUnmanage(); confirmRemove = false },
                        enabled = !busy,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = AccentLoad.copy(alpha = 0.85f)),
                    ) { Text("Так, прибрати") }
                    OutlinedButton(onClick = { confirmRemove = false }, modifier = Modifier.weight(1f)) {
                        Text("Скасувати", color = TextPrimary)
                    }
                }
            }
        }
        if (busy) {
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                CircularProgressIndicator(modifier = Modifier.size(22.dp), color = AccentGate, strokeWidth = 2.dp)
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun ColumnScope.SectionTitle(title: String, icon: ImageVector, color: Color) {
    Spacer(Modifier.height(22.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = color, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(title, color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
    }
    Spacer(Modifier.height(10.dp))
}

@Composable
private fun GroupEditor(title: String, spec: GroupSpec, days: Set<DayOfWeek>, onChange: (GroupSpec) -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Color.White.copy(alpha = 0.04f))
            .border(1.dp, Color.White.copy(alpha = 0.07f), RoundedCornerShape(14.dp))
            .padding(12.dp),
    ) {
        Text(title, color = TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            listOf(GroupMode.WINDOW to "Вікно", GroupMode.ALL to "Весь день", GroupMode.BLOCKED to "Заборонено").forEach { (m, l) ->
                val c = when (m) {
                    GroupMode.BLOCKED -> AccentLoad
                    else -> StatusGood
                }
                Pill(l, c, selected = spec.mode == m, modifier = Modifier.weight(1f)) { onChange(spec.copy(mode = m)) }
            }
        }
        if (spec.mode == GroupMode.WINDOW) {
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                TimeStepper("з", spec.from) { v -> onChange(spec.copy(from = v.coerceIn(0, spec.to - 15))) }
                TimeStepper("до", spec.to) { v -> onChange(spec.copy(to = v.coerceIn(spec.from + 15, 1440))) }
            }
        }
        Spacer(Modifier.height(10.dp))
        val win = spec.toWindow(days)
        DayTimeline(windows = listOfNotNull(win), restricted = true, day = days.first(), nowMin = null)
    }
}

@Composable
private fun TimeStepper(label: String, minutes: Int, onChange: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = TextMuted, fontSize = 12.sp)
        IconButton(onClick = { onChange(minutes - 15) }) {
            Icon(Icons.Filled.Remove, "раніше", tint = TextPrimary, modifier = Modifier.size(18.dp))
        }
        Text(
            AccessSchedule.minLabel(minutes),
            color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 18.sp, fontFamily = FontFamily.Monospace,
        )
        IconButton(onClick = { onChange(minutes + 15) }) {
            Icon(Icons.Filled.Add, "пізніше", tint = TextPrimary, modifier = Modifier.size(18.dp))
        }
    }
}

// ---- Дрібниці ---------------------------------------------------------------

/** Пігулка-кнопка в стилі вкладки (перемикачі вузлів трафіку). */
@Composable
internal fun Pill(
    label: String,
    color: Color,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    selected: Boolean = false,
    onClick: () -> Unit,
) {
    val a = if (enabled) 1f else 0.4f
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(color.copy(alpha = (if (selected) 0.30f else 0.14f) * a))
            .border(1.dp, color.copy(alpha = (if (selected) 0.8f else 0.35f) * a), RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (icon != null) {
            Icon(icon, null, tint = color.copy(alpha = a), modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(4.dp))
        }
        Text(
            label,
            color = (if (selected) TextPrimary else color).copy(alpha = a),
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

/** Плашка результату дії внизу екрана (зникає сама). */
@Composable
internal fun ActionBanner(message: String?, error: String?, modifier: Modifier = Modifier, onDismiss: () -> Unit) {
    if (message == null && error == null) return
    LaunchedEffect(message, error) {
        delay(if (error != null) 6000 else 3000)
        onDismiss()
    }
    val c = if (error != null) AccentLoad else StatusGood
    Row(
        modifier = modifier
            .padding(horizontal = 16.dp, vertical = 90.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0xFF1B1F2C))
            .border(1.dp, c.copy(alpha = 0.6f), RoundedCornerShape(14.dp))
            .clickable(onClick = onDismiss)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(c))
        Spacer(Modifier.width(10.dp))
        Text(error ?: message.orEmpty(), color = TextPrimary, fontSize = 13.sp)
    }
}
