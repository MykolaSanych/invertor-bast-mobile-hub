package com.chapay.homehub.compose.service

/**
 * Що вимовляти для кожної події. Фрази тут - ПОВНИЙ перелік: для кожної
 * заздалегідь записано нейронний голос (assets/voice/<голос>/<sha1>.mp3, генератор
 * android/tools/gen_voice.py бере рядки між маркерами VOICE-BEGIN/VOICE-END саме
 * з цього файлу). Тому всередині маркерів - лише готові літерали, без підстановок:
 * фраза, якої немає серед записів, однаково прозвучить, але системним TTS.
 */
object VoicePhrases {
    // VOICE-BEGIN
    const val PV_ON = "Сонце. З'явилась генерація."
    const val PV_OFF = "Сонце. Генерація зникла."
    const val GRID_RELAY_ON = "Реле мережі увімкнено."
    const val GRID_RELAY_OFF = "Реле мережі вимкнено."
    const val GRID_PRESENT = "Напруга мережі з'явилась."
    const val GRID_ABSENT = "Увага! Напруга мережі зникла."
    const val GATE_OPEN = "Ворота відчинено."
    const val GATE_CLOSED = "Ворота зачинено."
    const val GATE_UNKNOWN = "Стан воріт невідомий."
    const val INV_OFFLINE = "Увага! Інвертор не відповідає."
    const val LOAD_OFFLINE = "Увага! Контролер навантаження не відповідає."
    const val GARAGE_OFFLINE = "Увага! Модуль гаража не відповідає."
    const val SIRIO_OFFLINE = "Увага! Насос Сіріо не відповідає."
    const val SIRIO_ONLINE = "Зв'язок із насосом відновлено."
    const val SIRIO_START = "Насос запущено."
    const val SIRIO_STOP = "Насос зупинено."
    const val SIRIO_STANDBY = "Частотник у режимі очікування."
    const val SIRIO_RUN = "Частотник у роботі."
    const val SIRIO_RECOVER = "Аварію насоса знято."
    const val SIRIO_ALARM_UNKNOWN = "Увага! Аварія насоса."
    const val TEST = "Перевірка голосу. Так звучатимуть сповіщення будинку."

    private val MODE = mapOf(
        "grid" to mapOf(
            "AUTO" to "Мережа: автоматичний режим.",
            "ON" to "Мережа: режим увімкнено.",
            "OFF" to "Мережа: режим вимкнено.",
        ),
        "load" to mapOf(
            "AUTO" to "Навантаження: автоматичний режим.",
            "ON" to "Навантаження: режим увімкнено.",
            "OFF" to "Навантаження: режим вимкнено.",
        ),
        "boiler1" to mapOf(
            "AUTO" to "Бойлер один: автоматичний режим.",
            "ON" to "Бойлер один: режим увімкнено.",
            "OFF" to "Бойлер один: режим вимкнено.",
        ),
        "pump" to mapOf(
            "AUTO" to "Насос: автоматичний режим.",
            "ON" to "Насос: режим увімкнено.",
            "OFF" to "Насос: режим вимкнено.",
        ),
        "boiler2" to mapOf(
            "AUTO" to "Бойлер два: автоматичний режим.",
            "ON" to "Бойлер два: режим увімкнено.",
            "OFF" to "Бойлер два: режим вимкнено.",
        ),
    )

    private val PROTECT = mapOf(
        "load" to ("Увага! Навантаження: захист від перевантаження." to "Увага! Навантаження: захист від розряду батареї."),
        "lc" to ("Увага! Бойлер один і насос: захист від перевантаження." to "Увага! Бойлер один і насос: захист від розряду батареї."),
        "boiler2" to ("Увага! Бойлер два: захист від перевантаження." to "Увага! Бойлер два: захист від розряду батареї."),
    )

    private val SIRIO_ALARM = mapOf(
        0 to "Увага! Аварія насоса: низька напруга.",
        1 to "Увага! Аварія насоса: висока напруга.",
        2 to "Увага! Аварія насоса: коротке замикання.",
        3 to "Увага! Аварія насоса: сухий хід.",
        4 to "Увага! Аварія насоса: перегрів частотника.",
        5 to "Увага! Аварія насоса: перегрів силового модуля.",
        6 to "Увага! Аварія насоса: перевантаження.",
        8 to "Увага! Аварія насоса: помилка зв'язку.",
        9 to "Увага! Аварія насоса: перевищено тиск.",
        10 to "Увага! Аварія насоса: зовнішня помилка.",
        11 to "Увага! Аварія насоса: забагато пусків за годину.",
        12 to "Увага! Аварія насоса: помилка живлення дванадцять вольт.",
        13 to "Увага! Аварія насоса: помилка датчика тиску.",
    )
    // Камери: назви - як у cameras.json; нова камера без запису прозвучить системним голосом.
    private val CAMERA = mapOf(
        "motion" to mapOf(
            "Вхід" to "Рух: Вхід.",
            "Господарче подвір'я" to "Рух: Господарче подвір'я.",
            "Город" to "Рух: Город.",
            "Сад" to "Рух: Сад.",
        ),
        "human" to mapOf(
            "Вхід" to "Людина: Вхід.",
            "Господарче подвір'я" to "Людина: Господарче подвір'я.",
            "Город" to "Людина: Город.",
            "Сад" to "Людина: Сад.",
        ),
        "tamper" to mapOf(
            "Вхід" to "Увага! Камеру Вхід закрито або зсунуто.",
            "Господарче подвір'я" to "Увага! Камеру Господарче подвір'я закрито або зсунуто.",
            "Город" to "Увага! Камеру Город закрито або зсунуто.",
            "Сад" to "Увага! Камеру Сад закрито або зсунуто.",
        ),
    )
    // VOICE-END

    /** [group]: grid | load | boiler1 | pump | boiler2; [mode]: AUTO/ON/OFF з прошивки. */
    fun mode(group: String, title: String, mode: String): String =
        MODE[group]?.get(mode.trim().uppercase()) ?: "$title: режим ${mode.lowercase()}."

    fun protect(group: String, overload: Boolean): String =
        PROTECT[group]?.let { if (overload) it.first else it.second } ?: "Увага! Спрацював захист."

    fun gate(state: String): String = when (state.trim().lowercase()) {
        "open", "opened" -> GATE_OPEN
        "closed" -> GATE_CLOSED
        else -> GATE_UNKNOWN
    }

    fun sirioAlarm(code: Int): String = SIRIO_ALARM[code] ?: SIRIO_ALARM_UNKNOWN

    fun camera(name: String, type: String): String {
        val group = when (type) {
            "human", "vehicle" -> "human"
            "tamper" -> "tamper"
            else -> "motion"
        }
        val n = name.trim()
        return CAMERA[group]?.get(n) ?: when (group) {
            "human" -> "Людина: $n."
            "tamper" -> "Увага! Камеру $n закрито або зсунуто."
            else -> "Рух: $n."
        }
    }
}
