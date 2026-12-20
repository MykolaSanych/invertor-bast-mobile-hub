package com.chapay.homehub.compose.data

import android.content.Context

private const val DEFAULT_WEB_PASSWORD = "keP8OsYo_MbyuWMkbSuiDe8N"
private const val LEGACY_WEB_PASSWORD = "admin"
// Логін застосунку на MQTT-брокері (budynok-server/mosquitto, ACL: читає все, пише лише cmd).
// Типовий пароль не в коді (репозиторій публічний): береться з local.properties
// (homehub.mqttPassword) під час збірки; без нього - порожній, ввести в Налаштуваннях.
private val DEFAULT_MQTT_PASSWORD: String = com.chapay.homehub.compose.BuildConfig.DEFAULT_MQTT_PASSWORD

data class AppConfig(
    val inverterBaseUrl: String = "http://10.27.72.2",
    val inverterPassword: String = DEFAULT_WEB_PASSWORD,
    val loadControllerBaseUrl: String = "http://10.27.72.3",
    val loadControllerPassword: String = DEFAULT_WEB_PASSWORD,
    val garageBaseUrl: String = "http://10.27.72.4",
    val garagePassword: String = DEFAULT_WEB_PASSWORD,
    // Sirio (частотник насоса, окрема прошивка ESP8266) - свій HTTP API без
    // пароля для статусу (лише розширені параметри/налаштування просять PIN -
    // SIRIO_ADVANCED_PIN_DEFAULT, той самий, що в самій прошивці Sirio).
    val sirioBaseUrl: String = "http://192.168.4.1",
    val sirioEnabled: Boolean = false,
    val sirioAdvancedPin: String = "1230",
    val pollIntervalSec: Int = 5,
    val inverterEnabled: Boolean = true,
    val loadControllerEnabled: Boolean = true,
    val garageEnabled: Boolean = true,
    val realtimeMonitorEnabled: Boolean = false,
    val realtimePollIntervalSec: Int = 5,
    val graphSyncIntervalMin: Int = 15,
    val graphSyncPerCycle: Int = 2,
    val graphSyncRequestFetchLimit: Int = 80,
    val notifyPvGeneration: Boolean = true,
    val notifyGridRelay: Boolean = true,
    val notifyGridPresence: Boolean = true,
    val notifyGridMode: Boolean = true,
    val notifyLoadMode: Boolean = true,
    val notifyBoiler1Mode: Boolean = true,
    val notifyPumpMode: Boolean = true,
    val notifyBoiler2Mode: Boolean = true,
    val notifyGateState: Boolean = true,
    val notifyModuleOffline: Boolean = true,
    val notifyPowerOverload: Boolean = true,
    val notifyLogicUnstable: Boolean = true,
    val notifySirioError: Boolean = true,
    val notifySirioMotor: Boolean = true,
    // Частотник Sirio: окремі галочки подій + вимкнені коди аварій (E-коди,
    // яких не сповіщати; новий код за замовчуванням сповіщається).
    val notifySirioMotorStop: Boolean = true,
    val notifySirioRecover: Boolean = true,
    val notifySirioMode: Boolean = true,
    val notifySirioLink: Boolean = true,
    val sirioMutedErrors: Set<Int> = emptySet(),
    // Як подавати сповіщення: sound | voice | both | silent (див. AlertMode).
    val alertMode: String = "voice",
    // Голос: polina | ostap (нейронні записи фраз) | system (рушій TTS телефона).
    val voiceName: String = "polina",
    // Голос системного TTS (Voice.name); порожньо - найкращий український.
    val systemVoice: String = "",
    val voiceRate: Float = 1.0f,
    val voiceVolume: Float = 1.0f,
    // На якій гучності телефона звучить голос: alarm (будильник - зазвичай
    // найгучніша) | notification | media; і програмне підсилення, дБ (0..12).
    val voiceStream: String = "alarm",
    val voiceBoostDb: Int = 6,
    // Нічна тиша: у ці години некритичні події без звуку й голосу.
    val quietNight: Boolean = false,
    val quietFromHour: Int = 22,
    val quietToHour: Int = 7,
    val interfaceMode: String = "pro",
    // Фоновий сервіс (опитування + сповіщення), коли застосунок закритий.
    val backgroundServiceEnabled: Boolean = true,
    // Вкладка "Роутер" v3: MikroTik (RouterOS 7) через REST API, окремий
    // користувач з обмеженими правами (ROUTER_TAB_V3.md). HTTPS із закріпленим
    // сертифікатом; HTTP - лише якщо www-ssl на роутері вимкнено.
    val routerEnabled: Boolean = false,
    val routerHost: String = "10.27.72.1",
    val routerPort: Int = 8443,
    val routerUser: String = "homehub",
    val routerPassword: String = "",
    val routerHttps: Boolean = true,
    // MQTT v3: живий стан модулів і команди через брокер на MikroTik; без
    // брокера застосунок працює по HTTP напряму, як раніше.
    val mqttEnabled: Boolean = true,
    val mqttHost: String = "10.27.72.1",
    val mqttPort: Int = 1883,
    val mqttUser: String = "app",
    val mqttPassword: String = DEFAULT_MQTT_PASSWORD,
    // v3.1: історію (графіки, хронологія, журнал, ворота) веде budynok-server на
    // MikroTik (REST /m/<пристрій>/...). Сервер недоступний -> запит до модуля
    // напряму (старі прошивки ще мають власну історію).
    val historyServerEnabled: Boolean = true,
    val historyServerUrl: String = "http://10.27.72.1:8080",
    // Вкладки головного екрана: порядок і приховані (id через кому, див. MainTab).
    val tabOrder: String = MainTab.encode(MainTab.DEFAULT_ORDER),
    val hiddenTabs: String = "",
    // Камери (міст cameras/imou_bridge.py): логін/пароль для RTSP-відео. Пароль
    // спільний + окремі для камер (id -> пароль). Якщо задано go2rtc - відео
    // береться з нього (rtsp://host:8554/camN), паролі камер тоді не потрібні.
    val cameraUser: String = "admin",
    val cameraPassword: String = "",
    val cameraPasswords: Map<String, String> = emptyMap(),
    val cameraGo2rtcBase: String = "",
)

