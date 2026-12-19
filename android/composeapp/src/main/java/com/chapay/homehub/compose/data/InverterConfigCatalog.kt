package com.chapay.homehub.compose.data

/**
 * Розбір налаштувань інвертора Voltronic PI30 (QPIRI + QFLAG) у зрозумілі пункти:
 * назва, поточне значення, пояснення, типове значення для сонячної системи з LiFePO4 48 В
 * (16 елементів, номінал 51.2 В) і попередження, якщо значення помітно відходить від типового.
 *
 * Порядок полів QPIRI - стандарт PI30; деякі моделі віддають більше полів - вони
 * показуються як "Додаткове поле N". Коди типів АКБ і режимів частково залежать від моделі.
 */
data class InverterConfigItem(
    val key: String,
    val label: String,
    val value: String,
    val info: String,
    val typical: String,
    // Не null - значення поза типовим діапазоном для LiFePO4 48 В (пояснення, чому).
    val warn: String? = null,
    // "output"/"charger" - для цього пункту в застосунку вже є екран зміни.
    val editFocus: String? = null,
    // Не null - пункт можна змінити прямо тут (POST /api/inverter/set).
    val edit: InverterEdit? = null,
)

/** Як змінювати пункт. Команди мають проходити білий список прошивки (isAllowedInverterSetCmd). */
sealed interface InverterEdit {
    /** Попередження, яке показується перед записом (наслідки зміни), або null. */
    val caution: String?
}

data class InverterEditOption(val label: String, val cmd: String, val current: Boolean)

/** Вибір зі списку (тип АКБ, перемикачі…). */
data class InverterEditChoice(
    val options: List<InverterEditOption>,
    override val caution: String? = null,
) : InverterEdit

/**
 * Напруга кроком step (0.1 В або 1 В - PBCV/PBDV на 48 В моделях приймають лише цілі вольти);
 * команда = prefix + "dd.d". allowFull - є варіант "FUL" (00.0).
 */
data class InverterEditVolts(
    val prefix: String,
    val current: Double?,
    val min: Double,
    val max: Double,
    val allowFull: Boolean = false,
    override val caution: String? = null,
    val cells: Int = 16,
    val step: Double = 0.1,
    val check: (Double) -> String?,
) : InverterEdit {
    fun cmd(v: Double): String = prefix + "%04.1f".format(java.util.Locale.US, v)
}

/** Струм заряду (загальний або від мережі) - вибір з дозволених інвертором значень. */
data class InverterEditCurrent(
    val ac: Boolean,
    val current: Int?,
    override val caution: String? = null,
) : InverterEdit {
    /** Запасний список, якщо інвертор не віддав свій (QMCHGCR/QMUCHGCR). */
    fun fallback(): List<Int> =
        ((if (ac) listOf(2, 10, 20, 30, 40, 50, 60) else (10..100 step 10).toList()) + listOfNotNull(current)).distinct().sorted()

    /**
     * Варіанти команди: перший - основний; якщо інвертор відповість NAK, пробуємо наступний
     * (моделі з 3-значним струмом іноді хочуть MNCHGC навіть для < 100 А).
     */
    fun cmds(a: Int): List<String> = when {
        ac -> listOf("MUCHGC0%02d".format(a))
        a >= 100 -> listOf("MNCHGC0%03d".format(a))
        else -> listOf("MCHGC0%02d".format(a), "MNCHGC0%03d".format(a))
    }
}

// ---------- Перевірки значень (спільні для показу ⚠ і для діалогу зміни) ----------
// Пороги - у вольтах НА ЕЛЕМЕНТ, множаться на кількість елементів батареї (15S або 16S:
// "48 В" LiFePO4 буває обох видів, напр. Dyness B4850 = 15S, а 51.2 В-модулі = 16S).

private fun f1(v: Double) = "%.1f".format(java.util.Locale.US, v)
private fun perCell(v: Double, cells: Int) = "%.2f".format(java.util.Locale.US, v / cells)
private fun range(cells: Int, lo: Double, hi: Double) = "${f1(lo * cells)}–${f1(hi * cells)} В"

private fun warnBulk(v: Double, cells: Int): String? = when {
    v > 3.6 * cells + 0.05 -> "Вище ${f1(3.6 * cells)} В (${perCell(v, cells)} В/ел. при ${cells}S) — ризик перезаряду; BMS обірве заряд."
    v < 3.45 * cells - 0.05 -> "Нижче ${f1(3.45 * cells)} В (${perCell(v, cells)} В/ел.) — батарея не заряджатиметься до кінця."
    else -> null
}

