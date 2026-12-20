package com.chapay.homehub.compose.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Вкладка «Роутер» v3: MikroTik hEX S (RouterOS 7) через REST API.
 * Замінює SSH-доступ до OpenWrt (стара реалізація - _snapshots/router_tab_openwrt_ssh_2026-12-12).
 *
 * Читання - кілька паралельних GET на цикл; рідкісні дані (журнал, контейнери,
 * сервер Budynok) - не частіше [SLOW_REFRESH_MS]. Запис:
 *  - псевдонім       -> comment DHCP-ліза;
 *  - закріпити IP    -> make-static + address/comment (або новий статичний ліз);
 *  - зняти           -> видалення статичного ліза;
 *  - блокування      -> /ip/firewall/raw prerouting drop src-mac-address, comment HOMEHUB_BLOCK.
 * Значення в запити йдуть JSON-ом (без shell), MAC/IP додатково перевіряються.
 */
class RouterRepository(private val context: Context) {

    private var client: RouterOsClient? = null
    private var clientKey: String = ""

    private var slowAtMs = 0L
    private var slowServices: List<RouterService> = emptyList()
    private var slowLogs: List<RouterLogLine> = emptyList()
    private var slowSfp: SfpInfo? = null
    private var accessAtMs = 0L
    private var access: RouterAccessState = RouterAccessState()

    private val plainHttp = OkHttpClient.Builder()
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(4, TimeUnit.SECONDS)
        .build()

    @Synchronized
    private fun clientFor(cfg: AppConfig): RouterOsClient {
        val key = "${cfg.routerHost}:${cfg.routerPort}:${cfg.routerUser}:${cfg.routerPassword.hashCode()}:${cfg.routerHttps}"
        if (client == null || key != clientKey) {
            client = RouterOsClient(context, cfg.routerHost.trim(), cfg.routerPort, cfg.routerUser.trim(), cfg.routerPassword, cfg.routerHttps)
            clientKey = key
            slowAtMs = 0L
            accessAtMs = 0L
            access = RouterAccessState()
        }
        return client!!
    }

    fun invalidate() {
        client = null
        clientKey = ""
        slowAtMs = 0L
        accessAtMs = 0L
        access = RouterAccessState()
    }

    suspend fun fetchSnapshot(cfg: AppConfig): RouterSnapshot = withContext(Dispatchers.IO) {
        try {
            val c = clientFor(cfg)
            coroutineScope {
                val resource = async { c.getObject("/system/resource") }
                val health = async { runCatching { c.getArray("/system/health") }.getOrDefault(JSONArray()) }
                val ifaces = async { c.getArray("/interface") }
                val addrs = async { c.getArray("/ip/address") }
                val pppoe = async { runCatching { c.getArray("/interface/pppoe-client") }.getOrDefault(JSONArray()) }
                val leases = async { c.getArray("/ip/dhcp-server/lease") }
                val arp = async { c.getArray("/ip/arp") }
                val blocked = async { c.getArray("/ip/firewall/raw", mapOf("comment" to BLOCK_COMMENT)) }

                val now = System.currentTimeMillis()
                if (now - slowAtMs >= SLOW_REFRESH_MS) {
                    slowServices = fetchServices(c, cfg)
                    slowLogs = runCatching { parseLogs(c.getArray("/log")) }.getOrDefault(slowLogs)
                    slowSfp = runCatching { fetchSfp(c) }.getOrDefault(slowSfp)
                    slowAtMs = now
                }
                if (now - accessAtMs >= ACCESS_REFRESH_MS) {
                    access = runCatching { RouterAccessControl(c).fetch(now) }
                        .getOrElse { e -> access.copy(error = e.message ?: e.javaClass.simpleName) }
                    accessAtMs = now
                }

                val ifaceList = ifaces.await()
                val overview = parseOverview(resource.await(), health.await(), ifaceList, addrs.await(), pppoe.await())
                    .copy(sfp = slowSfp)
                RouterSnapshot(
                    overview = overview,
                    clients = mergeClients(leases.await(), arp.await(), blockedMacs(blocked.await())),
                    ifaces = parseIfaces(ifaceList),
                    services = slowServices,
                    logs = slowLogs,
                    access = access,
                    updatedAtMs = now,
                    reachable = true,
                )
            }
        } catch (e: Exception) {
            RouterSnapshot(
                reachable = false,
                error = e.message ?: e.javaClass.simpleName,
                updatedAtMs = System.currentTimeMillis(),
            )
        }
    }

