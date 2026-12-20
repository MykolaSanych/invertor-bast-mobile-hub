package com.chapay.homehub.compose.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.VideocamOff
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.filled.ZoomOut
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.chapay.homehub.compose.data.AppConfig
import com.chapay.homehub.compose.data.CameraCatalog
import com.chapay.homehub.compose.data.CameraEvent
import com.chapay.homehub.compose.data.CameraState
import com.chapay.homehub.compose.data.MqttHub
import com.chapay.homehub.compose.ui.components.RtspPlayer
import com.chapay.homehub.compose.ui.theme.AccentGate
import com.chapay.homehub.compose.ui.theme.AccentPv
import com.chapay.homehub.compose.ui.theme.OutlineSubtle
import com.chapay.homehub.compose.ui.theme.StatusAlert
import com.chapay.homehub.compose.ui.theme.StatusGood
import com.chapay.homehub.compose.ui.theme.SurfaceContainer
import com.chapay.homehub.compose.ui.theme.TextMuted
import com.chapay.homehub.compose.ui.theme.TextPrimary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Вкладка "Камери": камери Imou/Dahua через місток cameras/imou_bridge.py (MQTT) -
 * стан, тривоги, перемикачі функцій, поворот, живе відео RTSP. Камери з'являються
 * самі, щойно місток опублікує budynok/camN/state; у застосунку їх не треба додавати.
 * Відео одночасно грає лише одна камера (економія трафіку через Tailscale).
 */
@Composable
fun CamerasScreen(
    config: AppConfig,
    onOpenFullscreen: (camId: String) -> Unit,
    onOpenSettings: () -> Unit,
) {
    // ensure() може закривати старе з'єднання (запис у сокет) - не на головному потоці.
    LaunchedEffect(config) { withContext(Dispatchers.IO) { MqttHub.ensure(config) } }
    val connected by MqttHub.connected.collectAsState()
    val cameras by MqttHub.cameras.collectAsState()
    val events by MqttHub.cameraEvents.collectAsState()
    var playing by rememberSaveable { mutableStateOf<String?>(null) }
    var hd by rememberSaveable { mutableStateOf(false) }
    var muted by rememberSaveable { mutableStateOf(true) }

    Box(
        Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(Color(0xFF181C28), Color(0xFF0A0C14), Color(0xFF05060A)))),
    ) {
        StarField()
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 14.dp, bottom = 40.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Камери", style = MaterialTheme.typography.titleLarge, color = TextPrimary, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.width(8.dp))
                    val onlineCount = cameras.values.count { it.online == true }
                    Box(Modifier.size(9.dp).clip(CircleShape).background(if (connected) StatusGood else StatusAlert))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        if (connected) "$onlineCount з ${cameras.size} онлайн" else "брокер не підключено",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextMuted,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = onOpenSettings) {
                        Icon(Icons.Filled.Settings, contentDescription = "Налаштування", tint = TextMuted)
                    }
                }
            }

            when {
                !config.mqttEnabled -> item {
                    HintCard("Камери працюють лише через MQTT-брокер. Увімкніть MQTT у налаштуваннях.")
                }
                !connected -> item {
                    HintCard("Немає зв'язку з брокером ${config.mqttHost}:${config.mqttPort}. Камери з'являться, щойно він буде доступний.")
                }
                cameras.isEmpty() -> item {
                    HintCard(
                        "Камер ще немає. Запустіть місток cameras/imou_bridge.py (див. cameras/README.md): " +
                            "кожна камера з'явиться тут сама, щойно місток її опублікує.",
                    )
                }
            }

            items(cameras.values.toList(), key = { it.id }) { cam ->
                CameraCard(
                    cam = cam,
                    config = config,
                    playing = playing == cam.id,
                    hd = hd,
                    muted = muted,
                    onPlay = { playing = cam.id },
                    onStop = { if (playing == cam.id) playing = null },
                    onToggleHd = { hd = !hd },
                    onToggleMute = { muted = !muted },
                    onFullscreen = {
                        playing = null
                        onOpenFullscreen(cam.id)
                    },
                )
            }

            if (events.isNotEmpty()) {
                item {
                    Text("Події", style = MaterialTheme.typography.titleMedium, color = TextPrimary, modifier = Modifier.padding(top = 8.dp))
                    Text(
                        "Поки застосунок відкритий; повна історія — у самих камерах.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextMuted,
                    )
                }
                items(events.take(30)) { ev ->
                    EventRow(ev, cameras[ev.camId]?.name ?: ev.camId)
                }
            }
        }
    }
}

