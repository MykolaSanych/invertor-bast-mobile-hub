package com.chapay.homehub.compose.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.chapay.homehub.compose.data.LCD_WARNING_CODES
import com.chapay.homehub.compose.data.InverterFaultLog
import com.chapay.homehub.compose.data.WarnBit
import com.chapay.homehub.compose.data.decodeFaultRecord
import com.chapay.homehub.compose.data.decodeWarnBits
import com.chapay.homehub.compose.ui.theme.AccentLoad
import com.chapay.homehub.compose.ui.theme.AccentPv
import com.chapay.homehub.compose.ui.theme.OutlineSubtle
import com.chapay.homehub.compose.ui.theme.SurfaceContainerHigh
import com.chapay.homehub.compose.ui.theme.TextMuted
import com.chapay.homehub.compose.ui.theme.TextPrimary
import kotlinx.coroutines.launch

/** Рядок історії, уже розшифрований для показу. */
private data class FaultRow(
    val key: String,
    val time: String,
    val title: String,
    val serious: Boolean,
    val details: List<String>,
)

/** Перетворює журнал (хронологічний) на рядки «найновіші зверху»; для попереджень — що з'явилось/зникло. */
private fun buildRows(log: InverterFaultLog): List<FaultRow> {
    val rows = mutableListOf<FaultRow>()
    var prevWarn: Set<Int>? = null
    log.entries.forEachIndexed { i, e ->
        when (e.kind) {
            'F' -> {
                val d = decodeFaultRecord(e.raw)
                rows += FaultRow(
                    key = "f$i",
                    time = e.time,
                    title = "Аварія ${d.code?.let { "%02d".format(it) } ?: "?"} — ${d.info?.title ?: "невідомо"}",
                    serious = true,
                    details = listOfNotNull(d.info?.advice) + d.fields.map { (k, v) -> "$k: $v" } + "Сирий запис: ${e.raw}",
                )
            }
            'W' -> {
                val bits = decodeWarnBits(e.raw)
                val now = bits.map { it.index }.toSet()
                val byIdx = bits.associateBy { it.index }
                val appeared = bits.filter { prevWarn == null || it.index !in prevWarn!! }
                val gone = prevWarn?.filter { it !in now }.orEmpty()
                val prevAll = log.entries.take(i).lastOrNull { it.kind == 'W' }?.let { decodeWarnBits(it.raw) }.orEmpty()
                    .associateBy { it.index }
                val title = when {
                    now.isEmpty() && prevWarn != null -> "Попередження зникли"
                    now.isEmpty() -> "Попереджень немає"
                    appeared.isNotEmpty() -> "Попередження: " + appeared.joinToString(", ") { it.title }
                    else -> "Знято: " + gone.joinToString(", ") { prevAll[it]?.title ?: "біт $it" }
                }
                val details = buildList {
                    if (appeared.isNotEmpty() && prevWarn != null) add("З'явилось: " + appeared.joinToString(", ") { it.title })
                    if (gone.isNotEmpty()) add("Зникло: " + gone.joinToString(", ") { prevAll[it]?.title ?: "біт $it" })
                    if (now.isNotEmpty()) add("Активні: " + now.sorted().joinToString(", ") { byIdx[it]?.title ?: "біт $it" })
                    add("Біти: ${e.raw}")
                }
                rows += FaultRow("w$i", e.time, title, appeared.any { it.serious }, details)
                prevWarn = now
            }
        }
    }
    return rows.asReversed()
}

