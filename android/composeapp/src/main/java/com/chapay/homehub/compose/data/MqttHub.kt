package com.chapay.homehub.compose.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.DataInputStream
import java.io.IOException
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap

/**
 * MQTT v3 у застосунку (ARCHITECTURE_V3.md): живий стан модулів з retained
 * budynok/<dev>/state + online, команди budynok/<dev>/cmd -> ack.
 *
 * Без брокера все працює як раніше - StatusRepository бере стан і шле команди
 * по HTTP напряму в модулі.
 */
object MqttHub {
    /** Імена пристроїв у темах. */
    const val INVERTER = "inverter"
    const val LOAD = "load"
    const val GARAGE = "garage"
    /** Частотник насоса (прошивка sirio v2.1 публікує state сама). */
    const val SIRIO = "sirio"

    private const val STATE_FRESH_MS = 25_000L
    private const val ACK_TIMEOUT_MS = 5_000L

    sealed class CommandOutcome {
        object Ok : CommandOutcome()
        object NotConnected : CommandOutcome()
        object Timeout : CommandOutcome()
        data class Failed(val error: String) : CommandOutcome()
    }

    private class StateEntry(val atMs: Long, val json: JSONObject, val retained: Boolean)

    private val _connected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = _connected

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError

    private val states = ConcurrentHashMap<String, StateEntry>()
    private val online = ConcurrentHashMap<String, Boolean>()
    private val pendingAcks = ConcurrentHashMap<String, CompletableDeferred<JSONObject>>()
    private val rnd = SecureRandom()

    private var link: MqttLink? = null
    private var linkKey = ""

    // Камери (міст cameras/imou_bridge.py, пристрої cam*). Їхній state приходить
    // при зміні й лише раз на ~2 хв, тож правило свіжості 25с модулів тут не
    // підходить: актуальність визначає retained online (LWT моста).
    private const val CAMERA_EVENTS_KEEP = 60
    private val camJson = ConcurrentHashMap<String, Pair<Long, JSONObject>>()
    private val _cameras = MutableStateFlow<Map<String, CameraState>>(emptyMap())
    val cameras: StateFlow<Map<String, CameraState>> = _cameras
    private val _cameraEvents = MutableStateFlow<List<CameraEvent>>(emptyList())
    /** Останні події камер, найновіші першими (лише поки застосунок підключений). */
    val cameraEvents: StateFlow<List<CameraEvent>> = _cameraEvents

    /** Слухачі нових подій камер (фоновий сервіс: сповіщення про рух, автозапис). */
    private val eventListeners = java.util.concurrent.CopyOnWriteArrayList<(CameraEvent) -> Unit>()
    fun addEventListener(l: (CameraEvent) -> Unit) { eventListeners.addIfAbsent(l) }
    fun removeEventListener(l: (CameraEvent) -> Unit) { eventListeners.remove(l) }

    private fun publishCamera(dev: String) {
        val (at, json) = camJson[dev] ?: (0L to null)
        val st = CameraCatalog.parseState(dev, json, online[dev], at)
        _cameras.value = (_cameras.value + (dev to st)).toSortedMap()
    }

    /** Запуск/перезапуск/зупинка з'єднання відповідно до налаштувань. Дешево викликати часто. */
    @Synchronized
    fun ensure(cfg: AppConfig) {
        val key = if (cfg.mqttEnabled && cfg.mqttHost.isNotBlank()) {
            "${cfg.mqttHost.trim()}:${cfg.mqttPort}:${cfg.mqttUser.trim()}:${cfg.mqttPassword.hashCode()}"
        } else ""
        if (key == linkKey) return
        link?.stop()
        link = null
        linkKey = key
        states.clear()
        online.clear()
        camJson.clear()
        _cameras.value = emptyMap()
        _cameraEvents.value = emptyList()
        _connected.value = false
        if (key.isEmpty()) return
        val cid = "homehub-" + ByteArray(4).also(rnd::nextBytes).joinToString("") { "%02x".format(it) }
        link = MqttLink(
            host = cfg.mqttHost.trim(),
            port = cfg.mqttPort,
            clientId = cid,
            user = cfg.mqttUser.trim(),
            password = cfg.mqttPassword,
            // online - першим, щоб retained state оцінювався вже з відомим online.
            subscriptions = listOf("budynok/+/online", "budynok/+/state", "budynok/+/ack", "budynok/+/event"),
            onMessage = ::onMessage,
            onConnection = { up, err ->
                _connected.value = up
                if (err != null) _lastError.value = err
                if (up) _lastError.value = null
            },
        ).also { it.start() }
    }

    /** Свіжий стан пристрою (той самий JSON, що й GET /api/status) або null. */
    fun freshState(dev: String): JSONObject? {
        if (!_connected.value) return null
        val e = states[dev] ?: return null
        if (System.currentTimeMillis() - e.atMs > STATE_FRESH_MS) return null
        // retained-копія має невідомий вік: довіряємо їй, лише якщо пристрій online.
        if (e.retained && online[dev] != true) return null
        if (online[dev] == false) return null
        return e.json
    }

