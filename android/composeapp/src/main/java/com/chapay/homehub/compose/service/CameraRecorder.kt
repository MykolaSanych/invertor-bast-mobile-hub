package com.chapay.homehub.compose.service

import android.content.ContentValues
import android.content.Context
import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.util.Base64
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.net.URLDecoder
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

private const val TAG = "CameraRecorder"

/**
 * Запис відео камери в пам'ять телефона (Фільми/HomeHub, видно в Галереї).
 *
 * Без перекодування: власний RTSP-клієнт (TCP interleaved, Digest/Basic) бере
 * RTP-потік H.264/H.265 і складає кадри в MP4 через MediaMuxer - тож навантаження
 * на телефон мінімальне, а якість та сама, що й у камери. Лише відео (звук камери
 * не пишемо). Поворот із налаштувань камери записується як orientation hint.
 *
 * Запис - окремий потік на камеру; живе, поки живий процес (фоновий сервіс
 * тримає його й коли застосунок згорнуто).
 */
object CameraRecorder {
    data class Active(val camId: String, val startedMs: Long, val untilMs: Long, val auto: Boolean)

    private const val MANUAL_MAX_MS = 30 * 60_000L

    private val sessions = ConcurrentHashMap<String, Session>()
    private val _active = MutableStateFlow<Map<String, Active>>(emptyMap())
    val active: StateFlow<Map<String, Active>> = _active

    /** Останнє повідомлення про результат (для UI): "Збережено …" або помилка. */
    private val _lastResult = MutableStateFlow<Pair<String, String>?>(null)
    val lastResult: StateFlow<Pair<String, String>?> = _lastResult

    fun isRecording(camId: String) = sessions.containsKey(camId)

    /**
     * Почати запис. [durationSec] = null - вручну (до зупинки, максимум 30 хв);
     * інакше авто-кліп: повторний виклик під час запису подовжує його.
     */
    @Synchronized
    fun start(context: Context, camId: String, camName: String, url: String, rotation: Int, durationSec: Int?): Boolean {
        val now = System.currentTimeMillis()
        sessions[camId]?.let { s ->
            if (durationSec != null && s.auto) {
                s.untilMs = maxOf(s.untilMs, now + durationSec * 1000L)
                publish()
            }
            return true
        }
        val until = if (durationSec == null) now + MANUAL_MAX_MS else now + durationSec * 1000L
        val s = Session(context.applicationContext, camId, camName, url, rotation, durationSec != null, now, until)
        sessions[camId] = s
        publish()
        s.start()
        return true
    }

    fun stop(camId: String) {
        sessions[camId]?.requestStop()
    }

    private fun publish() {
        _active.value = sessions.values.associate { it.camId to Active(it.camId, it.startedMs, it.untilMs, it.auto) }
    }

    private fun finished(s: Session, message: String) {
        sessions.remove(s.camId, s)
        publish()
        _lastResult.value = s.camId to message
    }

    private class Session(
        val app: Context,
        val camId: String,
        val camName: String,
        val url: String,
        val rotation: Int,
        val auto: Boolean,
        val startedMs: Long,
        @Volatile var untilMs: Long,
    ) : Thread("rec-$camId") {
        @Volatile private var stopRequested = false
        @Volatile private var client: RtspClient? = null

        fun requestStop() {
            stopRequested = true
            runCatching { client?.close() }
        }

        override fun run() {
            val writer = Mp4Writer(app, camName, rotation)
            var message: String
            try {
                RtspClient(url).use { c ->
                    client = c
                    val track = c.open()
                    val depack = RtpDepacketizer(track.hevc)
                    writer.setCodec(track)
                    c.play { rtp ->
                        depack.push(rtp) { au, ts -> writer.writeAccessUnit(au, ts) }
                        !stopRequested && System.currentTimeMillis() < untilMs
                    }
                }
                message = writer.finish()
            } catch (e: Exception) {
                val wrote = writer.framesWritten > 0
                val saved = runCatching { writer.finish() }.getOrElse { "запис не збережено" }
                message = if (stopRequested && wrote) saved
                else if (wrote) "$saved (обрив: ${e.message ?: e.javaClass.simpleName})"
                else "Запис не вдався: ${describe(e)}"
                if (!stopRequested) Log.w(TAG, "record $camId", e)
            } finally {
                client = null
            }
            finished(this, message)
        }

        private fun describe(e: Exception): String {
            val m = e.message ?: e.javaClass.simpleName
            return when {
                "401" in m -> "камера не прийняла логін/пароль RTSP"
                e is java.net.SocketTimeoutException || e is java.net.ConnectException -> "немає зв'язку з камерою"
                else -> m
            }
        }
    }
}