private fun warnFloat(v: Double, bulk: Double?, cells: Int): String? = when {
    bulk != null && v > bulk -> "Float вищий за Bulk (${f1(bulk)} В) — так не має бути."
    v > 3.45 * cells + 0.05 -> "Високий Float (${perCell(v, cells)} В/ел.) — батарея постійно під повним зарядом, це скорочує ресурс."
    v < 3.3 * cells - 0.05 -> "Низький Float (${perCell(v, cells)} В/ел.) — після заряду батарея помітно «просідатиме»."
    else -> null
}

private fun warnCutoff(v: Double, backToGrid: Double?, cells: Int): String? = when {
    v < 2.85 * cells - 0.05 -> "Дуже низько (≈${perCell(v, cells)} В/ел.): глибокий розряд скорочує ресурс, " +
        "а BMS може відключити батарею раніше за інвертор — після цього буває важкий «холодний старт»."
    v > 3.1 * cells + 0.05 -> "Високо (${perCell(v, cells)} В/ел.) — частина ємності батареї не використовується."
    backToGrid != null && backToGrid < v + 2.0 ->
        "«Повернення на мережу» (${f1(backToGrid)} В) буде менш ніж на 2 В вище відсічки."
    else -> null
}

private fun warnBackGrid(v: Double, cutoff: Double?, cells: Int): String? = when {
    cutoff != null && v < cutoff + 2.0 -> "Менше ніж на 2 В вище відсічки (${f1(cutoff)} В) — під навантаженням батарея може дійти до відсічки раніше, ніж перемкнеться на мережу."
    v < 2.95 * cells - 0.05 -> "Низько (${perCell(v, cells)} В/ел.) — батарея розряджатиметься майже до нуля, перш ніж увімкнеться мережа."
    v > 3.25 * cells + 0.05 -> "Високо (${perCell(v, cells)} В/ел.) — у мережу перемикатиметься вже при досить зарядженій батареї."
    else -> null
}

private fun warnBackBat(v: Double, backToGrid: Double?, bulk: Double?, cells: Int): String? = when {
    v == 0.0 -> null
    backToGrid != null && v <= backToGrid -> "Не вище за «повернення на мережу» (${f1(backToGrid)} В) — інвертор може «смикатись» туди-сюди."
    bulk != null && v >= bulk -> "Не нижче за напругу заряду (${f1(bulk)} В) — повернення на батарею може не статися."
    v > 3.5 * cells + 0.05 -> "Вище за звичайну напругу заряду ${cells}S — повернення на батарею може не статися."
    else -> null
}

private fun onOff(cur: Boolean, onCmd: String, offCmd: String, onLabel: String = "Увімкнено", offLabel: String = "Вимкнено") =
    InverterEditChoice(listOf(InverterEditOption(onLabel, onCmd, cur), InverterEditOption(offLabel, offCmd, !cur)))

data class InverterConfigSection(val title: String, val items: List<InverterConfigItem>)

data class InverterConfigDecoded(
    val sections: List<InverterConfigSection>,
    // Пояснення, чому немає розділу перемикачів (стара прошивка / інвертор не відповів), або null.
    val flagsNote: String?,
)


/** Справжня відповідь інвертора (не порожня і не "(NAK" - команду не розпізнано через шум на лінії). */
fun isGoodInverterResp(s: String?): Boolean = s != null && s.isNotBlank() && !s.trim().startsWith("(NAK")

/** Чи вже є все потрібне для екрана (QFLAG не чекаємо, якщо прошивка його не віддає - null). */
fun inverterConfigComplete(s: InverterSettings): Boolean =
    isGoodInverterResp(s.qpiriRaw) && (s.qflagRaw == null || isGoodInverterResp(s.qflagRaw))

/** Зливає повторне читання з попереднім: бере свіже, а те, що інвертор цього разу не віддав (NAK), - з попереднього. */
fun mergeInverterConfigReads(prev: InverterSettings?, fresh: InverterSettings): InverterSettings {
    if (prev == null) return fresh
    return fresh.copy(
        qpiriRaw = if (isGoodInverterResp(fresh.qpiriRaw)) fresh.qpiriRaw else prev.qpiriRaw,
        qflagRaw = if (isGoodInverterResp(fresh.qflagRaw)) fresh.qflagRaw else (prev.qflagRaw ?: fresh.qflagRaw),
    )
}

// CRC-16/XMODEM Voltronic (як voltronicCrc у прошивці): байти 0x28/0x0D/0x0A у сумі +1.
private fun voltronicCrc(s: String): Int {
    var crc = 0
    for (ch in s) {
        crc = crc xor ((ch.code and 0xFF) shl 8)
        repeat(8) { crc = if (crc and 0x8000 != 0) ((crc shl 1) xor 0x1021) and 0xFFFF else (crc shl 1) and 0xFFFF }
    }
    var hi = crc shr 8
    var lo = crc and 0xFF
    if (hi == 0x28 || hi == 0x0D || hi == 0x0A) hi++
    if (lo == 0x28 || lo == 0x0D || lo == 0x0A) lo++
    return (hi shl 8) or lo
}