@Composable
private fun HintCard(text: String) {
    Box(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(SurfaceContainer.copy(alpha = 0.85f))
            .border(1.dp, OutlineSubtle, RoundedCornerShape(16.dp))
            .padding(16.dp),
    ) {
        Text(text, style = MaterialTheme.typography.bodyMedium, color = TextMuted)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CameraCard(
    cam: CameraState,
    config: AppConfig,
    playing: Boolean,
    hd: Boolean,
    muted: Boolean,
    onPlay: () -> Unit,
    onStop: () -> Unit,
    onToggleHd: () -> Unit,
    onToggleMute: () -> Unit,
    onFullscreen: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    // Команда в дорозі: функція -> бажаний стан (поки не прийде ack/новий state).
    val pending = remember { mutableStateMapOf<String, Boolean>() }
    var cmdError by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var showPtz by rememberSaveable(cam.id) { mutableStateOf(false) }
    var confirmReboot by remember { mutableStateOf(false) }
    var confirmCloudOpen by remember { mutableStateOf(false) }
    // Бажаний стан хмари, поки не прийде новий state (оптимістично).
    var cloudWant by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(cam.cloud, cam.cloudBusy, cam.cloudError) {
        if (!cam.cloudBusy && (cam.cloud == cloudWant || cam.cloudError != null)) cloudWant = null
    }
    val online = cam.online == true
    val url = CameraCatalog.streamUrl(cam, config, hd)

    fun send(cmd: String, value: String? = null, extra: Map<String, String> = emptyMap(), after: () -> Unit = {}) {
        scope.launch {
            busy = true
            val r = MqttHub.command(cam.id, cmd, value, extra)
            cmdError = CameraCatalog.commandError(r)?.let { "${commandTitle(cmd)}: $it" }
            busy = false
            after()
        }
    }

    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(SurfaceContainer.copy(alpha = 0.9f))
            .border(1.dp, if (cam.alarms.isNotEmpty()) StatusAlert.copy(alpha = 0.8f) else OutlineSubtle, RoundedCornerShape(18.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Заголовок
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                if (online) Icons.Filled.Videocam else Icons.Filled.VideocamOff,
                contentDescription = null,
                tint = if (online) AccentGate else TextMuted,
                modifier = Modifier.size(22.dp),
            )
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(cam.name, style = MaterialTheme.typography.titleMedium, color = TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    listOfNotNull(cam.id, cam.model).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = TextMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (busy) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(8.dp))
            Box(Modifier.size(8.dp).clip(CircleShape).background(if (online) StatusGood else StatusAlert))
            Spacer(Modifier.width(4.dp))
            Text(
                when (cam.online) {
                    true -> "онлайн"
                    false -> "офлайн"
                    null -> "…"
                },
                style = MaterialTheme.typography.bodySmall,
                color = TextMuted,
            )
        }

        // Відео
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(12.dp))
                .background(Color.Black),
            contentAlignment = Alignment.Center,
        ) {
            if (playing && url != null) {
                RtspPlayer(url = url, muted = muted, modifier = Modifier.fillMaxSize())
                Row(
                    Modifier.align(Alignment.TopEnd).padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    VideoButton(if (muted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp, if (muted) "Увімкнути звук" else "Вимкнути звук", onToggleMute)
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color.Black.copy(alpha = 0.45f))
                            .clickable(onClick = onToggleHd)
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                    ) {
                        Text(if (hd) "HD" else "SD", color = Color.White, style = MaterialTheme.typography.labelMedium)
                    }
                    VideoButton(Icons.Filled.Fullscreen, "На весь екран", onFullscreen)
                    VideoButton(Icons.Filled.Close, "Зупинити", onStop)
                }
            } else {
                Column(
                    Modifier.fillMaxSize().clickable(enabled = url != null, onClick = onPlay),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(Icons.Filled.PlayArrow, contentDescription = "Дивитися", tint = Color.White.copy(alpha = if (url != null) 0.85f else 0.3f), modifier = Modifier.size(48.dp))
                    Text(
                        when {
                            url == null -> "місток ще не передав адресу потоку"
                            config.cameraGo2rtcBase.isBlank() && config.cameraPassword.isEmpty() && config.cameraPasswords[cam.id].isNullOrEmpty() ->
                                "Дивитися (пароль RTSP не задано — Налаштування → Камери)"
                            else -> "Дивитися"
                        },
                        color = Color.White.copy(alpha = 0.7f),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            if (cam.features["privacy"] == true) {
                Box(
                    Modifier
                        .align(Alignment.BottomStart)
                        .padding(6.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color.Black.copy(alpha = 0.6f))
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                ) {
                    Text("Приватний режим: об'єктив закрито", color = AccentPv, style = MaterialTheme.typography.labelSmall)
                }
            }
        }

        // Тривоги і остання подія
        if (cam.alarms.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                cam.alarms.forEach { a ->
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(StatusAlert.copy(alpha = 0.25f))
                            .border(1.dp, StatusAlert, RoundedCornerShape(10.dp))
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text("● " + CameraCatalog.eventTitle(a), color = StatusAlert, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
        cam.lastEventType?.let { t ->
            Text(
                "Остання подія: ${CameraCatalog.eventTitle(t)}" + (cam.lastEventAtSec?.let { " · ${ago(it * 1000)}" } ?: ""),
                style = MaterialTheme.typography.bodySmall,
                color = TextMuted,
            )
        }

        // Перемикачі функцій
        val keys = cam.supported.ifEmpty { cam.features.filterValues { it != null }.keys.toList() }
            .filter { it !in CameraCatalog.NON_TOGGLE }

        // ONVIF: день/ніч і яскравість
        if ("daynight" in cam.supported) {
            HorizontalDivider(color = OutlineSubtle)
            var dnWant by remember(cam.id) { mutableStateOf<String?>(null) }
            LaunchedEffect(cam.irCut) { dnWant = null }
            val cur = dnWant ?: when (cam.irCut?.uppercase()) {
                "ON" -> "DAY"      // ІЧ-фільтр увімкнено = кольоровий денний режим
                "OFF" -> "NIGHT"   // фільтр знято = нічний ч/б з ІЧ-підсвіткою
                else -> "AUTO"
            }
            Text("День / ніч", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("AUTO" to "Авто", "DAY" to "День", "NIGHT" to "Ніч").forEach { (v, title) ->
                    FilterChip(
                        selected = cur == v,
                        enabled = online,
                        onClick = { dnWant = v; send("daynight", v) },
                        label = { Text(title) },
                    )
                }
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
        if (keys.isNotEmpty()) {
            HorizontalDivider(color = OutlineSubtle)
            keys.forEach { key ->
                val actual = cam.features[key]
                val want = pending[key]
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(CameraCatalog.featureTitle(key), style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                        CameraCatalog.FEATURE_HINTS[key]?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = TextMuted)
                        }
                    }
                    if (want != null) CircularProgressIndicator(Modifier.size(16.dp).padding(end = 4.dp), strokeWidth = 2.dp)
                    Switch(
                        checked = want ?: (actual == true),
                        enabled = online && want == null,
                        onCheckedChange = { on ->
                            pending[key] = on
                            send(key, if (on) "ON" else "OFF") { pending.remove(key) }
                        },
                    )
                }
            }
        }

        // Хмара: тимчасово відкрити камеру в інтернет, щоб налаштувати в застосунку Imou
        if (cam.cloudManaged) {
            HorizontalDivider(color = OutlineSubtle)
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
                    Text("Доступ в інтернет (хмара Imou)", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                    Text(
                        when {
                            cam.cloud == null && !cloudBusy -> "стан невідомий"
                            cloudOpen -> "відкрито — працює застосунок Imou"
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
                        if (on) {
                            confirmCloudOpen = true
                        } else {
                            cloudWant = "closed"
                            send("cloud", "close") {}
                        }
                    },
                )
            }
            if (cloudOpen) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(CloudAmber.copy(alpha = 0.12f))
                        .border(1.dp, CloudAmber.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
                        .padding(10.dp),
                ) {
                    Text(
                        "Камеру з'єднано з серверами Imou. Відкрийте застосунок Imou, налаштуйте " +
                            "(LED, сирена, зони руху, архів), потім закрийте доступ." +
                            (cam.cloudUntilSec?.let { "\nАвто-закриття о ${hhmm(it * 1000)}." } ?: ""),
                        style = MaterialTheme.typography.bodySmall,
                        color = CloudAmber,
                    )
                }
            }
            cam.cloudError?.let { Text("Хмара: $it", style = MaterialTheme.typography.bodySmall, color = StatusAlert) }
        }

        // Поворот (PTZ) і дії
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!cam.isOnvif) {  // ONVIF-камери (фіксовані bullet) без поворотної головки
                OutlinedButton(onClick = { showPtz = !showPtz }, enabled = online, contentPadding = PaddingValues(horizontal = 12.dp)) {
                    Text(if (showPtz) "Сховати поворот" else "Поворот")
                }
            }
            Spacer(Modifier.weight(1f))
            IconButton(onClick = { send("refresh") }, enabled = online) {
                Icon(Icons.Filled.Refresh, contentDescription = "Перечитати стан", tint = TextMuted)
            }
            IconButton(onClick = { confirmReboot = true }, enabled = online) {
                Icon(Icons.Filled.RestartAlt, contentDescription = "Перезавантажити камеру", tint = TextMuted)
            }
        }
        if (showPtz && online && !cam.isOnvif) {
            PtzPad(
                onMove = { dir -> send("ptz", dir, mapOf("speed" to "4", "duration_ms" to "600")) },
                onPreset = { n -> send("preset", n.toString()) },
            )
        }

        cam.error?.let { Text("Місток: $it", style = MaterialTheme.typography.bodySmall, color = StatusAlert) }
        cmdError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = StatusAlert) }
    }

    if (confirmReboot) {
        AlertDialog(
            onDismissRequest = { confirmReboot = false },
            title = { Text("Перезавантажити ${cam.name}?") },
            text = { Text("Камера буде недоступна приблизно хвилину; запис на карту на цей час зупиниться.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmReboot = false
                    send("reboot")
                }) { Text("Перезавантажити") }
            },
            dismissButton = { TextButton(onClick = { confirmReboot = false }) { Text("Скасувати") } },
        )
    }

    if (confirmCloudOpen) {
        AlertDialog(
            onDismissRequest = { confirmCloudOpen = false },
            title = { Text("Відкрити доступ ${cam.name} в інтернет?") },
            text = {
                Text(
                    "Камера під'єднається до хмари Imou — застосунок Imou зможе повністю її " +
                        "налаштувати (LED-прожектор, сирена, зони руху, архів), чого не дає локальне " +
                        "керування. Доступ автоматично закриється за таймером; поки відкрито — камера " +
                        "бачить інтернет.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmCloudOpen = false
                    cloudWant = "open"
                    send("cloud", "open") {}
                }) { Text("Відкрити") }
            },
            dismissButton = { TextButton(onClick = { confirmCloudOpen = false }) { Text("Скасувати") } },
        )
    }
}