// ---------------------------------------------------------------- MP4

private class Mp4Writer(private val app: Context, private val camName: String, private val rotation: Int) {
    private var hevc = false
    private var vps: ByteArray? = null
    private var sps: ByteArray? = null
    private var pps: ByteArray? = null
    private var muxer: MediaMuxer? = null
    private var track = -1
    private var pfd: ParcelFileDescriptor? = null
    private var uri: Uri? = null
    private var file: File? = null
    private var firstTs = -1L
    private var lastTs = 0L
    private var tsHigh = 0L
    private var lastPtsUs = -1L
    var framesWritten = 0
        private set
    private val displayName = run {
        val safe = camName.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().ifEmpty { "camera" }
        safe + "_" + SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(Date()) + ".mp4"
    }

    fun setCodec(t: RtspClient.Track) {
        hevc = t.hevc
        vps = t.vps; sps = t.sps; pps = t.pps
    }

    /** [au] - NAL-одиниці одного кадру (без стартових кодів); [ts] - RTP-час 90 кГц. */
    fun writeAccessUnit(au: List<ByteArray>, ts: Long) {
        val vcl = ArrayList<ByteArray>(au.size)
        var key = false
        for (n in au) {
            if (n.isEmpty()) continue
            if (hevc) {
                val t = (n[0].toInt() shr 1) and 0x3f
                when {
                    t == 32 -> vps = n
                    t == 33 -> sps = n
                    t == 34 -> pps = n
                    t <= 31 -> { vcl.add(n); if (t in 16..21) key = true }
                }
            } else {
                val t = n[0].toInt() and 0x1f
                when (t) {
                    7 -> sps = n
                    8 -> pps = n
                    in 1..5 -> { vcl.add(n); if (t == 5) key = true }
                }
            }
        }
        if (vcl.isEmpty()) return
        if (muxer == null) {
            if (!key) return
            if (sps == null || pps == null || (hevc && vps == null)) return
            openMuxer()
        }
        val m = muxer ?: return
        // RTP-час 32-бітний - розгортаємо переповнення.
        if (firstTs < 0) { firstTs = ts; lastTs = ts }
        if (ts < lastTs && lastTs - ts > 0x7fffffffL) tsHigh += 0x100000000L
        lastTs = ts
        var pts = ((tsHigh + ts - firstTs) * 1_000_000L) / 90_000L
        if (pts <= lastPtsUs) pts = lastPtsUs + 1
        lastPtsUs = pts
        val size = vcl.sumOf { it.size + 4 }
        val buf = ByteBuffer.allocate(size)
        vcl.forEach { buf.put(START); buf.put(it) }
        buf.flip()
        val info = MediaCodec.BufferInfo()
        info.set(0, size, pts, if (key) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
        m.writeSampleData(track, buf, info)
        framesWritten++
    }

    private fun openMuxer() {
        val (w, h) = (if (hevc) SpsParser.hevcSize(sps!!) else SpsParser.avcSize(sps!!)) ?: (1920 to 1080)
        val mime = if (hevc) MediaFormat.MIMETYPE_VIDEO_HEVC else MediaFormat.MIMETYPE_VIDEO_AVC
        val fmt = MediaFormat.createVideoFormat(mime, w, h)
        if (hevc) {
            fmt.setByteBuffer("csd-0", ByteBuffer.wrap(START + vps!! + START + sps!! + START + pps!!))
        } else {
            fmt.setByteBuffer("csd-0", ByteBuffer.wrap(START + sps!!))
            fmt.setByteBuffer("csd-1", ByteBuffer.wrap(START + pps!!))
        }
        val m = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, displayName)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/HomeHub")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val u = app.contentResolver.insert(MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
                ?: throw IOException("не вдалося створити файл у Фільмах")
            uri = u
            val fd = app.contentResolver.openFileDescriptor(u, "rw") ?: throw IOException("файл не відкрився")
            pfd = fd
            MediaMuxer(fd.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        } else {
            val dir = File(app.getExternalFilesDir(Environment.DIRECTORY_MOVIES), "HomeHub").apply { mkdirs() }
            val f = File(dir, displayName)
            file = f
            MediaMuxer(f.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        }
        if (rotation in setOf(90, 180, 270)) m.setOrientationHint(rotation)
        track = m.addTrack(fmt)
        m.start()
        muxer = m
    }

    /** Закрити файл; повертає текст для користувача. Порожній запис прибирає. */
    fun finish(): String {
        val m = muxer
        muxer = null
        var ok = false
        if (m != null) {
            ok = runCatching { m.stop() }.isSuccess && framesWritten > 0
            runCatching { m.release() }
        }
        runCatching { pfd?.close() }
        pfd = null
        val u = uri
        if (u != null) {
            if (ok) {
                app.contentResolver.update(u, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
            } else {
                runCatching { app.contentResolver.delete(u, null, null) }
            }
        }
        file?.let { if (!ok) it.delete() }
        uri = null
        if (!ok) return if (framesWritten == 0) "Запис порожній - камера не дала ключового кадру" else "Запис пошкоджено"
        val secs = lastPtsUs / 1_000_000L
        return "Збережено у Фільми/HomeHub: $displayName (${secs / 60}:${"%02d".format(secs % 60)})"
    }

    companion object {
        val START = byteArrayOf(0, 0, 0, 1)
    }
}

// ---------------------------------------------------------------- RTP → NAL

private class RtpDepacketizer(private val hevc: Boolean) {
    private val au = ArrayList<ByteArray>()
    private var auTs = -1L
    private var fu: ByteArrayOutputStream? = null
    private var lastSeq = -1

    /** [onAu] викликається для кожного завершеного кадру (список NAL, RTP-час). */
    fun push(pkt: ByteArray, onAu: (List<ByteArray>, Long) -> Unit) {
        if (pkt.size < 12 || (pkt[0].toInt() and 0xc0) != 0x80) return
        val padding = pkt[0].toInt() and 0x20 != 0
        val ext = pkt[0].toInt() and 0x10 != 0
        val cc = pkt[0].toInt() and 0x0f
        val marker = pkt[1].toInt() and 0x80 != 0
        val seq = ((pkt[2].toInt() and 0xff) shl 8) or (pkt[3].toInt() and 0xff)
        val ts = ((pkt[4].toLong() and 0xff) shl 24) or ((pkt[5].toLong() and 0xff) shl 16) or
            ((pkt[6].toLong() and 0xff) shl 8) or (pkt[7].toLong() and 0xff)
        var off = 12 + cc * 4
        if (ext) {
            if (pkt.size < off + 4) return
            val len = ((pkt[off + 2].toInt() and 0xff) shl 8) or (pkt[off + 3].toInt() and 0xff)
            off += 4 + len * 4
        }
        var end = pkt.size
        if (padding) end -= pkt[pkt.size - 1].toInt() and 0xff
        if (off >= end) return

        val gap = lastSeq >= 0 && seq != ((lastSeq + 1) and 0xffff)
        lastSeq = seq
        if (gap) fu = null

        if (auTs >= 0 && ts != auTs && au.isNotEmpty()) {
            onAu(ArrayList(au), auTs)
            au.clear()
        }
        auTs = ts

        if (hevc) pushHevc(pkt, off, end) else pushAvc(pkt, off, end)

        if (marker && au.isNotEmpty()) {
            onAu(ArrayList(au), auTs)
            au.clear()
        }
    }

    private fun pushAvc(p: ByteArray, off: Int, end: Int) {
        val type = p[off].toInt() and 0x1f
        when (type) {
            in 1..23 -> au.add(p.copyOfRange(off, end))
            24 -> { // STAP-A
                var i = off + 1
                while (i + 2 <= end) {
                    val n = ((p[i].toInt() and 0xff) shl 8) or (p[i + 1].toInt() and 0xff)
                    i += 2
                    if (n <= 0 || i + n > end) break
                    au.add(p.copyOfRange(i, i + n))
                    i += n
                }
            }
            28 -> { // FU-A
                if (end - off < 2) return
                val ind = p[off].toInt() and 0xff
                val hdr = p[off + 1].toInt() and 0xff
                if (hdr and 0x80 != 0) {
                    fu = ByteArrayOutputStream().apply { write((ind and 0xe0) or (hdr and 0x1f)) }
                }
                val b = fu ?: return
                b.write(p, off + 2, end - off - 2)
                if (hdr and 0x40 != 0) { au.add(b.toByteArray()); fu = null }
            }
        }
    }

    private fun pushHevc(p: ByteArray, off: Int, end: Int) {
        if (end - off < 2) return
        val type = (p[off].toInt() shr 1) and 0x3f
        when {
            type < 48 -> au.add(p.copyOfRange(off, end))
            type == 48 -> { // AP
                var i = off + 2
                while (i + 2 <= end) {
                    val n = ((p[i].toInt() and 0xff) shl 8) or (p[i + 1].toInt() and 0xff)
                    i += 2
                    if (n <= 0 || i + n > end) break
                    au.add(p.copyOfRange(i, i + n))
                    i += n
                }
            }
            type == 49 -> { // FU
                if (end - off < 3) return
                val fuHdr = p[off + 2].toInt() and 0xff
                if (fuHdr and 0x80 != 0) {
                    val t = fuHdr and 0x3f
                    fu = ByteArrayOutputStream().apply {
                        write((p[off].toInt() and 0x81) or (t shl 1))
                        write(p[off + 1].toInt() and 0xff)
                    }
                }
                val b = fu ?: return
                b.write(p, off + 3, end - off - 3)
                if (fuHdr and 0x40 != 0) { au.add(b.toByteArray()); fu = null }
            }
        }
    }
}

// ---------------------------------------------------------------- RTSP

private class RtspClient(rawUrl: String) : Closeable {
    class Track(val hevc: Boolean, val vps: ByteArray?, val sps: ByteArray?, val pps: ByteArray?)

    private class Response(val code: Int, val headers: Map<String, List<String>>, val body: String) {
        fun header(name: String) = headers[name.lowercase()]?.firstOrNull()
    }

    private val user: String
    private val pass: String
    private val url: String
    private val host: String
    private val port: Int
    private var socket: Socket? = null
    private lateinit var input: InputStream
    private lateinit var output: OutputStream
    private var cseq = 1
    private var session: String? = null
    private var sessionTimeoutS = 60
    private var authHeader: String? = null
    private var challenge: String? = null
    private var rtpChannel = 0

    init {
        val u = URI(rawUrl)
        val ui = u.rawUserInfo
        user = ui?.substringBefore(':')?.let { URLDecoder.decode(it, "UTF-8") } ?: ""
        pass = ui?.substringAfter(':', "")?.let { URLDecoder.decode(it, "UTF-8") } ?: ""
        host = u.host ?: throw IOException("невірна адреса потоку")
        port = if (u.port > 0) u.port else 554
        url = "rtsp://$host:$port" + (u.rawPath ?: "") + (u.rawQuery?.let { "?$it" } ?: "")
    }

    fun open(): Track {
        val s = Socket()
        s.connect(InetSocketAddress(host, port), 8_000)
        s.soTimeout = 12_000
        s.tcpNoDelay = true
        socket = s
        input = BufferedInputStream(s.getInputStream(), 64 * 1024)
        output = s.getOutputStream()

        val desc = request("DESCRIBE", url, mapOf("Accept" to "application/sdp"))
        if (desc.code != 200) throw IOException("DESCRIBE ${desc.code}")
        val base = (desc.header("Content-Base") ?: desc.header("Content-Location") ?: url)
        val sdp = parseSdp(desc.body)
        val control = when {
            sdp.control.isEmpty() || sdp.control == "*" -> base
            sdp.control.startsWith("rtsp://", ignoreCase = true) -> sdp.control
            else -> base.trimEnd('/') + "/" + sdp.control
        }
        val setup = request("SETUP", control, mapOf("Transport" to "RTP/AVP/TCP;unicast;interleaved=0-1"))
        if (setup.code != 200) throw IOException("SETUP ${setup.code}")
        setup.header("Session")?.let { v ->
            session = v.substringBefore(';').trim()
            Regex("timeout=(\\d+)").find(v)?.groupValues?.get(1)?.toIntOrNull()?.let { sessionTimeoutS = it.coerceIn(10, 300) }
        }
        setup.header("Transport")?.let { t ->
            Regex("interleaved=(\\d+)").find(t)?.groupValues?.get(1)?.toIntOrNull()?.let { rtpChannel = it }
        }
        return Track(sdp.hevc, sdp.vps, sdp.sps, sdp.pps)
    }

    /** Читає RTP, доки [onRtp] повертає true. */
    fun play(onRtp: (ByteArray) -> Boolean) {
        val r = request("PLAY", url, mapOf("Range" to "npt=0.000-"))
        if (r.code != 200) throw IOException("PLAY ${r.code}")
        var lastKeepAlive = System.currentTimeMillis()
        val keepAliveMs = sessionTimeoutS * 1000L / 2
        while (true) {
            val b = input.read()
            if (b < 0) throw IOException("камера закрила з'єднання")
            if (b == '$'.code) {
                val ch = input.read()
                val len = (input.read() shl 8) or input.read()
                if (ch < 0 || len < 0) throw IOException("обрив потоку")
                val data = ByteArray(len)
                readFully(data)
                if (ch == rtpChannel && !onRtp(data)) break
            } else {
                // Текстова відповідь (на keep-alive) посеред потоку - дочитуємо й пропускаємо.
                readResponse(firstByte = b)
            }
            val now = System.currentTimeMillis()
            if (now - lastKeepAlive > keepAliveMs) {
                lastKeepAlive = now
                send("GET_PARAMETER", url, emptyMap())
            }
        }
        runCatching { send("TEARDOWN", url, emptyMap()) }
    }

    override fun close() {
        runCatching { socket?.close() }
    }

    private fun request(method: String, uri: String, headers: Map<String, String>): Response {
        send(method, uri, headers)
        var resp = readResponse()
        if (resp.code == 401) {
            val www = resp.headers["www-authenticate"].orEmpty()
            challenge = www.firstOrNull { it.startsWith("Digest", true) } ?: www.firstOrNull()
            if (challenge == null || user.isEmpty()) throw IOException("401 потрібен пароль")
            send(method, uri, headers)
            resp = readResponse()
            if (resp.code == 401) throw IOException("401 невірний пароль")
        }
        return resp
    }

    private fun send(method: String, uri: String, headers: Map<String, String>) {
        val sb = StringBuilder()
        sb.append("$method $uri RTSP/1.0\r\n")
        sb.append("CSeq: ${cseq++}\r\n")
        sb.append("User-Agent: HomeHub\r\n")
        session?.let { sb.append("Session: $it\r\n") }
        auth(method, uri)?.let { sb.append("Authorization: $it\r\n") }
        headers.forEach { (k, v) -> sb.append("$k: $v\r\n") }
        sb.append("\r\n")
        output.write(sb.toString().toByteArray(Charsets.UTF_8))
        output.flush()
    }

    private fun auth(method: String, uri: String): String? {
        val ch = challenge ?: return null
        if (ch.startsWith("Basic", true)) {
            return "Basic " + Base64.encodeToString("$user:$pass".toByteArray(), Base64.NO_WRAP)
        }
        fun param(n: String) = Regex("$n=\"?([^\",]*)\"?", RegexOption.IGNORE_CASE).find(ch)?.groupValues?.get(1)
        val realm = param("realm") ?: ""
        val nonce = param("nonce") ?: ""
        val qop = param("qop")
        val ha1 = md5("$user:$realm:$pass")
        val ha2 = md5("$method:$uri")
        return if (qop != null && qop.split(',').any { it.trim() == "auth" }) {
            val nc = "%08x".format(cseq)
            val cnonce = md5(System.nanoTime().toString()).take(16)
            val r = md5("$ha1:$nonce:$nc:$cnonce:auth:$ha2")
            "Digest username=\"$user\", realm=\"$realm\", nonce=\"$nonce\", uri=\"$uri\", qop=auth, nc=$nc, cnonce=\"$cnonce\", response=\"$r\""
        } else {
            val r = md5("$ha1:$nonce:$ha2")
            "Digest username=\"$user\", realm=\"$realm\", nonce=\"$nonce\", uri=\"$uri\", response=\"$r\""
        }
    }

    private fun readResponse(firstByte: Int = -1): Response {
        // Перед відповіддю можуть іти interleaved-пакети - пропускаємо.
        var first = firstByte
        while (first < 0 || first == '$'.code) {
            if (first == '$'.code) {
                input.read()
                val len = (input.read() shl 8) or input.read()
                readFully(ByteArray(len.coerceAtLeast(0)))
            }
            first = input.read()
            if (first < 0) throw IOException("камера закрила з'єднання")
        }
        val status = (first.toChar() + readLine())
        val code = status.split(' ').getOrNull(1)?.toIntOrNull() ?: throw IOException("незрозуміла відповідь: ${status.take(40)}")
        val headers = LinkedHashMap<String, MutableList<String>>()
        while (true) {
            val line = readLine()
            if (line.isEmpty()) break
            val i = line.indexOf(':')
            if (i > 0) headers.getOrPut(line.substring(0, i).trim().lowercase()) { ArrayList() }.add(line.substring(i + 1).trim())
        }
        val len = headers["content-length"]?.firstOrNull()?.toIntOrNull() ?: 0
        val body = if (len > 0) ByteArray(len).also { readFully(it) }.toString(Charsets.UTF_8) else ""
        return Response(code, headers, body)
    }

    private fun readLine(): String {
        val b = ByteArrayOutputStream()
        while (true) {
            val c = input.read()
            if (c < 0) throw IOException("обрив з'єднання")
            if (c == '\n'.code) break
            if (c != '\r'.code) b.write(c)
            if (b.size() > 8192) throw IOException("задовгий рядок")
        }
        return b.toString("UTF-8")
    }

    private fun readFully(buf: ByteArray) {
        var off = 0
        while (off < buf.size) {
            val n = input.read(buf, off, buf.size - off)
            if (n < 0) throw IOException("обрив потоку")
            off += n
        }
    }

    private class Sdp(val control: String, val hevc: Boolean, val vps: ByteArray?, val sps: ByteArray?, val pps: ByteArray?)

    private fun parseSdp(sdp: String): Sdp {
        var inVideo = false
        var control = ""
        var pt = -1
        var codec = ""
        var fmtp = ""
        for (raw in sdp.lines()) {
            val line = raw.trim()
            if (line.startsWith("m=")) {
                if (inVideo) break
                inVideo = line.startsWith("m=video")
                if (inVideo) pt = line.split(' ').getOrNull(3)?.toIntOrNull() ?: -1
                continue
            }
            if (!inVideo) continue
            when {
                line.startsWith("a=control:") -> control = line.substringAfter("a=control:").trim()
                line.startsWith("a=rtpmap:$pt ") -> codec = line.substringAfter(' ').substringBefore('/').uppercase()
                line.startsWith("a=fmtp:$pt ") -> fmtp = line.substringAfter(' ')
            }
        }
        if (pt < 0) throw IOException("камера не віддала відеопотік")
        val hevc = codec == "H265" || codec == "HEVC"
        if (!hevc && codec != "H264") throw IOException("кодек $codec не підтримується записом")
        val params = fmtp.split(';').associate { kv -> kv.trim().substringBefore('=').lowercase() to kv.trim().substringAfter('=', "") }
        fun b64(v: String?) = v?.takeIf { it.isNotBlank() }?.let { runCatching { Base64.decode(it, Base64.DEFAULT) }.getOrNull() }
        return if (hevc) {
            Sdp(control, true, b64(params["sprop-vps"]), b64(params["sprop-sps"]), b64(params["sprop-pps"]))
        } else {
            val sets = params["sprop-parameter-sets"]?.split(',').orEmpty()
            Sdp(control, false, null, b64(sets.getOrNull(0)), b64(sets.getOrNull(1)))
        }
    }

    private fun md5(s: String): String =
        MessageDigest.getInstance("MD5").digest(s.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
}

// ---------------------------------------------------------------- SPS → розмір кадру

internal object SpsParser {
    private class Bits(nal: ByteArray, skip: Int) {
        // Прибираємо emulation prevention (00 00 03).
        private val d: ByteArray = run {
            val out = ByteArrayOutputStream()
            var zeros = 0
            for (i in skip until nal.size) {
                val b = nal[i].toInt() and 0xff
                if (zeros >= 2 && b == 3) { zeros = 0; continue }
                out.write(b)
                zeros = if (b == 0) zeros + 1 else 0
            }
            out.toByteArray()
        }
        private var pos = 0
        fun u(n: Int): Int {
            var v = 0
            repeat(n) {
                val byte = d.getOrElse(pos shr 3) { 0 }.toInt()
                v = (v shl 1) or ((byte shr (7 - (pos and 7))) and 1)
                pos++
            }
            return v
        }
        fun skip(n: Int) { pos += n }
        fun ue(): Int {
            var zeros = 0
            while (u(1) == 0 && zeros < 31) zeros++
            return ((1 shl zeros) - 1) + if (zeros > 0) u(zeros) else 0
        }
        fun se(): Int { val k = ue(); return if (k and 1 == 1) (k + 1) / 2 else -(k / 2) }
    }

    fun avcSize(sps: ByteArray): Pair<Int, Int>? = runCatching {
        val b = Bits(sps, 1)
        val profile = b.u(8); b.skip(16); b.ue()
        var chroma = 1
        if (profile in setOf(100, 110, 122, 244, 44, 83, 86, 118, 128, 138, 139, 134, 135)) {
            chroma = b.ue()
            if (chroma == 3) b.skip(1)
            b.ue(); b.ue(); b.skip(1)
            if (b.u(1) == 1) {
                repeat(if (chroma != 3) 8 else 12) { i ->
                    if (b.u(1) == 1) {
                        var last = 8; var next = 8
                        repeat(if (i < 6) 16 else 64) {
                            if (next != 0) next = (last + b.se() + 256) % 256
                            last = if (next == 0) last else next
                        }
                    }
                }
            }
        }
        b.ue()
        when (b.ue()) {
            0 -> b.ue()
            1 -> { b.skip(1); b.se(); b.se(); repeat(b.ue()) { b.se() } }
        }
        b.ue(); b.skip(1)
        val wMbs = b.ue() + 1
        val hMaps = b.ue() + 1
        val frameMbsOnly = b.u(1)
        if (frameMbsOnly == 0) b.skip(1)
        b.skip(1)
        var cl = 0; var cr = 0; var ct = 0; var cb = 0
        if (b.u(1) == 1) { cl = b.ue(); cr = b.ue(); ct = b.ue(); cb = b.ue() }
        val subW = if (chroma == 1 || chroma == 2) 2 else 1
        val subH = if (chroma == 1) 2 else 1
        val w = wMbs * 16 - (cl + cr) * subW
        val h = (2 - frameMbsOnly) * hMaps * 16 - (ct + cb) * subH * (2 - frameMbsOnly)
        if (w in 16..8192 && h in 16..8192) w to h else null
    }.getOrNull()

    fun hevcSize(sps: ByteArray): Pair<Int, Int>? = runCatching {
        val b = Bits(sps, 2)
        b.skip(4)
        val maxSub = b.u(3)
        b.skip(1)
        // profile_tier_level
        b.skip(96)
        val profPresent = IntArray(maxSub); val levelPresent = IntArray(maxSub)
        for (i in 0 until maxSub) { profPresent[i] = b.u(1); levelPresent[i] = b.u(1) }
        if (maxSub > 0) for (i in maxSub until 8) b.skip(2)
        for (i in 0 until maxSub) { if (profPresent[i] == 1) b.skip(88); if (levelPresent[i] == 1) b.skip(8) }
        b.ue()
        val chroma = b.ue()
        if (chroma == 3) b.skip(1)
        var w = b.ue(); var h = b.ue()
        if (b.u(1) == 1) {
            val l = b.ue(); val r = b.ue(); val t = b.ue(); val bt = b.ue()
            val subW = if (chroma == 1 || chroma == 2) 2 else 1
            val subH = if (chroma == 1) 2 else 1
            w -= subW * (l + r); h -= subH * (t + bt)
        }
        if (w in 16..8192 && h in 16..8192) w to h else null
    }.getOrNull()
}