    fun isOnline(dev: String): Boolean? = online[dev]

    suspend fun command(
        dev: String,
        cmd: String,
        value: String? = null,
        extra: Map<String, String> = emptyMap(),
    ): CommandOutcome {
        val l = link
        if (l == null || !_connected.value || online[dev] == false) return CommandOutcome.NotConnected
        val id = "a" + ByteArray(8).also(rnd::nextBytes).joinToString("") { "%02x".format(it) }
        val body = JSONObject().put("id", id).put("cmd", cmd)
        if (value != null) body.put("value", value)
        extra.forEach { (k, v) -> body.put(k, v) }
        val deferred = CompletableDeferred<JSONObject>()
        pendingAcks[id] = deferred
        try {
            // Запис у сокет - завжди поза головним потоком (команди шлють і з UI-корутин).
            val sent = withContext(Dispatchers.IO) { l.publish("budynok/$dev/cmd", body.toString().toByteArray()) }
            if (!sent) return CommandOutcome.NotConnected
            val ack = withTimeoutOrNull(ACK_TIMEOUT_MS) { deferred.await() } ?: return CommandOutcome.Timeout
            return if (ack.optBoolean("ok")) CommandOutcome.Ok else CommandOutcome.Failed(ack.optString("error", "error"))
        } finally {
            pendingAcks.remove(id)
        }
    }

    private fun onMessage(topic: String, payload: ByteArray, retained: Boolean) {
        val parts = topic.split('/')
        if (parts.size != 3 || parts[0] != "budynok") return
        val dev = parts[1]
        val text = payload.toString(Charsets.UTF_8)
        val isCam = CameraCatalog.isCameraId(dev)
        when (parts[2]) {
            "online" -> {
                online[dev] = text.trim() == "1"
                if (isCam) publishCamera(dev)
            }
            "state" -> runCatching { JSONObject(text) }.getOrNull()?.let {
                states[dev] = StateEntry(System.currentTimeMillis(), it, retained)
                if (isCam) {
                    camJson[dev] = System.currentTimeMillis() to it
                    publishCamera(dev)
                }
            }
            "event" -> if (isCam && !retained) runCatching { JSONObject(text) }.getOrNull()?.let { e ->
                val ev = CameraEvent(
                    camId = dev,
                    type = e.optString("type", "other"),
                    code = e.optString("code"),
                    action = e.optString("action"),
                    atMs = System.currentTimeMillis() - e.optLong("age_s", 0L) * 1000L,
                )
                // Start і Stop однієї тривоги - одна подія в списку (Stop не дублюємо).
                if (ev.action != "stop") {
                    _cameraEvents.value = (listOf(ev) + _cameraEvents.value).take(CAMERA_EVENTS_KEEP)
                    eventListeners.forEach { runCatching { it(ev) } }
                }
            }
            "ack" -> runCatching { JSONObject(text) }.getOrNull()?.let { ack ->
                pendingAcks[ack.optString("id")]?.complete(ack)
            }
        }
    }
}

/**
 * Мінімальний клієнт MQTT 3.1.1: логін/пароль, підписки QoS0, публікація QoS0,
 * keepalive, автоперепідключення (2с -> 60с). Окремий потік на з'єднання.
 * Той самий протокольний обсяг, що й у budynok_server.py (перевірено тестами).
 */
