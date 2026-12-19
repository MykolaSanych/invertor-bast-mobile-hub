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
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.Info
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.chapay.homehub.compose.data.InverterChargeRanges
import com.chapay.homehub.compose.data.InverterConfigItem
import com.chapay.homehub.compose.data.InverterSetResult
import com.chapay.homehub.compose.data.InverterSettings
import com.chapay.homehub.compose.data.decodeInverterConfig
import com.chapay.homehub.compose.data.inverterConfigComplete
import com.chapay.homehub.compose.data.isGoodInverterResp
import com.chapay.homehub.compose.data.mergeInverterConfigReads
import com.chapay.homehub.compose.ui.theme.AccentLoad
import com.chapay.homehub.compose.ui.theme.AccentPv
import com.chapay.homehub.compose.ui.theme.OutlineSubtle
import com.chapay.homehub.compose.ui.theme.SurfaceContainerHigh
import com.chapay.homehub.compose.ui.theme.TextMuted
import com.chapay.homehub.compose.ui.theme.TextPrimary

/**
 * Усі налаштування інвертора (QPIRI + QFLAG) зрозумілими назвами. Кнопка «і» розкриває
 * пояснення і типове значення для сонячної системи з LiFePO4 48 В; нетипові значення
 * підсвічені. Лише перегляд; для пріоритетів - кнопка «Змінити» на наявні екрани.
 */
