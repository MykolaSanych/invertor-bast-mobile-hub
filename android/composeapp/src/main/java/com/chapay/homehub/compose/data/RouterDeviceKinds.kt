package com.chapay.homehub.compose.data

import android.content.Context

/** Тип пристрою у списку вкладки «Роутер» (для фільтрів). */
enum class RouterDeviceKind(val title: String) {
    MODULE("Модулі"),
    USER("Користувачі"),
    CAMERA("Камери"),
}

/**
 * Тип пристрою: вгадується з назви/MAC, а користувач може задати його вручну
 * в картці пристрою (зберігається лише на телефоні, роутер не чіпаємо).
 */
object RouterDeviceKinds {
    private const val PREFS = "router_device_kinds"

    fun load(context: Context): Map<String, RouterDeviceKind> {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return p.all.mapNotNull { (mac, v) ->
            runCatching { RouterDeviceKind.valueOf(v as String) }.getOrNull()?.let { mac to it }
        }.toMap()
    }

    fun set(context: Context, mac: String, kind: RouterDeviceKind?) {
        val e = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        if (kind == null) e.remove(mac) else e.putString(mac, kind.name)
        e.apply()
    }

    private val CAMERA_RE = Regex("(?i)cam|камер|ipc|imou|dahua|hikvision|ezviz|reolink|tapo|nvr|dvr")
    private val MODULE_RE = Regex(
        "(?i)^esp|espressif|tasmota|shelly|sonoff|module|модул|hub|хаб|router|роутер|koren|cpe|\\bap\\b|" +
            "sirio|boiler|бойлер|inverter|інвертор|garage|гараж|load|насос|pump|printer|принтер|tv\\b|телевіз|zigbee|gateway|шлюз|relay|реле",
    )

    // Префікси MAC Espressif (ESP8266/ESP32) - модулі розумного дому.
    private val ESPRESSIF_OUI = setOf(
        "08:3A:F2", "10:52:1C", "24:0A:C4", "24:62:AB", "24:6F:28", "24:A1:60", "24:B2:DE", "2C:3A:E8",
        "30:83:98", "30:AE:A4", "30:C6:F7", "34:85:18", "34:94:54", "3C:61:05", "3C:71:BF", "40:22:D8",
        "40:F5:20", "48:3F:DA", "48:55:19", "48:E7:29", "4C:11:AE", "4C:75:25", "50:02:91", "54:43:B2",
        "58:BF:25", "5C:CF:7F", "60:01:94", "64:B7:08", "68:C6:3A", "70:04:1D", "70:B8:F6", "7C:87:CE",
        "7C:9E:BD", "7C:DF:A1", "80:64:6F", "84:0D:8E", "84:CC:A8", "84:F3:EB", "8C:AA:B5", "94:B9:7E",
        "98:CD:AC", "A0:20:A6", "A0:B7:65", "A4:7B:9D", "A4:CF:12", "A8:42:E3", "AC:67:B2", "B4:E6:2D",
        "B8:D6:1A", "BC:DD:C2", "C4:4F:33", "C4:5B:BE", "C8:2B:96", "C8:C9:A3", "CC:50:E3", "D8:A0:1D",
        "D8:BF:C0", "DC:4F:22", "E0:98:06", "E8:68:E7", "E8:DB:84", "EC:62:60", "EC:FA:BC", "F0:08:D1",
        "F4:CF:A2", "FC:F5:C4",
    )

    fun guess(c: RouterClient, isCamera: Boolean, isKid: Boolean): RouterDeviceKind {
        val names = listOf(c.alias, c.hostname).filter { it.isNotBlank() && it != "*" }.joinToString(" ")
        return when {
            isCamera || CAMERA_RE.containsMatchIn(names) -> RouterDeviceKind.CAMERA
            isKid -> RouterDeviceKind.USER
            c.iface == "containers" -> RouterDeviceKind.MODULE
            c.mac.uppercase().take(8) in ESPRESSIF_OUI -> RouterDeviceKind.MODULE
            MODULE_RE.containsMatchIn(names) -> RouterDeviceKind.MODULE
            else -> RouterDeviceKind.USER
        }
    }

    fun kindOf(c: RouterClient, isCamera: Boolean, isKid: Boolean, overrides: Map<String, RouterDeviceKind>): RouterDeviceKind =
        overrides[c.mac] ?: guess(c, isCamera, isKid)
}
