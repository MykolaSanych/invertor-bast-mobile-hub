package com.chapay.homehub.compose.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.chapay.homehub.compose.data.BmsLinkInfo
import com.chapay.homehub.compose.ui.theme.StatusAlert
import com.chapay.homehub.compose.ui.theme.StatusGood
import com.chapay.homehub.compose.ui.theme.StatusUnknown
import com.chapay.homehub.compose.ui.theme.StatusWarn
import com.chapay.homehub.compose.ui.theme.SurfaceContainerHigh
import com.chapay.homehub.compose.ui.theme.TextMuted
import com.chapay.homehub.compose.ui.theme.TextPrimary

/** Короткий підпис і колір для схеми (null - не показувати: тип АКБ не літієвий / стара прошивка). */
internal fun bmsLinkBadge(info: BmsLinkInfo?): Pair<String, Color>? = when (info?.state) {
    "ok" -> "BMS ✓ зв'язок є" to StatusGood
    "no_data" -> "BMS ⚠ даних нема" to StatusWarn
    "blocked" -> "BMS ✕ блокування" to StatusAlert
    "unknown" -> if (info.batType == null || info.batType > 2) "BMS … перевіряю" to StatusUnknown else null
    else -> null
}

private fun ago(sec: Long?): String = when {
    sec == null -> "не було"
    sec < 90 -> "щойно"
    sec < 3600 -> "${sec / 60} хв тому"
    else -> "${sec / 3600} год ${(sec % 3600) / 60} хв тому"
}

/** Картка з поясненням стану зв'язку інвертор↔BMS (таблиця «Дані напряму від інвертора»). */
@Composable
internal fun BmsLinkCard(info: BmsLinkInfo, modifier: Modifier = Modifier) {
    val (title, color) = when (info.state) {
        "ok" -> "Зв'язок з BMS: є" to StatusGood
        "no_data" -> "Зв'язок з BMS: даних від батареї немає" to StatusWarn
        "blocked" -> "Зв'язок з BMS: заряд і розряд заблоковано" to StatusAlert
        "off" -> "Зв'язок з BMS: не використовується" to StatusUnknown
        else -> "Зв'язок з BMS: ще визначається" to StatusUnknown
    }
    val text = when (info.state) {
        "ok" -> "SOC приходить від BMS: при різкій зміні напруги він не «стрибав» разом з нею. " +
            "Останнє підтвердження — ${ago(info.socBmsAgo)}."
        "no_data" -> "Інвертор рахує заряд (SOC) за напругою: SOC змінився на 3% і більше майже без перекачаного " +
            "заряду (${ago(info.socVoltAgo)}). Отже, даних від BMS він не отримує. Перевір кабель у порту BMS " +
            "(RS485: контакти 3/5), протокол Pylontech на батареї й DIP-перемикачі. За інструкцією VM II " +
            "через 10 хв без зв'язку інвертор зупиняє і заряд, і розряд (код 61 на дисплеї)."
        "blocked" -> "Інвертор уже ${(info.blockedSec ?: 0) / 60} хв не заряджає і не розряджає батарею, хоча мав би. " +
            "Це блокування через втрату зв'язку з BMS (код 61) або заборона від самої BMS (коди 60/69/71). " +
            "Глянь код на дисплеї. Якщо зв'язок не налагоджується — повернись на тип АКБ «USE»."
        "off" -> "Тип АКБ — AGM/Flooded/USE: інвертор з BMS не спілкується, SOC рахує за напругою."
        else -> "Потрібна помітна зміна навантаження або заряду (стрибок напруги на 1 В чи зміна SOC), " +
            "щоб зрозуміти, звідки інвертор бере SOC."
    }
    Column(
        modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(SurfaceContainerHigh).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text("● $title", style = MaterialTheme.typography.bodyMedium, color = color, fontWeight = FontWeight.Bold)
        Text(text, style = MaterialTheme.typography.bodySmall, color = TextPrimary)
        Text(
            "Оцінка модуля: прямого сигналу зв'язку інвертор не віддає. Струм АКБ був ${ago(info.flowAgo)}.",
            style = MaterialTheme.typography.labelSmall, color = TextMuted,
        )
    }
}