    // ---- Дії запису --------------------------------------------------------

    suspend fun setAlias(cfg: AppConfig, mac: String, alias: String): Boolean = withContext(Dispatchers.IO) {
        val m = normMac(mac) ?: return@withContext false
        val c = clientFor(cfg)
        val lease = findLease(c, m) ?: return@withContext false
        c.patch("/ip/dhcp-server/lease/${lease.getString(".id")}", JSONObject().put("comment", alias.trim().take(60)))
        true
    }

    suspend fun setStaticIp(cfg: AppConfig, mac: String, ip: String, alias: String?): Boolean = withContext(Dispatchers.IO) {
        val m = normMac(mac) ?: return@withContext false
        if (!IPV4.matches(ip.trim())) return@withContext false
        val c = clientFor(cfg)
        val lease = findLease(c, m)
        if (lease != null) {
            val id = lease.getString(".id")
            if (lease.optString("dynamic") == "true") {
                c.post("/ip/dhcp-server/lease/make-static", JSONObject().put(".id", id))
            }
            val body = JSONObject().put("address", ip.trim())
            if (alias != null) body.put("comment", alias.trim().take(60))
            c.patch("/ip/dhcp-server/lease/$id", body)
        } else {
            val server = c.getArray("/ip/dhcp-server").optJSONObject(0)?.optString("name").orEmpty()
            if (server.isEmpty()) return@withContext false
            val body = JSONObject().put("address", ip.trim()).put("mac-address", m).put("server", server)
            if (!alias.isNullOrBlank()) body.put("comment", alias.trim().take(60))
            c.put("/ip/dhcp-server/lease", body)
        }
        true
    }

    suspend fun clearStaticIp(cfg: AppConfig, mac: String): Boolean = withContext(Dispatchers.IO) {
        val m = normMac(mac) ?: return@withContext false
        val c = clientFor(cfg)
        val lease = findLease(c, m) ?: return@withContext false
        if (lease.optString("dynamic") == "true") return@withContext true // і так не закріплено
        c.delete("/ip/dhcp-server/lease/${lease.getString(".id")}")
        true
    }

    suspend fun blockMac(cfg: AppConfig, mac: String): Boolean = withContext(Dispatchers.IO) {
        val m = normMac(mac) ?: return@withContext false
        val c = clientFor(cfg)
        if (blockRulesFor(c, m).isNotEmpty()) return@withContext true
        c.put(
            "/ip/firewall/raw",
            JSONObject()
                .put("chain", "prerouting")
                .put("action", "drop")
                .put("src-mac-address", m)
                .put("comment", BLOCK_COMMENT),
        )
        true
    }

    suspend fun unblockMac(cfg: AppConfig, mac: String): Boolean = withContext(Dispatchers.IO) {
        val m = normMac(mac) ?: return@withContext false
        val c = clientFor(cfg)
        blockRulesFor(c, m).forEach { id -> c.delete("/ip/firewall/raw/$id") }
        true
    }

    // ---- Хмара камер і батьківський контроль -------------------------------

    /** Виконує дію над правилами доступу; помилку RouterOS віддає текстом. */
    suspend fun access(cfg: AppConfig, block: RouterAccessControl.() -> Unit): String? = withContext(Dispatchers.IO) {
        try {
            RouterAccessControl(clientFor(cfg)).block()
            null
        } catch (e: Exception) {
            e.message ?: e.javaClass.simpleName
        } finally {
            accessAtMs = 0L // наступне опитування перечитає стан одразу
        }
    }

