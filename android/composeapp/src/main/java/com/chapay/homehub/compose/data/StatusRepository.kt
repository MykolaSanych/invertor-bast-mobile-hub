package com.chapay.homehub.compose.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.concurrent.TimeUnit

class StatusRepository(
    private val context: Context? = null,
) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .writeTimeout(8, TimeUnit.SECONDS)
        .build()
    private val statusClient = client.newBuilder()
        .connectTimeout(CONTROLLER_STATUS_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .readTimeout(CONTROLLER_STATUS_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .writeTimeout(CONTROLLER_STATUS_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .build()
    // Для повільних аналітичних запитів (місяць/рік): інвертор скидає відповідь лише
    // після сканування файлів.
    private val slowClient = client.newBuilder()
        .readTimeout(60, TimeUnit.SECONDS)
        .callTimeout(90, TimeUnit.SECONDS)
        .build()
    // budynok-server (історія v3.1): швидкий SQLite, тож короткий таймаут - щоб поза
    // домом без Tailscale не чекати довго перед запасним запитом до модуля.
    private val historyClient = client.newBuilder()
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()
    @Volatile private var historyServerDownUntilMs = 0L
    private val appContext = context?.applicationContext
    private val chartCache = ChartCache(appContext)

    // ---- Історія з budynok-server: /m/<пристрій><шлях модуля>, ті самі формати ----

    private fun historyServerUrl(config: AppConfig, device: String, path: String, query: Map<String, String>): HttpUrl? {
        if (!config.historyServerEnabled) return null
        if (System.currentTimeMillis() < historyServerDownUntilMs) return null
        val base = normalizeBaseUrl(config.historyServerUrl)
        if (base.isEmpty()) return null
        return buildUrl(base, "/m/$device$path", query)
    }

    // Сервер не відповів зовсім (не 404) - 60 с не питаємо, одразу йдемо на модуль.
    private fun markHistoryServer(httpCode: Int?) {
        if (httpCode == null || httpCode <= 0) historyServerDownUntilMs = System.currentTimeMillis() + 60_000L
    }

    /** JSON історії із сервера; null - сервер вимкнено/недоступний або даних нема (404). */
    private fun fetchServerHistoryJson(config: AppConfig, device: String, path: String, query: Map<String, String> = emptyMap()): JSONObject? {
        val url = historyServerUrl(config, device, path, query) ?: return null
        val res = fetchJsonResult(url, historyClient)
        markHistoryServer(res.httpCode)
        return res.json?.takeIf { !it.has("error") }
    }

    // Порожня відповідь сервера (немає подій/зразків) поступається модулю: до
    // разового імпорту старі прошивки ще мають ці доби, а закрита доба кешується
    // на телефоні назавжди. Модуль теж нічого не дав - тоді вже порожнє із сервера.
    private inline fun serverFirst(server: JSONObject?, arrayKey: String, module: () -> JSONObject?): JSONObject? {
        if (server != null && (server.optJSONArray(arrayKey)?.length() ?: 0) > 0) return server
        return module() ?: server
    }

    private fun fetchServerHistoryText(config: AppConfig, device: String, path: String, query: Map<String, String> = emptyMap()): String? {
        val url = historyServerUrl(config, device, path, query) ?: return null
        val res = fetchTextResult(url, historyClient)
        markHistoryServer(res.httpCode)
        return res.text
    }

    private val controllerTimeSyncLock = Any()
    private val controllerTimeSyncAtMs = mutableMapOf<String, Long>()

    suspend fun fetchUnified(config: AppConfig): UnifiedStatus {
        // v3: з'єднання з MQTT-брокером тримається, поки процес живий; без
        // брокера (або з вимкненим MQTT) - чисте HTTP-опитування, як раніше.
        MqttHub.ensure(config)
        return runCatching {
            fetchUnifiedParallel(config)
        }.getOrElse {
            UnifiedStatus(updatedAtMs = System.currentTimeMillis())
        }
    }

    // Три модулі - це три окремі ESP32, тож опитуємо їх паралельно: час циклу
    // дорівнює найповільнішому модулю, а не сумі (раніше - послідовно з паузою
    // 2с між запитами, і при лагах ZeroTier цикл розтягувався на 10+ с).
    // Модуль, що не відповів, дає null у
    // своєму полі - залишає такі поля "липкими" вже шар вище (ViewModel).
    private suspend fun fetchUnifiedParallel(config: AppConfig): UnifiedStatus = coroutineScope {
        val inverter = async { if (config.inverterEnabled) runCatching { fetchInverter(config) }.getOrNull() else null }
        val load = async { if (config.loadControllerEnabled) runCatching { fetchLoadController(config) }.getOrNull() else null }
        val garage = async { if (config.garageEnabled) runCatching { fetchGarage(config) }.getOrNull() else null }
        UnifiedStatus(
            inverter = inverter.await(),
            loadController = load.await(),
            garage = garage.await(),
            updatedAtMs = System.currentTimeMillis(),
        )
    }

    private fun fetchInverterAnalyticsJsonWithFallback(
        config: AppConfig,
        path: String,
        query: Map<String, String> = emptyMap(),
    ): JSONObject? {
        if (!config.inverterEnabled) return null

        fetchServerHistoryJson(config, "inverter", path, query)?.let { return it }

        val inverterPayload = fetchJsonWithAuth(
            baseUrlRaw = config.inverterBaseUrl,
            password = config.inverterPassword,
            path = path,
            query = query,
        )
        if (inverterPayload != null) {
            return inverterPayload
        }

        val baseCandidates = linkedSetOf(
            normalizeBaseUrl(config.loadControllerBaseUrl),
            "http://10.27.72.3",
        ).filter { it.isNotBlank() }

        val passCandidates = linkedSetOf(
            config.loadControllerPassword.trim(),
            config.inverterPassword.trim(),
        ).filter { it.isNotBlank() }

        baseCandidates.forEach { baseUrl ->
            passCandidates.forEach { password ->
                val payload = fetchJsonWithAuth(
                    baseUrlRaw = baseUrl,
                    password = password,
                    path = path,
                    query = query,
                )
                if (payload != null) {
                    return payload
                }
            }
        }

        return null
    }

    private fun fetchInverterAnalyticsTextWithFallback(
        config: AppConfig,
        path: String,
        query: Map<String, String> = emptyMap(),
    ): String? {
        if (!config.inverterEnabled) return null

        fetchServerHistoryText(config, "inverter", path, query)?.takeIf { it.isNotBlank() }?.let { return it }

        val inverterPayload = fetchTextWithAuth(
            baseUrlRaw = config.inverterBaseUrl,
            password = config.inverterPassword,
            path = path,
            query = query,
        )
        if (!inverterPayload.isNullOrBlank()) {
            return inverterPayload
        }

        val baseCandidates = linkedSetOf(
            normalizeBaseUrl(config.loadControllerBaseUrl),
            "http://10.27.72.3",
        ).filter { it.isNotBlank() }

        val passCandidates = linkedSetOf(
            config.loadControllerPassword.trim(),
            config.inverterPassword.trim(),
        ).filter { it.isNotBlank() }

        baseCandidates.forEach { baseUrl ->
            passCandidates.forEach { password ->
                val payload = fetchTextWithAuth(
                    baseUrlRaw = baseUrl,
                    password = password,
                    path = path,
                    query = query,
                )
                if (!payload.isNullOrBlank()) {
                    return payload
                }
            }
        }

        return null
    }

    private fun looksLikeDailyAnalyticsPayload(payload: JSONObject?): Boolean {
        return payload?.optJSONArray("hours") != null
    }

    private fun todayIsoDate(): String {
        val calendar = Calendar.getInstance()
        val year = calendar.get(Calendar.YEAR).toString().padStart(4, '0')
        val month = (calendar.get(Calendar.MONTH) + 1).toString().padStart(2, '0')
        val day = calendar.get(Calendar.DAY_OF_MONTH).toString().padStart(2, '0')
        return "$year-$month-$day"
    }

    private fun isDailyPayloadForDate(payload: JSONObject?, expectedDateRaw: String): Boolean {
        if (!looksLikeDailyAnalyticsPayload(payload)) return false

        val expectedDate = expectedDateRaw.trim()
        if (expectedDate.isEmpty()) return true

        val payloadDate = payload?.optString("date")?.trim().orEmpty()
        if (payloadDate.isEmpty()) {
            // Older payloads without date are only acceptable for "today".
            return expectedDate == todayIsoDate()
        }
        return payloadDate == expectedDate
    }

    private fun looksLikeMonthlyAnalyticsPayload(payload: JSONObject?): Boolean {
        return payload?.optJSONArray("days") != null
    }

    private fun looksLikeYearlyAnalyticsPayload(payload: JSONObject?): Boolean {
        return payload?.optJSONArray("months") != null && payload.optJSONArray("pv") != null
    }

    suspend fun fetchInverterDaily(config: AppConfig, date: String): JSONObject? = withContext(Dispatchers.IO) {
        val requestedDate = date.trim()
        if (requestedDate.isEmpty()) return@withContext null
        // Минула доба не змінюється - після першого вдалого завантаження беремо з диска.
        // Сьогодні кеш не використовуємо як "свіже" (ttl 0): він лише показується миттєво
        // до відповіді модуля й виручає при збої зв'язку.
        cachedJson(
            "daily", config.inverterBaseUrl, requestedDate, PeriodKind.DAY,
            currentTtlMs = 0L,
            merge = ::mergeDailyPayloads,
        ) {
            fetchInverterDailyNetwork(config, requestedDate)
        }
    }

    private suspend fun fetchInverterDailyNetwork(config: AppConfig, requestedDate: String): JSONObject? = withContext(Dispatchers.IO) {

        val requested = fetchInverterAnalyticsJsonWithFallback(
            config = config,
            path = "/api/daily",
            query = mapOf("date" to requestedDate),
        )
        if (isDailyPayloadForDate(requested, requestedDate)) return@withContext requested

        // Do not substitute historical dates with current-day payloads.
        if (requestedDate != todayIsoDate()) return@withContext null

        val currentByDaily = fetchInverterAnalyticsJsonWithFallback(
            config = config,
            path = "/api/daily",
        )
        if (isDailyPayloadForDate(currentByDaily, requestedDate)) return@withContext currentByDaily

        val currentByAlias = fetchInverterAnalyticsJsonWithFallback(
            config = config,
            path = "/api/daily/current",
        )
        if (isDailyPayloadForDate(currentByAlias, requestedDate)) return@withContext currentByAlias

        null
    }

    suspend fun fetchInverterDates(config: AppConfig): JSONArray? = withContext(Dispatchers.IO) {
        val raw = fetchInverterAnalyticsTextWithFallback(
            config = config,
            path = "/api/dates",
        ) ?: return@withContext null

        val directArray = runCatching { JSONArray(raw) }.getOrNull()
        if (directArray != null) return@withContext directArray

        val wrappedObject = runCatching { JSONObject(raw) }.getOrNull()
        wrappedObject?.optJSONArray("dates")
    }

    // /api/monthly і /api/yearly інвертор збирає скануванням десятків/сотень файлів
    // на LittleFS - це 8-20 секунд (заміряно), тож звичайний 8-секундний таймаут
    // тут не годиться. Закриті місяці/роки беруться з диска без запитів до модуля;
    // поточний період оновлюється не частіше ніж раз на 2 хв.
    suspend fun fetchInverterMonthly(config: AppConfig, month: String): JSONObject? = withContext(Dispatchers.IO) {
        cachedJson("monthly", config.inverterBaseUrl, month, PeriodKind.MONTH, currentTtlMs = CURRENT_PERIOD_TTL_MS) {
            fetchInverterHistoryJson(config, "/api/monthly", mapOf("month" to month))
        }?.takeIf { it.optString("month") == month }
    }

    suspend fun fetchInverterYearly(config: AppConfig, year: Int): JSONObject? = withContext(Dispatchers.IO) {
        val safeYear = year.coerceIn(2000, 2099)
        cachedJson("yearly", config.inverterBaseUrl, safeYear.toString(), PeriodKind.YEAR, currentTtlMs = CURRENT_PERIOD_TTL_MS) {
            fetchInverterHistoryJson(config, "/api/yearly", mapOf("year" to safeYear.toString()))
        }?.takeIf { it.optInt("current_year", safeYear) == safeYear }
    }

    // ---- Дисковий кеш графіків ----

    private enum class PeriodKind { DAY, MONTH, YEAR }

    // Початок наступного періоду (локальний час) - з нього період вважається завершеним.
    private fun periodEndMs(kind: PeriodKind, key: String): Long? {
        val cal = Calendar.getInstance()
        cal.clear()
        return runCatching {
            when (kind) {
                PeriodKind.DAY -> {
                    cal.set(key.substring(0, 4).toInt(), key.substring(5, 7).toInt() - 1, key.substring(8, 10).toInt())
                    cal.add(Calendar.DAY_OF_MONTH, 1)
                }
                PeriodKind.MONTH -> {
                    cal.set(key.substring(0, 4).toInt(), key.substring(5, 7).toInt() - 1, 1)
                    cal.add(Calendar.MONTH, 1)
                }
                PeriodKind.YEAR -> {
                    cal.set(key.toInt(), 0, 1)
                    cal.add(Calendar.YEAR, 1)
                }
            }
            cal.timeInMillis
        }.getOrNull()
    }

    // Закритий = збережений щонайменше через 30 хв після кінця періоду (щоб не закешувати
    // неповні дані, зняті одразу після півночі, поки модуль ще дописує файл доби).
    private fun isClosedPeriod(kind: PeriodKind, key: String, savedAtMs: Long): Boolean =
        periodEndMs(kind, key)?.let { savedAtMs >= it + CLOSED_PERIOD_GRACE_MS } ?: false

    /**
     * Кеш-обгортка: закритий період - з диска без мережі; інакше, якщо запис свіжіший за
     * [currentTtlMs], теж з диска; інакше [load], і успіх пишеться на диск. Коли [load] не
     * вдався (лагає зв'язок) - віддаємо застарілий запис, якщо він є, замість порожнього.
     */
    private suspend fun cachedJson(
        kind: String,
        scopeUrl: String,
        key: String,
        period: PeriodKind,
        currentTtlMs: Long,
        merge: ((old: JSONObject, new: JSONObject) -> JSONObject)? = null,
        load: suspend () -> JSONObject?,
    ): JSONObject? {
        val scope = chartCache.scopeOf(scopeUrl)
        val entry = chartCache.get(kind, scope, key)
        if (entry != null) {
            if (isClosedPeriod(period, key, entry.savedAtMs)) return entry.payload
            if (System.currentTimeMillis() - entry.savedAtMs < currentTtlMs) return entry.payload
        }
        val fresh = load()
        if (fresh != null) {
            // Незакритий період: модуль міг "забути" те, що телефон уже бачив (перезавантаження,
            // повна пам'ять) - зберігаємо об'єднання, а не голу відповідь.
            val toStore = if (entry != null && merge != null) runCatching { merge(entry.payload, fresh) }.getOrDefault(fresh) else fresh
            chartCache.put(kind, scope, key, toStore)
            return toStore
        }
        return entry?.payload
    }

    // Добова відповідь інвертора: об'єднання того, що телефон бачив раніше, з новою відповіддю.
    // Доба лише накопичується, тож для кожної години беремо більше значення (pv/home/grid),
    // слоти - об'єднання за хвилиною, а підсумки перераховуємо із годин (не менше за нові).
    private fun mergeDailyPayloads(old: JSONObject, new: JSONObject): JSONObject {
        fun hoursOf(p: JSONObject): Map<Int, JSONObject> {
            val arr = p.optJSONArray("hours") ?: return emptyMap()
            return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.associateBy { it.optInt("hour", -1) }
        }
        val oldHours = hoursOf(old)
        val newHours = hoursOf(new)
        val hourKeys = (oldHours.keys + newHours.keys).filter { it in 0..23 }.sorted()
        val mergedHours = JSONArray()
        var sumPv = 0.0
        var sumHome = 0.0
        var sumGrid = 0.0
        for (h in hourKeys) {
            val a = oldHours[h]
            val b = newHours[h]
            val base = JSONObject((b ?: a)!!.toString())
            for (field in listOf("pv", "home", "grid")) {
                val v = maxOf(a?.optDouble(field, 0.0) ?: 0.0, b?.optDouble(field, 0.0) ?: 0.0)
                base.put(field, v)
            }
            sumPv += base.optDouble("pv", 0.0)
            sumHome += base.optDouble("home", 0.0)
            sumGrid += base.optDouble("grid", 0.0)
            mergedHours.put(base)
        }

        val slotMap = sortedMapOf<Int, JSONObject>()
        old.optJSONArray("slots")?.let { arr -> for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { slotMap[it.optInt("m", -1)] = it } }
        new.optJSONArray("slots")?.let { arr -> for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { slotMap[it.optInt("m", -1)] = it } }
        val mergedSlots = JSONArray()
        slotMap.filterKeys { it >= 0 }.values.forEach { mergedSlots.put(it) }

        val out = JSONObject(new.toString())
        out.put("hours", mergedHours)
        out.put("slots", mergedSlots)
        val newTotals = new.optJSONObject("totals")
        out.put(
            "totals",
            JSONObject()
                .put("dailyPV", maxOf(sumPv, newTotals?.optDouble("dailyPV", 0.0) ?: 0.0))
                .put("dailyHome", maxOf(sumHome, newTotals?.optDouble("dailyHome", 0.0) ?: 0.0))
                .put("dailyGrid", maxOf(sumGrid, newTotals?.optDouble("dailyGrid", 0.0) ?: 0.0)),
        )
        return out
    }

    /** Що вже є на диску для цього періоду (без мережі): екран показує це миттєво, потім оновлює. */
    suspend fun peekInverterDaily(config: AppConfig, date: String): JSONObject? = withContext(Dispatchers.IO) {
        chartCache.get("daily", chartCache.scopeOf(config.inverterBaseUrl), date.trim())?.payload
    }

    suspend fun peekInverterMonthly(config: AppConfig, month: String): JSONObject? = withContext(Dispatchers.IO) {
        chartCache.get("monthly", chartCache.scopeOf(config.inverterBaseUrl), month)?.payload
    }

    suspend fun peekInverterYearly(config: AppConfig, year: Int): JSONObject? = withContext(Dispatchers.IO) {
        chartCache.get("yearly", chartCache.scopeOf(config.inverterBaseUrl), year.toString())?.payload
    }

    suspend fun peekLoadControllerTimeline(config: AppConfig, date: String): JSONObject? = withContext(Dispatchers.IO) {
        chartCache.get("timeline", chartCache.scopeOf(config.loadControllerBaseUrl), date.trim())?.payload
    }

    suspend fun peekLoadControllerLogLines(config: AppConfig, date: String): List<String>? = withContext(Dispatchers.IO) {
        val payload = chartCache.get("log", chartCache.scopeOf(config.loadControllerBaseUrl), date.trim())?.payload
        payload?.optJSONArray("lines")?.let { arr -> List(arr.length()) { arr.optString(it) } }
    }

    suspend fun peekLoadControllerHistory(config: AppConfig, date: String): JSONObject? = withContext(Dispatchers.IO) {
        chartCache.get("history", chartCache.scopeOf(config.loadControllerBaseUrl), date.trim())?.payload
    }

    suspend fun peekGarageHistory(config: AppConfig, date: String): JSONObject? = withContext(Dispatchers.IO) {
        chartCache.get("history", chartCache.scopeOf(config.garageBaseUrl), date.trim())?.payload
    }

    // ---- Архів історії на телефоні ----

    /**
     * Частка часу "увімкнено" (0.0..1.0) за кожну ЗАКРИТУ добу з архіву на телефоні,
     * з 15-хв прапорців /api/history ([baseUrl] - load_controller чи garage; [bit] -
     * 0 бойлер, 1 насос (лише load_controller), 2 мережа, 3 сонце). Пропускає доби без
     * жодного семпла (не "0% роботи", а "даних нема"). Основа для ліній "% часу роботи
     * за добу" на графіку Місяць/Рік - глибина обмежена лише тим, що телефон уже
     * встиг побачити (кеш росте з дня підключення, назад минуле не відновити).
     */
    suspend fun archivedUptimeRatios(baseUrl: String, bit: Int): Map<String, Double> = withContext(Dispatchers.IO) {
        val scope = chartCache.scopeOf(baseUrl)
        chartCache.listKeys("history", scope).mapNotNull { date ->
            val entry = chartCache.get("history", scope, date) ?: return@mapNotNull null
            if (!isClosedPeriod(PeriodKind.DAY, date, entry.savedAtMs)) return@mapNotNull null
            val arr = entry.payload.optJSONArray("samples") ?: return@mapNotNull null
            if (arr.length() == 0) return@mapNotNull null
            var on = 0
            for (i in 0 until arr.length()) {
                val flags = arr.optJSONObject(i)?.optInt("f", 0) ?: 0
                if ((flags shr bit) and 1 == 1) on++
            }
            date to (on.toDouble() / arr.length())
        }.toMap()
    }

    /** Підсумки закритих діб з архіву на телефоні: дата -> (сонце, навантаження, мережа) у Вт·год. */
    suspend fun archivedDailyTotals(config: AppConfig): Map<String, Triple<Double, Double, Double>> = withContext(Dispatchers.IO) {
        val scope = chartCache.scopeOf(config.inverterBaseUrl)
        chartCache.listKeys("daily", scope).mapNotNull { date ->
            val entry = chartCache.get("daily", scope, date) ?: return@mapNotNull null
            if (!isClosedPeriod(PeriodKind.DAY, date, entry.savedAtMs)) return@mapNotNull null
            val t = entry.payload.optJSONObject("totals") ?: return@mapNotNull null
            date to Triple(t.optDouble("dailyPV", 0.0), t.optDouble("dailyHome", 0.0), t.optDouble("dailyGrid", 0.0))
        }.toMap()
    }

    class ArchiveSyncResult(val fetchedDays: Int, val ackedUpTo: String?, val note: String)

    // Дати, для яких лог-файлу на load_controller немає: не питаємо повторно за одну сесію.
    private val archiveMissingLogDates = mutableSetOf<String>()

    // Окремі набори для load_controller/garage - той самий календарний день може бути
    // відсутній на одному модулі й присутній на іншому, тож їх не можна ділити.
    private val archiveMissingLcHistoryDates = mutableSetOf<String>()
    private val archiveMissingGarageHistoryDates = mutableSetOf<String>()

    /**
     * Зберігає на телефоні всі закриті доби, яких там ще нема (інвертор: усі, що він має;
     * load_controller: хронологія й журнал за останні 35 діб), а потім повідомляє інвертору
     * дату, до якої архів повний (POST /api/archive/ack) - лише після цього він може
     * прибрати ці доби зі своєї пам'яті. Запити йдуть послідовно з паузами, щоб не
     * навантажувати ESP32. Викликається з ViewModel періодично, поки застосунок відкрито.
     */
    suspend fun syncHistoryArchive(config: AppConfig): ArchiveSyncResult = withContext(Dispatchers.IO) {
        var fetched = 0
        var ackedUpTo: String? = null
        val notes = mutableListOf<String>()
        val today = todayIsoDate()

        if (config.inverterEnabled) {
            val scope = chartCache.scopeOf(config.inverterBaseUrl)
            // Список діб - із сервера (v3.1); тоді інвертору підтвердження не потрібне:
            // прошивка v3.1 архіву не має, а стара хай чистить себе сама за місцем.
            val serverDates = fetchServerHistoryText(config, "inverter", "/api/dates")
                ?.let { runCatching { JSONArray(it) }.getOrNull() }
            val fromServer = serverDates != null
            val datesRaw = if (fromServer) null else fetchInverterHeavyText(config, "/api/dates")
            val datesArr = serverDates ?: datesRaw?.let { runCatching { JSONArray(it) }.getOrNull() }
            if (datesArr == null) {
                notes += "інвертор: список діб недоступний"
            } else {
                val dates = (0 until datesArr.length())
                    .mapNotNull { i -> datesArr.optJSONObject(i)?.optString("date")?.takeIf { it.length == 10 } }
                    .filter { it < today }
                    .sorted()
                var prefixComplete = true
                var lastComplete: String? = null
                for (date in dates) {
                    var entry = chartCache.get("daily", scope, date)
                    if (entry == null || !isClosedPeriod(PeriodKind.DAY, date, entry.savedAtMs)) {
                        fetchInverterDaily(config, date)
                        fetched++
                        delay(700)
                        entry = chartCache.get("daily", scope, date)
                    }
                    val closed = entry != null && isClosedPeriod(PeriodKind.DAY, date, entry.savedAtMs)
                    if (!closed) prefixComplete = false
                    if (prefixComplete) lastComplete = date
                    if (fetched >= 40) break // не більше 40 запитів за прохід
                }
                if (lastComplete != null && !fromServer) {
                    val ok = postForm(
                        baseUrlRaw = config.inverterBaseUrl,
                        password = config.inverterPassword,
                        path = "/api/archive/ack",
                        formPairs = listOf("date" to lastComplete),
                        syncTimeFirst = false,
                    )
                    if (ok) ackedUpTo = lastComplete else notes += "інвертор: підтвердження не прийнято (стара прошивка?)"
                }
            }
        }

        if (config.loadControllerEnabled) {
            val scope = chartCache.scopeOf(config.loadControllerBaseUrl)
            val cal = Calendar.getInstance()
            var requests = 0
            // /api/history тримає 120 діб (глибше за 30-денну хронологію/журнал) -
            // саме звідси рахується "% часу роботи за добу" для графіка Місяць/Рік.
            for (back in 1..120) {
                if (requests >= 40) break
                cal.timeInMillis = System.currentTimeMillis()
                cal.add(Calendar.DAY_OF_MONTH, -back)
                val date = "%04d-%02d-%02d".format(cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1, cal.get(Calendar.DAY_OF_MONTH))
                if (back <= 35) {
                    val tl = chartCache.get("timeline", scope, date)
                    if (tl == null || !isClosedPeriod(PeriodKind.DAY, date, tl.savedAtMs)) {
                        fetchLoadControllerTimeline(config, date)
                        requests++
                        delay(400)
                    }
                    val lg = chartCache.get("log", scope, date)
                    if ((lg == null || !isClosedPeriod(PeriodKind.DAY, date, lg.savedAtMs)) && date !in archiveMissingLogDates) {
                        val lines = fetchLoadControllerLogLines(config, date)
                        if (lines == null) archiveMissingLogDates += date
                        requests++
                        delay(400)
                    }
                }
                val h = chartCache.get("history", scope, date)
                if ((h == null || !isClosedPeriod(PeriodKind.DAY, date, h.savedAtMs)) && date !in archiveMissingLcHistoryDates) {
                    val got = fetchLoadControllerHistory(config, date)
                    if (got == null) archiveMissingLcHistoryDates += date
                    requests++
                    delay(400)
                }
            }
        }

        if (config.garageEnabled) {
            val scope = chartCache.scopeOf(config.garageBaseUrl)
            val cal = Calendar.getInstance()
            var requests = 0
            for (back in 1..120) {
                if (requests >= 40) break
                cal.timeInMillis = System.currentTimeMillis()
                cal.add(Calendar.DAY_OF_MONTH, -back)
                val date = "%04d-%02d-%02d".format(cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1, cal.get(Calendar.DAY_OF_MONTH))
                val h = chartCache.get("history", scope, date)
                if ((h == null || !isClosedPeriod(PeriodKind.DAY, date, h.savedAtMs)) && date !in archiveMissingGarageHistoryDates) {
                    val got = fetchGarageHistory(config, date)
                    if (got == null) archiveMissingGarageHistoryDates += date
                    requests++
                    delay(400)
                }
            }
        }
        ArchiveSyncResult(fetched, ackedUpTo, notes.joinToString("; "))
    }

    // ---- Режими інвертора (пріоритет виходу / зарядки) ----

    private fun parseInverterSettings(json: JSONObject): InverterSettings? {
        if (!json.optBoolean("ok", false)) return null
        fun intOrNull(key: String): Int? = if (json.isNull(key) || !json.has(key)) null else json.optInt(key, -1).takeIf { it >= 0 }
        val mode = if (json.isNull("mode")) null else json.optString("mode").takeIf { it.isNotBlank() }
        return InverterSettings(
            mode,
            intOrNull("output_priority"),
            intOrNull("charger_priority"),
            outputPriorityAuto = json.optBooleanSafe("output_priority_auto"),
            outputPriorityAutoEtaSec = json.optNullableInt("output_priority_auto_eta_sec"),
            // "qpiri"/"qflag" (за ?full=1, новіша прошивка) - уже без CRC; інакше "raw" з CRC у кінці
            // (відріже decodeInverterConfig).
            qpiriRaw = json.optString("qpiri", "").ifBlank { json.optString("raw", "") },
            qflagRaw = if (json.has("qflag") && !json.isNull("qflag")) json.optString("qflag", "") else null,
        )
    }

    /** Читає режим і пріоритети (інвертор сам опитує обладнання: 1-3 с). null - не відповів / стара прошивка.
     * full=true - додатково просить QFLAG (перемикачі) для екрана всіх налаштувань; стара прошивка
     * параметр ігнорує - тоді qflagRaw=null. */
    suspend fun fetchInverterSettings(config: AppConfig, full: Boolean = false): InverterSettings? = withContext(Dispatchers.IO) {
        if (!config.inverterEnabled) return@withContext null
        val query = if (full) mapOf("full" to "1") else emptyMap()
        val json = fetchInverterHeavyJson(config, "/api/inverter/settings", query) ?: return@withContext null
        parseInverterSettings(json)
    }

    // Сумісність зі старою прошивкою (ще не оновленою через OTA): вона віддає
    // "age_sec" (скільки тому), нова - "ts" (абсолютний epoch). Без цього
    // запасного варіанта оновлення застосунку ДО оновлення прошивки робило б
    // графік порожнім - виглядало б як "дані зникли", хоча на модулі вони
    // лишались цілими. Більше так не робити: нові поля API - лише із
    // зворотно сумісним розбором на боці застосунку.
    private fun parseVoltageHistory(json: JSONObject): VoltageHistoryResult {
        val intervalSec = json.optInt("interval_sec", 600)
        val arr = json.optJSONArray("samples")
        val nowSec = System.currentTimeMillis() / 1000
        val points = mutableListOf<VoltageHistoryPoint>()
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val row = arr.optJSONObject(i) ?: continue
                val epochSec = if (row.has("ts")) row.optLong("ts", 0L) else nowSec - row.optLong("age_sec", 0L)
                val grid = row.optDouble("grid", 0.0)
                val pv = row.optDouble("pv", 0.0)
                // battery - SOC АКБ (%), не напруга: легітимно може бути малим. Фільтр
                // "фальшивих нулів" (зашумлена відповідь UART на старій прошивці) - мережа+
                // сонце+АКБ одночасно РІВНО нуль, а не сама лише ця величина.
                val battery = row.optDouble("battery", 0.0)
                if (grid <= 0.0 && pv <= 0.0 && battery <= 0.0) continue
                points.add(
                    VoltageHistoryPoint(
                        epochSec = epochSec,
                        grid = grid,
                        pv = pv,
                        battery = battery,
                    ),
                )
            }
        }
        return VoltageHistoryResult(intervalSec, points)
    }

    /**
     * 24-годинна історія напруг мережі/сонця/АКБ - з денних файлів на
     * інверторі (/api/voltage_history, учора+сьогодні), тож переживає
     * перезапуск модуля. Кожна точка несе АБСОЛЮТНИЙ час (epochSec).
     */
    suspend fun fetchInverterVoltageHistory(config: AppConfig): VoltageHistoryResult? = withContext(Dispatchers.IO) {
        val json = fetchInverterHistoryJson(config, "/api/voltage_history", emptyMap()) ?: return@withContext null
        parseVoltageHistory(json)
    }

    /** Змінює ОДИН пріоритет (output 0..2 або charger 0..3); повертає перечитані налаштування. */
    suspend fun setInverterPriority(config: AppConfig, output: Int?, charger: Int?): InverterSetResult = withContext(Dispatchers.IO) {
        if (!config.inverterEnabled) return@withContext InverterSetResult(false, null, "Інвертор вимкнено в налаштуваннях")
        val baseUrl = normalizeBaseUrl(config.inverterBaseUrl)
        val url = "$baseUrl/api/inverter/settings".toHttpUrlOrNull()
            ?: return@withContext InverterSetResult(false, null, "Невірна адреса інвертора")

        fun once(): Pair<Int, JSONObject?>? = runCatching {
            val form = FormBody.Builder()
            if (output != null) form.add("output", output.toString())
            if (charger != null) form.add("charger", charger.toString())
            val req = Request.Builder().url(url).post(form.build()).build()
            slowClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string()
                resp.code to body?.let { runCatching { JSONObject(it) }.getOrNull() }
            }
        }.getOrNull()

        var result = once()
        if (result == null || result.first == 401 || result.first == 403) {
            authenticate(baseUrl, config.inverterPassword)
            result = once()
        }
        val (code, json) = result ?: return@withContext InverterSetResult(false, null, "Інвертор не відповів")
        when {
            code == 200 && json != null -> InverterSetResult(true, parseInverterSettings(json), null)
            code == 429 -> InverterSetResult(false, null, "Занадто часто: зачекайте кілька секунд")
            code == 404 -> InverterSetResult(false, null, "Прошивка інвертора ще не підтримує цю команду")
            json != null && json.optString("error") == "NAK" -> InverterSetResult(false, null, "Інвертор відхилив команду (NAK)")
            json != null && json.optString("error") == "timeout" -> InverterSetResult(false, null, "Інвертор не відповів на команду")
            else -> InverterSetResult(false, null, "Помилка $code")
        }
    }

    /** Вмикає/вимикає авто-перемикання пріоритету виходу (SBU/сонце, п.2 переробки). */
    suspend fun setInverterOutputAuto(config: AppConfig, enabled: Boolean): InverterSetResult = withContext(Dispatchers.IO) {
        if (!config.inverterEnabled) return@withContext InverterSetResult(false, null, "Інвертор вимкнено в налаштуваннях")
        val baseUrl = normalizeBaseUrl(config.inverterBaseUrl)
        val url = "$baseUrl/api/inverter/settings".toHttpUrlOrNull()
            ?: return@withContext InverterSetResult(false, null, "Невірна адреса інвертора")

        fun once(): Pair<Int, JSONObject?>? = runCatching {
            val form = FormBody.Builder().add("output_auto", if (enabled) "on" else "off")
            val req = Request.Builder().url(url).post(form.build()).build()
            slowClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string()
                resp.code to body?.let { runCatching { JSONObject(it) }.getOrNull() }
            }
        }.getOrNull()

        var result = once()
        if (result == null || result.first == 401 || result.first == 403) {
            authenticate(baseUrl, config.inverterPassword)
            result = once()
        }
        val (code, json) = result ?: return@withContext InverterSetResult(false, null, "Інвертор не відповів")
        if (code == 200 && json != null) {
            InverterSetResult(true, parseInverterSettings(json), null)
        } else {
            InverterSetResult(false, null, "Помилка $code")
        }
    }

    /**
     * Записує ОДНЕ налаштування інвертора (команда PI30 з білого списку прошивки,
     * POST /api/inverter/set). Успіх - перечитані налаштування (як GET ?full=1).
     */
    suspend fun setInverterSetting(config: AppConfig, cmd: String): InverterSetResult = withContext(Dispatchers.IO) {
        if (!config.inverterEnabled) return@withContext InverterSetResult(false, null, "Інвертор вимкнено в налаштуваннях")
        val baseUrl = normalizeBaseUrl(config.inverterBaseUrl)
        val url = "$baseUrl/api/inverter/set".toHttpUrlOrNull()
            ?: return@withContext InverterSetResult(false, null, "Невірна адреса інвертора")

        fun once(): Pair<Int, JSONObject?>? = runCatching {
            val form = FormBody.Builder().add("cmd", cmd)
            val req = Request.Builder().url(url).post(form.build()).build()
            slowClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string()
                resp.code to body?.let { runCatching { JSONObject(it) }.getOrNull() }
            }
        }.getOrNull()

        var result = once()
        if (result == null || result.first == 401 || result.first == 403) {
            authenticate(baseUrl, config.inverterPassword)
            result = once()
        }
        val (code, json) = result
            ?: return@withContext InverterSetResult(false, null, "Модуль інвертора не відповів", unconfirmed = true)
        when {
            code == 200 && json != null -> InverterSetResult(true, parseInverterSettings(json), null)
            code == 429 -> InverterSetResult(false, null, "Занадто часто: між записами потрібно 5 с")
            code == 404 -> InverterSetResult(false, null, "Прошивка модуля ще не вміє змінювати налаштування — онови прошивку")
            code == 400 -> InverterSetResult(false, null, "Модуль не дозволив цю команду ($cmd)")
            json != null && json.optString("error") == "NAK" ->
                InverterSetResult(false, null, "Інвертор відхилив команду (NAK): значення поза його межами або не підтримується в цьому режимі")
            json != null && json.optString("error") == "timeout" ->
                InverterSetResult(false, null, "Інвертор не підтвердив команду вчасно", unconfirmed = true)
            else -> InverterSetResult(false, null, "Помилка $code")
        }
    }

    /** Журнал аварій/попереджень інвертора (/api/inverter/faults); null - прошивка не вміє / нема відповіді. */
    suspend fun fetchInverterFaults(config: AppConfig): InverterFaultLog? = withContext(Dispatchers.IO) {
        val json = fetchInverterHeavyJson(config, "/api/inverter/faults", emptyMap()) ?: return@withContext null
        if (!json.has("log")) return@withContext null
        val arr = json.optJSONArray("log")
        val entries = buildList {
            for (i in 0 until (arr?.length() ?: 0)) {
                val e = arr?.optJSONArray(i) ?: continue
                val kind = e.optString(1, "").firstOrNull() ?: continue
                add(InverterFaultEntry(e.optString(0, "?"), kind, e.optString(2, "")))
            }
        }
        InverterFaultLog(json.optString("fault", ""), json.optString("warn", ""), entries)
    }

    /** Очищає журнал аварій на модулі. */
    suspend fun clearInverterFaults(config: AppConfig): Boolean = withContext(Dispatchers.IO) {
        if (!config.inverterEnabled) return@withContext false
        val baseUrl = normalizeBaseUrl(config.inverterBaseUrl)
        val url = "$baseUrl/api/inverter/faults/clear".toHttpUrlOrNull() ?: return@withContext false
        fun once(): Int? = runCatching {
            slowClient.newCall(Request.Builder().url(url).post(FormBody.Builder().build()).build()).execute().use { it.code }
        }.getOrNull()
        var code = once()
        if (code == null || code == 401 || code == 403) {
            authenticate(baseUrl, config.inverterPassword)
            code = once()
        }
        code == 200
    }

    /** Допустимі струми заряду від інвертора (QMCHGCR / QMUCHGCR); null - прошивка не вміє / нема відповіді. */
    suspend fun fetchInverterChargeRanges(config: AppConfig): InverterChargeRanges? = withContext(Dispatchers.IO) {
        val json = fetchInverterHeavyJson(config, "/api/inverter/ranges", emptyMap()) ?: return@withContext null
        // Значення завжди 3-значні ("010 020 … 080"); до останнього може прилипнути байт CRC
        // ("080L", "0805") - тож беремо рівно перші 3 цифри кожного поля.
        fun nums(key: String): List<Int> = json.optString(key, "").removePrefix("(").trim().split(Regex("\\s+"))
            .mapNotNull { tok -> tok.take(3).takeIf { it.length == 3 && it.all(Char::isDigit) }?.toInt() }
            .filter { it in 1..300 }.distinct().sorted()
        InverterChargeRanges(nums("chg"), nums("ac_chg"))
    }

    /**
     * Діагностичний запит-читання до інвертора (GET /api/inverter/query?cmd=Q…; прошивка пускає
     * лише команди на "Q"). Повертає відповідь без CRC або null (NAK/тайм-аут/стара прошивка).
     */
    suspend fun queryInverter(config: AppConfig, cmd: String): String? = withContext(Dispatchers.IO) {
        val json = fetchInverterHeavyJson(config, "/api/inverter/query", mapOf("cmd" to cmd)) ?: return@withContext null
        if (!json.optBoolean("ok", false)) return@withContext null
        json.optString("response", "").takeIf { isGoodInverterResp(it) }
    }

    /** (файлів, байтів) у кеші графіків. */
    fun chartCacheStats(): Pair<Int, Long> = chartCache.stats()

    fun clearChartCache(): Int = chartCache.clear()

    // ---- Sirio (частотник насоса, окрема прошивка sirio_esp32/ESP8266) ----
    // Власний HTTP API, без сесій/паролю для статусу й базових параметрів -
    // лише "просунуті" (key=003/009/010) просять окремий вхід за PIN.

    private fun parseSirioStatus(json: JSONObject): SirioStatus {
        val errorCounts = (0..13).associateWith { json.optInt("e$it", -1) }.filterValues { it >= 0 }
        return SirioStatus(
            standBy = json.optInt("standBy") == 1,
            motorOn = json.optInt("motorOn") == 1,
            errorActive = json.optBoolean("errorActive", false) || json.optInt("flagError") == 1,
            errorNumber = json.optInt("errorNumber"),
            extEnabled = json.optInt("extEnabled") == 1,
            barOrPsi = json.optInt("barOrPsi") == 1,
            setPointPress10 = json.optInt("setPointPress"),
            freqMax = json.optInt("freqMax"),
            ampMax10 = json.optInt("ampMax"),
            amp10 = json.optInt("amp"),
            tempIgbt = json.optInt("tempIgbt"),
            temp = json.optInt("temp"),
            hPowerOn = json.optInt("hPowerOn"),
            hPowerRunning = json.optInt("hPowerRunning"),
            nrStarts = json.optInt("nrStarts"),
            press10 = json.optInt("press"),
            freqHz = json.optInt("freq"),
            volt = json.optInt("volt"),
            errorCounts = errorCounts,
            flowLpm = if (json.has("flowLpm") && !json.isNull("flowLpm")) json.optDouble("flowLpm") else null,
            waterL = if (json.has("waterL") && !json.isNull("waterL")) json.optDouble("waterL") else null,
        )
    }

    suspend fun fetchSirioStatus(config: AppConfig): SirioStatus? = withContext(Dispatchers.IO) {
        if (!config.sirioEnabled) return@withContext null
        // Прошивка Sirio v2.1 публікує той самий JSON у budynok/sirio/state - без
        // прямого HTTP до модуля (він може бути не в одній мережі з телефоном).
        MqttHub.freshState(MqttHub.SIRIO)?.let { return@withContext parseSirioStatus(it) }
        val baseUrl = normalizeBaseUrl(config.sirioBaseUrl)
        val url = buildUrl(baseUrl, "/ajax/get-registers", mapOf("key" to "001")) ?: return@withContext null
        parseSirioStatus(fetchJsonResult(url, client).json ?: return@withContext null)
    }

    /** Насос за добу із сервера (/m/sirio/api/pump): час роботи, пуски, струм, енергія, аварії. */
    suspend fun fetchPumpDay(config: AppConfig, date: String = ""): PumpDay? = withContext(Dispatchers.IO) {
        val json = fetchServerHistoryJson(config, "sirio", "/api/pump",
            if (date.isBlank()) emptyMap() else mapOf("date" to date)) ?: return@withContext null
        val alarms = json.optJSONArray("alarms")?.let { arr ->
            (0 until arr.length()).mapNotNull { i ->
                arr.optJSONObject(i)?.let { a ->
                    PumpAlarm(a.optString("time"), a.optInt("code"), a.optString("name"), a.optInt("count", 1))
                }
            }
        } ?: emptyList()
        PumpDay(
            date = json.optString("date"),
            runSec = json.optLong("run_s"),
            starts = json.optInt("starts"),
            energyWh = json.optDouble("energy_wh", 0.0),
            ampAvg = json.optDouble("amp_avg", 0.0),
            ampMax = json.optDouble("amp_max", 0.0),
            voltUsed = json.optDouble("volt_used", 230.0),
            alarms = alarms,
            waterL = if (json.has("water_l") && !json.isNull("water_l")) json.optDouble("water_l") else null,
            voltSrc = json.optString("volt_src").takeIf { it.isNotEmpty() },
        )
    }

    /** Аварії насоса з часом за останні [days] діб (сервер); null - сервер недоступний/старий. */
    suspend fun fetchPumpAlarms(config: AppConfig, days: Int = 60): List<PumpAlarmRecord>? = withContext(Dispatchers.IO) {
        val json = fetchServerHistoryJson(config, "sirio", "/api/pump/alarms", mapOf("days" to days.toString()))
            ?: return@withContext null
        val arr = json.optJSONArray("alarms") ?: return@withContext null
        (0 until arr.length()).mapNotNull { i ->
            arr.optJSONObject(i)?.let { a ->
                PumpAlarmRecord(a.optLong("ts"), a.optInt("code"), a.optString("name"), a.optInt("count", 1))
            }
        }
    }

    /** Пуск/стоп (toggle - та сама команда перемикає обидва боки, як і фізична кнопка). */
    suspend fun toggleSirioRun(config: AppConfig): Boolean = withContext(Dispatchers.IO) {
        if (!config.sirioEnabled) return@withContext false
        val baseUrl = normalizeBaseUrl(config.sirioBaseUrl)
        val url = buildUrl(baseUrl, "/ajax/set-registers", mapOf("key" to "011")) ?: return@withContext false
        fetchJsonResult(url, client).json?.optBoolean("result", false) ?: false
    }

    /** Крок параметра ±1 (протокол J12 вміє лише це - немає команди "встановити рівно"). */
    suspend fun stepSirioParam(config: AppConfig, index: Int, up: Boolean, advanced: Boolean): Boolean = withContext(Dispatchers.IO) {
        if (!config.sirioEnabled) return@withContext false
        val baseUrl = normalizeBaseUrl(config.sirioBaseUrl)
        val key = if (advanced) (if (up) "009" else "010") else (if (up) "007" else "008")
        val url = buildUrl(baseUrl, "/ajax/set-registers", mapOf("key" to key, "index" to index.toString()))
            ?: return@withContext false
        fetchJsonResult(url, client).json?.optBoolean("result", false) ?: false
    }

    /** Живе читання одного параметра з пам'яті ATmega (без кешу на модулі). */
    suspend fun readSirioParam(config: AppConfig, index: Int, advanced: Boolean): Int? = withContext(Dispatchers.IO) {
        if (!config.sirioEnabled) return@withContext null
        val baseUrl = normalizeBaseUrl(config.sirioBaseUrl)
        val key = if (advanced) "003" else "002"
        val url = buildUrl(baseUrl, "/ajax/get-registers", mapOf("key" to key, "index" to index.toString()))
            ?: return@withContext null
        val json = fetchJsonResult(url, client).json ?: return@withContext null
        if (!json.optBoolean("result", false)) return@withContext null
        json.optInt("value")
    }

    /** Вхід для розширених параметрів (PIN - той самий, що на дисплеї/в прошивці Sirio). */
    suspend fun loginSirioAdvanced(config: AppConfig): Boolean = withContext(Dispatchers.IO) {
        if (!config.sirioEnabled) return@withContext false
        val baseUrl = normalizeBaseUrl(config.sirioBaseUrl)
        val url = buildUrl(baseUrl, "/ajax/login", mapOf("pin" to config.sirioAdvancedPin)) ?: return@withContext false
        fetchJsonResult(url, client).json?.optBoolean("logged", false) ?: false
    }

    /** Паспортна крива Q-H насоса (для наближеної оцінки витрати) - вкладка "Насос". */
    suspend fun fetchSirioPump(config: AppConfig): SirioPumpConfig? = withContext(Dispatchers.IO) {
        if (!config.sirioEnabled) return@withContext null
        val baseUrl = normalizeBaseUrl(config.sirioBaseUrl)
        val url = buildUrl(baseUrl, "/ajax/get-pump", emptyMap()) ?: return@withContext null
        val json = fetchJsonResult(url, client).json ?: return@withContext null
        val qArr = json.optJSONArray("q")
        val hArr = json.optJSONArray("h")
        val n = minOf(qArr?.length() ?: 0, hArr?.length() ?: 0)
        SirioPumpConfig(
            depth = json.optDouble("depth", 0.0),
            fn = json.optDouble("fn", 50.0),
            qunit = json.optInt("qunit", 0),
            points = (0 until n).map { i -> qArr!!.optDouble(i) to hArr!!.optDouble(i) },
        )
    }

    suspend fun setSirioPump(config: AppConfig, pump: SirioPumpConfig): Boolean = withContext(Dispatchers.IO) {
        if (!config.sirioEnabled) return@withContext false
        val baseUrl = normalizeBaseUrl(config.sirioBaseUrl)
        val url = buildUrl(
            baseUrl,
            "/ajax/set-pump",
            mapOf(
                "depth" to pump.depth.toString(),
                "fn" to pump.fn.toString(),
                "qunit" to pump.qunit.toString(),
                "q" to pump.points.joinToString(",") { it.first.toString() },
                "h" to pump.points.joinToString(",") { it.second.toString() },
            ),
        ) ?: return@withContext false
        fetchJsonResult(url, client).json?.optBoolean("result", false) ?: false
    }

    private fun fetchInverterHeavyText(config: AppConfig, path: String): String? {
        if (!config.inverterEnabled) return null
        val baseUrl = normalizeBaseUrl(config.inverterBaseUrl)
        if (baseUrl.isEmpty()) return null
        val url = buildUrl(baseUrl, path, emptyMap()) ?: return null

        val first = fetchTextResult(url, slowClient)
        first.text?.let { return it }
        if (first.httpCode != 401 && first.httpCode != 403) return null
        if (config.inverterPassword.isBlank()) return null

        authenticate(baseUrl, config.inverterPassword)
        return fetchTextResult(url, slowClient).text
    }

    // Місяць/рік/напруги: спершу сервер (v3.1), потім старий шлях до інвертора.
    private fun fetchInverterHistoryJson(config: AppConfig, path: String, query: Map<String, String>): JSONObject? {
        if (!config.inverterEnabled) return null
        return fetchServerHistoryJson(config, "inverter", path, query) ?: fetchInverterHeavyJson(config, path, query)
    }

    private fun fetchInverterHeavyJson(config: AppConfig, path: String, query: Map<String, String>): JSONObject? {
        if (!config.inverterEnabled) return null
        val baseUrl = normalizeBaseUrl(config.inverterBaseUrl)
        if (baseUrl.isEmpty()) return null
        val url = buildUrl(baseUrl, path, query) ?: return null

        val first = fetchJsonResult(url, slowClient)
        first.json?.let { return it }
        if (!first.isUnauthorized || config.inverterPassword.isBlank()) return null

        authenticate(baseUrl, config.inverterPassword)
        return fetchJsonResult(url, slowClient).json
    }

    // 15-хв прапорці (бойлер/насос/мережа/сонце) + температура - глибша (120 діб), ніж
    // /api/timeline (30 діб), тож саме це джерело для "% часу роботи за добу" на
    // графіку Місяць/Рік. Кешується на диску (назавжди для закритих діб), як і хронологія.
    suspend fun fetchLoadControllerHistory(config: AppConfig, date: String = ""): JSONObject? = withContext(Dispatchers.IO) {
        if (!config.loadControllerEnabled) return@withContext null
        val requestedDate = date.trim().ifEmpty { todayIsoDate() }
        val load: suspend () -> JSONObject? = {
            serverFirst(fetchServerHistoryJson(config, "load", "/api/history", mapOf("date" to requestedDate)), "samples") {
                fetchJsonWithAuth(
                    baseUrlRaw = config.loadControllerBaseUrl,
                    password = config.loadControllerPassword,
                    path = "/api/history",
                    query = mapOf("date" to requestedDate),
                )
            }
        }
        cachedJson("history", config.loadControllerBaseUrl, requestedDate, PeriodKind.DAY, currentTtlMs = 0L, load = load)
    }

    // Події зміни стану (бойлер/насос/мережа/сонце) з точністю до секунди:
    // {"date","now":сек_доби|null,"e":[[сек,біт,стан],...]}.
    suspend fun fetchLoadControllerTimeline(config: AppConfig, date: String = ""): JSONObject? = withContext(Dispatchers.IO) {
        if (!config.loadControllerEnabled) return@withContext null
        val trimmedDate = date.trim()
        val load: suspend () -> JSONObject? = {
            val q = if (trimmedDate.isEmpty()) emptyMap() else mapOf("date" to trimmedDate)
            serverFirst(fetchServerHistoryJson(config, "load", "/api/timeline", q), "e") {
                fetchJsonWithAuth(
                    baseUrlRaw = config.loadControllerBaseUrl,
                    password = config.loadControllerPassword,
                    path = "/api/timeline",
                    query = q,
                )
            }
        }
        // load_controller тримає лише 30 діб подій - на телефоні закриті доби лишаються назавжди.
        if (trimmedDate.isEmpty()) load() else cachedJson("timeline", config.loadControllerBaseUrl, trimmedDate, PeriodKind.DAY, currentTtlMs = 0L, load = load)
    }

    suspend fun fetchGarageDoorHistory(config: AppConfig): JSONObject? = withContext(Dispatchers.IO) {
        if (!config.garageEnabled) return@withContext null
        serverFirst(fetchServerHistoryJson(config, "garage", "/api/doorhistory"), "items") {
            fetchJsonWithAuth(
                baseUrlRaw = config.garageBaseUrl,
                password = config.garagePassword,
                path = "/api/doorhistory",
            )
        }
    }

    // Той самий формат/кеш, що й у load_controller (garage отримав файлову історію
    // 2026-11-20 - раніше все жило лише в RAM і губилось при перезавантаженні).
    suspend fun fetchGarageHistory(config: AppConfig, date: String = ""): JSONObject? = withContext(Dispatchers.IO) {
        if (!config.garageEnabled) return@withContext null
        val requestedDate = date.trim().ifEmpty { todayIsoDate() }
        val load: suspend () -> JSONObject? = {
            serverFirst(fetchServerHistoryJson(config, "garage", "/api/history", mapOf("date" to requestedDate)), "samples") {
                fetchJsonWithAuth(
                    baseUrlRaw = config.garageBaseUrl,
                    password = config.garagePassword,
                    path = "/api/history",
                    query = mapOf("date" to requestedDate),
                )
            }
        }
        cachedJson("history", config.garageBaseUrl, requestedDate, PeriodKind.DAY, currentTtlMs = 0L, load = load)
    }

    suspend fun fetchLoadControllerDailyLog(config: AppConfig, date: String): JSONObject? = withContext(Dispatchers.IO) {
        if (!config.loadControllerEnabled) return@withContext null
        val requestedDate = date.trim()
        if (requestedDate.isEmpty()) return@withContext null

        val raw = fetchTextWithAuth(
            baseUrlRaw = config.loadControllerBaseUrl,
            password = config.loadControllerPassword,
            path = "/api/log",
            query = mapOf("date" to requestedDate),
        ) ?: return@withContext null

        val items = JSONArray()
        raw.lineSequence().forEach { line ->
            val trimmed = line.trim()
            if (trimmed.isEmpty()) return@forEach

            val row = runCatching { JSONObject(trimmed) }.getOrNull() ?: return@forEach
            val message = row.optStringSafeAny("", "message", "msg")
            if (message.isEmpty()) return@forEach

            items.put(
                JSONObject().apply {
                    put("date", row.optStringSafeAny(requestedDate, "date"))
                    put("time", row.optStringSafeAny("--:--:--", "timestamp", "time"))
                    put("module", row.optStringSafeAny("unknown", "module"))
                    put("level", row.optStringSafeAny("INFO", "level"))
                    put("message", message)
                },
            )
        }

        JSONObject().apply {
            put("date", requestedDate)
            put("items", items)
            put("count", items.length())
        }
    }

    // fetchLoadControllerDailyLog() вище звертається до /api/log?date=, який
    // прошивка завжди повертає 405 (лише POST реально підтримується), і
    // парсить кожен рядок як JSON - хоча реальний формат простий текст
    // "HH:MM:SS [module] повідомлення" (appendLogLineImpl). Цей метод
    // натомість читає вже перевірений робочий /api/sd/file?name=log_DATE.log
    // (той самий файл, куди й garage пересилає свої логи).
    suspend fun fetchLoadControllerLogLines(config: AppConfig, date: String): List<String>? = withContext(Dispatchers.IO) {
        if (!config.loadControllerEnabled) return@withContext null
        val requestedDate = date.trim()
        if (requestedDate.isEmpty()) return@withContext null

        val payload = cachedJson("log", config.loadControllerBaseUrl, requestedDate, PeriodKind.DAY, currentTtlMs = 0L) {
            val q = mapOf("name" to "log_$requestedDate.log")
            val raw = fetchServerHistoryText(config, "load", "/api/sd/file", q)
                ?: fetchTextWithAuth(
                    baseUrlRaw = config.loadControllerBaseUrl,
                    password = config.loadControllerPassword,
                    path = "/api/sd/file",
                    query = q,
                )
            raw?.let {
                JSONObject().put(
                    "lines",
                    JSONArray(it.lineSequence().map { line -> line.trim() }.filter { line -> line.isNotEmpty() }.toList()),
                )
            }
        } ?: return@withContext null

        payload.optJSONArray("lines")?.let { arr -> List(arr.length()) { arr.optString(it) } }
    }

    suspend fun setInverterGridMode(config: AppConfig, mode: String): Boolean = withContext(Dispatchers.IO) {
        if (!config.inverterEnabled) return@withContext false
        viaMqtt(MqttHub.INVERTER, "mode", mode) { postMode(config.inverterBaseUrl, config.inverterPassword, "/api/mode", mode) }
    }

    suspend fun setInverterLoadMode(config: AppConfig, mode: String): Boolean = withContext(Dispatchers.IO) {
        if (!config.inverterEnabled) return@withContext false
        viaMqtt(MqttHub.INVERTER, "loadmode", mode) { postMode(config.inverterBaseUrl, config.inverterPassword, "/api/loadmode", mode) }
    }

    suspend fun setInverterLoadLock(config: AppConfig, lockMode: String): Boolean = withContext(Dispatchers.IO) {
        if (!config.inverterEnabled) return@withContext false
        viaMqtt(MqttHub.INVERTER, "loadlock", lockMode.uppercase()) {
            postForm(
                baseUrlRaw = config.inverterBaseUrl,
                password = config.inverterPassword,
                path = "/api/loadlock",
                formPairs = listOf("lock" to lockMode.uppercase()),
            )
        }
    }

    suspend fun setInverterLoadLogic(
        config: AppConfig,
        pvThresholdW: Double,
        shutdownDelaySec: Int,
        gridRestoreV: Double,
    ): Boolean = withContext(Dispatchers.IO) {
        if (!config.inverterEnabled) return@withContext false
        postForm(
            baseUrlRaw = config.inverterBaseUrl,
            password = config.inverterPassword,
            path = "/api/loadlogic",
            formPairs = listOf(
                "pv_threshold_w" to pvThresholdW.toString(),
                "shutdown_delay_sec" to shutdownDelaySec.toString(),
                "grid_restore_v" to gridRestoreV.toString(),
            ),
        )
    }

    suspend fun setBoiler1Mode(config: AppConfig, mode: String): Boolean = withContext(Dispatchers.IO) {
        if (!config.loadControllerEnabled) return@withContext false
        viaMqtt(MqttHub.LOAD, "mode", mode) { postMode(config.loadControllerBaseUrl, config.loadControllerPassword, "/api/mode", mode) }
    }

    suspend fun setBoiler1Lock(config: AppConfig, lockMode: String): Boolean = withContext(Dispatchers.IO) {
        if (!config.loadControllerEnabled) return@withContext false
        viaMqtt(MqttHub.LOAD, "boilerlock", lockMode.uppercase()) {
            postForm(
                baseUrlRaw = config.loadControllerBaseUrl,
                password = config.loadControllerPassword,
                path = "/api/boilerlock",
                formPairs = listOf("lock" to lockMode.uppercase()),
            )
        }
    }

    suspend fun setBoiler1Logic(
        config: AppConfig,
        pvThresholdW: Double,
        shutdownDelaySec: Int,
        peerActiveW: Double,
        gridRestoreV: Double,
    ): Boolean = withContext(Dispatchers.IO) {
        if (!config.loadControllerEnabled) return@withContext false
        postForm(
            baseUrlRaw = config.loadControllerBaseUrl,
            password = config.loadControllerPassword,
            path = "/api/boilerlogic",
            formPairs = listOf(
                "pv_threshold_w" to pvThresholdW.toString(),
                "shutdown_delay_sec" to shutdownDelaySec.toString(),
                "peer_active_w" to peerActiveW.toString(),
                "grid_restore_v" to gridRestoreV.toString(),
            ),
        )
    }

    suspend fun setBoiler1AutoWindow(
        config: AppConfig,
        enabled: Boolean,
        start: String,
        end: String,
    ): Boolean = withContext(Dispatchers.IO) {
        if (!config.loadControllerEnabled) return@withContext false
        postForm(
            baseUrlRaw = config.loadControllerBaseUrl,
            password = config.loadControllerPassword,
            path = "/api/boilerautowindow",
            formPairs = listOf(
                "enabled" to if (enabled) "1" else "0",
                "start" to start,
                "end" to end,
            ),
        )
    }

    suspend fun setPumpMode(config: AppConfig, mode: String): Boolean = withContext(Dispatchers.IO) {
        if (!config.loadControllerEnabled) return@withContext false
        viaMqtt(MqttHub.LOAD, "loadmode", mode) { postMode(config.loadControllerBaseUrl, config.loadControllerPassword, "/api/loadmode", mode) }
    }

    suspend fun setPumpLock(config: AppConfig, lockMode: String): Boolean = withContext(Dispatchers.IO) {
        if (!config.loadControllerEnabled) return@withContext false
        viaMqtt(MqttHub.LOAD, "pumplock", lockMode.uppercase()) {
            postForm(
                baseUrlRaw = config.loadControllerBaseUrl,
                password = config.loadControllerPassword,
                path = "/api/pumplock",
                formPairs = listOf("lock" to lockMode.uppercase()),
            )
        }
    }

    suspend fun setPumpLogic(
        config: AppConfig,
        pvThresholdW: Double,
        shutdownDelaySec: Int,
        gridRestoreV: Double,
    ): Boolean = withContext(Dispatchers.IO) {
        if (!config.loadControllerEnabled) return@withContext false
        postForm(
            baseUrlRaw = config.loadControllerBaseUrl,
            password = config.loadControllerPassword,
            path = "/api/pumplogic",
            formPairs = listOf(
                "pv_threshold_w" to pvThresholdW.toString(),
                "shutdown_delay_sec" to shutdownDelaySec.toString(),
                "grid_restore_v" to gridRestoreV.toString(),
            ),
        )
    }

    suspend fun setPumpAutoWindow(
        config: AppConfig,
        enabled: Boolean,
        start: String,
        end: String,
    ): Boolean = withContext(Dispatchers.IO) {
        if (!config.loadControllerEnabled) return@withContext false
        postForm(
            baseUrlRaw = config.loadControllerBaseUrl,
            password = config.loadControllerPassword,
            path = "/api/pumpautowindow",
            formPairs = listOf(
                "enabled" to if (enabled) "1" else "0",
                "start" to start,
                "end" to end,
            ),
        )
    }

    suspend fun setBoiler2Mode(config: AppConfig, mode: String): Boolean = withContext(Dispatchers.IO) {
        if (!config.garageEnabled) return@withContext false
        viaMqtt(MqttHub.GARAGE, "mode", mode) { postMode(config.garageBaseUrl, config.garagePassword, "/api/mode", mode) }
    }

    suspend fun setBoiler2Lock(config: AppConfig, lockMode: String): Boolean = withContext(Dispatchers.IO) {
        if (!config.garageEnabled) return@withContext false
        viaMqtt(MqttHub.GARAGE, "boilerlock", lockMode.uppercase()) {
            postForm(
                baseUrlRaw = config.garageBaseUrl,
                password = config.garagePassword,
                path = "/api/boilerlock",
                formPairs = listOf("lock" to lockMode.uppercase()),
            )
        }
    }

    suspend fun setBoiler2Logic(
        config: AppConfig,
        pvThresholdW: Double,
        shutdownDelaySec: Int,
        peerActiveW: Double,
        gridRestoreV: Double,
    ): Boolean = withContext(Dispatchers.IO) {
        if (!config.garageEnabled) return@withContext false
        postForm(
            baseUrlRaw = config.garageBaseUrl,
            password = config.garagePassword,
            path = "/api/boilerlogic",
            formPairs = listOf(
                "pv_threshold_w" to pvThresholdW.toString(),
                "shutdown_delay_sec" to shutdownDelaySec.toString(),
                "peer_active_w" to peerActiveW.toString(),
                "grid_restore_v" to gridRestoreV.toString(),
            ),
        )
    }

    suspend fun setBoiler2AutoWindow(
        config: AppConfig,
        enabled: Boolean,
        start: String,
        end: String,
    ): Boolean = withContext(Dispatchers.IO) {
        if (!config.garageEnabled) return@withContext false
        postForm(
            baseUrlRaw = config.garageBaseUrl,
            password = config.garagePassword,
            path = "/api/boilerautowindow",
            formPairs = listOf(
                "enabled" to if (enabled) "1" else "0",
                "start" to start,
                "end" to end,
            ),
        )
    }

    suspend fun triggerGate(
        config: AppConfig,
        source: String = "mobile_hub",
        reason: String = "mobile hub",
    ): Boolean = withContext(Dispatchers.IO) {
        if (!config.garageEnabled) return@withContext false
        viaMqtt(
            MqttHub.GARAGE, "door", null,
            extra = mapOf("source" to source, "reason" to reason),
            idempotent = false,
        ) {
            postForm(
                baseUrlRaw = config.garageBaseUrl,
                password = config.garagePassword,
                path = "/api/door",
                formPairs = listOf(
                    "action" to "pulse",
                    "source" to source,
                    "reason" to reason,
                ),
            )
        }
    }

    suspend fun toggleGarageLight(
        config: AppConfig,
        source: String = "mobile_hub",
        reason: String = "mobile hub",
    ): Boolean = withContext(Dispatchers.IO) {
        if (!config.garageEnabled) return@withContext false
        viaMqtt(
            MqttHub.GARAGE, "light", "TOGGLE",
            extra = mapOf("source" to source, "reason" to reason),
            idempotent = false,
        ) {
            postForm(
                baseUrlRaw = config.garageBaseUrl,
                password = config.garagePassword,
                path = "/api/light",
                formPairs = listOf(
                    "state" to "TOGGLE",
                    "source" to source,
                    "reason" to reason,
                ),
            )
        }
    }

    /**
     * Команда через MQTT (cmd -> ack, 5с), інакше - по HTTP напряму.
     * Брокер недоступний / модуль офлайн -> одразу HTTP. Ack з помилкою -> false.
     * Немає ack за 5с: для ідемпотентних (режим/фіксація) - повтор по HTTP;
     * для воріт/світла (імпульс/перемикання) - НІ, бо команда могла виконатись
     * і повтор розвернув би ворота. Тоді false: користувач побачить стан і вирішить сам.
     */
    private suspend fun viaMqtt(
        dev: String,
        cmd: String,
        value: String?,
        extra: Map<String, String> = emptyMap(),
        idempotent: Boolean = true,
        http: () -> Boolean,
    ): Boolean = when (val r = MqttHub.command(dev, cmd, value, extra)) {
        is MqttHub.CommandOutcome.Ok -> true
        is MqttHub.CommandOutcome.Failed -> false
        is MqttHub.CommandOutcome.Timeout -> if (idempotent) http() else false
        is MqttHub.CommandOutcome.NotConnected -> http()
    }

    private suspend fun fetchInverter(config: AppConfig): InverterStatus? = withContext(Dispatchers.IO) {
        val json = MqttHub.freshState(MqttHub.INVERTER)
            ?: fetchStatusJson(config.inverterBaseUrl, config.inverterPassword)
            ?: return@withContext null
        parseInverterStatus(json, System.currentTimeMillis())
    }

    private suspend fun fetchLoadController(config: AppConfig): LoadControllerStatus? = withContext(Dispatchers.IO) {
        val json = MqttHub.freshState(MqttHub.LOAD)
            ?: fetchStatusJson(config.loadControllerBaseUrl, config.loadControllerPassword)
            ?: return@withContext null
        withSirioPump(parseLoadControllerStatus(json, System.currentTimeMillis()))
    }

    // Струм і потужність насоса - з частотника Sirio (його state через MQTT), а не з
    // датчика струму load_controller: той міряє вхід частотника й "шумить". Sirio
    // напругу ще не віддає (регістр не розкрито) - тоді потужність за 230 В
    // (оцінка, як і на сервері). Немає свіжого стану Sirio - лишається вимір load.
    private fun withSirioPump(load: LoadControllerStatus): LoadControllerStatus {
        val s = MqttHub.freshState(MqttHub.SIRIO) ?: return load
        if (!s.has("motorOn") || !s.has("amp")) return load
        val motor = s.optInt("motorOn") == 1
        val amp = if (motor) s.optInt("amp") / 10.0 else 0.0
        val volt = s.optInt("volt").takeIf { it > 50 } ?: 230
        return load.copy(pumpCurrent = amp, pumpPower = amp * volt)
    }

    private suspend fun fetchGarage(config: AppConfig): GarageStatus? = withContext(Dispatchers.IO) {
        val json = MqttHub.freshState(MqttHub.GARAGE)
            ?: fetchStatusJson(config.garageBaseUrl, config.garagePassword)
            ?: return@withContext null
        parseGarageStatus(json, System.currentTimeMillis())
    }

    // Розгортає весь JSON у плаский список ключ->рядок, у порядку прошивки;
    // вкладені об'єкти (зараз лише load_logic) розгортаються на один рівень
    // як "батько.дитина" - для таблиці повних даних на "Схемі".
    private fun flattenJsonFields(json: JSONObject): List<Pair<String, String>> {
        val result = mutableListOf<Pair<String, String>>()
        val keys = json.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val value = json.get(key)
            if (value is JSONObject) {
                val nestedKeys = value.keys()
                while (nestedKeys.hasNext()) {
                    val nestedKey = nestedKeys.next()
                    result.add("$key.$nestedKey" to value.get(nestedKey).toString())
                }
            } else {
                result.add(key to (if (value == JSONObject.NULL) "—" else value.toString()))
            }
        }
        return result
    }

    private fun parseInverterStatus(json: JSONObject, observedAtMs: Long): InverterStatus {
        val rtcTime = json.optStringSafeAny("--:--:--", "rtc_time", "time")
        val rtcDate = json.optStringSafeAny("---", "rtc_date", "date")
        val bmeTemp = json.optNullableDouble("bme_temp")
        val bmeHum = json.optNullableDouble("bme_hum")
        val bmePress = json.optNullableDouble("bme_press")
        val bmeExtTemp = json.optNullableDouble("bme_ext_temp")
        val bmeExtHum = json.optNullableDouble("bme_ext_hum")
        val bmeExtPress = json.optNullableDouble("bme_ext_press")
        val gridPresent = if (json.has("grid_present")) {
            json.optBooleanSafe("grid_present")
        } else {
            json.optDoubleSafeAny("gridVolt") >= 170.0
        }

        return InverterStatus(
            pvW = json.optDoubleSafeAny("pv"),
            gridW = json.optDoubleSafeAny("ac_in", "grid"),
            loadW = json.optDoubleSafeAny("ac_out", "load"),
            lineVoltage = json.optDoubleSafeAny("gridVolt"),
            pvVoltage = json.optDoubleSafeAny("pvVolt"),
            batteryVoltage = json.optDoubleSafeAny("batVolt"),
            gridFrequency = json.optDoubleSafeAny("gridFreq"),
            outputVoltage = json.optDoubleSafeAny("outputVolt"),
            outputFrequency = json.optDoubleSafeAny("outputFreq"),
            inverterTemp = json.optDoubleSafeAny("inverterTemp"),
            dailyPv = json.optDoubleSafeAny("dailyPV", "daily_pv"),
            dailyHome = json.optDoubleSafeAny("dailyHome", "daily_home"),
            dailyGrid = json.optDoubleSafeAny("dailyGrid", "daily_grid"),
            lastUpdate = json.optStringSafeAny(rtcTime, "last_update", "time"),
            loadLock = json.optStringSafeAny("NONE", "load_lock"),
            loadOverloadActive = json.optBooleanSafe("load_overload_active"),
            loadBatteryProtectActive = json.optBooleanSafe("load_battery_protect_active"),
            batterySoc = json.optDoubleSafeAny("battery"),
            batteryPower = json.optDoubleSafeAny("battery_power"),
            mode = json.optStringSafeAny("---", "mode"),
            modeReason = json.optStringSafeAny("manual", "mode_reason"),
            loadMode = json.optStringSafeAny("---", "load_mode"),
            loadModeReason = json.optStringSafeAny("manual", "load_mode_reason"),
            loadLogic = parseInverterLoadLogic(json),
            gridRelayOn = json.optBooleanSafe("pin34_state"),
            gridPresent = gridPresent,
            gridRelayReason = json.optStringSafeAny("manual", "pin34_reason"),
            loadRelayOn = json.optBooleanSafe("pinLoad_state"),
            loadRelayReason = json.optStringSafeAny("manual", "pinLoad_reason"),
            outputPriorityAuto = json.optBooleanSafe("output_priority_auto"),
            outputPriorityAutoEtaSec = json.optNullableInt("output_priority_auto_eta_sec"),
            wifiStrength = json.optDoubleSafeAny("wifi_strength"),
            uptimeSec = json.optLongSafeAny("uptime"),
            rtcTime = rtcTime,
            rtcDate = rtcDate,
            updatedAtMs = observedAtMs,
            bmeAvailable = json.optBooleanSafe("bme_available") || bmeTemp != null || bmeHum != null || bmePress != null,
            bmeTemp = bmeTemp,
            bmeHum = bmeHum,
            bmePress = bmePress,
            bmeExtAvailable = json.optBooleanSafe("bme_ext_available") || bmeExtTemp != null || bmeExtHum != null || bmeExtPress != null,
            bmeExtTemp = bmeExtTemp,
            bmeExtHum = bmeExtHum,
            bmeExtPress = bmeExtPress,
            raw = flattenJsonFields(json),
            qpigsRaw = json.optString("inverter_raw", ""),
            invMode = json.optString("inverter_mode", ""),
            bmsLink = json.optString("bms_link", "").takeIf { it.isNotEmpty() }?.let { st ->
                BmsLinkInfo(
                    state = st,
                    batType = json.optNullableInt("bms_bat_type"),
                    socVoltAgo = json.optNullableDouble("bms_soc_volt_ago")?.toLong(),
                    socBmsAgo = json.optNullableDouble("bms_soc_bms_ago")?.toLong(),
                    flowAgo = json.optNullableDouble("bms_flow_ago")?.toLong(),
                    blockedSec = json.optNullableDouble("bms_blocked_sec")?.toLong(),
                )
            },
        )
    }

    private fun parseLoadControllerStatus(json: JSONObject, observedAtMs: Long): LoadControllerStatus {
        val rtcTime = json.optStringSafeAny("--:--:--", "rtc_time", "time")
        val rtcDate = json.optStringSafeAny("---", "rtc_date", "date")
        val bmeTemp = json.optNullableDouble("bme_temp")
        val bmeHum = json.optNullableDouble("bme_hum")
        val bmePress = json.optNullableDouble("bme_press")
        // Нижче порога потужність насоса - шум датчика струму: прирівнюємо до
        // нуля (разом зі струмом), щоб картка/схема/віджет не показували "привид".
        val pumpPowerRaw = json.optDoubleSafeAny("pump_power")
        val pumpBelowFloor = pumpPowerRaw < PUMP_POWER_NOISE_FLOOR_W

        return LoadControllerStatus(
            boiler1Mode = json.optStringSafeAny("---", "mode"),
            boiler1ModeReason = json.optStringSafeAny("manual", "boiler_mode_reason"),
            boiler1On = json.optBooleanSafe("boiler_on"),
            boiler1StateReason = json.optStringSafeAny("manual", "boiler_state_reason"),
            pumpMode = json.optStringSafeAny("---", "load_mode"),
            pumpModeReason = json.optStringSafeAny("manual", "pump_mode_reason"),
            pumpOn = json.optBooleanSafe("pump_on"),
            pumpStateReason = json.optStringSafeAny("manual", "pump_state_reason"),
            boilerLock = json.optStringSafeAny("NONE", "boiler_lock"),
            pumpLock = json.optStringSafeAny("NONE", "pump_lock"),
            overloadActive = json.optBooleanSafe("overload_active"),
            batteryProtectActive = json.optBooleanSafe("battery_protect_active"),
            boilerRestartEtaSec = json.optNullableInt("boiler_restart_eta_sec"),
            boilerLogic = parseBoilerLogic(json),
            pumpLogic = parsePumpLogic(json),
            boiler1AutoWindowEnabled = json.optBooleanSafe("boiler_auto_window_enabled"),
            boiler1AutoWindowStart = json.optStringSafeAny("00:00", "boiler_auto_window_start"),
            boiler1AutoWindowEnd = json.optStringSafeAny("00:00", "boiler_auto_window_end"),
            boiler1AutoWindowActive = if (json.has("boiler_auto_window_active")) {
                json.optBooleanSafe("boiler_auto_window_active")
            } else {
                true
            },
            pumpAutoWindowEnabled = json.optBooleanSafe("pump_auto_window_enabled"),
            pumpAutoWindowStart = json.optStringSafeAny("00:00", "pump_auto_window_start"),
            pumpAutoWindowEnd = json.optStringSafeAny("00:00", "pump_auto_window_end"),
            pumpAutoWindowActive = if (json.has("pump_auto_window_active")) {
                json.optBooleanSafe("pump_auto_window_active")
            } else {
                true
            },
            boilerCurrent = json.optDoubleSafeAny("boiler_current"),
            boilerPower = json.optDoubleSafeAny("boiler_power"),
            dailyBoiler = json.optDoubleSafeAny("daily_boiler"),
            pumpCurrent = if (pumpBelowFloor) 0.0 else json.optDoubleSafeAny("pump_current"),
            pumpPower = if (pumpBelowFloor) 0.0 else pumpPowerRaw,
            dailyPump = json.optDoubleSafeAny("daily_pump"),
            lineVoltage = json.optDoubleSafeAny("gridVolt"),
            pvW = json.optDoubleSafeAny("pv"),
            gridW = json.optDoubleSafeAny("ac_in", "grid"),
            loadW = json.optDoubleSafeAny("ac_out", "load"),
            batterySoc = json.optDoubleSafeAny("battery"),
            batteryPower = json.optDoubleSafeAny("battery_power"),
            wifiStrength = json.optDoubleSafeAny("wifi_strength"),
            uptimeSec = json.optLongSafeAny("uptime"),
            rtcTime = rtcTime,
            rtcDate = rtcDate,
            updatedAtMs = observedAtMs,
            bmeAvailable = json.optBooleanSafe("bme_available") || bmeTemp != null || bmeHum != null || bmePress != null,
            bmeTemp = bmeTemp,
            bmeHum = bmeHum,
            bmePress = bmePress,
        )
    }

    private fun parseGarageStatus(json: JSONObject, observedAtMs: Long): GarageStatus {
        val rtcTime = json.optStringSafeAny("--:--:--", "rtc_time", "time")
        val rtcDate = json.optStringSafeAny("---", "rtc_date", "date")
        val bmeTemp = json.optNullableDouble("bme_temp")
        val bmeHum = json.optNullableDouble("bme_hum")
        val bmePress = json.optNullableDouble("bme_press")

        return GarageStatus(
            boiler2Mode = json.optStringSafeAny("---", "mode", "boiler_mode"),
            boiler2ModeReason = json.optStringSafeAny("manual", "boiler_mode_reason", "mode_reason"),
            boiler2On = json.optBooleanSafe("boiler_on"),
            boiler2StateReason = json.optStringSafeAny("manual", "boiler_state_reason"),
            boilerLock = json.optStringSafeAny("NONE", "boiler_lock"),
            overloadActive = json.optBooleanSafe("overload_active"),
            batteryProtectActive = json.optBooleanSafe("battery_protect_active"),
            boilerRestartEtaSec = json.optNullableInt("boiler_restart_eta_sec"),
            boilerLogic = parseBoilerLogic(json),
            boiler2AutoWindowEnabled = json.optBooleanSafe("boiler_auto_window_enabled"),
            boiler2AutoWindowStart = json.optStringSafeAny("00:00", "boiler_auto_window_start"),
            boiler2AutoWindowEnd = json.optStringSafeAny("00:00", "boiler_auto_window_end"),
            boiler2AutoWindowActive = if (json.has("boiler_auto_window_active")) {
                json.optBooleanSafe("boiler_auto_window_active")
            } else {
                true
            },
            boilerCurrent = json.optDoubleSafeAny("boiler_current"),
            boilerPower = json.optDoubleSafeAny("boiler_power"),
            dailyBoiler = json.optDoubleSafeAny("daily_boiler"),
            gateState = json.optStringSafeAny("unknown", "door_state", "door"),
            gateReason = json.optStringSafeAny("manual", "door_reason"),
            gateSource = json.optStringSafeAny("remote", "door_source", "door_initiator"),
            gateOpenPin = json.optInt("door_open_pin", -1),
            gateClosedPin = json.optInt("door_closed_pin", -1),
            garageLightOn = json.optBooleanSafe("garage_light_on"),
            garageLightReason = json.optStringSafeAny("manual", "garage_light_reason"),
            garageLightAutoOffInSec = json.optInt("garage_light_auto_off_in_sec", -1),
            lineVoltage = json.optDoubleSafeAny("gridVolt"),
            pvW = json.optDoubleSafeAny("pv"),
            gridW = json.optDoubleSafeAny("ac_in", "grid"),
            loadW = json.optDoubleSafeAny("ac_out", "load"),
            batterySoc = json.optDoubleSafeAny("battery"),
            batteryPower = json.optDoubleSafeAny("battery_power"),
            wifiStrength = json.optDoubleSafeAny("wifi_strength"),
            uptimeSec = json.optLongSafeAny("uptime"),
            rtcTime = rtcTime,
            rtcDate = rtcDate,
            updatedAtMs = observedAtMs,
            bmeAvailable = json.optBooleanSafe("bme_available") || bmeTemp != null || bmeHum != null || bmePress != null,
            bmeTemp = bmeTemp,
            bmeHum = bmeHum,
            bmePress = bmePress,
        )
    }

    private fun parseInverterLoadLogic(json: JSONObject): InverterLoadLogicConfig {
        val nested = json.optJSONObject("load_logic")
        return InverterLoadLogicConfig(
            pvThresholdW = nested?.optDoubleSafeAny("pv_threshold_w") ?: 100.0,
            shutdownDelaySec = nested?.optInt("shutdown_delay_sec", 120) ?: 120,
            gridRestoreV = nested?.optDoubleSafeAny("grid_restore_v") ?: 180.0,
            overloadOffW = nested?.optDoubleSafeAny("overload_off_w") ?: 5000.0,
            overloadResumeW = nested?.optDoubleSafeAny("overload_resume_w") ?: 1500.0,
            batteryDischargeOffW = nested?.optDoubleSafeAny("battery_discharge_off_w") ?: -3500.0,
            batteryDischargeResumeW = nested?.optDoubleSafeAny("battery_discharge_resume_w") ?: -3000.0,
        )
    }

    private fun parseBoilerLogic(json: JSONObject): BoilerLogicConfig {
        val nested = json.optJSONObject("boiler_logic")
        return BoilerLogicConfig(
            pvThresholdW = nested?.optDoubleSafeAny("pv_threshold_w") ?: 100.0,
            shutdownDelaySec = nested?.optInt("shutdown_delay_sec", 120) ?: 120,
            peerActiveW = nested?.optDoubleSafeAny("peer_active_w") ?: 500.0,
            gridRestoreV = nested?.optDoubleSafeAny("grid_restore_v") ?: 180.0,
            overloadOffW = nested?.optDoubleSafeAny("overload_off_w") ?: 5000.0,
            overloadResumeW = nested?.optDoubleSafeAny("overload_resume_w") ?: 1500.0,
            batteryDischargeOffW = nested?.optDoubleSafeAny("battery_discharge_off_w") ?: -3500.0,
            batteryDischargeResumeW = nested?.optDoubleSafeAny("battery_discharge_resume_w") ?: -3000.0,
        )
    }

    private fun parsePumpLogic(json: JSONObject): PumpLogicConfig {
        val nested = json.optJSONObject("pump_logic")
        return PumpLogicConfig(
            pvThresholdW = nested?.optDoubleSafeAny("pv_threshold_w") ?: 100.0,
            shutdownDelaySec = nested?.optInt("shutdown_delay_sec", 120) ?: 120,
            gridRestoreV = nested?.optDoubleSafeAny("grid_restore_v") ?: 180.0,
        )
    }

    private fun fetchStatusJson(baseUrlRaw: String, password: String): JSONObject? {
        val baseUrl = normalizeBaseUrl(baseUrlRaw)
        if (baseUrl.isEmpty()) return null

        val url = buildUrl(baseUrl, "/api/status", emptyMap()) ?: return null
        val firstAttempt = fetchJsonResult(url, statusClient)
        firstAttempt.json?.let { return it }

        // For polling, skip auth retries after timeout/no-response: modules are polled in
        // parallel, so one dead controller only delays its own card, not the others.
        if (!firstAttempt.isUnauthorized || password.isBlank()) return null

        authenticate(baseUrl, password, statusClient)
        return fetchJsonResult(url, statusClient).json
    }

    private fun fetchJsonWithAuth(
        baseUrlRaw: String,
        password: String,
        path: String,
        query: Map<String, String> = emptyMap(),
    ): JSONObject? {
        val baseUrl = normalizeBaseUrl(baseUrlRaw)
        if (baseUrl.isEmpty()) return null

        if (path != TIME_SYNC_BROWSER_PATH && shouldSyncControllerTime(baseUrl)) {
            runCatching { syncControllerTimeWithAuth(baseUrl, password) }
        }

        val url = buildUrl(baseUrl, path, query) ?: return null

        // First try without auth: works for open endpoints and active sessions.
        fetchJson(url)?.let { return it }

        if (password.isBlank()) return null

        // Retry with auth because some modules require fresh /api/auth per client session.
        repeat(2) {
            authenticate(baseUrl, password)
            fetchJson(url)?.let { return it }
        }

        return null
    }

    private fun fetchTextWithAuth(
        baseUrlRaw: String,
        password: String,
        path: String,
        query: Map<String, String> = emptyMap(),
    ): String? {
        val baseUrl = normalizeBaseUrl(baseUrlRaw)
        if (baseUrl.isEmpty()) return null

        if (path != TIME_SYNC_BROWSER_PATH && shouldSyncControllerTime(baseUrl)) {
            runCatching { syncControllerTimeWithAuth(baseUrl, password) }
        }

        val url = buildUrl(baseUrl, path, query) ?: return null

        val firstAttempt = fetchTextResult(url, client)
        firstAttempt.text?.let { return it }

        if (!firstAttempt.isUnauthorized || password.isBlank()) return null

        repeat(2) {
            authenticate(baseUrl, password)
            val retry = fetchTextResult(url, client)
            retry.text?.let { return it }
            if (!retry.isUnauthorized) return null
        }

        return null
    }

    private fun postMode(baseUrlRaw: String, password: String, path: String, mode: String): Boolean {
        return postForm(
            baseUrlRaw = baseUrlRaw,
            password = password,
            path = path,
            formPairs = listOf("mode" to mode),
        )
    }

    private fun postForm(
        baseUrlRaw: String,
        password: String,
        path: String,
        formPairs: List<Pair<String, String>>,
        syncTimeFirst: Boolean = true,
    ): Boolean {
        val baseUrl = normalizeBaseUrl(baseUrlRaw)
        if (baseUrl.isEmpty()) return false

        if (syncTimeFirst && path != TIME_SYNC_BROWSER_PATH && shouldSyncControllerTime(baseUrl)) {
            runCatching { syncControllerTimeWithAuth(baseUrl, password) }
        }

        val url = "$baseUrl$path".toHttpUrlOrNull() ?: return false

        fun postOnce(): Boolean {
            val formBuilder = FormBody.Builder()
            formPairs.forEach { (key, value) -> formBuilder.add(key, value) }
            val req = Request.Builder()
                .url(url)
                .post(formBuilder.build())
                .build()
            return runCatching {
                client.newCall(req).execute().use { it.isSuccessful }
            }.getOrDefault(false)
        }

        // First attempt without forcing auth: works for active sessions.
        if (postOnce()) return true

        if (password.isBlank()) return false

        repeat(2) {
            authenticate(baseUrl, password)
            if (postOnce()) return true
        }

        return false
    }

    private fun syncControllerTimeWithAuth(baseUrl: String, password: String) {
        val calendar = Calendar.getInstance()
        val formPairs = listOf(
            "year" to calendar.get(Calendar.YEAR).toString(),
            "month" to (calendar.get(Calendar.MONTH) + 1).toString(),
            "day" to calendar.get(Calendar.DAY_OF_MONTH).toString(),
            "hour" to calendar.get(Calendar.HOUR_OF_DAY).toString(),
            "minute" to calendar.get(Calendar.MINUTE).toString(),
            "second" to calendar.get(Calendar.SECOND).toString(),
        )

        postForm(
            baseUrlRaw = baseUrl,
            password = password,
            path = TIME_SYNC_BROWSER_PATH,
            formPairs = formPairs,
            syncTimeFirst = false,
        )
    }

    private fun normalizeBaseUrl(value: String): String {
        val trimmed = value.trim().trimEnd('/')
        if (trimmed.isEmpty()) return ""
        return if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
            trimmed
        } else {
            "http://$trimmed"
        }
    }

    private fun shouldSyncControllerTime(baseUrl: String): Boolean {
        val now = System.currentTimeMillis()
        synchronized(controllerTimeSyncLock) {
            val lastSyncedAt = controllerTimeSyncAtMs[baseUrl] ?: 0L
            if (now - lastSyncedAt < CONTROLLER_TIME_SYNC_THROTTLE_MS) {
                return false
            }
            controllerTimeSyncAtMs[baseUrl] = now
            return true
        }
    }

    private fun buildUrl(
        baseUrl: String,
        path: String,
        query: Map<String, String>,
    ): HttpUrl? {
        val urlBuilder = "$baseUrl$path".toHttpUrlOrNull()?.newBuilder() ?: return null
        query.forEach { (key, value) ->
            if (value.isNotBlank()) {
                urlBuilder.addQueryParameter(key, value)
            }
        }
        return urlBuilder.build()
    }

    private fun fetchJson(url: HttpUrl): JSONObject? {
        return fetchJsonResult(url, client).json
    }

    private fun fetchTextResult(url: HttpUrl, httpClient: OkHttpClient): TextFetchResult {
        val req = Request.Builder()
            .url(url)
            .get()
            .build()
        return runCatching {
            httpClient.newCall(req).execute().use { response ->
                if (!response.isSuccessful) {
                    return@use TextFetchResult(httpCode = response.code)
                }
                val body = response.body?.string() ?: ""
                TextFetchResult(text = body, httpCode = response.code)
            }
        }.getOrElse { TextFetchResult() }
    }

    private fun fetchJsonResult(url: HttpUrl, httpClient: OkHttpClient): JsonFetchResult {
        val req = Request.Builder()
            .url(url)
            .get()
            .build()
        return runCatching {
            httpClient.newCall(req).execute().use { response ->
                if (!response.isSuccessful) {
                    return@use JsonFetchResult(httpCode = response.code)
                }
                val body = response.body?.string()
                val json = body?.let { raw -> runCatching { JSONObject(raw) }.getOrNull() }
                JsonFetchResult(json = json, httpCode = response.code)
            }
        }.getOrElse { JsonFetchResult() }
    }

    private fun authenticate(baseUrl: String, password: String, httpClient: OkHttpClient = client) {
        if (password.isBlank()) return
        val authReq = Request.Builder()
            .url("$baseUrl/api/auth")
            .post(
                FormBody.Builder()
                    .add("pass", password)
                    .build(),
            )
            .build()
        runCatching {
            httpClient.newCall(authReq).execute().close()
        }
    }
}

