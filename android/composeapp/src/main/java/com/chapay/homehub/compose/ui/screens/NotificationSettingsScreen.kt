package com.chapay.homehub.compose.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.platform.LocalContext
import com.chapay.homehub.compose.data.AlertMode
import com.chapay.homehub.compose.data.AppConfig
import com.chapay.homehub.compose.data.SirioCatalog
import com.chapay.homehub.compose.service.VoiceAnnouncer
import com.chapay.homehub.compose.ui.theme.SurfaceContainer
import com.chapay.homehub.compose.ui.theme.TextMuted

private data class NotifyItem(
    val label: String,
    val get: (AppConfig) -> Boolean,
    val with: (AppConfig, Boolean) -> AppConfig,
)

/** [checkboxes] - галочки замість перемикачів; [errorCodes] - під першим пунктом список E-кодів Sirio. */
private data class NotifyGroup(
    val card: String,
    val items: List<NotifyItem>,
    val checkboxes: Boolean = false,
    val errorCodes: Boolean = false,
)

// Перевантаження/захист АКБ - один спільний перемикач (notifyPowerOverload) на
// всі реле: бойлер1/насос ділять один фізичний захист load_controller, тож це не
// помилка дублювання, а те, як насправді влаштована прошивка (єдиний контур).
private val OVERLOAD_ITEM = NotifyItem(
    "Перевантаження / захист АКБ",
    { it.notifyPowerOverload },
    { c, v -> c.copy(notifyPowerOverload = v) },
)

private val GROUPS = listOf(
    NotifyGroup(
        "СОНЦЕ",
        listOf(NotifyItem("Поява/зникнення генерації", { it.notifyPvGeneration }, { c, v -> c.copy(notifyPvGeneration = v) })),
    ),
    NotifyGroup(
        "МЕРЕЖА",
        listOf(
            NotifyItem("Наявність напруги мережі", { it.notifyGridPresence }, { c, v -> c.copy(notifyGridPresence = v) }),
            NotifyItem("Реле мережі увімк./вимк.", { it.notifyGridRelay }, { c, v -> c.copy(notifyGridRelay = v) }),
            NotifyItem("Зміна режиму", { it.notifyGridMode }, { c, v -> c.copy(notifyGridMode = v) }),
        ),
    ),
    NotifyGroup(
        "НАВАНТАЖЕННЯ",
        listOf(
            NotifyItem("Зміна режиму", { it.notifyLoadMode }, { c, v -> c.copy(notifyLoadMode = v) }),
            OVERLOAD_ITEM,
        ),
    ),
    NotifyGroup("БОЙЛЕР 1", listOf(NotifyItem("Зміна режиму", { it.notifyBoiler1Mode }, { c, v -> c.copy(notifyBoiler1Mode = v) }), OVERLOAD_ITEM)),
    NotifyGroup("НАСОС", listOf(NotifyItem("Зміна режиму", { it.notifyPumpMode }, { c, v -> c.copy(notifyPumpMode = v) }), OVERLOAD_ITEM)),
    NotifyGroup("БОЙЛЕР 2", listOf(NotifyItem("Зміна режиму", { it.notifyBoiler2Mode }, { c, v -> c.copy(notifyBoiler2Mode = v) }), OVERLOAD_ITEM)),
    NotifyGroup("ВОРОТА", listOf(NotifyItem("Відчинено/зачинено", { it.notifyGateState }, { c, v -> c.copy(notifyGateState = v) }))),
    NotifyGroup(
        "НАСОС SIRIO",
        listOf(
            NotifyItem("Аварія (розшифрована)", { it.notifySirioError }, { c, v -> c.copy(notifySirioError = v) }),
            NotifyItem("Аварію знято", { it.notifySirioRecover }, { c, v -> c.copy(notifySirioRecover = v) }),
            NotifyItem("Пуск двигуна", { it.notifySirioMotor }, { c, v -> c.copy(notifySirioMotor = v) }),
            NotifyItem("Зупинка двигуна", { it.notifySirioMotorStop }, { c, v -> c.copy(notifySirioMotorStop = v) }),
            NotifyItem("Standby / Робота частотника", { it.notifySirioMode }, { c, v -> c.copy(notifySirioMode = v) }),
            NotifyItem("Зв'язок втрачено / відновлено", { it.notifySirioLink }, { c, v -> c.copy(notifySirioLink = v) }),
        ),
        checkboxes = true,
        errorCodes = true,
    ),
    NotifyGroup(
        "ЗАГАЛЬНЕ",
        listOf(NotifyItem("Модуль не відповідає", { it.notifyModuleOffline }, { c, v -> c.copy(notifyModuleOffline = v) })),
    ),
)