    /**
     * Тест інтернет-каналу: роутер сам завантажує файл (/tool/fetch, output=none),
     * телефон лише міряє час виконання команди. Віддачу RouterOS без зовнішнього
     * сервера btest не виміряє - uploadBps = -1.
     */
    suspend fun runSpeedTest(cfg: AppConfig): SpeedTestResult = withContext(Dispatchers.IO) {
        val c = clientFor(cfg)
        val t0 = System.nanoTime()
        val res = runCatching {
            c.post(
                "/tool/fetch",
                JSONObject().put("url", SPEEDTEST_URL).put("output", "none").put("check-certificate", "no"),
                slow = true,
            )
        }
        val sec = (System.nanoTime() - t0) / 1e9
        if (res.isFailure || sec <= 0.2) return@withContext SpeedTestResult(ok = false)
        // Якщо RouterOS віддав власну тривалість - вона точніша (без REST-накладних).
        val routerSec = (res.getOrNull() as? JSONArray)?.let { arr ->
            (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.optString("duration") }
                .lastOrNull()?.let { parseDurationSec(it) }
        }
        val effective = routerSec?.takeIf { it > 0.2 && it <= sec } ?: sec
        SpeedTestResult(ok = true, downloadBps = (SPEEDTEST_BYTES / effective).toLong(), uploadBps = -1)
    }

    /** Пінг із роутера (/ping, 4 пакети): середній час у мс або null. */
    suspend fun pingFromRouter(cfg: AppConfig, address: String): Double? = withContext(Dispatchers.IO) {
        val target = address.trim()
        if (!HOSTNAME.matches(target)) return@withContext null
        val arr = runCatching {
            clientFor(cfg).post("/ping", JSONObject().put("address", target).put("count", "4"), slow = true) as? JSONArray
        }.getOrNull() ?: return@withContext null
        val times = (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.optString("time")?.let(::parseMs) }
        if (times.isEmpty()) null else times.average()
    }

    suspend fun fetchSettings(cfg: AppConfig): RouterSettings = withContext(Dispatchers.IO) {
        try {
            val c = clientFor(cfg)
            val name = c.getObject("/system/identity").optString("name")
            RouterSettings(hostname = name, wifis = emptyList(), loaded = true, certFingerprint = c.lastSeenFingerprint)
        } catch (e: Exception) {
            RouterSettings(loaded = false)
        }
    }

    suspend fun setHostname(cfg: AppConfig, name: String): Boolean = withContext(Dispatchers.IO) {
        val n = name.trim()
        if (n.isEmpty() || n.length > 60) return@withContext false
        clientFor(cfg).post("/system/identity/set", JSONObject().put("name", n))
        true
    }

    /** Wi-Fi у hEX S немає - точкою доступу лишається Koren (OpenWrt). */
    @Suppress("UNUSED_PARAMETER")
    suspend fun setWifi(cfg: AppConfig, section: String, ssid: String, key: String, disabled: Boolean): Boolean = false

    suspend fun reboot(cfg: AppConfig): Boolean = withContext(Dispatchers.IO) {
        // З'єднання часто рветься ще до відповіді - це теж успіх.
        runCatching { clientFor(cfg).post("/system/reboot") }
        true
    }

    fun forgetCertificate(cfg: AppConfig) {
        clientFor(cfg).forgetPin()
    }

    // ---- Розбір ------------------------------------------------------------

    private fun findLease(c: RouterOsClient, mac: String): JSONObject? {
        val arr = c.getArray("/ip/dhcp-server/lease", mapOf("mac-address" to mac))
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
            .sortedBy { if (it.optString("dynamic") == "true") 1 else 0 } // статичний - першим
            .firstOrNull()
    }

    private fun blockRulesFor(c: RouterOsClient, mac: String): List<String> {
        val arr = c.getArray("/ip/firewall/raw", mapOf("comment" to BLOCK_COMMENT))
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
            .filter { normMac(it.optString("src-mac-address")) == mac }
            .map { it.getString(".id") }
    }