class MqttLink(
    private val host: String,
    private val port: Int,
    private val clientId: String,
    private val user: String,
    private val password: String,
    private val subscriptions: List<String>,
    private val onMessage: (topic: String, payload: ByteArray, retained: Boolean) -> Unit,
    private val onConnection: (connected: Boolean, error: String?) -> Unit,
    private val keepAliveSec: Int = 30,
) {
    @Volatile private var stopped = false
    @Volatile private var socket: Socket? = null
    private val writeLock = Any()
    private var thread: Thread? = null

    fun start() {
        thread = Thread(::loop, "mqtt-$clientId").apply { isDaemon = true; start() }
    }

    fun stop() {
        stopped = true
        socket?.let { s ->
            runCatching { synchronized(writeLock) { s.getOutputStream().write(byteArrayOf(0xE0.toByte(), 0)) } }
            runCatching { s.close() }
        }
        thread?.interrupt()
    }

    fun publish(topic: String, payload: ByteArray, retain: Boolean = false): Boolean {
        val s = socket ?: return false
        val body = str(topic) + payload
        return try {
            synchronized(writeLock) {
                val out = s.getOutputStream()
                out.write(byteArrayOf((if (retain) 0x31 else 0x30).toByte()) + remLen(body.size) + body)
                out.flush()
            }
            true
        } catch (e: IOException) {
            false
        }
    }

    private fun loop() {
        var delayMs = 2000L
        while (!stopped) {
            var s: Socket? = null
            try {
                s = Socket()
                s.connect(InetSocketAddress(host, port), 5000)
                s.soTimeout = keepAliveSec * 2000
                s.tcpNoDelay = true
                val out = s.getOutputStream()
                val inp = DataInputStream(s.getInputStream())
                write(out, connectPacket())
                val (h, body) = readPacket(inp)
                if (h shr 4 != 2 || body.size < 2) throw IOException("немає CONNACK")
                val rc = body[1].toInt() and 0xFF
                if (rc != 0) throw IOException(if (rc == 4 || rc == 5) "брокер відхилив логін/пароль" else "CONNACK rc=$rc")
                socket = s
                if (subscriptions.isNotEmpty()) {
                    var sub = byteArrayOf(0, 1)
                    subscriptions.forEach { sub += str(it) + byteArrayOf(0) }
                    synchronized(writeLock) { write(out, byteArrayOf(0x82.toByte()) + remLen(sub.size) + sub) }
                }
                delayMs = 2000L
                onConnection(true, null)
                var lastPing = System.currentTimeMillis()
                var lastRx = lastPing
                s.soTimeout = 1000
                while (!stopped) {
                    val now = System.currentTimeMillis()
                    if (now - lastPing >= keepAliveSec * 500L) {
                        synchronized(writeLock) { write(out, byteArrayOf(0xC0.toByte(), 0)) }
                        lastPing = now
                    }
                    // Брокер відповідає PINGRESP щонайменше раз на keepAlive/2 -
                    // тиша понад 1.5 keepAlive означає мертве з'єднання.
                    if (now - lastRx > keepAliveSec * 1500L) throw IOException("брокер не відповідає (keepalive)")
                    val first = try {
                        inp.readUnsignedByte()
                    } catch (e: java.net.SocketTimeoutException) {
                        continue
                    }
                    lastRx = System.currentTimeMillis()
                    s.soTimeout = keepAliveSec * 2000
                    val packetBody = readBody(inp)
                    s.soTimeout = 1000
                    if (first shr 4 == 3) handlePublish(first, packetBody, out)
                }
            } catch (e: Exception) {
                if (!stopped) onConnection(false, e.message ?: e.javaClass.simpleName)
            } finally {
                socket = null
                runCatching { s?.close() }
            }
            if (stopped) break
            onConnection(false, null)
            try {
                Thread.sleep(delayMs)
            } catch (e: InterruptedException) {
                break
            }
            delayMs = (delayMs * 2).coerceAtMost(60_000L)
        }
    }

    private fun handlePublish(h: Int, body: ByteArray, out: OutputStream) {
        val qos = (h shr 1) and 3
        val tl = ((body[0].toInt() and 0xFF) shl 8) or (body[1].toInt() and 0xFF)
        val topic = String(body, 2, tl, Charsets.UTF_8)
        var off = 2 + tl
        if (qos > 0) {
            val pid = body.copyOfRange(off, off + 2)
            off += 2
            synchronized(writeLock) { write(out, byteArrayOf(0x40, 2) + pid) }
        }
        runCatching { onMessage(topic, body.copyOfRange(off, body.size), (h and 1) == 1) }
    }

    private fun connectPacket(): ByteArray {
        var flags = 0x02 // clean session
        var payload = str(clientId)
        if (user.isNotEmpty()) {
            flags = flags or 0x80
            payload += str(user)
            if (password.isNotEmpty()) {
                flags = flags or 0x40
                payload += str(password)
            }
        }
        val variable = str("MQTT") + byteArrayOf(4, flags.toByte(), (keepAliveSec shr 8).toByte(), keepAliveSec.toByte())
        return byteArrayOf(0x10) + remLen(variable.size + payload.size) + variable + payload
    }

    private fun readPacket(inp: DataInputStream): Pair<Int, ByteArray> {
        val h = inp.readUnsignedByte()
        return h to readBody(inp)
    }

    private fun readBody(inp: DataInputStream): ByteArray {
        var mult = 1
        var len = 0
        while (true) {
            val b = inp.readUnsignedByte()
            len += (b and 127) * mult
            mult *= 128
            if (b and 128 == 0) break
            if (mult > 128 * 128 * 128) throw IOException("bad remaining length")
        }
        if (len > 256 * 1024) throw IOException("packet too large")
        val buf = ByteArray(len)
        inp.readFully(buf)
        return buf
    }

    private fun write(out: OutputStream, data: ByteArray) {
        out.write(data)
        out.flush()
    }

    private fun remLen(n: Int): ByteArray {
        var x = n
        val out = ArrayList<Byte>()
        do {
            var b = x % 128
            x /= 128
            if (x > 0) b = b or 0x80
            out += b.toByte()
        } while (x > 0)
        return out.toByteArray()
    }

    private fun str(s: String): ByteArray {
        val b = s.toByteArray(Charsets.UTF_8)
        return byteArrayOf((b.size shr 8).toByte(), b.size.toByte()) + b
    }
}
