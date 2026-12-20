package com.chapay.homehub.compose.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject
import java.util.Calendar

/**
 * Налаштування камери, що живуть у застосунку (не в самій камері):
 * орієнтація картинки, сповіщення про рух (вікно часу, пауза, тип) і автозапис.
 */
data class CameraPrefs(
    /** Поворот картинки 0/90/180/270 (і у файлі запису - через orientation hint). */
    val rotation: Int = 0,
    /** Дзеркально (лише на екрані). */
    val mirror: Boolean = false,
    val motionAlerts: Boolean = true,
    /** Вікно сповіщень: з..до (год). Однакові - цілодобово. */
    val alertFromHour: Int = 0,
    val alertToHour: Int = 0,
    /** Не частіше одного сповіщення на N хв для цієї камери. */
    val cooldownMin: Int = 5,
    /** Лише «людина/авто» (якщо камера їх розрізняє), а не будь-який рух. */
    val humanOnly: Boolean = false,
    /** Автозапис кліпу на телефон при тривозі (секунд; 0 - вимкнено). */
    val autoRecordSec: Int = 0,
) {
    val allDay: Boolean get() = alertFromHour == alertToHour

    fun inWindow(cal: Calendar = Calendar.getInstance()): Boolean {
        if (allDay) return true
        val h = cal.get(Calendar.HOUR_OF_DAY)
        return if (alertFromHour < alertToHour) h in alertFromHour until alertToHour
        else h >= alertFromHour || h < alertToHour
    }

    fun toJson(): JSONObject = JSONObject()
        .put("rotation", rotation).put("mirror", mirror)
        .put("motionAlerts", motionAlerts).put("from", alertFromHour).put("to", alertToHour)
        .put("cooldown", cooldownMin).put("humanOnly", humanOnly).put("autoRec", autoRecordSec)

    companion object {
        fun fromJson(o: JSONObject?): CameraPrefs {
            if (o == null) return CameraPrefs()
            return CameraPrefs(
                rotation = o.optInt("rotation", 0).let { r -> listOf(0, 90, 180, 270).firstOrNull { it == r } ?: 0 },
                mirror = o.optBoolean("mirror", false),
                motionAlerts = o.optBoolean("motionAlerts", true),
                alertFromHour = o.optInt("from", 0).coerceIn(0, 23),
                alertToHour = o.optInt("to", 0).coerceIn(0, 23),
                cooldownMin = o.optInt("cooldown", 5).coerceIn(0, 120),
                humanOnly = o.optBoolean("humanOnly", false),
                autoRecordSec = o.optInt("autoRec", 0).coerceIn(0, 600),
            )
        }
    }
}

object CameraPrefsStore {
    private const val PREFS = "camera_prefs"
    private val _all = MutableStateFlow<Map<String, CameraPrefs>>(emptyMap())
    val all: StateFlow<Map<String, CameraPrefs>> = _all
    @Volatile private var loaded = false

    fun load(context: Context): Map<String, CameraPrefs> {
        if (!loaded) synchronized(this) {
            if (!loaded) {
                val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                _all.value = p.all.mapNotNull { (k, v) ->
                    (v as? String)?.let { k to CameraPrefs.fromJson(runCatching { JSONObject(it) }.getOrNull()) }
                }.toMap()
                loaded = true
            }
        }
        return _all.value
    }

    fun get(context: Context, camId: String): CameraPrefs = load(context)[camId] ?: CameraPrefs()

    fun set(context: Context, camId: String, prefs: CameraPrefs) {
        load(context)
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(camId, prefs.toJson().toString()).apply()
        _all.value = _all.value + (camId to prefs)
    }
}