    private fun blockedMacs(arr: JSONArray): Set<String> =
        (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
            .filter { it.optString("disabled") != "true" }
            .mapNotNull { normMac(it.optString("src-mac-address")) }
            .toSet()

    private fun fetchServices(c: RouterOsClient, cfg: AppConfig): List<RouterService> {
        val out = mutableListOf<RouterService>()
        runCatching { c.getArray("/container") }.getOrNull()?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val name = o.optString("name").ifBlank { o.optString("comment") }.ifBlank { "контейнер ${i + 1}" }
                val status = o.optString("status")
                out += RouterService(name = "Контейнер $name", ok = status == "running", detail = status)
            }
        }
        // Сервер Budynok (budynok-server у контейнері): стан MQTT і пристроїв.
        val healthUrl = "http://${cfg.routerHost.trim()}:8080/api/health"
        val health = runCatching {
            plainHttp.newCall(Request.Builder().url(healthUrl).build()).execute().use { r ->
                if (r.isSuccessful) JSONObject(r.body?.string().orEmpty()) else null
            }
        }.getOrNull()
        if (health == null) {
            out += RouterService("Сервер Budynok", ok = false, detail = "не відповідає (:8080)")
        } else {
            val mqttOk = health.optBoolean("mqtt_connected")
            val devs = health.optJSONObject("devices")
            val offline = devs?.keys()?.asSequence()?.filter { devs.optJSONObject(it)?.opt("online") == false }?.toList().orEmpty()
            out += RouterService(
                name = "Сервер Budynok",
                ok = mqttOk && offline.isEmpty(),
                detail = buildString {
                    append(if (mqttOk) "MQTT ✓" else "MQTT ✗")
                    if (offline.isNotEmpty()) append(" · офлайн: ").append(offline.joinToString())
                },
            )
        }
        return out
    }

    private fun parseLogs(arr: JSONArray): List<RouterLogLine> {
        val interesting = listOf("error", "warning", "critical", "pppoe", "container", "dhcp")
        val lines = mutableListOf<RouterLogLine>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val topics = o.optString("topics")
            if (interesting.none { topics.contains(it) }) continue
            if (topics.contains("debug")) continue
            lines += RouterLogLine(time = o.optString("time"), topics = topics, message = o.optString("message"))
        }
        return lines.takeLast(MAX_LOG_LINES).reversed()
    }

    private fun parseOverview(
        res: JSONObject,
        health: JSONArray,
        ifaces: JSONArray,
        addrs: JSONArray,
        pppoe: JSONArray,
    ): RouterOverview {
        val healthList = (0 until health.length()).mapNotNull { health.optJSONObject(it) }
        fun healthValue(name: String): Double? = healthList
            .firstOrNull { it.optString("name") == name }
            ?.optString("value")?.toDoubleOrNull()
        // Назва датчика температури залежить від моделі: temperature, cpu-temperature,
        // board-temperature1 (hEX S) - беремо cpu-, інакше будь-який *temperature*.
        fun temperature(): Double? = healthValue("temperature") ?: healthValue("cpu-temperature")
            ?: healthList.firstOrNull { it.optString("name").contains("temperature") }?.optString("value")?.toDoubleOrNull()

        val addrList = (0 until addrs.length()).mapNotNull { addrs.optJSONObject(it) }
        fun ipOf(iface: String) = addrList.firstOrNull { it.optString("interface") == iface && it.optString("disabled") != "true" }
            ?.optString("address")?.substringBefore('/').orEmpty()

        val ifaceList = (0 until ifaces.length()).mapNotNull { ifaces.optJSONObject(it) }
        // WAN: перший pppoe-клієнт, інакше інтерфейс із динамічною адресою не з LAN.
        val ppp = (0 until pppoe.length()).mapNotNull { pppoe.optJSONObject(it) }.firstOrNull { it.optString("disabled") != "true" }
        val lanIface = ifaceList.firstOrNull { it.optString("type") == "bridge" && ipOf(it.optString("name")).startsWith("10.27.72.") }
            ?.optString("name") ?: "bridge"
        val wanName: String
        val wanUp: Boolean
        val wanProto: String
        if (ppp != null) {
            wanName = ppp.optString("name")
            wanUp = ppp.optString("running") == "true"
            wanProto = "pppoe"
        } else {
            val dyn = addrList.firstOrNull { it.optString("dynamic") == "true" && !it.optString("address").startsWith("172.17.") && it.optString("interface") != lanIface }
            wanName = dyn?.optString("interface").orEmpty()
            wanUp = dyn != null
            wanProto = if (dyn != null) "dhcp" else ""
        }

        val total = res.optString("total-memory").toLongOrNull() ?: 0L
        val free = res.optString("free-memory").toLongOrNull() ?: 0L
        return RouterOverview(
            model = res.optString("board-name").ifBlank { "MikroTik" },
            openwrtVersion = "RouterOS " + res.optString("version"),
            kernel = res.optString("architecture-name"),
            hostname = "",
            uptimeSec = parseDurationSec(res.optString("uptime"))?.toLong() ?: 0L,
            load1 = (res.optString("cpu-load").toDoubleOrNull() ?: 0.0) / 100.0,
            memTotal = total,
            memFree = free,
            memAvailable = free,
            lanIp = ipOf(lanIface),
            wanUp = wanUp,
            wanProto = wanProto,
            wanIp = if (wanName.isNotEmpty()) ipOf(wanName) else "",
            wanDevice = wanName,
            lanDevice = lanIface,
            cpuLoadPct = res.optString("cpu-load").toIntOrNull() ?: -1,
            temperatureC = temperature(),
            voltageV = healthValue("voltage"),
        )
    }

    /** DDM першого SFP-порту з модулем: POST /interface/ethernet/monitor once. */
    private fun fetchSfp(c: RouterOsClient): SfpInfo? {
        val eth = c.getArray("/interface/ethernet")
        val name = (0 until eth.length()).mapNotNull { eth.optJSONObject(it) }
            .map { it.optString("name") }
            .firstOrNull { it.startsWith("sfp") } ?: return null
        val res = c.post("/interface/ethernet/monitor", JSONObject().put("numbers", name).put("once", ""), slow = true)
        val m = (res as? JSONArray)?.optJSONObject(0) ?: (res as? JSONObject) ?: return null
        if (m.optString("sfp-module-present") != "true") return null
        fun d(k: String) = m.optString(k).toDoubleOrNull()
        return SfpInfo(
            iface = name,
            vendor = m.optString("sfp-vendor-name").trim(),
            part = m.optString("sfp-vendor-part-number").trim(),
            rxDbm = d("sfp-rx-power"),
            txDbm = d("sfp-tx-power"),
            tempC = d("sfp-temperature"),
            rxLoss = m.optString("sfp-rx-loss") == "true",
            linkOk = m.optString("status") == "link-ok",
        )
    }

    private fun parseIfaces(arr: JSONArray): List<IfaceCounters> =
        (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
            .filter { it.optString("disabled") != "true" }
            .map {
                IfaceCounters(
                    name = it.optString("name"),
                    rxBytes = it.optString("rx-byte").toLongOrNull() ?: 0L,
                    txBytes = it.optString("tx-byte").toLongOrNull() ?: 0L,
                )
            }

    private fun mergeClients(leases: JSONArray, arp: JSONArray, blocked: Set<String>): List<RouterClient> {
        data class Arp(val ip: String, val iface: String, val status: String)

        val arpByMac = mutableMapOf<String, Arp>()
        for (i in 0 until arp.length()) {
            val o = arp.optJSONObject(i) ?: continue
            val mac = normMac(o.optString("mac-address")) ?: continue
            arpByMac[mac] = Arp(o.optString("address"), o.optString("interface"), o.optString("status"))
        }
        val result = linkedMapOf<String, RouterClient>()
        for (i in 0 until leases.length()) {
            val o = leases.optJSONObject(i) ?: continue
            val mac = normMac(o.optString("mac-address")) ?: continue
            val a = arpByMac[mac]
            val bound = o.optString("status") == "bound"
            val online = a != null && (a.status in ONLINE_ARP || (a.status == "stale" && bound))
            val static = o.optString("dynamic") != "true"
            val prev = result[mac]
            if (prev != null && prev.pinned && !static) continue
            result[mac] = RouterClient(
                mac = mac,
                ip = o.optString("active-address").ifBlank { o.optString("address") },
                hostname = o.optString("host-name"),
                alias = o.optString("comment"),
                online = online,
                pinned = static,
                blocked = mac in blocked,
                iface = a?.iface.orEmpty(),
                link = linkLabel(a?.iface.orEmpty()),
                linkWifi = false,
                leaseExpiry = parseDurationSec(o.optString("expires-after"))?.toLong() ?: 0L,
            )
        }
        // Пристрої лише в ARP (статична адреса без DHCP).
        arpByMac.forEach { (mac, a) ->
            if (mac in result || a.iface.isBlank()) return@forEach
            result[mac] = RouterClient(
                mac = mac,
                ip = a.ip,
                online = a.status in ONLINE_ARP,
                blocked = mac in blocked,
                iface = a.iface,
                link = linkLabel(a.iface),
            )
        }
        return result.values.sortedWith(
            compareByDescending<RouterClient> { it.online }.thenBy { ipSortKey(it.ip) },
        )
    }

    private fun linkLabel(iface: String): String = when {
        iface.isBlank() -> ""
        iface == "containers" -> "Контейнер роутера"
        iface.startsWith("bridge") -> "Домашня мережа"
        else -> iface
    }

    private fun ipSortKey(ip: String): Long =
        ip.split('.').mapNotNull { it.toLongOrNull() }.takeIf { it.size == 4 }
            ?.fold(0L) { acc, p -> acc * 256 + p } ?: Long.MAX_VALUE

    companion object {
        private const val BLOCK_COMMENT = "HOMEHUB_BLOCK"
        private const val SLOW_REFRESH_MS = 30_000L
        private const val ACCESS_REFRESH_MS = 9_000L
        private const val MAX_LOG_LINES = 20
        private const val SPEEDTEST_BYTES = 25_000_000.0
        private const val SPEEDTEST_URL = "https://speed.cloudflare.com/__down?bytes=25000000"
        private val ONLINE_ARP = setOf("reachable", "delay", "probe", "permanent")
        private val IPV4 = Regex("^((25[0-5]|2[0-4]\\d|1?\\d?\\d)\\.){3}(25[0-5]|2[0-4]\\d|1?\\d?\\d)$")
        private val HOSTNAME = Regex("^[A-Za-z0-9.-]{1,253}$")

        fun normMac(mac: String): String? {
            val m = mac.trim().uppercase().replace('-', ':')
            return if (Regex("^([0-9A-F]{2}:){5}[0-9A-F]{2}$").matches(m)) m else null
        }

        /** RouterOS-тривалість ("1w2d03:04:05", "3h4m5s", "850ms", "2s", "1s200ms") -> секунди. */
        fun parseDurationSec(s: String): Double? {
            var t = s.trim()
            if (t.isEmpty()) return null
            var total = 0.0
            var matched = false
            Regex("(\\d{1,2}):(\\d{2}):(\\d{2})(?:\\.(\\d+))?").find(t)?.let { hms ->
                total += hms.groupValues[1].toDouble() * 3600 + hms.groupValues[2].toDouble() * 60 + hms.groupValues[3].toDouble()
                if (hms.groupValues[4].isNotEmpty()) total += ("0." + hms.groupValues[4]).toDouble()
                matched = true
                t = t.removeRange(hms.range)
            }
            for (m in Regex("(\\d+)(ms|us|w|d|h|m|s)").findAll(t)) {
                val v = m.groupValues[1].toDouble()
                total += when (m.groupValues[2]) {
                    "w" -> v * 604800
                    "d" -> v * 86400
                    "h" -> v * 3600
                    "m" -> v * 60
                    "s" -> v
                    "ms" -> v / 1000
                    else -> v / 1_000_000
                }
                matched = true
            }
            return if (matched) total else null
        }

        /** "12ms", "1ms500us", "850us" -> мілісекунди. */
        fun parseMs(s: String): Double? {
            val t = s.trim()
            if (t.isEmpty()) return null
            var ms = 0.0
            var ok = false
            Regex("(\\d+)ms").find(t)?.let { ms += it.groupValues[1].toDouble(); ok = true }
            Regex("(\\d+)us").find(t)?.let { ms += it.groupValues[1].toDouble() / 1000; ok = true }
            return if (ok) ms else null
        }
    }
}