private data class JsonFetchResult(
    val json: JSONObject? = null,
    val httpCode: Int? = null,
) {
    val isUnauthorized: Boolean
        get() = httpCode == 401 || httpCode == 403
}

private data class TextFetchResult(
    val text: String? = null,
    val httpCode: Int? = null,
) {
    val isUnauthorized: Boolean
        get() = httpCode == 401 || httpCode == 403
}

private fun JSONObject.optStringSafe(key: String, fallback: String): String {
    val raw = opt(key)
    if (raw == null || raw == JSONObject.NULL) return fallback
    val value = raw.toString().trim()
    return if (value.isEmpty()) fallback else value
}

private fun JSONObject.optNullableDouble(key: String): Double? {
    val raw = opt(key)
    if (raw == null || raw == JSONObject.NULL) return null
    return when (raw) {
        is Number -> raw.toDouble()
        is String -> raw.toDoubleOrNull()
        else -> null
    }
}

private fun JSONObject.optDoubleSafe(key: String): Double {
    return optNullableDouble(key) ?: 0.0
}

private fun JSONObject.optNullableInt(key: String): Int? {
    val raw = opt(key)
    if (raw == null || raw == JSONObject.NULL) return null
    return when (raw) {
        is Number -> raw.toInt()
        is String -> raw.toIntOrNull()
        else -> null
    }
}