/** Як подавати сповіщення: звук каналу, голос, обидва або беззвучно. */
object AlertMode {
    const val SOUND = "sound"
    const val VOICE = "voice"
    const val BOTH = "both"
    const val SILENT = "silent"
    fun normalize(v: String?): String = if (v in setOf(SOUND, VOICE, BOTH, SILENT)) v!! else VOICE
    fun speaks(v: String) = v == VOICE || v == BOTH
    fun rings(v: String) = v == SOUND || v == BOTH
}

object AppConfigStorage {
    private const val PREFS = "home_hub_compose_prefs"
    private const val K_INV_URL = "inv_url"
    private const val K_INV_PASS = "inv_pass"
    private const val K_LOAD_URL = "load_url"
    private const val K_LOAD_PASS = "load_pass"
    private const val K_GARAGE_URL = "garage_url"
    private const val K_GARAGE_PASS = "garage_pass"
    private const val K_SIRIO_URL = "sirio_url"
    private const val K_SIRIO_ENABLED = "sirio_enabled"
    private const val K_SIRIO_PIN = "sirio_pin"
    private const val K_POLL_SEC = "poll_sec"
    private const val K_INV_ENABLED = "inv_enabled"
    private const val K_LOAD_ENABLED = "load_enabled"
    private const val K_GARAGE_ENABLED = "garage_enabled"
    private const val K_REALTIME_ENABLED = "rt_enabled"
    private const val K_REALTIME_SEC = "rt_sec"
    private const val K_GRAPH_SYNC_INTERVAL_MIN = "graph_sync_interval_min"
    private const val K_GRAPH_SYNC_PER_CYCLE = "graph_sync_per_cycle"
    private const val K_GRAPH_SYNC_REQUEST_FETCH_LIMIT = "graph_sync_request_fetch_limit"
    private const val K_N_PV = "n_pv"
    private const val K_N_GRID_RELAY = "n_grid_relay"
    private const val K_N_GRID_PRESENCE = "n_grid_presence"
    private const val K_N_GRID_MODE = "n_grid_mode"
    private const val K_N_LOAD_MODE = "n_load_mode"
    private const val K_N_BOILER1 = "n_boiler1"
    private const val K_N_PUMP = "n_pump"
    private const val K_N_BOILER2 = "n_boiler2"
    private const val K_N_GATE = "n_gate"
    private const val K_N_MODULE_OFFLINE = "n_module_offline"
    private const val K_N_POWER_OVERLOAD = "n_power_overload"
    private const val K_N_LOGIC_UNSTABLE = "n_logic_unstable"
    private const val K_N_SIRIO_ERROR = "n_sirio_error"
    private const val K_N_SIRIO_MOTOR = "n_sirio_motor"
    private const val K_N_SIRIO_MOTOR_STOP = "n_sirio_motor_stop"
    private const val K_N_SIRIO_RECOVER = "n_sirio_recover"
    private const val K_N_SIRIO_MODE = "n_sirio_mode"
    private const val K_N_SIRIO_LINK = "n_sirio_link"
    private const val K_SIRIO_MUTED_ERRORS = "sirio_muted_errors"
    private const val K_ALERT_MODE = "alert_mode"
    private const val K_VOICE_NAME = "voice_name"
    private const val K_SYSTEM_VOICE = "system_voice"
    private const val K_VOICE_RATE = "voice_rate"
    private const val K_VOICE_VOLUME = "voice_volume"
    private const val K_VOICE_STREAM = "voice_stream"
    private const val K_VOICE_BOOST = "voice_boost_db"
    private const val K_QUIET_NIGHT = "quiet_night"
    private const val K_QUIET_FROM = "quiet_from"
    private const val K_QUIET_TO = "quiet_to"
    private const val K_INTERFACE_MODE = "ui_mode"
    private const val K_BG_SERVICE_ENABLED = "bg_service_enabled"
    private const val K_ROUTER_ENABLED = "router_enabled"
    private const val K_ROUTER_HOST = "router_host"
    private const val K_ROUTER_PORT = "router_port"
    private const val K_ROUTER_USER = "router_user"
    private const val K_ROUTER_PASS = "router_pass"
    private const val K_ROUTER_HTTPS = "router_https"
    private const val K_ROUTER_V3 = "router_v3_migrated"
    private const val K_MQTT_ENABLED = "mqtt_enabled"
    private const val K_MQTT_HOST = "mqtt_host"
    private const val K_MQTT_PORT = "mqtt_port"
    private const val K_MQTT_USER = "mqtt_user"
    private const val K_MQTT_PASS = "mqtt_pass"
    private const val K_HIST_SERVER_ENABLED = "hist_server_enabled"
    private const val K_HIST_SERVER_URL = "hist_server_url"
    private const val K_TAB_ORDER = "tab_order"
    private const val K_HIDDEN_TABS = "hidden_tabs"
    private const val K_CAM_USER = "cam_user"
    private const val K_CAM_PASS = "cam_pass"
    private const val K_CAM_PASSES = "cam_passes"
    private const val K_CAM_GO2RTC = "cam_go2rtc"