/** Бурштиновий акцент для стану «хмара відкрита» (не червоний — це не тривога). */
private val CloudAmber = Color(0xFFFFB020)

private fun hhmm(atMs: Long): String =
    SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(atMs))

@Composable
private fun VideoButton(icon: ImageVector, description: String, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(Color.Black.copy(alpha = 0.45f))
            .clickable(onClick = onClick)
            .padding(5.dp),
    ) {
        Icon(icon, contentDescription = description, tint = Color.White, modifier = Modifier.size(20.dp))
    }
}

/** Пульт повороту: кожне натискання - короткий рух (0,6 с) у напрямку. */
@Composable
internal fun PtzPad(onMove: (String) -> Unit, onPreset: (Int) -> Unit, compact: Boolean = false) {
    val btn = if (compact) 40.dp else 46.dp
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            PtzButton(Icons.Filled.ArrowUpward, "Вгору", btn) { onMove("up") }
            Row {
                PtzButton(Icons.AutoMirrored.Filled.ArrowBack, "Вліво", btn) { onMove("left") }
                Spacer(Modifier.size(btn))
                PtzButton(Icons.AutoMirrored.Filled.ArrowForward, "Вправо", btn) { onMove("right") }
            }
            PtzButton(Icons.Filled.ArrowDownward, "Вниз", btn) { onMove("down") }
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                PtzButton(Icons.Filled.ZoomIn, "Наблизити", btn) { onMove("zoomin") }
                PtzButton(Icons.Filled.ZoomOut, "Віддалити", btn) { onMove("zoomout") }
            }
            if (!compact) {
                Text("Пресети", style = MaterialTheme.typography.labelSmall, color = TextMuted)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    (1..4).forEach { n ->
                        Box(
                            Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .border(1.dp, OutlineSubtle, CircleShape)
                                .clickable { onPreset(n) },
                            contentAlignment = Alignment.Center,
                        ) { Text("$n", color = TextPrimary, style = MaterialTheme.typography.labelMedium) }
                    }
                }
            }
        }
    }
}