@Composable
internal fun InverterConfigSheet(
    load: suspend () -> InverterSettings?,
    onBack: () -> Unit,
    onEditPriority: (String) -> Unit,
    write: (suspend (String) -> InverterSetResult)? = null,
    loadRanges: suspend () -> InverterChargeRanges? = { null },
    query: suspend (String) -> String? = { null },
) {
    var loading by remember { mutableStateOf(true) }
    var settings by remember { mutableStateOf<InverterSettings?>(null) }
    var failed by remember { mutableStateOf(false) }
    var reloadKey by remember { mutableIntStateOf(0) }
    var openKey by remember { mutableStateOf<String?>(null) }
    var eqSection by remember { mutableStateOf<com.chapay.homehub.compose.data.InverterConfigSection?>(null) }
    var editItem by remember { mutableStateOf<InverterConfigItem?>(null) }
    // Кількість елементів LiFePO4 (15S/16S) - від неї типові напруги й ⚠; пам'ятаємо на телефоні.
    val prefs = androidx.compose.ui.platform.LocalContext.current
        .getSharedPreferences("inverter_config", android.content.Context.MODE_PRIVATE)
    var cells by remember { mutableIntStateOf(prefs.getInt("cells", 16)) }
    // Результат останнього запису: (текст, чи це попередження).
    var lastWrite by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    // Запис, результат якого ще треба звірити після перечитування: (пункт, нове значення, чи було ACK).
    var pendingVerify by remember { mutableStateOf<Triple<InverterConfigItem, String, Boolean>?>(null) }

    fun currentValueOf(s: InverterSettings?, key: String): String? = s?.let {
        decodeInverterConfig(it.qpiriRaw, it.qflagRaw).sections.flatMap { sec -> sec.items }.firstOrNull { i -> i.key == key }?.value
    }

    fun verifyMessage(item: InverterConfigItem, newValue: String, acked: Boolean, now: String?): Pair<String, Boolean> = when {
        now == null -> (if (acked) "✓ ${item.label}: записано (перечитати не вдалось)" else
            "⚠ ${item.label}: інвертор не підтвердив і перечитати не вдалось — онови екран") to !acked
        now == newValue -> (if (acked) "✓ ${item.label}: $newValue" else
            "✓ ${item.label}: $newValue (інвертор відповів із запізненням, але значення застосовано)") to false
        else -> (if (acked) "⚠ Інвертор прийняв команду, але перечитане значення «${item.label}»: $now" else
            "⚠ ${item.label}: не застосовано, зараз $now") to true
    }

    val editing = editItem
    if (editing != null && write != null) {
        InverterConfigEditDialog(
            item = editing,
            loadRanges = loadRanges,
            write = write,
            onWritten = { newValue, fresh, unconfirmed ->
                editItem = null
                if (!unconfirmed && fresh != null && isGoodInverterResp(fresh.qpiriRaw)) {
                    val merged = mergeInverterConfigReads(settings, fresh)
                    settings = merged
                    // Звіряємо: чи перечитане значення справді стало таким, як просили.
                    lastWrite = verifyMessage(editing, newValue, true, currentValueOf(merged, editing.key))
                } else {
                    lastWrite = (if (unconfirmed) "Інвертор не підтвердив вчасно — перевіряю, чи застосувалось…"
                    else "✓ ${editing.label}: записано, перечитую…") to false
                    pendingVerify = Triple(editing, newValue, !unconfirmed)
                    reloadKey++
                }
            },
            onDismiss = { editItem = null },
        )
    }

    LaunchedEffect(reloadKey) {
        loading = true
        // Інвертор іноді відповідає "(NAK" (шум на RS232) - дочитуємо до 3 разів, зливаючи
        // з уже отриманим, щоб не загубити те, що прийшло з першої спроби.
        var merged: InverterSettings? = settings
        var anyAnswer = false
        var freshQpiri = false // цього разу прийшов справжній QPIRI (а не лише старий із злиття)
        for (attempt in 0 until 3) {
            val s = runCatching { load() }.getOrNull() ?: continue
            anyAnswer = true
            if (isGoodInverterResp(s.qpiriRaw)) freshQpiri = true
            val m = mergeInverterConfigReads(merged, s)
            merged = m
            settings = m
            if (inverterConfigComplete(m)) break
        }
        failed = !anyAnswer
        // Вирівнювальний заряд (QBEQI) - окремим запитом; стара прошивка без /api/inverter/query - просто без розділу.
        if (anyAnswer) runCatching { query("QBEQI") }.getOrNull()?.let { r -> com.chapay.homehub.compose.data.decodeEqualization(r)?.let { eqSection = it } }
        loading = false
        pendingVerify?.let { (item, newValue, acked) ->
            pendingVerify = null
            val fresh = merged?.takeIf { freshQpiri }
            lastWrite = verifyMessage(item, newValue, acked, currentValueOf(fresh, item.key))
        }
    }

    val decoded = remember(settings, cells) { settings?.let { decodeInverterConfig(it.qpiriRaw, it.qflagRaw, cells) } }
    val warnCount = (decoded?.sections?.sumOf { s -> s.items.count { it.warn != null } } ?: 0) + (eqSection?.items?.count { it.warn != null } ?: 0)

    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp).padding(top = 14.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack, modifier = Modifier.padding(end = 4.dp)) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Назад", tint = TextPrimary)
            }
            Text(
                "Налаштування інвертора",
                style = MaterialTheme.typography.titleMedium,
                color = TextPrimary,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            if (loading) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp).padding(end = 2.dp), strokeWidth = 2.dp, color = AccentPv)
                Spacer(Modifier.size(12.dp))
            } else {
                IconButton(onClick = { reloadKey++ }) {
                    Icon(Icons.Filled.Refresh, contentDescription = "Оновити", tint = TextMuted)
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp).padding(bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Батарея LiFePO4:", style = MaterialTheme.typography.labelMedium, color = TextMuted)
            listOf(15 to "15S (48 В)", 16 to "16S (51.2 В)").forEach { (n, label) ->
                val sel = cells == n
                Text(
                    label,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (sel) AccentPv else TextMuted,
                    fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal,
                    modifier = Modifier
                        .padding(start = 8.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (sel) SurfaceContainerHigh else androidx.compose.ui.graphics.Color.Transparent)
                        .clickable {
                            cells = n
                            prefs.edit().putInt("cells", n).apply()
                        }
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
        }
        Text(
            buildString {
                append("«і» — пояснення, типове значення для ${cells}S і «Змінити»")
                if (warnCount > 0) append(" · нетипових: $warnCount")
            },
            style = MaterialTheme.typography.labelSmall,
            color = if (warnCount > 0) AccentLoad else TextMuted,
            modifier = Modifier.padding(start = 18.dp, end = 18.dp, bottom = 6.dp),
        )
        lastWrite?.let { (text, isWarn) ->
            Text(
                text,
                style = MaterialTheme.typography.bodySmall,
                color = if (isWarn) AccentLoad else AccentPv,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(start = 18.dp, end = 18.dp, bottom = 6.dp).clickable { lastWrite = null },
            )
        }

        when {
            decoded == null && loading -> CenterNote("Читаю налаштування з інвертора…")
            decoded == null || (decoded.sections.isEmpty() && failed) ->
                CenterNote("Інвертор не відповів на запит налаштувань. Спробуй оновити.")
            decoded.sections.isEmpty() -> CenterNote("Інвертор не віддав налаштувань (QPIRI).")
            else -> LazyColumn(modifier = Modifier.fillMaxSize().padding(horizontal = 18.dp)) {
                (decoded.sections + listOfNotNull(eqSection)).forEach { section ->
                    item(key = "h_${section.title}") {
                        Text(
                            section.title.uppercase(),
                            style = MaterialTheme.typography.labelMedium,
                            color = AccentPv,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(top = 16.dp, bottom = 4.dp),
                        )
                    }
                    items(section.items, key = { it.key }) { item ->
                        ConfigRow(
                            item = item,
                            expanded = openKey == item.key,
                            onToggle = { openKey = if (openKey == item.key) null else item.key },
                            onEdit = when {
                                item.edit != null && write != null && !loading -> { { editItem = item } }
                                item.editFocus != null -> { { onEditPriority(item.editFocus) } }
                                else -> null
                            },
                            cells = cells,
                        )
                    }
                }
                decoded.flagsNote?.let { note ->
                    item(key = "flags_note") {
                        Text(
                            note,
                            style = MaterialTheme.typography.bodySmall,
                            color = TextMuted,
                            modifier = Modifier.padding(vertical = 14.dp),
                        )
                    }
                }
                item(key = "bottom_space") { Spacer(Modifier.height(24.dp)) }
            }
        }
    }
}

@Composable
private fun CenterNote(text: String) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Text(text, style = MaterialTheme.typography.bodyMedium, color = TextMuted)
    }
}