/**
 * Дерево "картка -> повідомлення, які вона надсилає": кожна група відповідає
 * картці дашборда (СОНЦЕ/МЕРЕЖА/НАВАНТАЖЕННЯ/...), розгортається дотиком, а
 * всередині - перемикачі саме тих notify*-полів AppConfig, які ця картка реально
 * може надіслати (фонова служба - [com.chapay.homehub.compose.service.EventPollingService]
 * - перевіряє їх перед кожним сповіщенням).
 *
 * "Перевантаження/захист АКБ" повторюється під кількома картками навмисно - у
 * прошивці бойлер1/насос і так ділять один фізичний захисний контур, тож це
 * один і той самий перемикач (notifyPowerOverload), а не випадковий дубль.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotificationSettingsScreen(config: AppConfig, onSave: (AppConfig) -> Unit, onBack: () -> Unit) {
    var working by remember { mutableStateOf(config) }
    var expanded by remember { mutableStateOf(setOf("СОНЦЕ")) }
    val context = LocalContext.current
    LaunchedEffect(Unit) { VoiceAnnouncer.warmUpSystem(context) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Сповіщення") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Назад")
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
        ) {
            Text(
                "Для кожної картки дашборда - які саме її події надсилати сповіщенням. " +
                    "Фонова служба має бути увімкнена (перемикач вище), інакше сповіщення не прийдуть, " +
                    "навіть якщо тут усе позначено.",
                style = MaterialTheme.typography.bodySmall,
                color = TextMuted,
            )
            Spacer(Modifier.height(12.dp))

            AlertModeCard(working, onChange = { working = it }, onPreview = { VoiceAnnouncer.preview(context, working) })
            Spacer(Modifier.height(8.dp))

            GROUPS.forEach { group ->
                val isExpanded = group.card in expanded
                Card(
                    colors = CardDefaults.cardColors(containerColor = SurfaceContainer),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                            ) { expanded = if (isExpanded) expanded - group.card else expanded + group.card }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(group.card, style = MaterialTheme.typography.titleSmall)
                        Icon(
                            imageVector = if (isExpanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                            contentDescription = if (isExpanded) "Згорнути" else "Розгорнути",
                        )
                    }
                    if (isExpanded) {
                        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
                            group.items.forEachIndexed { index, item ->
                                if (group.checkboxes) {
                                    CheckRow(item.label, item.get(working)) { working = item.with(working, it) }
                                } else {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(item.label, style = MaterialTheme.typography.bodyMedium)
                                        Switch(
                                            checked = item.get(working),
                                            onCheckedChange = { working = item.with(working, it) },
                                        )
                                    }
                                }
                                if (group.errorCodes && index == 0) {
                                    val enabled = working.notifySirioError
                                    Column(modifier = Modifier.padding(start = 28.dp)) {
                                        SirioCatalog.ERROR_NAMES.toSortedMap().forEach { (code, name) ->
                                            CheckRow(
                                                "E$code  $name",
                                                code !in working.sirioMutedErrors,
                                                enabled = enabled,
                                                small = true,
                                            ) { on ->
                                                working = working.copy(
                                                    sirioMutedErrors = if (on) working.sirioMutedErrors - code else working.sirioMutedErrors + code,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                    }
                }
            }

            Spacer(Modifier.height(20.dp))
            Button(
                onClick = { onSave(working); onBack() },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Зберегти")
            }
        }
    }
}

@Composable
private fun CheckRow(
    label: String,
    checked: Boolean,
    enabled: Boolean = true,
    small: Boolean = false,
    onChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled) { onChange(!checked) }
            .padding(vertical = if (small) 0.dp else 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = onChange, enabled = enabled)
        Text(
            label,
            style = if (small) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium,
            color = if (enabled) MaterialTheme.colorScheme.onSurface else TextMuted,
        )
    }
}

@Composable
private fun ChipRow(options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        options.forEach { (value, title) ->
            FilterChip(selected = value == selected, onClick = { onSelect(value) }, label = { Text(title) })
        }
    }
}

/**
 * «Як сповіщати»: звук каналу / голос / обидва / беззвучно; голос - Поліна чи
 * Остап (нейронні записи фраз, як у дроні) або системний TTS телефона;
 * швидкість, гучність, нічна тиша й кнопка перевірки.
 */
