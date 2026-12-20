package com.chapay.homehub.compose.data

import android.net.Uri
import org.json.JSONObject

/**
 * Камери Imou/Dahua через місток cameras/imou_bridge.py (Budynok v3).
 * Кожна камера - окремий "модуль" budynok/camN/{online,state,event,cmd,ack}.
 * Формат state - cameras/README.md.
 */
data class CameraState(
    val id: String,
    val name: String,
    /** online із теми budynok/camN/online (null - ще невідомо). */
    val online: Boolean?,
    val model: String?,
    val serial: String?,
    val fw: String?,
    val transport: String?,
    val channel: Int,
    /** Функція -> стан (null - невідомий). Порядок - як у місту. */
    val features: Map<String, Boolean?>,
    val supported: List<String>,
    val alarms: Set<String>,
    val lastEventType: String?,
    val lastEventAtSec: Long?,
    val mainUrl: String?,
    val subUrl: String?,
    val error: String?,
    /** Чи місток керує доступом камери в інтернет (чи показувати секцію «Хмара»). */
    val cloudManaged: Boolean,
    /** Доступ камери в інтернет: "open"|"closed"|null (null — стан ще невідомий). */
    val cloud: String?,
    /** Команда хмари в дорозі (firewall перемикається). */
    val cloudBusy: Boolean,
    /** Epoch (с) авто-закриття хмари, або null. */
    val cloudUntilSec: Long?,
    /** Помилка останньої команди хмари, або null. */
    val cloudError: String?,
    /** Коли застосунок отримав цей стан. */
    val receivedAtMs: Long,
    /** ONVIF-місток: "onvif" (Dahua-місток не шле). */
    val driver: String? = null,
    /** ONVIF: день/ніч (IrCutFilter) AUTO|ON|OFF. */
    val irCut: String? = null,
    /** ONVIF: яскравість 0..100. */
    val brightness: Int? = null,
) {
    val isOnvif: Boolean get() = driver == "onvif"
}

data class CameraEvent(
    val camId: String,
    val type: String,
    val code: String,
    val action: String,
    val atMs: Long,
)

object CameraCatalog {
    /** Відомі функції моста - підписи для UI (невідомі показуємо за ключем). */
    val FEATURE_TITLES = linkedMapOf(
        "privacy" to "Приватний режим",
        "motion" to "Детекція руху",
        "human" to "Людина / авто",
        "tracking" to "Автостеження",
        "light" to "Прожектор",
        "siren" to "Сирена",
    )

    val FEATURE_HINTS = mapOf(
        "privacy" to "шторка закриває об'єктив, запис і тривоги зупиняються",
        "tracking" to "камера повертається слідом за людиною",
    )

    private val EVENT_TITLES = mapOf(
        "motion" to "Рух",
        "human" to "Людина",
        "vehicle" to "Авто",
        "crossline" to "Перетин лінії",
        "intrusion" to "Вторгнення в зону",
        "pir" to "PIR-датчик",
        "sound" to "Звук",
        "tamper" to "Камеру закрито/зсунуто",
        "storage" to "Карта пам'яті",
        "function" to "Змінено налаштування",
        "call" to "Виклик",
        "other" to "Подія",
    )

    fun featureTitle(key: String) = FEATURE_TITLES[key] ?: key

    /** Можливості ONVIF-містка, що мають власні контроли (не перемикачі ON/OFF). */
    val NON_TOGGLE = setOf("daynight", "brightness", "motion_events", "reboot", "refresh", "snapshot", "cloud", "ptz")
    fun eventTitle(type: String) = EVENT_TITLES[type] ?: type

    /** Тривоги, які варто підсвічувати червоним (решта - інформаційні). */
    fun isAlarm(type: String) = type !in setOf("function", "storage", "other")

    fun isCameraId(dev: String) = CAM_ID.matches(dev)

    private val CAM_ID = Regex("^cam[a-z0-9_]{0,20}$")

