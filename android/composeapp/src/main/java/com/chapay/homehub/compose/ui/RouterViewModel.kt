package com.chapay.homehub.compose.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.chapay.homehub.compose.data.AppConfig
import com.chapay.homehub.compose.data.IfaceCounters
import com.chapay.homehub.compose.data.RouterClient
import com.chapay.homehub.compose.data.RouterRepository
import com.chapay.homehub.compose.data.RouterSnapshot
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Одна точка графіка трафіку: швидкості (байт/с) для одного інтерфейсу. */
data class RatePoint(val tMs: Long, val rxRate: Long, val txRate: Long)

data class RouterUiState(
    val enabled: Boolean = false,
    val loading: Boolean = true,
    val snapshot: RouterSnapshot = RouterSnapshot(),
    // Історія швидкостей по кожному мережевому пристрою (назва -> точки).
    val trafficByDevice: Map<String, List<RatePoint>> = emptyMap(),
    val actionBusy: Boolean = false,
    val actionMessage: String? = null,
    val actionError: String? = null,
    // Тест швидкості WAN (інтернет).
    val speedTestRunning: Boolean = false,
    val speedTest: com.chapay.homehub.compose.data.SpeedTestResult? = null,
    // Пінг із роутера (RouterOS /ping): текст результату або null.
    val pingRunning: Boolean = false,
    val pingResult: String? = null,
    // Меню загальних налаштувань роутера.
    val settingsLoading: Boolean = false,
    val settings: com.chapay.homehub.compose.data.RouterSettings? = null,
    // Поточна швидкість дитячих пристроїв із лічильників mangle: MAC -> (↓, ↑) байт/с.
    val kidRates: Map<String, Pair<Long, Long>> = emptyMap(),
)

class RouterViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = RouterRepository(application)

    private val _state = MutableStateFlow(RouterUiState())
    val state: StateFlow<RouterUiState> = _state

    private var config: AppConfig = AppConfig()
    private var pollingJob: Job? = null
    private var active = false

    // Для обчислення дельт між опитуваннями.
    private var prevIface: Map<String, IfaceCounters> = emptyMap()
    private var prevIfaceAtMs = 0L
    private var prevClientBytes: Map<String, Pair<Long, Long>> = emptyMap()
    private var prevClientAtMs = 0L
    private var prevAccess: com.chapay.homehub.compose.data.RouterAccessState? = null

    /** Викликається екраном при зміні конфігурації (host/pass/enabled). */
    fun setConfig(cfg: AppConfig) {
        val changed = cfg.routerHost != config.routerHost ||
            cfg.routerPort != config.routerPort ||
            cfg.routerUser != config.routerUser ||
            cfg.routerPassword != config.routerPassword ||
            cfg.routerHttps != config.routerHttps
        config = cfg
        _state.update { it.copy(enabled = cfg.routerEnabled) }
        if (changed) {
            repository.invalidate()
            prevIface = emptyMap(); prevClientBytes = emptyMap(); prevAccess = null
            _state.update { it.copy(trafficByDevice = emptyMap()) }
        }
        if (active) restartPolling()
    }

    /** Екран став видимим/невидимим - опитуємо лише поки видно. */
    fun setActive(isActive: Boolean) {
        if (active == isActive) return
        active = isActive
        if (isActive) restartPolling() else pollingJob?.cancel()
    }

    fun refreshNow() {
        if (active) restartPolling()
    }

    private fun restartPolling() {
        pollingJob?.cancel()
        if (!config.routerEnabled) {
            _state.update { it.copy(enabled = false, loading = false) }
            return
        }
        pollingJob = viewModelScope.launch {
            var first = true
            while (true) {
                if (first) _state.update { it.copy(loading = true) }
                val snap = repository.fetchSnapshot(config)
                applySnapshot(snap)
                first = false
                delay(POLL_INTERVAL_MS)
            }
        }
    }

    private fun applySnapshot(snap: RouterSnapshot) {
        val now = snap.updatedAtMs
        // Швидкості по інтерфейсах (дельта байтів / дельта часу).
        val curIface = snap.ifaces.associateBy { it.name }
        val newHistory = _state.value.trafficByDevice.toMutableMap()
        if (prevIface.isNotEmpty() && prevIfaceAtMs > 0 && now > prevIfaceAtMs) {
            val dtSec = (now - prevIfaceAtMs) / 1000.0
            if (dtSec >= 0.5) {
                curIface.forEach { (name, cur) ->
                    val prev = prevIface[name] ?: return@forEach
                    val rx = ((cur.rxBytes - prev.rxBytes).coerceAtLeast(0) / dtSec).toLong()
                    val tx = ((cur.txBytes - prev.txBytes).coerceAtLeast(0) / dtSec).toLong()
                    val series = (newHistory[name] ?: emptyList()) + RatePoint(now, rx, tx)
                    newHistory[name] = series.takeLast(HISTORY_POINTS)
                }
            }
        }
        if (curIface.isNotEmpty()) { prevIface = curIface; prevIfaceAtMs = now }

        // Швидкості по клієнтах (дельти накопичених байтів; RouterOS їх зараз не дає).
        val curClientBytes = snap.clients
            .filter { it.rxBytesTotal >= 0 }
            .associate { it.mac to (it.rxBytesTotal to it.txBytesTotal) }
        var clients = snap.clients
        if (prevClientBytes.isNotEmpty() && prevClientAtMs > 0 && now > prevClientAtMs) {
            val dtSec = (now - prevClientAtMs) / 1000.0
            if (dtSec >= 0.5) {
                clients = snap.clients.map { c ->
                    val prev = prevClientBytes[c.mac]
                    val cur = curClientBytes[c.mac]
                    if (prev != null && cur != null) {
                        c.copy(
                            rxRate = ((cur.first - prev.first).coerceAtLeast(0) / dtSec).toLong(),
                            txRate = ((cur.second - prev.second).coerceAtLeast(0) / dtSec).toLong(),
                        )
                    } else c
                }
            }
        }
        if (curClientBytes.isNotEmpty()) { prevClientBytes = curClientBytes; prevClientAtMs = now }

        // Швидкості дітей - лише коли блок доступу справді перечитано.
        var kidRates = _state.value.kidRates
        val acc = snap.access
        val prevAcc = prevAccess
        if (acc.loaded && acc.fetchedAtMs != prevAcc?.fetchedAtMs) {
            if (prevAcc != null && prevAcc.loaded && acc.fetchedAtMs > prevAcc.fetchedAtMs) {
                val dt = (acc.fetchedAtMs - prevAcc.fetchedAtMs) / 1000.0
                kidRates = acc.parental.mapValues { (mac, d) ->
                    val p = prevAcc.parental[mac]
                    if (p == null || dt < 1) 0L to 0L
                    else ((d.downBytes - p.downBytes).coerceAtLeast(0) / dt).toLong() to
                        ((d.upBytes - p.upBytes).coerceAtLeast(0) / dt).toLong()
                }
            }
            prevAccess = acc
        }

        _state.update {
            it.copy(
                loading = false,
                snapshot = snap.copy(clients = clients),
                trafficByDevice = newHistory,
                kidRates = kidRates,
            )
        }
    }

    // ---- Дії ---------------------------------------------------------------

    private fun runAction(successMsg: String, block: suspend () -> Boolean) {
        if (_state.value.actionBusy) return
        viewModelScope.launch {
            _state.update { it.copy(actionBusy = true, actionError = null, actionMessage = null) }
            val ok = runCatching { block() }.getOrDefault(false)
            _state.update {
                if (ok) it.copy(actionBusy = false, actionMessage = successMsg)
                else it.copy(actionBusy = false, actionError = "Команда не виконана")
            }
            if (ok) refreshNow()
        }
    }

    fun setAlias(mac: String, alias: String) =
        runAction("Псевдонім збережено") { repository.setAlias(config, mac, alias) }

    fun setStaticIp(mac: String, ip: String, alias: String?) =
        runAction("IP закріплено") { repository.setStaticIp(config, mac, ip, alias) }

    fun clearStaticIp(mac: String) =
        runAction("Закріплення IP знято") { repository.clearStaticIp(config, mac) }

    fun blockMac(mac: String) =
        runAction("Пристрій заблоковано") { repository.blockMac(config, mac) }

    fun unblockMac(mac: String) =
        runAction("Пристрій розблоковано") { repository.unblockMac(config, mac) }

    // ---- Хмара камер і батьківський контроль -------------------------------

    private fun runAccess(successMsg: String, block: com.chapay.homehub.compose.data.RouterAccessControl.() -> Unit) {
        if (_state.value.actionBusy) return
        viewModelScope.launch {
            _state.update { it.copy(actionBusy = true, actionError = null, actionMessage = null) }
            val err = repository.access(config, block)
            _state.update {
                if (err == null) it.copy(actionBusy = false, actionMessage = successMsg)
                else it.copy(actionBusy = false, actionError = err)
            }
            refreshNow()
        }
    }

    fun setCloud(open: Boolean, minutes: Int?) = runAccess(
        when {
            !open -> "Хмару камер закрито"
            minutes == null -> "Хмару камер відкрито (без таймера)"
            else -> "Хмару камер відкрито на ${fmtMinutes(minutes)}"
        },
    ) { setCloud(open, minutes) }

    fun setCamera(client: RouterClient, isCamera: Boolean) = runAccess(
        if (isCamera) "${client.displayName}: додано до камер" else "${client.displayName}: більше не камера",
    ) { setCamera(client.mac, client.ip, client.displayName, isCamera) }

    fun setKidsDns(client: RouterClient, on: Boolean) = runAccess(
        if (on) "Дитячий DNS увімкнено" else "Дитячий DNS вимкнено",
    ) { setKidsDns(client.mac, client.ip, client.displayName, on) }

    fun setSchedule(mac: String, windows: List<com.chapay.homehub.compose.data.AccessWindow>?) =
        runAccess(if (windows == null) "Розклад вимкнено" else "Розклад збережено на роутері") { setSchedule(mac, windows) }

    fun pauseInternet(mac: String, minutes: Int?) =
        runAccess(if (minutes == null) "Інтернет на паузі" else "Пауза на ${fmtMinutes(minutes)}") { pause(mac, minutes) }

    fun bonusInternet(mac: String, minutes: Int) =
        runAccess("Бонус +${fmtMinutes(minutes)}") { bonus(mac, minutes) }

    fun clearManual(mac: String) = runAccess("Повернуто до розкладу") { clearManual(mac) }

    fun unmanage(mac: String) = runAccess("Батьківський контроль знято") { unmanage(mac) }

    fun runSpeedTest() {
        if (_state.value.speedTestRunning) return
        viewModelScope.launch {
            _state.update { it.copy(speedTestRunning = true, speedTest = null) }
            val res = runCatching { repository.runSpeedTest(config) }.getOrNull()
            _state.update { it.copy(speedTestRunning = false, speedTest = res) }
        }
    }

    fun runPing(address: String) {
        if (_state.value.pingRunning) return
        viewModelScope.launch {
            _state.update { it.copy(pingRunning = true, pingResult = null) }
            val ms = runCatching { repository.pingFromRouter(config, address) }.getOrNull()
            _state.update {
                it.copy(
                    pingRunning = false,
                    pingResult = if (ms != null) "${address.trim()}: %.1f мс".format(ms) else "${address.trim()}: немає відповіді",
                )
            }
        }
    }

    fun forgetCertificate() {
        repository.forgetCertificate(config)
        _state.update { it.copy(settings = it.settings?.copy(certFingerprint = "")) }
        refreshNow()
    }

    // ---- Налаштування роутера ---------------------------------------------

    fun loadSettings() {
        viewModelScope.launch {
            _state.update { it.copy(settingsLoading = true) }
            val s = runCatching { repository.fetchSettings(config) }.getOrNull()
            _state.update { it.copy(settingsLoading = false, settings = s) }
        }
    }

    fun setHostname(name: String) = runAction("Ім'я збережено") {
        val ok = repository.setHostname(config, name)
        if (ok) runCatching { val s = repository.fetchSettings(config); _state.update { it.copy(settings = s) } }
        ok
    }

    fun setWifi(section: String, ssid: String, key: String, disabled: Boolean) =
        runAction("Wi-Fi оновлюється…") {
            val ok = repository.setWifi(config, section, ssid, key, disabled)
            // Після зміни Wi-Fi лінк може мигнути - перечитування в try.
            if (ok) runCatching { val s = repository.fetchSettings(config); _state.update { it.copy(settings = s) } }
            ok
        }

    fun rebootRouter() = runAction("Роутер перезавантажується…") { repository.reboot(config) }

    fun consumeActionMessage() = _state.update { it.copy(actionMessage = null, actionError = null) }

    override fun onCleared() {
        pollingJob?.cancel()
        repository.invalidate()
    }

    companion object {
        fun fmtMinutes(m: Int): String = when {
            m % 60 == 0 -> "${m / 60} год"
            m > 60 -> "${m / 60} год ${m % 60} хв"
            else -> "$m хв"
        }

        private const val POLL_INTERVAL_MS = 3000L
        private const val HISTORY_POINTS = 60
    }
}