/** Відрізає 2 байти CRC у кінці, якщо це справді CRC (стара прошивка віддає "raw" з ним). */
internal fun stripVoltronicCrc(raw: String): String {
    val s = raw.trimEnd('\r', '\n')
    if (s.length >= 3) {
        val body = s.dropLast(2)
        val hi = s[s.length - 2].code
        val lo = s[s.length - 1].code
        if (hi <= 0xFF && lo <= 0xFF && body.all { it.code < 0x80 }) {
            val c = voltronicCrc(body)
            if ((c shr 8) == hi && (c and 0xFF) == lo) return body
        }
    }
    return s
}

private fun qpiriTokens(raw: String): List<String> {
    val body = stripVoltronicCrc(raw).trim().removePrefix("(").trim()
    if (body.isEmpty()) return emptyList()
    val toks = body.split(Regex("\\s+")).toMutableList()
    // Якщо CRC не розпізнався (байт зіпсувався в дорозі) - чистимо хвіст останнього поля.
    val last = toks.last()
    if (!last.matches(Regex("[0-9.]+"))) {
        val clean = Regex("^[0-9.]+").find(last)?.value
        if (clean.isNullOrEmpty()) toks.removeAt(toks.lastIndex) else toks[toks.lastIndex] = clean
    }
    return toks
}

private fun d(tok: String?): Double? = tok?.toDoubleOrNull()

private fun volts(tok: String?): String = d(tok)?.let { "%.1f В".format(java.util.Locale.US, it) } ?: (tok ?: "—")

private fun amps(tok: String?): String = tok?.toIntOrNull()?.let { "$it А" } ?: (tok ?: "—")

// Коди QPIRI/PBT за протоколом PI30 (Voltronic): 0..9. LIA (протокол по CAN) у меню VM II є,
// але його код у протоколі не задокументований - його вибирають лише з дисплея інвертора.
private fun batteryTypeName(code: Int?): String = when (code) {
    0 -> "AGM (свинцево-кислотна)"
    1 -> "Flooded (свинцева, рідкий електроліт)"
    2 -> "USE — користувацький"
    3 -> "PYL — Pylontech (BMS по RS485)"
    4 -> "SHI — Shinheung (BMS)"
    5 -> "WEC — Weco (BMS по RS485)"
    6 -> "SOL — Soltaro (BMS по RS485)"
    7 -> "BAK — BAK (BMS)"
    8 -> "LIb — протокол Voltronic (BMS по RS485)"
    9 -> "LIC — сторонній протокол (BMS)"
    null -> "—"
    else -> "Тип $code (напр. LIA — BMS по CAN)"
}

private fun outputPriorityName(code: Int?): String = when (code) {
    0 -> "Мережа першою (USB)"
    1 -> "Сонце першим (SUB)"
    2 -> "SBU: сонце → АКБ → мережа"
    null -> "—"
    else -> "Код $code"
}

private fun chargerPriorityName(code: Int?): String = when (code) {
    0 -> "Мережа першою (у меню VM II немає)"
    1 -> "Сонце першим"
    2 -> "Сонце + мережа"
    3 -> "Лише сонце"
    null -> "—"
    else -> "Код $code"
}

/**
 * Вирівнювальний заряд (QBEQI, PI30): "(B CCC DDD EEE FFF GG.GG HHH III J KKKK" -
 * B увімкнено, CCC час вирівнювання (хв), DDD період (діб), EEE макс. струм (А), FFF резерв,
 * GG.GG напруга, HHH резерв, III тайм-аут (хв), J зараз активне, KKKK минуло (хв).
 * Лише перегляд: для LiFePO4 вирівнювання має бути ВИМКНЕНЕ (пункт 30 меню).
 */