    fun parseState(id: String, json: JSONObject?, online: Boolean?, receivedAtMs: Long): CameraState {
        val j = json ?: JSONObject()
        val feats = LinkedHashMap<String, Boolean?>()
        j.optJSONObject("features")?.let { f ->
            val keys = f.keys().asSequence().toList()
            // Відомі - у звичному порядку, решта - як прийшли.
            (FEATURE_TITLES.keys.filter { it in keys } + keys.filter { it !in FEATURE_TITLES.keys }).forEach { k ->
                feats[k] = if (f.isNull(k)) null else f.optBoolean(k)
            }
        }
        val supported = j.optJSONArray("supported")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList()
        val alarms = j.optJSONObject("alarms")?.let { a -> a.keys().asSequence().filter { a.optBoolean(it) }.toSet() } ?: emptySet()
        val last = j.optJSONObject("last_event")
        val streams = j.optJSONObject("streams")
        return CameraState(
            id = id,
            name = j.optString("name").ifBlank { id },
            online = online ?: if (j.has("online")) j.optBoolean("online") else null,
            model = j.optStringOrNull("model"),
            serial = j.optStringOrNull("serial"),
            fw = j.optStringOrNull("fw"),
            transport = j.optStringOrNull("transport"),
            channel = j.optInt("channel", 0),
            features = feats,
            supported = supported,
            alarms = alarms,
            lastEventType = last?.optStringOrNull("type"),
            lastEventAtSec = last?.optLong("ts")?.takeIf { it > 0 },
            mainUrl = streams?.optStringOrNull("main"),
            subUrl = streams?.optStringOrNull("sub"),
            error = j.optStringOrNull("error"),
            cloudManaged = j.has("cloud"),
            cloud = j.optStringOrNull("cloud"),
            cloudBusy = j.optBoolean("cloud_busy", false),
            cloudUntilSec = j.optLong("cloud_until").takeIf { it > 0 },
            cloudError = j.optStringOrNull("cloud_error"),
            receivedAtMs = receivedAtMs,
            driver = j.optStringOrNull("driver"),
            irCut = j.optStringOrNull("ir_cut"),
            brightness = j.optStringOrNull("brightness")?.toDoubleOrNull()?.let { Math.round(it).toInt() },
        )
    }

    /**
     * Адреса потоку для плеєра. Через go2rtc (якщо задано базу, напр. rtsp://10.27.72.1:8554) -
     * шлях /camN або /camN_sub, як генерує `imou_bridge.py --go2rtc`; інакше - RTSP з
     * самої камери (із state) з логіном/паролем із налаштувань.
     */
    fun streamUrl(cam: CameraState, cfg: AppConfig, hd: Boolean): String? {
        val base = cfg.cameraGo2rtcBase.trim().trimEnd('/')
        if (base.isNotEmpty()) return base + "/" + cam.id + if (hd) "" else "_sub"
        val raw = (if (hd) cam.mainUrl else cam.subUrl) ?: cam.mainUrl ?: return null
        val pass = cfg.cameraPasswords[cam.id]?.takeIf { it.isNotEmpty() } ?: cfg.cameraPassword
        val user = cfg.cameraUser.ifBlank { "admin" }
        return withCredentials(raw, user, pass)
    }

    fun withCredentials(url: String, user: String, pass: String): String {
        if (pass.isEmpty()) return url
        val i = url.indexOf("://")
        if (i < 0) return url
        val rest = url.substring(i + 3)
        val hostPart = rest.substringBefore('/')
        if ('@' in hostPart) return url // уже з логіном
        return url.substring(0, i + 3) + Uri.encode(user) + ":" + Uri.encode(pass) + "@" + rest
    }

    fun commandError(outcome: MqttHub.CommandOutcome): String? = when (outcome) {
        MqttHub.CommandOutcome.Ok -> null
        MqttHub.CommandOutcome.NotConnected -> "немає зв'язку з брокером або камера офлайн"
        MqttHub.CommandOutcome.Timeout -> "місток камер не відповів"
        is MqttHub.CommandOutcome.Failed -> when (outcome.error) {
            "offline" -> "камера офлайн"
            "unsupported" -> "камера цього не вміє (функцію не налаштовано)"
            "device_error" -> "камера відмовила"
            "rejected" -> "команду відхилено"
            "invalid_value" -> "невірне значення"
            "unknown_cmd" -> "місток не знає цієї команди"
            "busy" -> "камера зайнята"
            else -> outcome.error
        }
    }
}

private fun JSONObject.optStringOrNull(key: String): String? =
    if (!has(key) || isNull(key)) null else optString(key).takeIf { it.isNotBlank() }
