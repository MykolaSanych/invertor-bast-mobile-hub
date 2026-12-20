package com.chapay.homehub.compose.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

private const val PREFS = "sirio_event_log"
private const val KEY_EVENTS = "events"
private const val MAX_EVENTS = 600

/** Категорія події журналу (для фільтра). */
enum class SirioLogCat { ALARM, RUN, MODE, SETTINGS, LINK }

data class SirioLogEvent(
    val tsMs: Long,
    val text: String,
    val bad: Boolean,
    val cat: SirioLogCat = SirioLogCat.SETTINGS,
    /** Код аварії E0..E13 (для фільтра за помилкою), або null. */
    val code: Int? = null,
)

/** Категорія для старих записів без поля "cat" - за текстом. */
internal fun guessSirioCat(text: String, bad: Boolean): SirioLogCat = when {
    text.startsWith("Аварі") -> SirioLogCat.ALARM
    text.startsWith("Пуск двигуна") || text.startsWith("Зупинка двигуна") -> SirioLogCat.RUN
    text.contains("standby", ignoreCase = true) || text.startsWith("Частотник") -> SirioLogCat.MODE
    text.startsWith("Модуль") -> SirioLogCat.LINK
    bad -> SirioLogCat.ALARM
    else -> SirioLogCat.SETTINGS
}

private val ERR_CODE_RE = Regex("""\bE(\d{1,2})\b""")

/**
 * Клієнтський журнал подій насоса Sirio (пуск/стоп, поява/зняття аварії, зміна
 * уставки) - сам пристрій не віддає журнал із часовими метками (лише
 * лічильники e0..e13), тож, як і в рідній веб-морді Sirio, журнал веде сам
 * клієнт. Спільний для екрана (показує список) і фонової служби
 * (дописує події навіть коли екран не відкритий).
 */
object SirioEventLogStore {
    @Synchronized
    fun add(context: Context, text: String, bad: Boolean = false, cat: SirioLogCat? = null, code: Int? = null) {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val events = readAll(p).toMutableList()
        events.add(0, SirioLogEvent(System.currentTimeMillis(), text, bad, cat ?: guessSirioCat(text, bad), code))
        while (events.size > MAX_EVENTS) events.removeAt(events.size - 1)
        writeAll(p, events)
    }

    fun recent(context: Context): List<SirioLogEvent> =
        readAll(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE))

    private fun readAll(p: android.content.SharedPreferences): List<SirioLogEvent> {
        val raw = p.getString(KEY_EVENTS, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val text = o.optString("text")
                val bad = o.optBoolean("bad", false)
                val cat = o.optString("cat").takeIf { it.isNotEmpty() }
                    ?.let { c -> runCatching { SirioLogCat.valueOf(c) }.getOrNull() } ?: guessSirioCat(text, bad)
                val code = if (o.has("code")) o.optInt("code") else
                    if (cat == SirioLogCat.ALARM) ERR_CODE_RE.find(text)?.groupValues?.get(1)?.toIntOrNull() else null
                SirioLogEvent(o.optLong("t"), text, bad, cat, code)
            }
        }.getOrDefault(emptyList())
    }

    private fun writeAll(p: android.content.SharedPreferences, events: List<SirioLogEvent>) {
        val arr = JSONArray()
        events.forEach { e ->
            val o = JSONObject().put("t", e.tsMs).put("text", e.text).put("bad", e.bad).put("cat", e.cat.name)
            e.code?.let { o.put("code", it) }
            arr.put(o)
        }
        p.edit().putString(KEY_EVENTS, arr.toString()).apply()
    }
}
