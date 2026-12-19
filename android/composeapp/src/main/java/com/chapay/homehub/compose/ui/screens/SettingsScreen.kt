package com.chapay.homehub.compose.ui.screens

import androidx.compose.foundation.layout.Column
import com.chapay.homehub.compose.data.StatusRepository
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.chapay.homehub.compose.data.AppConfig
import com.chapay.homehub.compose.data.MainTab
import com.chapay.homehub.compose.data.MqttHub
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Checkbox
import androidx.compose.material3.TextButton
import androidx.compose.runtime.mutableStateMapOf
import com.chapay.homehub.compose.ui.theme.TextMuted

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    config: AppConfig,
    onSave: (AppConfig) -> Unit,
    onBack: () -> Unit,
    repository: StatusRepository,
    onOpenNotifications: () -> Unit = {},
) {
    var cacheStats by remember { mutableStateOf(repository.chartCacheStats()) }
    var confirmClear by remember { mutableStateOf(false) }
    var inverterUrl by remember { mutableStateOf(config.inverterBaseUrl) }
    var inverterPass by remember { mutableStateOf(config.inverterPassword) }
    var inverterEnabled by remember { mutableStateOf(config.inverterEnabled) }

    var loadUrl by remember { mutableStateOf(config.loadControllerBaseUrl) }
    var loadPass by remember { mutableStateOf(config.loadControllerPassword) }
    var loadEnabled by remember { mutableStateOf(config.loadControllerEnabled) }

    var garageUrl by remember { mutableStateOf(config.garageBaseUrl) }
    var garagePass by remember { mutableStateOf(config.garagePassword) }
    var garageEnabled by remember { mutableStateOf(config.garageEnabled) }

    var sirioUrl by remember { mutableStateOf(config.sirioBaseUrl) }
    var sirioPin by remember { mutableStateOf(config.sirioAdvancedPin) }
    var sirioEnabled by remember { mutableStateOf(config.sirioEnabled) }

    var pollSec by remember { mutableStateOf(config.pollIntervalSec.toString()) }

    var bgServiceEnabled by remember { mutableStateOf(config.backgroundServiceEnabled) }

    var routerEnabled by remember { mutableStateOf(config.routerEnabled) }
    var routerHost by remember { mutableStateOf(config.routerHost) }
    var routerPort by remember { mutableStateOf(config.routerPort.toString()) }
    var routerUser by remember { mutableStateOf(config.routerUser) }
    var routerPass by remember { mutableStateOf(config.routerPassword) }
    var routerHttps by remember { mutableStateOf(config.routerHttps) }

    var mqttEnabled by remember { mutableStateOf(config.mqttEnabled) }
    var mqttHost by remember { mutableStateOf(config.mqttHost) }
    var mqttPort by remember { mutableStateOf(config.mqttPort.toString()) }
    var mqttUser by remember { mutableStateOf(config.mqttUser) }
    var mqttPass by remember { mutableStateOf(config.mqttPassword) }
    var historyServerEnabled by remember { mutableStateOf(config.historyServerEnabled) }
    var historyServerUrl by remember { mutableStateOf(config.historyServerUrl) }
    var tabOrder by remember { mutableStateOf(MainTab.order(config.tabOrder)) }
    var hiddenTabs by remember { mutableStateOf(MainTab.hidden(config.hiddenTabs)) }

    var camUser by remember { mutableStateOf(config.cameraUser) }
    var camPass by remember { mutableStateOf(config.cameraPassword) }
    var camGo2rtc by remember { mutableStateOf(config.cameraGo2rtcBase) }
    val camPasses = remember { mutableStateMapOf<String, String>().apply { putAll(config.cameraPasswords) } }
    val knownCameras by MqttHub.cameras.collectAsState()

    val mqttConnected by com.chapay.homehub.compose.data.MqttHub.connected.collectAsState()
    val mqttError by com.chapay.homehub.compose.data.MqttHub.lastError.collectAsState()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Налаштування") },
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
            TabsSection(
                order = tabOrder,
                hidden = hiddenTabs,
                onOrderChange = { tabOrder = it },
                onHiddenChange = { hiddenTabs = it },
            )
            Spacer(Modifier.height(20.dp))
            DeviceSection(
                title = "Інвертор",
                url = inverterUrl,
                onUrlChange = { inverterUrl = it },
                pass = inverterPass,
                onPassChange = { inverterPass = it },
                enabled = inverterEnabled,
                onEnabledChange = { inverterEnabled = it },
            )
            Spacer(Modifier.height(20.dp))
            DeviceSection(
                title = "Load controller",
                url = loadUrl,
                onUrlChange = { loadUrl = it },
                pass = loadPass,
                onPassChange = { loadPass = it },
                enabled = loadEnabled,
                onEnabledChange = { loadEnabled = it },
            )
            Spacer(Modifier.height(20.dp))
            DeviceSection(
                title = "Гараж",
                url = garageUrl,
                onUrlChange = { garageUrl = it },
                pass = garagePass,
                onPassChange = { garagePass = it },
                enabled = garageEnabled,
                onEnabledChange = { garageEnabled = it },
            )
            Spacer(Modifier.height(20.dp))
            DeviceSection(
                title = "Насос Sirio (частотник)",
                url = sirioUrl,
                onUrlChange = { sirioUrl = it },
                pass = sirioPin,
                onPassChange = { sirioPin = it },
                enabled = sirioEnabled,
                onEnabledChange = { sirioEnabled = it },
                passLabel = "PIN (розширені параметри)",
            )

            Spacer(Modifier.height(20.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceBetween,
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
            ) {
                Text("Роутер (MikroTik, REST API)", style = MaterialTheme.typography.titleMedium)
                Switch(checked = routerEnabled, onCheckedChange = { routerEnabled = it })
            }
            Text(
                "Окрема вкладка: статус, пристрої, псевдоніми, закріплення IP, блокування, " +
                    "трафік, тест швидкості, пінг, контейнери, журнал. Окремий користувач RouterOS " +
                    "(не admin), HTTPS із закріпленим сертифікатом.",
                style = MaterialTheme.typography.bodySmall,
                color = TextMuted,
            )
            if (routerEnabled) {
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = routerHost,
                    onValueChange = { routerHost = it },
                    label = { Text("Адреса роутера") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = routerPort,
                        onValueChange = { routerPort = it.filter { ch -> ch.isDigit() } },
                        label = { Text("Порт") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = routerUser,
                        onValueChange = { routerUser = it },
                        label = { Text("Користувач") },
                        singleLine = true,
                        modifier = Modifier.weight(2f),
                    )
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = routerPass,
                    onValueChange = { routerPass = it },
                    label = { Text("Пароль користувача роутера") },
                    singleLine = true,
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceBetween,
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                ) {
                    Text("HTTPS (www-ssl, порт 443)", style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = routerHttps, onCheckedChange = {
                        routerHttps = it
                        if (it && routerPort == "80") routerPort = "8443"
                        if (!it && (routerPort == "443" || routerPort == "8443")) routerPort = "80"
                    })
                }
            }

            Spacer(Modifier.height(20.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceBetween,
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
            ) {
                Text("MQTT (брокер на MikroTik)", style = MaterialTheme.typography.titleMedium)
                Switch(checked = mqttEnabled, onCheckedChange = { mqttEnabled = it })
            }
            Text(
                when {
                    !config.mqttEnabled -> "Вимкнено: стан і команди - лише по HTTP напряму в модулі."
                    mqttConnected -> "Підключено: стан приходить миттєво, команди - через брокер."
                    else -> "Не підключено" + (mqttError?.let { ": $it" } ?: "") + ". Працює HTTP напряму."
                },
                style = MaterialTheme.typography.bodySmall,
                color = TextMuted,
            )
            if (mqttEnabled) {
                Spacer(Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = mqttHost,
                        onValueChange = { mqttHost = it },
                        label = { Text("Брокер") },
                        singleLine = true,
                        modifier = Modifier.weight(2f),
                    )
                    OutlinedTextField(
                        value = mqttPort,
                        onValueChange = { mqttPort = it.filter { ch -> ch.isDigit() } },
                        label = { Text("Порт") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                    )
                }
                Spacer(Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = mqttUser,
                        onValueChange = { mqttUser = it },
                        label = { Text("Логін") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = mqttPass,
                        onValueChange = { mqttPass = it },
                        label = { Text("Пароль") },
                        singleLine = true,
                        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            Spacer(Modifier.height(20.dp))
            Text("Камери (відео RTSP)", style = MaterialTheme.typography.titleMedium)
            Text(
                "Стан і керування камерами йдуть через MQTT (місток cameras/imou_bridge.py), а відео " +
                    "телефон бере з камери напряму по RTSP — для цього потрібні логін і пароль камери " +
                    "(«код безпеки» з наклейки). Якщо відео роздає go2rtc, вкажіть його адресу, і паролі не потрібні.",
                style = MaterialTheme.typography.bodySmall,
                color = TextMuted,
            )
            Spacer(Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = camUser,
                    onValueChange = { camUser = it },
                    label = { Text("Логін") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    value = camPass,
                    onValueChange = { camPass = it },
                    label = { Text("Пароль (спільний)") },
                    singleLine = true,
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                    modifier = Modifier.weight(1.4f),
                )
            }
            val camIds = (knownCameras.keys + camPasses.keys).toSortedSet()
            camIds.forEach { id ->
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = camPasses[id] ?: "",
                    onValueChange = { camPasses[id] = it },
                    label = { Text("Пароль ${knownCameras[id]?.name?.let { "$it ($id)" } ?: id} — якщо інший") },
                    singleLine = true,
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = camGo2rtc,
                onValueChange = { camGo2rtc = it },
                label = { Text("go2rtc (необов'язково), напр. rtsp://10.27.72.1:8554") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(Modifier.height(20.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceBetween,
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
            ) {
                Text("Історія із сервера", style = MaterialTheme.typography.titleMedium)
                Switch(checked = historyServerEnabled, onCheckedChange = { historyServerEnabled = it })
            }
            Text(
                if (historyServerEnabled) {
                    "Графіки, хронологію, журнал і події воріт бере budynok-server; недоступний - модуль напряму."
                } else {
                    "Вимкнено: історія лише з модулів (прошивки v3.1 її вже не зберігають)."
                },
                style = MaterialTheme.typography.bodySmall,
                color = TextMuted,
            )
            if (historyServerEnabled) {
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = historyServerUrl,
                    onValueChange = { historyServerUrl = it },
                    label = { Text("Адреса сервера") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Spacer(Modifier.height(20.dp))
            Text("Інтервал опитування, с", style = MaterialTheme.typography.labelMedium, color = TextMuted)
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = pollSec,
                onValueChange = { pollSec = it.filter { ch -> ch.isDigit() } },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(Modifier.height(20.dp))
            Text("Фоновий сервіс і сповіщення", style = MaterialTheme.typography.labelMedium, color = TextMuted)
            Text(
                "Застосунок стежить за будинком навіть закритим і надсилає сповіщення про події.",
                style = MaterialTheme.typography.bodySmall,
                color = TextMuted,
            )
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceBetween,
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
            ) {
                Text("Працювати у фоні")
                Switch(checked = bgServiceEnabled, onCheckedChange = { bgServiceEnabled = it })
            }
            Spacer(Modifier.height(6.dp))
            androidx.compose.material3.OutlinedButton(onClick = onOpenNotifications, modifier = Modifier.fillMaxWidth()) {
                Text("Які повідомлення надсилати")
            }

            Spacer(Modifier.height(20.dp))
            Text("Архів історії на телефоні", style = MaterialTheme.typography.labelMedium, color = TextMuted)
            Text(
                "Закриті доби зберігаються тут назавжди й самі не видаляються. Інвертор чистить свої " +
                    "найстаріші доби лише після того, як телефон їх зберіг.",
                style = MaterialTheme.typography.bodySmall,
                color = TextMuted,
            )
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceBetween,
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
            ) {
                Text(
                    text = "${cacheStats.first} файлів, ${"%.1f".format(cacheStats.second / 1048576.0)} МБ",
                    style = MaterialTheme.typography.bodyMedium,
                )
                androidx.compose.material3.OutlinedButton(onClick = { confirmClear = true }) { Text("Очистити") }
            }
            if (confirmClear) {
                androidx.compose.material3.AlertDialog(
                    onDismissRequest = { confirmClear = false },
                    title = { Text("Видалити архів історії?") },
                    text = {
                        Text(
                            "Буде видалено все, що збережено на телефоні (${cacheStats.first} файлів). Доби, яких уже " +
                                "нема на інверторі, відновити буде неможливо.",
                        )
                    },
                    confirmButton = {
                        androidx.compose.material3.TextButton(onClick = {
                            repository.clearChartCache()
                            cacheStats = repository.chartCacheStats()
                            confirmClear = false
                        }) { Text("Видалити") }
                    },
                    dismissButton = {
                        androidx.compose.material3.TextButton(onClick = { confirmClear = false }) { Text("Скасувати") }
                    },
                )
            }

            Spacer(Modifier.height(28.dp))
            Button(
                onClick = {
                    onSave(
                        config.copy(
                            inverterBaseUrl = inverterUrl.trim(),
                            inverterPassword = inverterPass,
                            inverterEnabled = inverterEnabled,
                            loadControllerBaseUrl = loadUrl.trim(),
                            loadControllerPassword = loadPass,
                            loadControllerEnabled = loadEnabled,
                            garageBaseUrl = garageUrl.trim(),
                            garagePassword = garagePass,
                            garageEnabled = garageEnabled,
                            sirioBaseUrl = sirioUrl.trim(),
                            sirioAdvancedPin = sirioPin,
                            sirioEnabled = sirioEnabled,
                            pollIntervalSec = pollSec.toIntOrNull()?.coerceIn(2, 60) ?: config.pollIntervalSec,
                            backgroundServiceEnabled = bgServiceEnabled,
                            routerEnabled = routerEnabled,
                            routerHost = routerHost.trim(),
                            routerPort = routerPort.toIntOrNull()?.coerceIn(1, 65535) ?: config.routerPort,
                            routerUser = routerUser.trim(),
                            routerPassword = routerPass,
                            routerHttps = routerHttps,
                            mqttEnabled = mqttEnabled,
                            mqttHost = mqttHost.trim(),
                            mqttPort = mqttPort.toIntOrNull()?.coerceIn(1, 65535) ?: config.mqttPort,
                            mqttUser = mqttUser.trim(),
                            mqttPassword = mqttPass,
                            historyServerEnabled = historyServerEnabled,
                            historyServerUrl = historyServerUrl.trim().ifEmpty { "http://10.27.72.1:8080" },
                            tabOrder = MainTab.encode(tabOrder),
                            hiddenTabs = MainTab.encode(hiddenTabs),
                            cameraUser = camUser.trim().ifEmpty { "admin" },
                            cameraPassword = camPass,
                            cameraPasswords = camPasses.filterValues { it.isNotEmpty() }.toMap(),
                            cameraGo2rtcBase = camGo2rtc.trim(),
                        ),
                    )
                    onBack()
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Зберегти")
            }
        }
    }
}

@Composable
private fun DeviceSection(
    title: String,
    url: String,
    onUrlChange: (String) -> Unit,
    pass: String,
    onPassChange: (String) -> Unit,
    enabled: Boolean,
    onEnabledChange: (Boolean) -> Unit,
    passLabel: String = "Пароль",
) {
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceBetween,
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Switch(checked = enabled, onCheckedChange = onEnabledChange)
        }
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = url,
            onValueChange = onUrlChange,
            label = { Text("Адреса (http://...)") },
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = pass,
            onValueChange = onPassChange,
            label = { Text(passLabel) },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/**
 * Які вкладки головного екрана показувати і в якому порядку (зліва направо).
 * "Дім" приховати не можна - лише з нього відкриваються налаштування.
 */
@Composable
private fun TabsSection(
    order: List<MainTab>,
    hidden: Set<MainTab>,
    onOrderChange: (List<MainTab>) -> Unit,
    onHiddenChange: (Set<MainTab>) -> Unit,
) {
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceBetween,
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
        ) {
            Text("Вкладки", style = MaterialTheme.typography.titleMedium)
            TextButton(
                onClick = {
                    onOrderChange(MainTab.DEFAULT_ORDER)
                    onHiddenChange(emptySet())
                },
                enabled = order != MainTab.DEFAULT_ORDER || hidden.isNotEmpty(),
            ) { Text("Типово") }
        }
        Text(
            "Галочка — показувати вкладку, стрілки — порядок зліва направо. Відкривається завжди «Дім». " +
                "Крізь «Графік» свайп не проходить, тож його зручно ставити останнім (з нього — тапом по крапочках).",
            style = MaterialTheme.typography.bodySmall,
            color = TextMuted,
        )
        Spacer(Modifier.height(4.dp))
        order.forEachIndexed { i, tab ->
            val locked = tab == MainTab.ALWAYS_VISIBLE
            val shown = tab !in hidden
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
            ) {
                Checkbox(
                    checked = shown,
                    enabled = !locked,
                    onCheckedChange = { on -> onHiddenChange(if (on) hidden - tab else hidden + tab) },
                )
                Text(
                    tab.title + if (locked) " (завжди)" else "",
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (shown) MaterialTheme.colorScheme.onSurface else TextMuted,
                    modifier = Modifier.weight(1f),
                )
                IconButton(
                    onClick = { onOrderChange(order.toMutableList().apply { add(i - 1, removeAt(i)) }) },
                    enabled = i > 0,
                ) { Icon(Icons.Filled.KeyboardArrowUp, contentDescription = "Вище") }
                IconButton(
                    onClick = { onOrderChange(order.toMutableList().apply { add(i + 1, removeAt(i)) }) },
                    enabled = i < order.size - 1,
                ) { Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "Нижче") }
            }
        }
    }
}
