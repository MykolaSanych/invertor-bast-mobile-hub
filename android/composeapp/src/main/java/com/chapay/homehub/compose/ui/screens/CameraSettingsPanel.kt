package com.chapay.homehub.compose.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.chapay.homehub.compose.data.CameraCatalog
import com.chapay.homehub.compose.data.CameraPrefs
import com.chapay.homehub.compose.data.CameraState
import com.chapay.homehub.compose.data.MqttHub
import com.chapay.homehub.compose.ui.theme.OutlineSubtle
import com.chapay.homehub.compose.ui.theme.StatusAlert
import com.chapay.homehub.compose.ui.theme.TextMuted
import com.chapay.homehub.compose.ui.theme.TextPrimary
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Бурштиновий акцент для стану «хмара відкрита» (не червоний — це не тривога). */
private val CloudAmber = Color(0xFFFFB020)

/**
 * Налаштування однієї камери - панель під «☰» на повноекранному перегляді.
 * Частина живе в застосунку ([CameraPrefs]: орієнтація, сповіщення про рух,
 * автозапис), частина - команди камері через місток (день/ніч, яскравість,
 * функції, хмара, перезавантаження).
 */
@Composable
fun CameraSettingsPanel(
    cam: CameraState?,
    camId: String,
    prefs: CameraPrefs,
    onPrefs: (CameraPrefs) -> Unit,
    recording: Boolean,
    onToggleRecord: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    var cmdError by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var confirmReboot by remember { mutableStateOf(false) }
    var confirmCloudOpen by remember { mutableStateOf(false) }
    var cloudWant by remember { mutableStateOf<String?>(null) }
    val pending = remember { mutableStateMapOf<String, Boolean>() }
    val online = cam?.online == true

    fun send(cmd: String, value: String? = null, after: () -> Unit = {}) {
        scope.launch {
            busy = true
            val r = MqttHub.command(camId, cmd, value)
            cmdError = CameraCatalog.commandError(r)?.let { "${commandTitle(cmd)}: $it" }
            busy = false
            after()
        }
    }

    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(cam?.name ?: camId, style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            if (busy) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
        }

        // ---- Орієнтація
        Section("Орієнтація")
        ChipRow(listOf(0, 90, 180, 270).map { it to "$it°" }, prefs.rotation) { onPrefs(prefs.copy(rotation = it)) }
        SwitchRow("Дзеркально", "лише на екрані", prefs.mirror) { onPrefs(prefs.copy(mirror = it)) }

        // ---- Сповіщення про рух
        Section("Сповіщення про рух")
        SwitchRow("Сповіщати", "голосом і в шторці, навіть коли застосунок закрито", prefs.motionAlerts) {
            onPrefs(prefs.copy(motionAlerts = it))
        }
        Text("Години", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
        ChipRow(
            listOf("all" to "Цілодобово", "night" to "Ніч 22–07", "custom" to "Свої"),
            when {
                prefs.allDay -> "all"
                prefs.alertFromHour == 22 && prefs.alertToHour == 7 -> "night"
                else -> "custom"
            },
        ) { v ->
            onPrefs(
                when (v) {
                    "all" -> prefs.copy(alertFromHour = 0, alertToHour = 0)
                    "night" -> prefs.copy(alertFromHour = 22, alertToHour = 7)
                    else -> prefs.copy(alertFromHour = 8, alertToHour = 20)
                },
            )
        }
        if (!prefs.allDay) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                HourStep("з", prefs.alertFromHour) { onPrefs(prefs.copy(alertFromHour = it)) }
                Spacer(Modifier.width(12.dp))
                HourStep("до", prefs.alertToHour) { onPrefs(prefs.copy(alertToHour = it)) }
            }
        }
        Text("Пауза між сповіщеннями", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
        ChipRow(listOf(0 to "кожне", 1 to "1 хв", 5 to "5 хв", 15 to "15 хв", 30 to "30 хв", 60 to "1 год"), prefs.cooldownMin) {
            onPrefs(prefs.copy(cooldownMin = it))
        }
        SwitchRow(
            "Лише людина / авто",
            "якщо камера розрізняє; камера, що шле лише «рух», тоді мовчатиме",
            prefs.humanOnly,
        ) { onPrefs(prefs.copy(humanOnly = it)) }

        // ---- Запис
        Section("Запис на телефон")
        Button(
            onClick = onToggleRecord,
            enabled = recording || online,
            colors = if (recording) ButtonDefaults.buttonColors(containerColor = StatusAlert) else ButtonDefaults.buttonColors(),
            modifier = Modifier.fillMaxWidth(),
        ) { Text(if (recording) "■ Зупинити запис" else "● Почати запис") }
        Text("Автозапис при тривозі", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
        ChipRow(listOf(0 to "вимк.", 15 to "15 с", 30 to "30 с", 60 to "1 хв", 120 to "2 хв"), prefs.autoRecordSec) {
            onPrefs(prefs.copy(autoRecordSec = it))
        }
        Hint("Кліпи HD без звуку - у Фільми/HomeHub (Галерея). Автозапис - у години сповіщень; нова тривога під час запису подовжує кліп.")

        // ---- Зображення (команди камері)
        if (cam != null && ("daynight" in cam.supported || cam.brightness != null)) {
            Section("Зображення")
            if ("daynight" in cam.supported) {
                var dnWant by remember(cam.id) { mutableStateOf<String?>(null) }
                LaunchedEffect(cam.irCut) { dnWant = null }
                val cur = dnWant ?: when (cam.irCut?.uppercase()) {
                    "ON" -> "DAY"
                    "OFF" -> "NIGHT"
                    else -> "AUTO"
                }
                Text("День / ніч", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                ChipRow(listOf("AUTO" to "Авто", "DAY" to "День", "NIGHT" to "Ніч"), cur, enabled = online) { v ->
                    dnWant = v; send("daynight", v)
                }
            }
            if ("brightness" in cam.supported && cam.brightness != null) {
                var br by remember(cam.id, cam.brightness) { mutableStateOf(cam.brightness.toFloat()) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Яскравість", style = MaterialTheme.typography.bodyMedium, color = TextPrimary, modifier = Modifier.weight(1f))
                    Text("${br.toInt()}", style = MaterialTheme.typography.bodySmall, color = TextMuted)
                }
                Slider(
                    value = br,
                    onValueChange = { br = it },
                    onValueChangeFinished = { send("brightness", br.toInt().toString()) },
                    valueRange = 0f..100f,
                    enabled = online,
                )
            }
        }

        // ---- Функції камери (Dahua-місток; ONVIF їх зазвичай не має)
        val keys = cam?.let { c ->
            c.supported.ifEmpty { c.features.filterValues { it != null }.keys.toList() }
                .filter { it !in CameraCatalog.NON_TOGGLE && it != "preset" }
        }.orEmpty()
        if (cam != null && keys.isNotEmpty()) {
            Section("Функції")
            keys.forEach { key ->
                val want = pending[key]
                SwitchRow(
                    CameraCatalog.featureTitle(key),
                    CameraCatalog.FEATURE_HINTS[key],
                    want ?: (cam.features[key] == true),
                    enabled = online && want == null,
                ) { on ->
                    pending[key] = on
                    send(key, if (on) "ON" else "OFF") { pending.remove(key) }
                }
            }
        }

        // ---- Хмара Imou
        if (cam != null && cam.cloudManaged) {
            LaunchedEffect(cam.cloud, cam.cloudBusy, cam.cloudError) {
                if (!cam.cloudBusy && (cam.cloud == cloudWant || cam.cloudError != null)) cloudWant = null
            }
            Section("Хмара Imou")
            val cloudOpen = cloudWant?.let { it == "open" } ?: (cam.cloud == "open")
            val cloudBusy = cam.cloudBusy || cloudWant != null
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    if (cloudOpen) Icons.Filled.Cloud else Icons.Filled.CloudOff,
                    contentDescription = null,
                    tint = if (cloudOpen) CloudAmber else TextMuted,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text("Доступ в інтернет", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                    Text(
                        when {
                            cam.cloud == null && !cloudBusy -> "стан невідомий"
                            cloudOpen -> "відкрито" + (cam.cloudUntilSec?.let { ", закриється о ${hhmm(it * 1000)}" } ?: "")
                            else -> "закрито — камера лише локально"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (cloudOpen) CloudAmber else TextMuted,
                    )
                }
                if (cloudBusy) CircularProgressIndicator(Modifier.size(16.dp).padding(end = 4.dp), strokeWidth = 2.dp)
                Switch(
                    checked = cloudOpen,
                    enabled = !cloudBusy,
                    onCheckedChange = { on ->
                        if (on) confirmCloudOpen = true else { cloudWant = "closed"; send("cloud", "close") }
                    },
                )
            }
            cam.cloudError?.let { Text("Хмара: $it", style = MaterialTheme.typography.bodySmall, color = StatusAlert) }
        }

        // ---- Камера
        Section("Камера")
        if (cam != null) {
            Hint(
                listOfNotNull(
                    cam.model,
                    cam.serial?.let { "S/N $it" },
                    cam.fw?.let { "ПЗ $it" },
                    cam.mainUrl?.substringAfter("@", cam.mainUrl)?.substringAfter("://")?.substringBefore('/')?.substringBefore(':'),
                ).joinToString(" · ").ifEmpty { cam.id },
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { send("refresh") }, enabled = online) { Text("Оновити стан") }
            OutlinedButton(onClick = { confirmReboot = true }, enabled = online) { Text("Перезавантажити") }
        }
        cam?.error?.let { Text("Місток: $it", style = MaterialTheme.typography.bodySmall, color = StatusAlert) }
        cmdError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = StatusAlert) }
        Spacer(Modifier.height(24.dp))
    }

    if (confirmReboot) {
        AlertDialog(
            onDismissRequest = { confirmReboot = false },
            title = { Text("Перезавантажити ${cam?.name ?: camId}?") },
            text = { Text("Камера буде недоступна приблизно хвилину.") },
            confirmButton = { TextButton(onClick = { confirmReboot = false; send("reboot") }) { Text("Перезавантажити") } },
            dismissButton = { TextButton(onClick = { confirmReboot = false }) { Text("Скасувати") } },
        )
    }
    if (confirmCloudOpen) {
        AlertDialog(
            onDismissRequest = { confirmCloudOpen = false },
            title = { Text("Відкрити доступ в інтернет?") },
            text = {
                Text(
                    "Камера під'єднається до хмари Imou — застосунок Imou зможе повністю її налаштувати " +
                        "(зони руху, сирена, архів). Доступ сам закриється за таймером.",
                )
            },
            confirmButton = {
                TextButton(onClick = { confirmCloudOpen = false; cloudWant = "open"; send("cloud", "open") }) { Text("Відкрити") }
            },
            dismissButton = { TextButton(onClick = { confirmCloudOpen = false }) { Text("Скасувати") } },
        )
    }
}

