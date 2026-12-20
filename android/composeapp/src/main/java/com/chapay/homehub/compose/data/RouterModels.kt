package com.chapay.homehub.compose.data

/** Загальний статус роутера (верхня картка вкладки). Поле openwrtVersion
 *  тепер містить версію RouterOS (назву лишено, щоб не чіпати решту коду). */
data class RouterOverview(
    val model: String = "",
    val openwrtVersion: String = "",
    val kernel: String = "",
    val hostname: String = "",
    val uptimeSec: Long = 0,
    val load1: Double = 0.0,
    val load5: Double = 0.0,
    val load15: Double = 0.0,
    val memTotal: Long = 0,
    val memFree: Long = 0,
    val memAvailable: Long = 0,
    val lanIp: String = "",
    val wanUp: Boolean = false,
    val wanProto: String = "",
    val wanIp: String = "",
    val wanUptimeSec: Long = 0,
    // Інтерфейси RouterOS для графіка трафіку (WAN - pppoe-клієнт або порт).
    val wanDevice: String = "",
    val lanDevice: String = "bridge",
    // RouterOS: завантаження CPU, %; температура/напруга з /system/health (null - немає датчика).
    val cpuLoadPct: Int = -1,
    val temperatureC: Double? = null,
    val voltageV: Double? = null,
    // Оптичний SFP-модуль (GPON-стік) із DDM: null - модуля/даних нема.
    val sfp: SfpInfo? = null,
) {
    val memUsed: Long get() = (memTotal - memAvailable).coerceAtLeast(0)
    val memUsedFraction: Float
        get() = if (memTotal > 0) (memUsed.toFloat() / memTotal.toFloat()).coerceIn(0f, 1f) else 0f
}

/** Діагностика SFP (DDM): рівні оптики в дБм, температура модуля. */
data class SfpInfo(
    val iface: String,
    val vendor: String = "",
    val part: String = "",
    val rxDbm: Double? = null,
    val txDbm: Double? = null,
    val tempC: Double? = null,
    val rxLoss: Boolean = false,
    val linkOk: Boolean = false,
)

/** Один підключений/відомий клієнт мережі. */
data class RouterClient(
    val mac: String,
    val ip: String,
    // Ім'я з DHCP-ліза (hostname пристрою); "" якщо невідоме ("*" у лізі).
    val hostname: String = "",
    // Псевдоним, заданий користувачем (option name статичного DHCP-запису).
    val alias: String = "",
    val online: Boolean = false,
    // Є статичний DHCP-запис (IP закріплено за MAC).
    val pinned: Boolean = false,
    // MAC у чорному списку (firewall-правило HOMEHUB_BLOCK).
    val blocked: Boolean = false,
    val iface: String = "",
    // Куди фізично під'єднано: "Кабель (LAN)" / "Wi-Fi Pole · 2.4 ГГц" тощо.
    val link: String = "",
    // true, якщо під'єднання по Wi-Fi (для іконки).
    val linkWifi: Boolean = false,
    val leaseExpiry: Long = 0,
    // Накопичений облік nlbwmon (байти), -1 якщо даних нема.
    val rxBytesTotal: Long = -1,
    val txBytesTotal: Long = -1,
    // Миттєва швидкість (байт/с), рахується у ViewModel із дельт; -1 якщо нема.
    val rxRate: Long = -1,
    val txRate: Long = -1,
) {
    /** Найкраща людська назва: псевдонім > hostname > MAC. */
    val displayName: String
        get() = when {
            alias.isNotBlank() -> alias
            hostname.isNotBlank() && hostname != "*" -> hostname
            else -> mac
        }
    val hasFriendlyName: Boolean
        get() = alias.isNotBlank() || (hostname.isNotBlank() && hostname != "*")
}

/** Лічильники одного інтерфейсу з /proc/net/dev (накопичені байти). */
data class IfaceCounters(
    val name: String,
    val rxBytes: Long,
    val txBytes: Long,
)

/** Результат тесту швидкості WAN (байт/с). */
data class SpeedTestResult(
    val ok: Boolean = false,
    val downloadBps: Long = -1,
    val uploadBps: Long = -1,
)

/** Одна Wi-Fi мережа (uci wifi-iface) для меню налаштувань роутера. */
data class WifiNetwork(
    // Назва секції uci (cfgXXXX) - для адресації wireless.<section>.*
    val section: String,
    // Радіопристрій (radio0 / ra0 ...).
    val device: String,
    // Людська мітка діапазону: "2.4 ГГц" / "5 ГГц" / "" якщо невідомо.
    val band: String,
    val ssid: String,
    val key: String,
    val encryption: String,
    val disabled: Boolean,
    // Канал (для інфо), "" якщо невідомо.
    val channel: String = "",
    // false — налаштування лише для перегляду (напр. драйвер MediaTek поза uci).
    val editable: Boolean = true,
)

/** Загальні налаштування роутера (окреме меню «Налаштування»). */
data class RouterSettings(
    val hostname: String = "",
    val wifis: List<WifiNetwork> = emptyList(),
    val loaded: Boolean = false,
    // Відбиток SHA-256 закріпленого сертифіката www-ssl (hex), "" - ще не бачили.
    val certFingerprint: String = "",
)

/** Сервіс на роутері: контейнер RouterOS або сервер Budynok. */
data class RouterService(
    val name: String,
    val ok: Boolean,
    val detail: String = "",
)

/** Рядок журналу RouterOS (лише попередження/помилки й важливі теми). */
data class RouterLogLine(
    val time: String,
    val topics: String,
    val message: String,
)

/** Повний знімок роутера за один цикл опитування. */
data class RouterSnapshot(
    val overview: RouterOverview = RouterOverview(),
    val clients: List<RouterClient> = emptyList(),
    val ifaces: List<IfaceCounters> = emptyList(),
    val services: List<RouterService> = emptyList(),
    val logs: List<RouterLogLine> = emptyList(),
    // Хмара камер + батьківський контроль (оновлюється рідше, див. RouterRepository).
    val access: RouterAccessState = RouterAccessState(),
    val updatedAtMs: Long = 0,
    val reachable: Boolean = false,
    val error: String? = null,
) {
    val onlineCount: Int get() = clients.count { it.online }
}
