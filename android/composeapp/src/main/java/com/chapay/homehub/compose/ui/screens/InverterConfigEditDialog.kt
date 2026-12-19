package com.chapay.homehub.compose.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import com.chapay.homehub.compose.data.InverterChargeRanges
import com.chapay.homehub.compose.data.InverterConfigItem
import com.chapay.homehub.compose.data.InverterEditChoice
import com.chapay.homehub.compose.data.InverterEditCurrent
import com.chapay.homehub.compose.data.InverterEditVolts
import com.chapay.homehub.compose.data.InverterSetResult
import com.chapay.homehub.compose.data.InverterSettings
import com.chapay.homehub.compose.ui.theme.AccentLoad
import com.chapay.homehub.compose.ui.theme.AccentPv
import com.chapay.homehub.compose.ui.theme.TextMuted
import com.chapay.homehub.compose.ui.theme.TextPrimary
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.roundToInt

private fun fmtV(v: Double) = "%.1f В".format(Locale.US, v)

/**
 * Зміна одного налаштування інвертора: вибір значення → «було → стане» → запис →
 * перечитані налаштування повертаються в onWritten.
 */
@Composable
internal fun InverterConfigEditDialog(
    item: InverterConfigItem,
    loadRanges: suspend () -> InverterChargeRanges?,
    write: suspend (String) -> InverterSetResult,
    // unconfirmed = відповіді не дочекались: екран перечитає інвертор і сам скаже, чи застосувалось.
    onWritten: (newValue: String, settings: InverterSettings?, unconfirmed: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val edit = item.edit ?: return
    val scope = rememberCoroutineScope()
    var confirming by remember { mutableStateOf(false) }
    var writing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf<String?>(null) }

    // --- стан вибору для кожного типу редагування ---
    var volts by remember {
        mutableDoubleStateOf(
            (edit as? InverterEditVolts)?.let { e ->
                val v0 = (e.current?.takeIf { it > 0.0 } ?: ((e.min + e.max) / 2)).coerceIn(e.min, e.max)
                if (e.step >= 1.0) Math.round(v0).toDouble().coerceIn(e.min, e.max) else v0
            } ?: 0.0,
        )
    }
    var full by remember { mutableStateOf((edit as? InverterEditVolts)?.let { it.allowFull && it.current == 0.0 } ?: false) }
    var choiceIdx by remember { mutableStateOf((edit as? InverterEditChoice)?.options?.indexOfFirst { it.current } ?: -1) }
    var amps by remember { mutableStateOf((edit as? InverterEditCurrent)?.current) }
    var ranges by remember { mutableStateOf<List<Int>?>(null) }
    var rangesFromInverter by remember { mutableStateOf(false) }

    if (edit is InverterEditCurrent) {
        LaunchedEffect(Unit) {
            val r = runCatching { loadRanges() }.getOrNull()
            val list = r?.let { if (edit.ac) it.acCharge else it.charge }.orEmpty()
            rangesFromInverter = list.isNotEmpty()
            ranges = if (list.isNotEmpty()) (list + listOfNotNull(edit.current)).distinct().sorted() else edit.fallback()
        }
    }

    // --- що буде записано ---
    val newLabel: String
    val cmds: List<String>
    val changed: Boolean
    val liveWarn: String?
    when (edit) {
        is InverterEditVolts -> {
            val v = if (full) 0.0 else volts
            newLabel = if (full) "FUL (після повного заряду)" else fmtV(v)
            cmds = listOf(edit.cmd(v))
            changed = edit.current == null || (edit.current * 10).roundToInt() != (v * 10).roundToInt()
            liveWarn = edit.check(v)
        }
        is InverterEditChoice -> {
            val opt = edit.options.getOrNull(choiceIdx)
            newLabel = opt?.label ?: "—"
            cmds = listOfNotNull(opt?.cmd)
            changed = opt != null && !opt.current
            liveWarn = null
        }
        is InverterEditCurrent -> {
            val a = amps
            newLabel = a?.let { "$it А" } ?: "—"
            cmds = a?.let { edit.cmds(it) }.orEmpty()
            changed = a != null && a != edit.current
            liveWarn = null
        }
    }

    fun doWrite() {
        writing = true
        error = null
        scope.launch {
            var result: InverterSetResult? = null
            for ((i, cmd) in cmds.withIndex()) {
                if (i > 0) {
                    // Перший формат інвертор відхилив - пробуємо інший (між записами прошивка вимагає 5 с).
                    status = "Інвертор не прийняв ${cmds[i - 1]}, пробую $cmd…"
                    delay(5_500)
                }
                result = write(cmd)
                if (result.ok || result.error?.contains("NAK") != true) break
            }
            writing = false
            status = null
            val r = result
            when {
                r != null && r.ok -> onWritten(newLabel, r.settings, false)
                r != null && r.unconfirmed -> onWritten(newLabel, null, true)
                else -> error = r?.error ?: "Немає команди для запису"
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!writing) onDismiss() },
        properties = DialogProperties(dismissOnClickOutside = !writing, dismissOnBackPress = !writing),
        title = { Text(item.label, fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (!confirming) {
                    Text("Зараз: ${item.value}", style = MaterialTheme.typography.bodySmall, color = TextMuted)
                    when (edit) {
                        is InverterEditVolts -> VoltsPicker(
                            edit = edit,
                            value = volts,
                            full = full,
                            onValue = { volts = it },
                            onFull = { full = it },
                        )
                        is InverterEditChoice -> edit.options.forEachIndexed { i, opt ->
                            Row(
                                modifier = Modifier.fillMaxWidth().clickable { choiceIdx = i },
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RadioButton(selected = choiceIdx == i, onClick = { choiceIdx = i })
                                Text(
                                    opt.label + if (opt.current) "  (зараз)" else "",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = TextPrimary,
                                )
                            }
                        }
                        is InverterEditCurrent -> {
                            val list = ranges
                            if (list == null) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = AccentPv)
                                    Text("Питаю в інвертора дозволені значення…", style = MaterialTheme.typography.bodySmall, color = TextMuted)
                                }
                            } else {
                                if (!rangesFromInverter) {
                                    Text(
                                        "Інвертор не віддав список дозволених значень — показую типові; невідповідне він відхилить.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = TextMuted,
                                    )
                                }
                                list.chunked(4).forEach { row ->
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                                        row.forEach { a ->
                                            val sel = a == amps
                                            OutlinedButton(
                                                onClick = { amps = a },
                                                modifier = Modifier.weight(1f),
                                                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 2.dp, vertical = 4.dp),
                                            ) {
                                                Text(
                                                    "$a А",
                                                    color = if (sel) AccentPv else TextPrimary,
                                                    fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal,
                                                )
                                            }
                                        }
                                        repeat(4 - row.size) { androidx.compose.foundation.layout.Spacer(Modifier.weight(1f)) }
                                    }
                                }
                            }
                        }
                    }
                    liveWarn?.let { Text("⚠ $it", style = MaterialTheme.typography.bodySmall, color = AccentLoad) }
                } else {
                    Text("Було: ${item.value}", style = MaterialTheme.typography.bodyMedium, color = TextMuted)
                    Text("Стане: $newLabel", style = MaterialTheme.typography.titleMedium, color = AccentPv, fontWeight = FontWeight.Bold)
                    liveWarn?.let { Text("⚠ $it", style = MaterialTheme.typography.bodySmall, color = AccentLoad) }
                    edit.caution?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = AccentLoad) }
                    Text(
                        "Значення буде записано в пам'ять інвертора (команда ${cmds.firstOrNull() ?: "—"}). " +
                            "Після запису налаштування перечитаються з інвертора.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextMuted,
                    )
                    if (writing) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = AccentPv)
                            Text(status ?: "Записую…", style = MaterialTheme.typography.bodySmall, color = TextMuted)
                        }
                    }
                }
                error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = AccentLoad, fontWeight = FontWeight.Bold) }
            }
        },
        confirmButton = {
            if (!confirming) {
                TextButton(onClick = { confirming = true; error = null }, enabled = changed && cmds.isNotEmpty()) { Text("Далі") }
            } else {
                TextButton(onClick = { doWrite() }, enabled = !writing) { Text(if (error != null) "Спробувати ще" else "Записати") }
            }
        },
        dismissButton = {
            if (!writing) {
                TextButton(onClick = { if (confirming) { confirming = false; error = null } else onDismiss() }) {
                    Text(if (confirming) "Назад" else "Скасувати")
                }
            }
        },
    )
}