private fun JSONObject.optBooleanSafe(key: String): Boolean {
    val raw = opt(key) ?: return false
    return when (raw) {
        is Boolean -> raw
        is Number -> raw.toInt() != 0
        is String -> {
            val normalized = raw.trim().lowercase()
            normalized == "true" || normalized == "1" || normalized == "on" || normalized == "yes"
        }
        else -> false
    }
}

private fun JSONObject.optDoubleSafeAny(vararg keys: String): Double {
    keys.forEach { key ->
        val value = optNullableDouble(key)
        if (value != null) return value
    }
    return 0.0
}

private fun JSONObject.optLongSafeAny(vararg keys: String): Long {
    keys.forEach { key ->
        if (!has(key) || isNull(key)) return@forEach
        val raw = opt(key) ?: return@forEach
        val value = when (raw) {
            is Number -> raw.toLong()
            is String -> raw.trim().toLongOrNull()
            else -> null
        }
        if (value != null) return value
    }
    return 0L
}

private fun JSONObject.optStringSafeAny(fallback: String, vararg keys: String): String {
    keys.forEach { key ->
        val raw = opt(key)
        if (raw == null || raw == JSONObject.NULL) return@forEach
        val value = raw.toString().trim()
        if (value.isNotEmpty()) return value
    }
    return fallback
}

private const val PUMP_POWER_NOISE_FLOOR_W = 100.0
// Поточний місяць/рік у кеші вважаємо свіжим 2 хв (модуль рахує їх 8-20 с).
private const val CURRENT_PERIOD_TTL_MS = 2 * 60_000L
// Період "закритий", коли дані зняті не раніше ніж через пів години після його кінця.
private const val CLOSED_PERIOD_GRACE_MS = 30 * 60_000L
private const val TIME_SYNC_BROWSER_PATH = "/api/time/syncbrowser"

// 5с: при лагах ZeroTier (втрата пакетів + повтор TCP) 2с було замало, і модулі "блимали".
private const val CONTROLLER_STATUS_TIMEOUT_MS = 5_000L
private const val CONTROLLER_TIME_SYNC_THROTTLE_MS = 60_000L