@Composable
private fun Section(title: String) {
    HorizontalDivider(color = OutlineSubtle, modifier = Modifier.padding(top = 4.dp))
    Text(title.uppercase(), style = MaterialTheme.typography.labelLarge, color = TextMuted)
}

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = TextMuted)
}

@Composable
private fun SwitchRow(title: String, hint: String?, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
            hint?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = TextMuted) }
        }
        Switch(checked = checked, enabled = enabled, onCheckedChange = onChange)
    }
}

@Composable
private fun <T> ChipRow(options: List<Pair<T, String>>, selected: T, enabled: Boolean = true, onSelect: (T) -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        options.forEach { (v, title) ->
            FilterChip(selected = v == selected, enabled = enabled, onClick = { onSelect(v) }, label = { Text(title) })
        }
    }
}

@Composable
private fun HourStep(label: String, hour: Int, onChange: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
        TextButton(onClick = { onChange((hour + 23) % 24) }) { Text("−") }
        Box(
            Modifier
                .border(1.dp, OutlineSubtle, RoundedCornerShape(8.dp))
                .background(Color.White.copy(alpha = 0.04f), RoundedCornerShape(8.dp))
                .padding(horizontal = 8.dp, vertical = 4.dp),
        ) { Text("%02d:00".format(hour), style = MaterialTheme.typography.titleSmall, color = TextPrimary) }
        TextButton(onClick = { onChange((hour + 1) % 24) }) { Text("+") }
    }
}

private fun hhmm(atMs: Long): String = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(atMs))

private fun commandTitle(cmd: String) = when (cmd) {
    "reboot" -> "Перезавантаження"
    "daynight" -> "День/ніч"
    "brightness" -> "Яскравість"
    "refresh" -> "Оновлення"
    "cloud" -> "Хмара"
    else -> CameraCatalog.featureTitle(cmd)
}