@Composable
private fun ConfigRow(
    item: InverterConfigItem,
    expanded: Boolean,
    onToggle: () -> Unit,
    onEdit: (() -> Unit)?,
    cells: Int,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                item.label,
                style = MaterialTheme.typography.bodyMedium,
                color = TextPrimary,
                modifier = Modifier.weight(1f).padding(end = 8.dp),
            )
            Text(
                (if (item.warn != null) "⚠ " else "") + item.value,
                style = MaterialTheme.typography.bodyMedium,
                color = if (item.warn != null) AccentLoad else AccentPv,
                fontWeight = if (item.warn != null) FontWeight.Bold else FontWeight.Normal,
                maxLines = 2,
                modifier = Modifier.padding(end = 2.dp),
            )
            IconButton(onClick = onToggle, modifier = Modifier.size(36.dp)) {
                Icon(
                    Icons.Outlined.Info,
                    contentDescription = "Пояснення",
                    tint = if (expanded) AccentPv else TextMuted,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        AnimatedVisibility(visible = expanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(SurfaceContainerHigh)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(item.info, style = MaterialTheme.typography.bodySmall, color = TextPrimary)
                if (item.typical.isNotBlank() && item.typical != "—") {
                    Column {
                        Text(
                            "Типово для LiFePO4 ${cells}S:",
                            style = MaterialTheme.typography.labelMedium,
                            color = AccentPv,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(item.typical, style = MaterialTheme.typography.bodySmall, color = TextPrimary)
                    }
                }
                item.warn?.let {
                    Text("⚠ $it", style = MaterialTheme.typography.bodySmall, color = AccentLoad)
                }
                if (onEdit != null) {
                    TextButton(onClick = onEdit, modifier = Modifier.align(Alignment.End)) {
                        Text("Змінити", color = AccentPv)
                    }
                }
            }
        }
        HorizontalDivider(color = OutlineSubtle, thickness = 0.5.dp)
    }
}