@Composable
private fun AlertModeCard(cfg: AppConfig, onChange: (AppConfig) -> Unit, onPreview: () -> Unit) {
    val systemVoices by VoiceAnnouncer.systemVoices.collectAsState()
    Card(
        colors = CardDefaults.cardColors(containerColor = SurfaceContainer),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text("ЯК СПОВІЩАТИ", style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(6.dp))
            ChipRow(
                listOf(
                    AlertMode.VOICE to "🗣 Голос",
                    AlertMode.SOUND to "🔔 Звук",
                    AlertMode.BOTH to "🔔+🗣 Звук і голос",
                    AlertMode.SILENT to "🔕 Беззвучно",
                ),
                cfg.alertMode,
            ) { onChange(cfg.copy(alertMode = it)) }

            if (AlertMode.speaks(cfg.alertMode)) {
                Spacer(Modifier.height(10.dp))
                Text("Голос", style = MaterialTheme.typography.labelLarge)
                ChipRow(
                    listOf("polina" to "Поліна", "ostap" to "Остап", "system" to "Системний"),
                    cfg.voiceName,
                ) { onChange(cfg.copy(voiceName = it)) }
                if (cfg.voiceName == "system") {
                    if (systemVoices.isEmpty()) {
                        Text(
                            "Українських голосів у рушії TTS не знайдено - встанови «Синтез мовлення Google» і завантаж українську мову.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextMuted,
                        )
                    } else {
                        ChipRow(
                            listOf("" to "Найкращий") + systemVoices.map { it.name to it.label },
                            cfg.systemVoice,
                        ) { onChange(cfg.copy(systemVoice = it)) }
                    }
                } else {
                    Text(
                        "Нейронний голос для всіх типових подій; рідкісні нестандартні фрази читає системний голос.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextMuted,
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text("Швидкість: ${"%.2f".format(cfg.voiceRate)}×", style = MaterialTheme.typography.bodySmall)
                Slider(
                    value = cfg.voiceRate,
                    onValueChange = { onChange(cfg.copy(voiceRate = (it * 20).toInt() / 20f)) },
                    valueRange = 0.7f..1.4f,
                )
                Text("Гучність голосу: ${(cfg.voiceVolume * 100).toInt()}%", style = MaterialTheme.typography.bodySmall)
                Slider(
                    value = cfg.voiceVolume,
                    onValueChange = { onChange(cfg.copy(voiceVolume = (it * 20).toInt() / 20f)) },
                    valueRange = 0.2f..1.0f,
                )
                Text("Підсилення: +${cfg.voiceBoostDb} дБ", style = MaterialTheme.typography.bodySmall)
                Slider(
                    value = cfg.voiceBoostDb.toFloat(),
                    onValueChange = { onChange(cfg.copy(voiceBoostDb = it.toInt())) },
                    valueRange = 0f..12f,
                    steps = 11,
                )
                Text("Гучність телефона, якою керується голос", style = MaterialTheme.typography.labelLarge)
                ChipRow(
                    listOf("alarm" to "⏰ Будильник", "notification" to "🔔 Сповіщення", "media" to "🎵 Медіа"),
                    cfg.voiceStream,
                ) { onChange(cfg.copy(voiceStream = it)) }
                OutlinedButton(onClick = onPreview, modifier = Modifier.fillMaxWidth()) { Text("▶ Перевірити голос") }
                Text(
                    "Будильник зазвичай найгучніший і не залежить від гучності сповіщень. " +
                        "Підсилення має обмежувач - не хрипить. У беззвучному й вібро-режимі голос мовчить.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextMuted,
                )
            }

            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Нічна тиша", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "Некритичні події - мовчки (лише в шторці); аварії, захисти, зникнення мережі чи зв'язку звучать завжди.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextMuted,
                    )
                }
                Switch(checked = cfg.quietNight, onCheckedChange = { onChange(cfg.copy(quietNight = it)) })
            }
            if (cfg.quietNight) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    HourStepper("з", cfg.quietFromHour) { onChange(cfg.copy(quietFromHour = it)) }
                    Spacer(Modifier.width(16.dp))
                    HourStepper("до", cfg.quietToHour) { onChange(cfg.copy(quietToHour = it)) }
                }
            }
        }
    }
}

@Composable
private fun HourStepper(label: String, hour: Int, onChange: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        IconButton(onClick = { onChange((hour + 23) % 24) }) { Text("−") }
        Text("%02d:00".format(hour), style = MaterialTheme.typography.titleSmall)
        IconButton(onClick = { onChange((hour + 1) % 24) }) { Text("+") }
    }
}