@Composable
private fun PtzButton(icon: ImageVector, description: String, size: androidx.compose.ui.unit.Dp, onClick: () -> Unit) {
    Box(
        Modifier
            .size(size)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.08f))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = description, tint = TextPrimary)
    }
}

@Composable
private fun EventRow(ev: CameraEvent, camName: String) {
    val alarm = CameraCatalog.isAlarm(ev.type)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(SurfaceContainer.copy(alpha = 0.6f))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(if (alarm) StatusAlert else TextMuted))
        Spacer(Modifier.width(10.dp))
        Text(TIME_FMT.get()!!.format(Date(ev.atMs)), style = MaterialTheme.typography.bodySmall, color = TextMuted)
        Spacer(Modifier.width(10.dp))
        Text(CameraCatalog.eventTitle(ev.type), style = MaterialTheme.typography.bodyMedium, color = if (alarm) TextPrimary else TextMuted, modifier = Modifier.weight(1f))
        Text(camName, style = MaterialTheme.typography.bodySmall, color = TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

private val TIME_FMT = object : ThreadLocal<SimpleDateFormat>() {
    override fun initialValue() = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
}

private fun commandTitle(cmd: String) = when (cmd) {
    "ptz" -> "Поворот"
    "preset" -> "Пресет"
    "reboot" -> "Перезавантаження"
    "daynight" -> "День/ніч"
    "brightness" -> "Яскравість"
    "refresh" -> "Оновлення"
    else -> CameraCatalog.featureTitle(cmd)
}

private fun ago(atMs: Long): String {
    val s = ((System.currentTimeMillis() - atMs) / 1000).coerceAtLeast(0)
    return when {
        s < 60 -> "щойно"
        s < 3600 -> "${s / 60} хв тому"
        s < 86_400 -> "${s / 3600} год тому"
        else -> SimpleDateFormat("dd.MM HH:mm", Locale.getDefault()).format(Date(atMs))
    }
}
