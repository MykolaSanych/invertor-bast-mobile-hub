package com.chapay.homehub.compose.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.VideocamOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.chapay.homehub.compose.data.AppConfig
import com.chapay.homehub.compose.data.CameraCatalog
import com.chapay.homehub.compose.data.CameraEvent
import com.chapay.homehub.compose.data.CameraPrefs
import com.chapay.homehub.compose.data.CameraPrefsStore
import com.chapay.homehub.compose.data.CameraState
import com.chapay.homehub.compose.data.MqttHub
import com.chapay.homehub.compose.service.CameraRecorder
import com.chapay.homehub.compose.ui.components.RtspPlayer
import com.chapay.homehub.compose.ui.theme.AccentPv
import com.chapay.homehub.compose.ui.theme.OutlineSubtle
import com.chapay.homehub.compose.ui.theme.StatusAlert
import com.chapay.homehub.compose.ui.theme.StatusGood
import com.chapay.homehub.compose.ui.theme.SurfaceContainer
import com.chapay.homehub.compose.ui.theme.TextMuted
import com.chapay.homehub.compose.ui.theme.TextPrimary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Вкладка "Камери": стрічка живих прев'ю (SD-потік, без звуку) усіх камер на всю
 * ширину - без налаштувань. Дотик - камера на весь екран горизонтально, там же під
 * «☰» налаштування цієї камери. Камери з'являються самі, щойно місток опублікує
 * budynok/camN/state. Грають лише прев'ю, видимі на екрані.
 */
@Composable
fun CamerasScreen(
    config: AppConfig,
    onOpenFullscreen: (camId: String) -> Unit,
    onOpenSettings: () -> Unit,
) {
    // ensure() може закривати старе з'єднання (запис у сокет) - не на головному потоці.
    LaunchedEffect(config) { withContext(Dispatchers.IO) { MqttHub.ensure(config) } }
    val context = LocalContext.current
    LaunchedEffect(Unit) { CameraPrefsStore.load(context) }
    val connected by MqttHub.connected.collectAsState()
    val cameras by MqttHub.cameras.collectAsState()
    val events by MqttHub.cameraEvents.collectAsState()
    val allPrefs by CameraPrefsStore.all.collectAsState()
    val recordings by CameraRecorder.active.collectAsState()
    var showEvents by rememberSaveable { mutableStateOf(false) }

    Box(
        Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(Color(0xFF181C28), Color(0xFF0A0C14), Color(0xFF05060A)))),
    ) {
        StarField()
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 10.dp, end = 10.dp, top = 10.dp, bottom = 40.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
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
                !config.mqttEnabled -> item { HintCard("Камери працюють лише через MQTT-брокер. Увімкніть MQTT у налаштуваннях.") }
                !connected -> item { HintCard("Немає зв'язку з брокером ${config.mqttHost}:${config.mqttPort}. Камери з'являться, щойно він буде доступний.") }
                cameras.isEmpty() -> item { HintCard("Камер ще немає: кожна з'явиться тут сама, щойно місток камер її опублікує.") }
            }

            items(cameras.values.toList(), key = { it.id }) { cam ->
                CameraPreview(
                    cam = cam,
                    config = config,
                    prefs = allPrefs[cam.id] ?: CameraPrefs(),
                    recording = recordings.containsKey(cam.id),
                    onClick = { onOpenFullscreen(cam.id) },
                )
            }

            if (events.isNotEmpty()) {
                item {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { showEvents = !showEvents }
                            .padding(vertical = 8.dp, horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Події (${events.size})", style = MaterialTheme.typography.titleMedium, color = TextPrimary, modifier = Modifier.weight(1f))
                        Text(if (showEvents) "сховати" else "показати", style = MaterialTheme.typography.bodySmall, color = TextMuted)
                    }
                }
                if (showEvents) {
                    items(events.take(30)) { ev -> EventRow(ev, cameras[ev.camId]?.name ?: ev.camId) }
                }
            }
        }
    }
}

@Composable
private fun CameraPreview(cam: CameraState, config: AppConfig, prefs: CameraPrefs, recording: Boolean, onClick: () -> Unit) {
    val online = cam.online == true
    val url = if (online) CameraCatalog.streamUrl(cam, config, hd = false) else null
    val alarm = cam.alarms.isNotEmpty()
    Box(
        Modifier
            .fillMaxWidth()
            .aspectRatio(16f / 9f)
            .clip(RoundedCornerShape(14.dp))
            .background(Color.Black)
            .border(if (alarm) 2.dp else 1.dp, if (alarm) StatusAlert else OutlineSubtle, RoundedCornerShape(14.dp)),
        contentAlignment = Alignment.Center,
    ) {
        if (url != null) {
            RtspPlayer(url = url, muted = true, modifier = Modifier.fillMaxSize(), rotation = prefs.rotation, mirror = prefs.mirror)
        } else {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.Filled.VideocamOff, contentDescription = null, tint = TextMuted, modifier = Modifier.size(36.dp))
                Text(
                    when {
                        cam.online == false -> "камера офлайн"
                        cam.online == null -> "…"
                        else -> "немає адреси потоку"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = TextMuted,
                )
            }
        }
        // Дотик по всьому прев'ю (поверх відео) - на весь екран.
        Box(Modifier.fillMaxSize().clickable(onClick = onClick))

        Row(
            Modifier.align(Alignment.TopStart).padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color.Black.copy(alpha = 0.5f))
                    .padding(horizontal = 8.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(7.dp).clip(CircleShape).background(if (online) StatusGood else StatusAlert))
                Spacer(Modifier.width(6.dp))
                Text(cam.name, color = Color.White, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Row(
            Modifier.align(Alignment.TopEnd).padding(8.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (recording) Chip("● REC", StatusAlert)
            cam.alarms.forEach { a -> Chip("● " + CameraCatalog.eventTitle(a), StatusAlert) }
        }
        val bottom = when {
            cam.features["privacy"] == true -> "Приватний режим: об'єктив закрито" to AccentPv
            cam.lastEventType != null -> ("${CameraCatalog.eventTitle(cam.lastEventType)} · " + (cam.lastEventAtSec?.let { ago(it * 1000) } ?: "")) to Color.White.copy(alpha = 0.85f)
            else -> null
        }
        bottom?.let { (text, color) ->
            Box(Modifier.align(Alignment.BottomStart).padding(8.dp)) { Chip(text, color) }
        }
    }
}

@Composable
private fun Chip(text: String, color: Color) {
    Text(
        text,
        color = color,
        style = MaterialTheme.typography.labelMedium,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(Color.Black.copy(alpha = 0.55f))
            .padding(horizontal = 8.dp, vertical = 3.dp),
    )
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

private fun ago(atMs: Long): String {
    val s = ((System.currentTimeMillis() - atMs) / 1000).coerceAtLeast(0)
    return when {
        s < 60 -> "щойно"
        s < 3600 -> "${s / 60} хв тому"
        s < 86_400 -> "${s / 3600} год тому"
        else -> SimpleDateFormat("dd.MM HH:mm", Locale.getDefault()).format(Date(atMs))
    }
}
