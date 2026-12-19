package com.chapay.homehub.compose.data

import android.content.Context
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

class RouterOsException(message: String) : Exception(message)

/**
 * REST API RouterOS 7 (https://<router>/rest/...), Basic-автентифікація
 * окремим користувачем (див. ROUTER_TAB_V3.md).
 *
 * Сертифікат www-ssl на MikroTik самопідписаний, тож замість ланцюжка довіри -
 * закріплення (TOFU): відбиток SHA-256 сертифіката запам'ятовується при першому
 * успішному з'єднанні, а будь-яка зміна потім - помилка (а не тихе з'єднання з
 * підробленим роутером). Скинути - [forgetPin].
 */
class RouterOsClient(
    context: Context,
    private val host: String,
    private val port: Int,
    private val user: String,
    private val password: String,
    private val https: Boolean = true,
) {
    private val prefs = context.applicationContext.getSharedPreferences(PIN_PREFS, Context.MODE_PRIVATE)
    private val pinKey = "pin_${host}_$port"

    /** Відбиток (hex) щойно побаченого сертифіката - для показу в налаштуваннях. */
    @Volatile
    var lastSeenFingerprint: String = prefs.getString(pinKey, "") ?: ""
        private set

    private val trustManager = object : X509TrustManager {
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) =
            throw CertificateException("client certs not supported")

        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            val leaf = chain?.firstOrNull() ?: throw CertificateException("порожній ланцюжок сертифіката")
            val fp = sha256Hex(leaf.encoded)
            val pinned = prefs.getString(pinKey, "") ?: ""
            if (pinned.isEmpty()) {
                prefs.edit().putString(pinKey, fp).apply()
            } else if (!pinned.equals(fp, ignoreCase = true)) {
                throw CertificateException(
                    "Сертифікат роутера змінився (очікувався ${pinned.take(16)}…, отримано ${fp.take(16)}…). " +
                        "Якщо ви самі його перевипустили - «Забути сертифікат» у налаштуваннях роутера.",
                )
            }
            lastSeenFingerprint = fp
        }

        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(10, TimeUnit.SECONDS)
        .apply {
            if (https) {
                val ctx = SSLContext.getInstance("TLS")
                ctx.init(null, arrayOf(trustManager), SecureRandom())
                sslSocketFactory(ctx.socketFactory, trustManager)
                // Ім'я хоста не перевіряємо: довіра - через закріплений відбиток.
                hostnameVerifier { _, _ -> true }
            }
        }
        .build()

    private val slowHttp: OkHttpClient = http.newBuilder()
        .readTimeout(90, TimeUnit.SECONDS)
        .callTimeout(100, TimeUnit.SECONDS)
        .build()

    private val base: String get() = (if (https) "https" else "http") + "://$host:$port/rest"
    private val auth: String get() = Credentials.basic(user, password)

    fun forgetPin() {
        prefs.edit().remove(pinKey).apply()
        lastSeenFingerprint = ""
    }

    fun getArray(path: String, query: Map<String, String> = emptyMap()): JSONArray =
        when (val v = call("GET", path, null, query)) {
            is JSONArray -> v
            is JSONObject -> JSONArray().put(v)
            else -> JSONArray()
        }

    fun getObject(path: String): JSONObject =
        when (val v = call("GET", path, null)) {
            is JSONObject -> v
            is JSONArray -> v.optJSONObject(0) ?: JSONObject()
            else -> JSONObject()
        }

    /** POST - виконання команди (".../set", ".../make-static", "/system/reboot", "/ping"...). */
    fun post(path: String, body: JSONObject = JSONObject(), slow: Boolean = false): Any? = call("POST", path, body, slow = slow)

    /** PUT - створення запису (аналог "add"). */
    fun put(path: String, body: JSONObject): Any? = call("PUT", path, body)

    /** PATCH - зміна запису за .id. */
    fun patch(path: String, body: JSONObject): Any? = call("PATCH", path, body)

    fun delete(path: String): Any? = call("DELETE", path, null)

    private fun call(
        method: String,
        path: String,
        body: JSONObject?,
        query: Map<String, String> = emptyMap(),
        slow: Boolean = false,
    ): Any? {
        val qs = if (query.isEmpty()) "" else query.entries.joinToString("&", "?") { (k, v) ->
            java.net.URLEncoder.encode(k, "UTF-8") + "=" + java.net.URLEncoder.encode(v, "UTF-8")
        }
        val rb = body?.toString()?.toRequestBody(JSON)
        val req = Request.Builder()
            .url(base + path + qs)
            .header("Authorization", auth)
            .method(method, if (method == "GET" || method == "DELETE") null else (rb ?: "{}".toRequestBody(JSON)))
            .build()
        (if (slow) slowHttp else http).newCall(req).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                val msg = runCatching {
                    val o = JSONObject(text)
                    listOf(o.optString("message"), o.optString("detail")).filter { it.isNotBlank() }.joinToString(": ")
                }.getOrNull()?.ifBlank { null }
                throw RouterOsException(
                    when (resp.code) {
                        401 -> "Невірний логін/пароль роутера"
                        403 -> "Користувачу роутера бракує прав" + (msg?.let { " ($it)" } ?: "")
                        else -> "HTTP ${resp.code}" + (msg?.let { ": $it" } ?: "")
                    },
                )
            }
            if (text.isBlank()) return null
            return JSONTokener(text).nextValue()
        }
    }

    companion object {
        private const val PIN_PREFS = "router_cert_pins"
        private val JSON = "application/json; charset=utf-8".toMediaType()

        fun sha256Hex(data: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }
    }
}