    private fun decodeMap(json: String?): Map<String, String> = runCatching {
        val o = org.json.JSONObject(json ?: "{}")
        o.keys().asSequence().associateWith { o.optString(it) }.filterValues { it.isNotEmpty() }
    }.getOrDefault(emptyMap())

    private fun encodeMap(m: Map<String, String>): String =
        org.json.JSONObject().also { o -> m.filterValues { it.isNotEmpty() }.forEach { (k, v) -> o.put(k, v) } }.toString()

    private fun normalizePassword(value: String?): String {
        val trimmed = value?.trim()
        return when {
            trimmed.isNullOrEmpty() -> DEFAULT_WEB_PASSWORD
            trimmed == LEGACY_WEB_PASSWORD -> DEFAULT_WEB_PASSWORD
            else -> trimmed
        }
    }

    private fun normalizeInterfaceMode(value: String?): String {
        return "pro"
    }

    fun load(context: Context): AppConfig {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        // v3: вкладка роутера переїхала з OpenWrt/SSH (192.168.1.1:22, root) на
        // MikroTik/REST - старі значення одноразово скидаємо на нові типові.
        if (!p.getBoolean(K_ROUTER_V3, false)) {
            p.edit()
                .remove(K_ROUTER_HOST).remove(K_ROUTER_PORT).remove(K_ROUTER_USER).remove(K_ROUTER_PASS)
                .putBoolean(K_ROUTER_V3, true)
                .apply()
        }
        return AppConfig(
            inverterBaseUrl = p.getString(K_INV_URL, "http://10.27.72.2") ?: "http://10.27.72.2",
            inverterPassword = normalizePassword(p.getString(K_INV_PASS, DEFAULT_WEB_PASSWORD)),
            loadControllerBaseUrl = p.getString(K_LOAD_URL, "http://10.27.72.3") ?: "http://10.27.72.3",
            loadControllerPassword = normalizePassword(p.getString(K_LOAD_PASS, DEFAULT_WEB_PASSWORD)),
            garageBaseUrl = p.getString(K_GARAGE_URL, "http://10.27.72.4") ?: "http://10.27.72.4",
            garagePassword = normalizePassword(p.getString(K_GARAGE_PASS, DEFAULT_WEB_PASSWORD)),
            sirioBaseUrl = p.getString(K_SIRIO_URL, "http://192.168.4.1") ?: "http://192.168.4.1",
            sirioEnabled = p.getBoolean(K_SIRIO_ENABLED, false),
            sirioAdvancedPin = p.getString(K_SIRIO_PIN, "1230") ?: "1230",
            pollIntervalSec = p.getInt(K_POLL_SEC, 5).coerceIn(2, 60),
            inverterEnabled = p.getBoolean(K_INV_ENABLED, true),
            loadControllerEnabled = p.getBoolean(K_LOAD_ENABLED, true),
            garageEnabled = p.getBoolean(K_GARAGE_ENABLED, true),
            realtimeMonitorEnabled = p.getBoolean(K_REALTIME_ENABLED, false),
            realtimePollIntervalSec = p.getInt(K_REALTIME_SEC, 5).coerceIn(3, 60),
            graphSyncIntervalMin = p.getInt(K_GRAPH_SYNC_INTERVAL_MIN, 15).coerceIn(2, 120),
            graphSyncPerCycle = p.getInt(K_GRAPH_SYNC_PER_CYCLE, 2).coerceIn(1, 12),
            graphSyncRequestFetchLimit = p.getInt(K_GRAPH_SYNC_REQUEST_FETCH_LIMIT, 80).coerceIn(1, 365),
            notifyPvGeneration = p.getBoolean(K_N_PV, true),
            notifyGridRelay = p.getBoolean(K_N_GRID_RELAY, true),
            notifyGridPresence = p.getBoolean(K_N_GRID_PRESENCE, true),
            notifyGridMode = p.getBoolean(K_N_GRID_MODE, true),
            notifyLoadMode = p.getBoolean(K_N_LOAD_MODE, true),
            notifyBoiler1Mode = p.getBoolean(K_N_BOILER1, true),
            notifyPumpMode = p.getBoolean(K_N_PUMP, true),
            notifyBoiler2Mode = p.getBoolean(K_N_BOILER2, true),
            notifyGateState = p.getBoolean(K_N_GATE, true),
            notifyModuleOffline = p.getBoolean(K_N_MODULE_OFFLINE, true),
            notifyPowerOverload = p.getBoolean(K_N_POWER_OVERLOAD, true),
            notifyLogicUnstable = p.getBoolean(K_N_LOGIC_UNSTABLE, true),
            notifySirioError = p.getBoolean(K_N_SIRIO_ERROR, true),
            notifySirioMotor = p.getBoolean(K_N_SIRIO_MOTOR, true),
            // Раніше один перемикач «Запуск/зупинка» і «Аварія» (вона ж зв'язок) -
            // нові галочки до першого збереження успадковують старі значення.
            notifySirioMotorStop = p.getBoolean(K_N_SIRIO_MOTOR_STOP, p.getBoolean(K_N_SIRIO_MOTOR, true)),
            notifySirioRecover = p.getBoolean(K_N_SIRIO_RECOVER, p.getBoolean(K_N_SIRIO_ERROR, true)),
            notifySirioMode = p.getBoolean(K_N_SIRIO_MODE, true),
            notifySirioLink = p.getBoolean(K_N_SIRIO_LINK, p.getBoolean(K_N_SIRIO_ERROR, true)),
            sirioMutedErrors = (p.getString(K_SIRIO_MUTED_ERRORS, "") ?: "").split(',')
                .mapNotNull { it.trim().toIntOrNull() }.toSet(),
            alertMode = AlertMode.normalize(p.getString(K_ALERT_MODE, AlertMode.VOICE)),
            voiceName = (p.getString(K_VOICE_NAME, "polina") ?: "polina").let { if (it in setOf("polina", "ostap", "system")) it else "polina" },
            systemVoice = p.getString(K_SYSTEM_VOICE, "") ?: "",
            voiceRate = p.getFloat(K_VOICE_RATE, 1.0f).coerceIn(0.6f, 1.6f),
            voiceVolume = p.getFloat(K_VOICE_VOLUME, 1.0f).coerceIn(0.1f, 1.0f),
            voiceStream = (p.getString(K_VOICE_STREAM, "alarm") ?: "alarm").let { if (it in setOf("alarm", "notification", "media")) it else "alarm" },
            voiceBoostDb = p.getInt(K_VOICE_BOOST, 6).coerceIn(0, 12),
            quietNight = p.getBoolean(K_QUIET_NIGHT, false),
            quietFromHour = p.getInt(K_QUIET_FROM, 22).coerceIn(0, 23),
            quietToHour = p.getInt(K_QUIET_TO, 7).coerceIn(0, 23),
            interfaceMode = normalizeInterfaceMode(p.getString(K_INTERFACE_MODE, "pro")),
            backgroundServiceEnabled = p.getBoolean(K_BG_SERVICE_ENABLED, true),
            routerEnabled = p.getBoolean(K_ROUTER_ENABLED, false),
            routerHost = p.getString(K_ROUTER_HOST, "10.27.72.1") ?: "10.27.72.1",
            routerPort = p.getInt(K_ROUTER_PORT, 8443).coerceIn(1, 65535),
            routerUser = p.getString(K_ROUTER_USER, "homehub") ?: "homehub",
            routerPassword = p.getString(K_ROUTER_PASS, "") ?: "",
            routerHttps = p.getBoolean(K_ROUTER_HTTPS, true),
            mqttEnabled = p.getBoolean(K_MQTT_ENABLED, true),
            mqttHost = p.getString(K_MQTT_HOST, "10.27.72.1") ?: "10.27.72.1",
            mqttPort = p.getInt(K_MQTT_PORT, 1883).coerceIn(1, 65535),
            mqttUser = p.getString(K_MQTT_USER, "app") ?: "app",
            mqttPassword = p.getString(K_MQTT_PASS, DEFAULT_MQTT_PASSWORD)?.ifBlank { DEFAULT_MQTT_PASSWORD } ?: DEFAULT_MQTT_PASSWORD,
            historyServerEnabled = p.getBoolean(K_HIST_SERVER_ENABLED, true),
            historyServerUrl = p.getString(K_HIST_SERVER_URL, "http://10.27.72.1:8080")?.ifBlank { "http://10.27.72.1:8080" } ?: "http://10.27.72.1:8080",
            tabOrder = MainTab.encode(MainTab.order(p.getString(K_TAB_ORDER, "") ?: "")),
            hiddenTabs = MainTab.encode(MainTab.hidden(p.getString(K_HIDDEN_TABS, "") ?: "")),
            cameraUser = p.getString(K_CAM_USER, "admin")?.ifBlank { "admin" } ?: "admin",
            cameraPassword = p.getString(K_CAM_PASS, "") ?: "",
            cameraPasswords = decodeMap(p.getString(K_CAM_PASSES, "{}")),
            cameraGo2rtcBase = p.getString(K_CAM_GO2RTC, "") ?: "",
        )
    }