fun decodeEqualization(raw: String?): InverterConfigSection? {
    if (!isGoodInverterResp(raw)) return null
    val t = stripVoltronicCrc(raw!!).trim().removePrefix("(").trim().split(Regex("\\s+"))
    if (t.size < 9 || (t[0] != "0" && t[0] != "1")) return null
    val on = t[0] == "1"
    val active = t[8].take(1) == "1"
    val v = t[5].toDoubleOrNull()
    val items = mutableListOf<InverterConfigItem>()
    items += InverterConfigItem(
        "eq_enabled", "Вирівнювальний заряд", if (on) "Увімкнено" else "Вимкнено",
        info = "Періодичний заряд підвищеною напругою для свинцевих АКБ (вирівнює банки). " +
            "Пункти 30–36 меню; змінюється з дисплея інвертора.",
        typical = "Для LiFePO4 — ВИМКНЕНО.",
        warn = if (on) "Для LiFePO4 вирівнювання шкідливе: підвищена напруга перезаряджає елементи, BMS може відключити батарею." else null,
    )
    if (active) items += InverterConfigItem(
        "eq_active", "Вирівнювання зараз", "Іде",
        info = "Інвертор саме виконує вирівнювальний заряд.", typical = "—",
        warn = "Вирівнювання активне.",
    )
    items += InverterConfigItem(
        "eq_v", "Напруга вирівнювання", v?.let { "%.2f В".format(java.util.Locale.US, it) } ?: t[5],
        info = "Діє лише коли вирівнювання увімкнене.", typical = "Для LiFePO4 не використовується.",
    )
    items += InverterConfigItem(
        "eq_time", "Тривалість / тайм-аут / період",
        "${t[1].toIntOrNull() ?: t[1]} хв / ${t[7].toIntOrNull() ?: t[7]} хв / кожні ${t[2].toIntOrNull() ?: t[2]} діб",
        info = "Скільки триває вирівнювання, найдовше до тайм-ауту, і як часто повторюється.",
        typical = "Для LiFePO4 не використовується.",
    )
    return InverterConfigSection("Вирівнювальний заряд (лише перегляд)", items)
}