@Composable
private fun VoltsPicker(
    edit: InverterEditVolts,
    value: Double,
    full: Boolean,
    onValue: (Double) -> Unit,
    onFull: (Boolean) -> Unit,
) {
    fun step(d: Double) = onValue(((value + d) * 10).roundToInt().div(10.0).coerceIn(edit.min, edit.max))
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (edit.allowFull) {
            Row(Modifier.fillMaxWidth().clickable { onFull(!full) }, verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = full, onCheckedChange = onFull)
                Text("FUL — лише після повного заряду", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
            }
        }
        if (!full) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                StepButton("−1", Modifier.weight(1f)) { step(-1.0) }
                if (edit.step < 1.0) StepButton("−0.1", Modifier.weight(1f)) { step(-0.1) }
                Column(Modifier.weight(1.6f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(fmtV(value), fontSize = 22.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
                    Text("≈ ${"%.2f".format(Locale.US, value / edit.cells)} В/ел.", style = MaterialTheme.typography.labelSmall, color = TextMuted)
                }
                if (edit.step < 1.0) StepButton("+0.1", Modifier.weight(1f)) { step(0.1) }
                StepButton("+1", Modifier.weight(1f)) { step(1.0) }
            }
            Text(
                "Межі інвертора: ${fmtV(edit.min)} … ${fmtV(edit.max)}" +
                    (if (edit.step >= 1.0) ", крок 1 В" else ", крок 0.1 В") + " · розрахунок на ${edit.cells}S LiFePO4",
                style = MaterialTheme.typography.labelSmall,
                color = TextMuted,
            )
        }
    }
}

@Composable
private fun StepButton(label: String, modifier: Modifier, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.padding(0.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 0.dp, vertical = 6.dp),
    ) {
        Text(label, fontSize = 13.sp, color = TextPrimary)
    }
}