    fun save(context: Context, cfg: AppConfig) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(K_INV_URL, cfg.inverterBaseUrl.trim())
            .putString(K_INV_PASS, cfg.inverterPassword)
            .putString(K_LOAD_URL, cfg.loadControllerBaseUrl.trim())
            .putString(K_LOAD_PASS, cfg.loadControllerPassword)
            .putString(K_GARAGE_URL, cfg.garageBaseUrl.trim())
            .putString(K_GARAGE_PASS, cfg.garagePassword)
            .putString(K_SIRIO_URL, cfg.sirioBaseUrl.trim())
            .putBoolean(K_SIRIO_ENABLED, cfg.sirioEnabled)
            .putString(K_SIRIO_PIN, cfg.sirioAdvancedPin)
            .putInt(K_POLL_SEC, cfg.pollIntervalSec.coerceIn(2, 60))
            .putBoolean(K_INV_ENABLED, cfg.inverterEnabled)
            .putBoolean(K_LOAD_ENABLED, cfg.loadControllerEnabled)
            .putBoolean(K_GARAGE_ENABLED, cfg.garageEnabled)
            .putBoolean(K_REALTIME_ENABLED, cfg.realtimeMonitorEnabled)
            .putInt(K_REALTIME_SEC, cfg.realtimePollIntervalSec.coerceIn(3, 60))
            .putInt(K_GRAPH_SYNC_INTERVAL_MIN, cfg.graphSyncIntervalMin.coerceIn(2, 120))
            .putInt(K_GRAPH_SYNC_PER_CYCLE, cfg.graphSyncPerCycle.coerceIn(1, 12))
            .putInt(K_GRAPH_SYNC_REQUEST_FETCH_LIMIT, cfg.graphSyncRequestFetchLimit.coerceIn(1, 365))
            .putBoolean(K_N_PV, cfg.notifyPvGeneration)
            .putBoolean(K_N_GRID_RELAY, cfg.notifyGridRelay)
            .putBoolean(K_N_GRID_PRESENCE, cfg.notifyGridPresence)
            .putBoolean(K_N_GRID_MODE, cfg.notifyGridMode)
            .putBoolean(K_N_LOAD_MODE, cfg.notifyLoadMode)
            .putBoolean(K_N_BOILER1, cfg.notifyBoiler1Mode)
            .putBoolean(K_N_PUMP, cfg.notifyPumpMode)
            .putBoolean(K_N_BOILER2, cfg.notifyBoiler2Mode)
            .putBoolean(K_N_GATE, cfg.notifyGateState)
            .putBoolean(K_N_MODULE_OFFLINE, cfg.notifyModuleOffline)
            .putBoolean(K_N_POWER_OVERLOAD, cfg.notifyPowerOverload)
            .putBoolean(K_N_LOGIC_UNSTABLE, cfg.notifyLogicUnstable)
            .putBoolean(K_N_SIRIO_ERROR, cfg.notifySirioError)
            .putBoolean(K_N_SIRIO_MOTOR, cfg.notifySirioMotor)
            .putBoolean(K_N_SIRIO_MOTOR_STOP, cfg.notifySirioMotorStop)
            .putBoolean(K_N_SIRIO_RECOVER, cfg.notifySirioRecover)
            .putBoolean(K_N_SIRIO_MODE, cfg.notifySirioMode)
            .putBoolean(K_N_SIRIO_LINK, cfg.notifySirioLink)
            .putString(K_SIRIO_MUTED_ERRORS, cfg.sirioMutedErrors.sorted().joinToString(","))
            .putString(K_ALERT_MODE, AlertMode.normalize(cfg.alertMode))
            .putString(K_VOICE_NAME, cfg.voiceName)
            .putString(K_SYSTEM_VOICE, cfg.systemVoice)
            .putFloat(K_VOICE_RATE, cfg.voiceRate.coerceIn(0.6f, 1.6f))
            .putFloat(K_VOICE_VOLUME, cfg.voiceVolume.coerceIn(0.1f, 1.0f))
            .putString(K_VOICE_STREAM, cfg.voiceStream)
            .putInt(K_VOICE_BOOST, cfg.voiceBoostDb.coerceIn(0, 12))
            .putBoolean(K_QUIET_NIGHT, cfg.quietNight)
            .putInt(K_QUIET_FROM, cfg.quietFromHour.coerceIn(0, 23))
            .putInt(K_QUIET_TO, cfg.quietToHour.coerceIn(0, 23))
            .putString(K_INTERFACE_MODE, normalizeInterfaceMode(cfg.interfaceMode))
            .putBoolean(K_BG_SERVICE_ENABLED, cfg.backgroundServiceEnabled)
            .putBoolean(K_ROUTER_ENABLED, cfg.routerEnabled)
            .putString(K_ROUTER_HOST, cfg.routerHost.trim())
            .putInt(K_ROUTER_PORT, cfg.routerPort.coerceIn(1, 65535))
            .putString(K_ROUTER_USER, cfg.routerUser.trim())
            .putString(K_ROUTER_PASS, cfg.routerPassword)
            .putBoolean(K_ROUTER_HTTPS, cfg.routerHttps)
            .putBoolean(K_MQTT_ENABLED, cfg.mqttEnabled)
            .putString(K_MQTT_HOST, cfg.mqttHost.trim())
            .putInt(K_MQTT_PORT, cfg.mqttPort.coerceIn(1, 65535))
            .putString(K_MQTT_USER, cfg.mqttUser.trim())
            .putString(K_MQTT_PASS, cfg.mqttPassword)
            .putBoolean(K_HIST_SERVER_ENABLED, cfg.historyServerEnabled)
            .putString(K_HIST_SERVER_URL, cfg.historyServerUrl.trim())
            .putString(K_TAB_ORDER, MainTab.encode(MainTab.order(cfg.tabOrder)))
            .putString(K_HIDDEN_TABS, MainTab.encode(MainTab.hidden(cfg.hiddenTabs)))
            .putString(K_CAM_USER, cfg.cameraUser.trim())
            .putString(K_CAM_PASS, cfg.cameraPassword)
            .putString(K_CAM_PASSES, encodeMap(cfg.cameraPasswords))
            .putString(K_CAM_GO2RTC, cfg.cameraGo2rtcBase.trim())
            .apply()
    }
}