@Composable
internal fun InverterFaultsSheet(
    load: suspend () -> InverterFaultLog?,
    clear: suspend () -> Boolean,
    onBack: () -> Unit,
) {
    var loading by remember { mutableStateOf(true) }
    var log by remember { mutableStateOf<InverterFaultLog?>(null) }
    var failed by remember { mutableStateOf(false) }
    var reloadKey by remember { mutableIntStateOf(0) }
    var openKey by remember { mutableStateOf<String?>(null) }
    var confirmClear by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(reloadKey) {
        loading = true
        val r = runCatching { load() }.getOrNull()
        if (r != null) log = r
        failed = r == null
        loading = false
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Очистити журнал?") },
            text = { Text("Історію на модулі буде видалено. Остання аварія в пам'яті самого інвертора лишиться.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    scope.launch { clear(); reloadKey++ }
                }) { Text("Очистити") }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Скасувати") } },
        )
    }

    val current = log
    val rows = remember(current) { current?.let { buildRows(it) }.orEmpty() }
    val activeWarn = remember(current) { current?.warn?.let { decodeWarnBits(it) }.orEmpty() }
    val lastFault = remember(current) { current?.fault?.takeIf { it.isNotBlank() }?.let { decodeFaultRecord(it) } }

    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp).padding(top = 14.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack, modifier = Modifier.padding(end = 4.dp)) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Назад", tint = TextPrimary)
            }
            Text(
                "Журнал аварій інвертора",
                style = MaterialTheme.typography.titleMedium,
                color = TextPrimary,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            if (loading) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = AccentPv)
                Spacer(Modifier.size(12.dp))
            } else {
                IconButton(onClick = { confirmClear = true }, enabled = rows.isNotEmpty()) {
                    Icon(Icons.Filled.DeleteSweep, contentDescription = "Очистити журнал", tint = TextMuted)
                }
                IconButton(onClick = { reloadKey++ }) {
                    Icon(Icons.Filled.Refresh, contentDescription = "Оновити", tint = TextMuted)
                }
            }
        }
        Text(
            "Інвертор пам'ятає лише останню аварію (без часу). Модуль перевіряє аварію раз на 10 хв, " +
                "попередження — щохвилини, і записує кожну зміну з часом виявлення. " +
                "У налаштуваннях інвертора має бути ввімкнено «Запис кодів помилок».",
            style = MaterialTheme.typography.labelSmall,
            color = TextMuted,
            modifier = Modifier.padding(start = 18.dp, end = 18.dp, bottom = 6.dp),
        )

        when {
            current == null && loading -> FaultsNote("Читаю журнал…")
            current == null -> FaultsNote(
                if (failed) "Модуль не віддав журнал: прошивка ще без журналу аварій або модуль недоступний." else "Немає даних.",
            )
            else -> LazyColumn(modifier = Modifier.fillMaxSize().padding(horizontal = 18.dp)) {
                item(key = "now") {
                    FaultsCard {
                        Text("ЗАРАЗ", style = MaterialTheme.typography.labelMedium, color = AccentPv, fontWeight = FontWeight.Bold)
                        if (current.warn.isBlank()) {
                            Text("Модуль ще не опитав попередження (перша перевірка — за хвилину після старту).",
                                style = MaterialTheme.typography.bodySmall, color = TextMuted)
                        } else if (activeWarn.isEmpty()) {
                            Text("✓ Попереджень немає", style = MaterialTheme.typography.bodyMedium, color = AccentPv)
                        } else {
                            if (activeWarn.any { it.index == 1 }) {
                                Text("Інвертор в стані АВАРІЇ", style = MaterialTheme.typography.bodyMedium,
                                    color = AccentLoad, fontWeight = FontWeight.Bold)
                            }
                            activeWarn.filter { it.index != 1 }.forEach { WarnLine(it) }
                        }
                    }
                }
                item(key = "last") {
                    FaultsCard {
                        Text("ОСТАННЯ АВАРІЯ (ПАМ'ЯТЬ ІНВЕРТОРА)", style = MaterialTheme.typography.labelMedium,
                            color = AccentPv, fontWeight = FontWeight.Bold)
                        if (lastFault == null) {
                            Text("Модуль ще не прочитав (перша перевірка — за хвилину після старту).",
                                style = MaterialTheme.typography.bodySmall, color = TextMuted)
                        } else {
                            Text(
                                "Код ${lastFault.code?.let { "%02d".format(it) } ?: "?"} — ${lastFault.info?.title ?: "невідомо"}",
                                style = MaterialTheme.typography.bodyMedium, color = AccentLoad, fontWeight = FontWeight.Bold,
                            )
                            lastFault.info?.let { Text(it.advice, style = MaterialTheme.typography.bodySmall, color = TextPrimary) }
                            lastFault.fields.forEach { (k, v) ->
                                Row(Modifier.fillMaxWidth()) {
                                    Text(k, style = MaterialTheme.typography.bodySmall, color = TextMuted, modifier = Modifier.weight(1f))
                                    Text(v, style = MaterialTheme.typography.bodySmall, color = TextPrimary)
                                }
                            }
                        }
                    }
                }
                item(key = "hist_h") {
                    Text("ІСТОРІЯ", style = MaterialTheme.typography.labelMedium, color = AccentPv,
                        fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 14.dp, bottom = 4.dp))
                }
                if (rows.isEmpty()) {
                    item(key = "hist_empty") {
                        Text("Поки що порожньо — записи з'являтимуться, щойно щось зміниться.",
                            style = MaterialTheme.typography.bodySmall, color = TextMuted)
                    }
                }
                items(rows, key = { it.key }) { row ->
                    Column(Modifier.fillMaxWidth()) {
                        Row(
                            Modifier.fillMaxWidth().clickable { openKey = if (openKey == row.key) null else row.key }
                                .padding(vertical = 6.dp),
                        ) {
                            Text(row.time, style = MaterialTheme.typography.labelSmall, color = TextMuted,
                                modifier = Modifier.padding(end = 10.dp, top = 2.dp))
                            Text(
                                row.title,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (row.serious) AccentLoad else TextPrimary,
                                fontWeight = if (row.serious) FontWeight.Bold else FontWeight.Normal,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        AnimatedVisibility(visible = openKey == row.key) {
                            Column(
                                Modifier.fillMaxWidth().padding(bottom = 6.dp).clip(RoundedCornerShape(10.dp))
                                    .background(SurfaceContainerHigh).padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                row.details.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = TextPrimary) }
                            }
                        }
                        HorizontalDivider(color = OutlineSubtle, thickness = 0.5.dp)
                    }
                }
                item(key = "lcd_codes") {
                    var open by remember { mutableStateOf(false) }
                    FaultsCard {
                        Row(Modifier.fillMaxWidth().clickable { open = !open }) {
                            Text("КОДИ НА ДИСПЛЕЇ (ПОПЕРЕДЖЕННЯ Й BMS)", style = MaterialTheme.typography.labelMedium,
                                color = AccentPv, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                            Text(if (open) "▲" else "▼", style = MaterialTheme.typography.labelMedium, color = TextMuted)
                        }
                        AnimatedVisibility(visible = open) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("Ці коди інвертор показує лише на своєму екрані (за інструкцією VM II); у протокол вони не потрапляють.",
                                    style = MaterialTheme.typography.bodySmall, color = TextMuted)
                                LCD_WARNING_CODES.forEach { (code, text) ->
                                    Row(Modifier.fillMaxWidth()) {
                                        Text(code, style = MaterialTheme.typography.bodySmall, color = TextPrimary,
                                            fontWeight = FontWeight.Bold, modifier = Modifier.padding(end = 10.dp))
                                        Text(text, style = MaterialTheme.typography.bodySmall, color = TextPrimary, modifier = Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    }
                }
                item(key = "bottom") { Spacer(Modifier.height(24.dp)) }
            }
        }
    }
}

@Composable
private fun WarnLine(w: WarnBit) {
    Text(
        (if (w.serious) "⚠ " else "• ") + w.title,
        style = MaterialTheme.typography.bodyMedium,
        color = if (w.serious) AccentLoad else TextPrimary,
    )
}

@Composable
private fun FaultsCard(content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(top = 8.dp).clip(RoundedCornerShape(12.dp))
            .background(SurfaceContainerHigh).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) { content() }
}

@Composable
private fun FaultsNote(text: String) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Text(text, style = MaterialTheme.typography.bodyMedium, color = TextMuted)
    }
}