/** cells - кількість послідовних елементів LiFePO4 (15 або 16): від неї залежать типові напруги й ⚠. */
fun decodeInverterConfig(qpiriRawIn: String, qflagRawIn: String?, cells: Int = 16): InverterConfigDecoded {
    // "(NAK" - інвертор не розпізнав команду: вважаємо, що відповіді немає.
    val qpiriRaw = if (isGoodInverterResp(qpiriRawIn)) qpiriRawIn else ""
    val qflagRaw = if (qflagRawIn == null) null else if (isGoodInverterResp(qflagRawIn)) qflagRawIn else ""
    val t = qpiriTokens(qpiriRaw)
    fun tok(i: Int): String? = t.getOrNull(i)
    val sections = mutableListOf<InverterConfigSection>()

    if (t.isNotEmpty()) {
        val cutoff = d(tok(9))
        val backToGrid = d(tok(8))
        val backToBat = d(tok(22))
        val bulk = d(tok(10))
        val float = d(tok(11))
        val batType = tok(12)?.toIntOrNull()
        val useOnlyNote = if (batType != 2)
            "Більшість інверторів приймають напруги заряду лише при типі АКБ «USE». Зараз тип інший — " +
                "інвертор може відхилити команду (NAK) або далі брати напруги зі свого профілю."
        else null

        // ---------- Акумулятор ----------
        val bat = mutableListOf<InverterConfigItem>()
        bat += InverterConfigItem(
            "bat_type", "Тип акумулятора", batteryTypeName(batType),
            info = "Визначає алгоритм заряду (пункт 05 меню). AGM/Flooded — свинцеві профілі з фіксованими напругами. " +
                "USE — напруги заряду й відсічки задаєш сам. Літієві типи — інвертор обмінюється даними з BMS " +
                "через порт BMS (RJ45: 3 — RS485-B, 5 — RS485-A, 6 — CAN-H, 7 — CAN-L, 8 — GND) і бере від неї " +
                "заряд (SOC), ліміти струму й напруги. PYL/LIb/WEC/SOL — по RS485; LIA — по CAN " +
                "(LIA обирається лише з дисплея: коду для дистанційної команди в протоколі немає). " +
                "При літієвому типі пороги «повернення на мережу/на батарею» й відсічка в меню задаються вже у % заряду.",
            typical = "LiFePO4 з робочим зв'язком BMS↔інвертор: літієвий тип, що відповідає протоколу BMS " +
                "(інвертори Voltronic/Axpert зазвичай — PYL по RS485, не CAN). Без зв'язку з BMS — USE з напругами, як нижче.",
            warn = if (batType == 0 || batType == 1)
                "Свинцевий профіль. Для LiFePO4 з BMS по CAN це нетипово: схоже, інвертор не бере дані від BMS, " +
                    "а заряд (SOC) рахує лише за напругою."
            else null,
            edit = InverterEditChoice(
                (listOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 9) + listOfNotNull(batType?.takeIf { it !in 0..9 }))
                    .map { InverterEditOption(batteryTypeName(it), "PBT%02d".format(it), it == batType) },
                caution = "Літієвий тип (PYL, SHI, WEC, SOL, BAK, LIb, LIC): інвертор почне чекати зв'язку з BMS. " +
                    "За інструкцією VM II: якщо зв'язку немає 3 хв — пищить, через 10 хв ПРИПИНЯЄ і заряд, і розряд " +
                    "батареї (код 61 на дисплеї). Перед зміною переконайся, що кабель у порту BMS (RS485: контакти 3/5), " +
                    "а батарея налаштована на той самий протокол. Таку зміну краще робити, коли ти поруч з інвертором. " +
                    "USE — безпечний перехід із AGM: напруги задаєш сам.",
            ),
        )
        bat += InverterConfigItem(
            "bat_rated", "Номінальна напруга АКБ", volts(tok(7)),
            info = "Номінал батарейної системи, на який розрахований інвертор. Не налаштовується.",
            typical = "48 В. LiFePO4 «48 В» буває 15S (номінал 48 В, напр. Dyness B4850) і 16S (номінал 51.2 В) — " +
                "інвертор в обох випадках показує 48 В. Від кількості елементів залежать усі напруги нижче " +
                "(перемикач 15S/16S угорі екрана).",
        )
        val n = cells
        bat += InverterConfigItem(
            "bat_bulk", "Напруга заряду (Bulk / CV)", volts(tok(10)),
            info = "До цієї напруги інвертор заряджає АКБ на етапі постійної напруги (CV), після чого струм заряду спадає. " +
                "Пункт 26 меню, крок 0.1 В; змінюється лише при типі АКБ «USE».",
            typical = "${range(n, 3.50, 3.55)} (3.50–3.55 В на елемент, ${n}S). Не вище ${f1(3.6 * n)} В (3.6 В/ел.) — " +
                "інакше BMS обірве заряд." + if (n == 15) " Dyness B4850 за інструкцією: 53.5 В." else "",
            warn = bulk?.let { warnBulk(it, n) },
            edit = InverterEditVolts("PCVV", bulk, 48.0, 58.4, caution = useOnlyNote, cells = n, check = { warnBulk(it, n) }),
        )
        bat += InverterConfigItem(
            "bat_float", "Напруга підтримки (Float)", volts(tok(11)),
            info = "Напруга, яку інвертор тримає після повного заряду. LiFePO4 не потребує «підтримки», " +
                "тому Float ставлять трохи нижче Bulk, щоб батарея не стояла весь час на 100%. " +
                "Пункт 27 меню, крок 0.1 В; змінюється лише при типі АКБ «USE».",
            typical = "${range(n, 3.35, 3.40)} (≈3.35–3.40 В/ел.), нижче за Bulk.",
            warn = float?.let { warnFloat(it, bulk, n) },
            edit = InverterEditVolts("PBFT", float, 48.0, 58.4, caution = useOnlyNote, cells = n, check = { warnFloat(it, bulk, n) }),
        )
        bat += InverterConfigItem(
            "bat_cutoff", "Відсічка (мінімальна напруга АКБ)", volts(tok(9)),
            info = "Нижче цієї напруги інвертор вимикає живлення навантаження від батареї, щоб захистити її від глибокого розряду. " +
                "Пункт 29 меню: 42.0–48.0 В, крок 0.1 В.",
            typical = "${range(n, 2.9, 3.0)} (≈2.9–3.0 В/ел.). Захищати батарею має інвертор, а не аварійне відключення BMS.",
            // Неузгодженість з «поверненням на мережу» показує сам пункт повернення.
            warn = cutoff?.let { warnCutoff(it, null, n) },
            edit = InverterEditVolts("PSDV", cutoff, 42.0, 48.0, cells = n, check = { warnCutoff(it, backToGrid, n) }),
        )
        bat += InverterConfigItem(
            "bat_back_grid", "Повернення на мережу (низький заряд)", volts(tok(8)),
            info = "У режимах «SBU» та «Сонце першим»: коли батарея розрядиться до цієї напруги, " +
                "навантаження переходить на мережу (якщо вона є). Пункт 12 меню: 44–51 В, лише цілі вольти.",
            typical = "${range(n, 3.05, 3.15)} (≈3.05–3.15 В/ел., приблизно 10–25% заряду) і щонайменше на 2 В вище відсічки. " +
                "Крива LiFePO4 пласка, а під навантаженням напруга просідає, тож напруга лише грубо показує заряд.",
            warn = backToGrid?.let { warnBackGrid(it, cutoff, n) },
            edit = InverterEditVolts("PBCV", backToGrid, 44.0, 51.0, cells = n, step = 1.0, check = { warnBackGrid(it, cutoff, n) ?: backToBat?.takeIf { b -> b > 0.0 && b <= it }?.let { b ->
                "«Повернення на батарею» (${f1(b)} В) буде не вище за це значення — інвертор може «смикатись»."
            } }),
        )
        bat += InverterConfigItem(
            "bat_back_bat", "Повернення на батарею (після заряду)", backToBat?.let { if (it == 0.0) "FUL (після повного заряду)" else volts(tok(22)) } ?: "—",
            info = "Коли батарея зарядиться до цієї напруги, навантаження знову переходить з мережі на батарею. " +
                "Пункт 13 меню: FUL або 48–58 В, лише цілі вольти.",
            typical = "${range(n, 3.3, 3.4)} (нижче за Bulk), або FUL — повернення лише після повного заряду.",
            warn = backToBat?.let { warnBackBat(it, backToGrid, bulk, n) },
            edit = InverterEditVolts("PBDV", backToBat, 48.0, 58.0, allowFull = true, cells = n, step = 1.0, check = { warnBackBat(it, backToGrid, bulk, n) }),
        )
        val lithiumBms = batType != null && batType != 0 && batType != 1 && batType != 2
        val bmsCurrentNote = if (lithiumBms) "При літієвому типі з BMS фактичний струм ще обмежує сама BMS." else null
        bat += InverterConfigItem(
            "chg_max", "Макс. струм заряду (загальний)", amps(tok(14)),
            info = "Найбільший струм заряду батареї від сонця й мережі разом.",
            typical = "0.2–0.5 від ємності (0.2–0.5C): 100 А·год → 20–50 А, 200 А·год → 40–100 А, " +
                "280 А·год → 56–140 А. Не більше ліміту BMS (часто 100 А). " +
                "Модулі паралельно — ліміти складаються (напр. Dyness B4850: рекоменд. 25 А, макс. 50 А на модуль).",
            edit = InverterEditCurrent(ac = false, current = tok(14)?.toIntOrNull(), caution = bmsCurrentNote),
        )
        bat += InverterConfigItem(
            "chg_ac_max", "Макс. струм заряду від мережі", amps(tok(13)),
            info = "Скільки струму інвертор може брати з мережі/генератора на заряд АКБ (окрім живлення будинку).",
            typical = "10–30 А. Для генератора рахуй потужність: 30 А × ~56 В ≈ 1.7 кВт плюс навантаження будинку.",
            edit = InverterEditCurrent(ac = true, current = tok(13)?.toIntOrNull(), caution = bmsCurrentNote),
        )
        sections += InverterConfigSection("Акумулятор", bat)

        // ---------- Пріоритети й режими ----------
        val op = tok(16)?.toIntOrNull()
        val cp = tok(17)?.toIntOrNull()
        val inRange = tok(15)?.toIntOrNull()
        sections += InverterConfigSection(
            "Пріоритети й режими",
            listOf(
                InverterConfigItem(
                    "prio_out", "Пріоритет живлення навантаження", outputPriorityName(op),
                    info = "Звідки інвертор живить будинок. «Мережа першою» — з мережі, батарея лише при її зникненні. " +
                        "«Сонце першим» — сонце, нестачу добирає з мережі, батарея — лише без мережі. " +
                        "«SBU» — сонце, потім батарея, і лише коли вона розрядиться до порогу — мережа.",
                    typical = "SBU — максимум власного сонця; LiFePO4 добре переносить щоденні цикли. " +
                        "«Сонце першим» — якщо головне, щоб батарея була повною на випадок відключень.",
                    editFocus = "output",
                ),
                InverterConfigItem(
                    "prio_chg", "Пріоритет зарядки АКБ", chargerPriorityName(cp),
                    info = "Чим заряджати батарею (пункт 16 меню). У VM II є три варіанти: «Сонце першим», " +
                        "«Сонце + мережа» (заводське) і «Лише сонце»; «Мережа першою» є лише в старших серіях " +
                        "і на VM II, найімовірніше, буде відхилена (NAK).",
                    typical = "«Лише сонце», якщо мережа стабільна і заряджати від неї не треба. Під графіки відключень — " +
                        "«Сонце першим» або «Сонце + мережа», щоб до відключення батарея встигла зарядитись.",
                    editFocus = "charger",
                ),
                InverterConfigItem(
                    "in_range", "Діапазон вхідної напруги",
                    when (inRange) { 0 -> "APL — прилади (90–280 В)"; 1 -> "UPS (170–280 В)"; null -> "—"; else -> "Код $inRange" },
                    info = "APL — широкий діапазон вхідної напруги, але повільніше перемикання. " +
                        "UPS — вужчий діапазон, зате швидке перемикання (~10 мс), комп'ютери не перезавантажуються.",
                    typical = "UPS — для комп'ютерів і стабільної мережі. APL — для генератора або коли напруга в мережі сильно «гуляє».",
                    edit = InverterEditChoice(
                        listOf(
                            InverterEditOption("APL — прилади (90–280 В)", "PGR00", inRange == 0),
                            InverterEditOption("UPS (170–280 В)", "PGR01", inRange == 1),
                        ),
                    ),
                ),
            ),
        )

        // ---------- Вихід ----------
        val outV = d(tok(2))
        val outF = d(tok(3))
        sections += InverterConfigSection(
            "Вихід інвертора",
            listOf(
                InverterConfigItem(
                    "out_v", "Вихідна напруга", volts(tok(2)),
                    info = "Напруга, яку інвертор видає на розетки будинку.",
                    typical = "230 В.",
                    warn = outV?.takeIf { it < 220.0 || it > 240.0 }?.let { "Нетипова для побутової мережі України (230 В)." },
                ),
                InverterConfigItem(
                    "out_f", "Вихідна частота", tok(3)?.let { "$it Гц" } ?: "—",
                    info = "Частота змінного струму на виході.",
                    typical = "50 Гц (Україна).",
                    warn = outF?.takeIf { it != 50.0 }?.let { "В Україні мережа 50 Гц — 60 Гц може шкодити двигунам і трансформаторам." },
                ),
                InverterConfigItem(
                    "out_i", "Номінальний вихідний струм", tok(4)?.let { "$it А" } ?: "—",
                    info = "Паспортне значення моделі. Не налаштовується.", typical = "Паспортне значення.",
                ),
                InverterConfigItem(
                    "out_va", "Номінальна повна потужність", tok(5)?.let { "$it ВА" } ?: "—",
                    info = "Паспортна потужність моделі. Не налаштовується.", typical = "Паспортне значення.",
                ),
                InverterConfigItem(
                    "out_w", "Номінальна активна потужність", tok(6)?.let { "$it Вт" } ?: "—",
                    info = "Максимальне тривале навантаження за паспортом. Не налаштовується.",
                    typical = "Тримай постійне навантаження до ~80% цього значення.",
                ),
            ),
        )

        // ---------- Вхід (мережа) ----------
        sections += InverterConfigSection(
            "Вхід (мережа)",
            listOf(
                InverterConfigItem(
                    "grid_v", "Номінальна напруга мережі", volts(tok(0)),
                    info = "Паспортна напруга входу. Не налаштовується.", typical = "230 В.",
                ),
                InverterConfigItem(
                    "grid_i", "Номінальний струм мережі", tok(1)?.let { "$it А" } ?: "—",
                    info = "Паспортний струм входу. Не налаштовується.", typical = "Паспортне значення.",
                ),
            ),
        )

        // ---------- Система ----------
        val sys = mutableListOf<InverterConfigItem>()
        sys += InverterConfigItem(
            "machine", "Тип інвертора",
            when (tok(19)) { "00" -> "Мережевий (grid-tie)"; "01" -> "Автономний (off-grid)"; "10" -> "Гібридний"; null -> "—"; else -> "Код ${tok(19)}" },
            info = "Паспортний тип пристрою. Не налаштовується.", typical = "Паспортне значення.",
        )
        sys += InverterConfigItem(
            "topology", "Топологія",
            when (tok(20)) { "0" -> "Безтрансформаторна"; "1" -> "Трансформаторна"; null -> "—"; else -> "Код ${tok(20)}" },
            info = "Конструкція силової частини. Не налаштовується.", typical = "Паспортне значення.",
        )
        sys += InverterConfigItem(
            "out_mode", "Режим виходу",
            when (tok(21)) { "0" -> "Одиночний"; "1" -> "Паралельний"; "2" -> "Фаза L1 (3-фазна система)"; "3" -> "Фаза L2"; "4" -> "Фаза L3"; null -> "—"; else -> "Код ${tok(21)}" },
            info = "Як інвертор працює з іншими: окремо, паралельно або як одна з фаз трифазної системи. " +
                "Деякі прошивки звітують цей код інакше — якщо інвертор один і працює нормально, нічого не міняй.",
            typical = "Для одного інвертора — одиночний.",
        )
        sys += InverterConfigItem(
            "par_max", "Макс. кількість паралельних інверторів", tok(18) ?: "—",
            info = "Скільки інверторів може працювати паралельно.", typical = "Для одного інвертора не має значення.",
        )
        sys += InverterConfigItem(
            "pv_ok", "Умова «сонце є» (паралель)",
            when (tok(23)) { "0" -> "Хоча б на одному інверторі"; "1" -> "На всіх інверторах"; null -> "—"; else -> "Код ${tok(23)}" },
            info = "Для паралельних систем: коли вважати, що сонце є.", typical = "Для одного інвертора не має значення.",
        )
        sys += InverterConfigItem(
            "pv_balance", "Розподіл потужності сонця",
            when (tok(24)) { "0" -> "Сонце обмежене струмом заряду"; "1" -> "Сонце = заряд + навантаження"; null -> "—"; else -> "Код ${tok(24)}" },
            info = "0 — потужність панелей обмежується струмом заряду батареї. 1 — панелі живлять і заряд, і навантаження будинку.",
            typical = "«Сонце = заряд + навантаження» — так панелі використовуються повністю.",
            warn = if (tok(24) == "0") "Частина потужності сонця може не використовуватись." else null,
            edit = tok(24)?.let { cur ->
                InverterEditChoice(
                    listOf(
                        InverterEditOption("Сонце обмежене струмом заряду", "PSPB0", cur == "0"),
                        InverterEditOption("Сонце = заряд + навантаження", "PSPB1", cur == "1"),
                    ),
                )
            },
        )
        for (i in 25 until t.size) {
            sys += InverterConfigItem(
                "extra_$i", "Додаткове поле $i", t[i],
                info = if (i == 25) "Поза стандартом PI30 (25 полів). У протоколі старших моделей (PI30 MAX) на цьому місці — " +
                    "«макс. час етапу CV»; на VM II призначення не задокументоване."
                else "Поле, яке віддає саме ця модель інвертора; його призначення залежить від прошивки інвертора.",
                typical = "—",
            )
        }
        sections += InverterConfigSection("Система", sys)
    }

    // ---------- Перемикачі (QFLAG) ----------
    var flagsNote: String? = null
    when {
        qflagRaw == null -> flagsNote = "Перемикачі (зумер, байпас, енергозбереження…) з'являться після оновлення прошивки модуля."
        qflagRaw.isBlank() -> flagsNote = "Інвертор не відповів на запит перемикачів (QFLAG)."
        else -> {
            val body = stripVoltronicCrc(qflagRaw).trim().removePrefix("(")
            val enabled = mutableSetOf<Char>()
            val disabled = mutableSetOf<Char>()
            var target: MutableSet<Char>? = null
            for (c in body) {
                when (c) {
                    'E' -> target = enabled
                    'D' -> target = disabled
                    in 'a'..'z' -> target?.add(c)
                }
            }
            data class FlagSpec(val letter: Char, val label: String, val info: String, val typical: String, val warnIfOn: String? = null, val warnIfOff: String? = null)
            val specs = listOf(
                FlagSpec('a', "Зумер (звукові сигнали)", "Звук при подіях і аваріях.",
                    "На смак. Вимкнений — тиша вночі, але не почуєш аварію."),
                FlagSpec('b', "Байпас при перевантаженні", "При перевантаженні інвертор переводить будинок на мережу замість того, щоб вимкнути вихід.",
                    "Увімкнено.", warnIfOff = "При перевантаженні інвертор вимкне живлення, а не перейде на мережу."),
                FlagSpec('j', "Енергозбереження", "При малому навантаженні вихід «засинає» і лише періодично перевіряє, чи з'явилось навантаження.",
                    "Вимкнено.", warnIfOn = "Дрібні споживачі (роутер, зарядки, чергові режими) можуть вимикатись."),
                FlagSpec('k', "Повернення на головний екран", "Дисплей сам повертається на головний екран через 1 хв без дій.",
                    "Увімкнено."),
                FlagSpec('u', "Перезапуск після перевантаження", "Після спрацювання захисту від перевантаження інвертор сам вмикає вихід знову.",
                    "Увімкнено.", warnIfOff = "Після перевантаження доведеться вмикати інвертор вручну."),
                FlagSpec('v', "Перезапуск після перегріву", "Після охолодження інвертор сам вмикає вихід знову.",
                    "Увімкнено.", warnIfOff = "Після перегріву доведеться вмикати інвертор вручну."),
                FlagSpec('x', "Підсвітка дисплея", "Чи світиться підсвітка екрана інвертора.", "На смак."),
                FlagSpec('y', "Сигнал при зникненні мережі", "Звуковий сигнал, коли пропадає основне джерело живлення.",
                    "Увімкнено — одразу знатимеш, що зникло світло."),
                FlagSpec('z', "Запис кодів помилок", "Інвертор зберігає історію кодів аварій.",
                    "Увімкнено — допомагає в діагностиці."),
            )
            // Є в протоколі деяких моделей, але не в меню VM II - показуємо без зміни.
            val readOnly = mapOf(
                'l' to "Спливаюче вікно журналу даних",
                'd' to "Віддача в мережу",
            )
            val items = mutableListOf<InverterConfigItem>()
            for (s in specs) {
                val on = when (s.letter) { in enabled -> true; in disabled -> false; else -> null } ?: continue
                items += InverterConfigItem(
                    "flag_${s.letter}", s.label, if (on) "Увімкнено" else "Вимкнено",
                    info = s.info, typical = s.typical,
                    warn = if (on) s.warnIfOn else s.warnIfOff,
                    edit = onOff(on, "PE${s.letter}", "PD${s.letter}"),
                )
            }
            val known = specs.map { it.letter }.toSet()
            for (c in (enabled + disabled).filter { it !in known }.sorted()) {
                items += InverterConfigItem(
                    "flag_$c", readOnly[c] ?: "Перемикач «$c»", if (c in enabled) "Увімкнено" else "Вимкнено",
                    info = "Перемикач, специфічний для цієї моделі інвертора (у меню VM II його немає).", typical = "—",
                )
            }
            if (items.isEmpty()) flagsNote = "Інвертор не повідомив жодного перемикача."
            else sections += InverterConfigSection("Перемикачі", items)
        }
    }

    return InverterConfigDecoded(sections, flagsNote)
}
