package com.chapay.homehub.compose.ui.screens

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.chapay.homehub.compose.data.AppConfig
import com.chapay.homehub.compose.data.CameraCatalog
import com.chapay.homehub.compose.data.CameraPrefs
import com.chapay.homehub.compose.data.CameraPrefsStore
import com.chapay.homehub.compose.data.MqttHub
import com.chapay.homehub.compose.service.CameraRecorder
import com.chapay.homehub.compose.ui.components.LockLandscapeOrientation
import com.chapay.homehub.compose.ui.components.RtspPlayer
import com.chapay.homehub.compose.ui.theme.StatusAlert
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private tailrec fun Context.activity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.activity()
    else -> null
}

/**
 * Одна камера на весь екран: справжній ландшафт, без системних смуг, HD-потік.
 * Дотик по відео ховає/показує кнопки; «☰» - панель налаштувань цієї камери.
 */
@Composable
fun CameraFullscreenScreen(
    config: AppConfig,
    camId: String,
    onBack: () -> Unit,
) {
    LockLandscapeOrientation()
    val context = LocalContext.current
    val activity = context.activity()
    DisposableEffect(activity) {
        val window = activity?.window
        val ctl = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        ctl?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        ctl?.hide(WindowInsetsCompat.Type.systemBars())
        onDispose { ctl?.show(WindowInsetsCompat.Type.systemBars()) }
    }
    // ensure() може закривати старе з'єднання (запис у сокет) - не на головному потоці.
    LaunchedEffect(config) { withContext(Dispatchers.IO) { MqttHub.ensure(config) } }
    LaunchedEffect(Unit) { CameraPrefsStore.load(context) }

    val cameras by MqttHub.cameras.collectAsState()
    val allPrefs by CameraPrefsStore.all.collectAsState()
    val recordings by CameraRecorder.active.collectAsState()
    val lastResult by CameraRecorder.lastResult.collectAsState()
    val cam = cameras[camId]
    val prefs = allPrefs[camId] ?: CameraPrefs()
    val rec = recordings[camId]
    var hd by rememberSaveable { mutableStateOf(true) }
    var muted by rememberSaveable { mutableStateOf(true) }
    var controls by rememberSaveable { mutableStateOf(true) }
    var menu by rememberSaveable { mutableStateOf(false) }
    var toast by remember { mutableStateOf<String?>(null) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }

    BackHandler(enabled = menu) { menu = false }
    LaunchedEffect(rec != null) { while (rec != null) { now = System.currentTimeMillis(); delay(1000) } }
    LaunchedEffect(lastResult) {
        val r = lastResult ?: return@LaunchedEffect
        if (r.first == camId) { toast = r.second; delay(6000); if (toast == r.second) toast = null }
    }

    fun toggleRecord() {
        if (rec != null) {
            CameraRecorder.stop(camId)
        } else {
            val c = cam ?: return
            val url = CameraCatalog.streamUrl(c, config, hd = true) ?: return
            CameraRecorder.start(context, camId, c.name, url, prefs.rotation, null)
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        val url = cam?.let { CameraCatalog.streamUrl(it, config, hd) }
        if (url != null) {
            RtspPlayer(url = url, muted = muted, modifier = Modifier.fillMaxSize(), rotation = prefs.rotation, mirror = prefs.mirror)
        } else {
            Text(
                if (cam == null) "Камера $camId зараз невідома мосту" else "Немає адреси потоку",
                color = Color.White,
                modifier = Modifier.align(Alignment.Center),
            )
        }
        // Шар дотику поверх відео: показати/сховати кнопки.
        Box(
            Modifier
                .fillMaxSize()
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { controls = !controls },
        )

        AnimatedVisibility(controls, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.TopStart)) {
            Row(
                Modifier.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                OverlayButton(Icons.AutoMirrored.Filled.ArrowBack, "Назад", onBack)
                Spacer(Modifier.width(4.dp))
                Text(cam?.name ?: camId, color = Color.White, style = MaterialTheme.typography.titleMedium)
                if (cam?.online == false) Badge("офлайн", Color.White.copy(alpha = 0.8f))
                cam?.alarms?.forEach { a -> Badge("● " + CameraCatalog.eventTitle(a), StatusAlert) }
            }
        }
        AnimatedVisibility(controls, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.TopEnd)) {
            Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                OverlayButton(if (muted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp, "Звук") { muted = !muted }
                OverlayText(if (hd) "HD" else "SD") { hd = !hd }
                RecButton(rec != null, enabled = rec != null || cam?.online == true) { toggleRecord() }
                OverlayButton(Icons.Filled.Menu, "Налаштування камери") { menu = true }
            }
        }
        // Індикатор запису видно завжди, навіть зі схованими кнопками.
        if (rec != null) {
            val s = ((now - rec.startedMs) / 1000).coerceAtLeast(0)
            Row(
                Modifier
                    .align(Alignment.BottomStart)
                    .padding(16.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color.Black.copy(alpha = 0.55f))
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(StatusAlert))
                Spacer(Modifier.width(6.dp))
                Text(
                    (if (rec.auto) "АВТОЗАПИС " else "ЗАПИС ") + "%d:%02d".format(s / 60, s % 60),
                    color = Color.White,
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
        toast?.let {
            Text(
                it,
                color = Color.White,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(16.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color.Black.copy(alpha = 0.7f))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            )
        }

        // Панель налаштувань праворуч; дотик повз неї - закрити.
        if (menu) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.35f))
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { menu = false },
            )
        }
        AnimatedVisibility(
            menu,
            enter = slideInHorizontally { it },
            exit = slideOutHorizontally { it },
            modifier = Modifier.align(Alignment.CenterEnd),
        ) {
            Box(
                Modifier
                    .width(380.dp)
                    .fillMaxHeight()
                    .background(Color(0xF0121622))
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
            ) {
                CameraSettingsPanel(
                    cam = cam,
                    camId = camId,
                    prefs = prefs,
                    onPrefs = { CameraPrefsStore.set(context, camId, it) },
                    recording = rec != null,
                    onToggleRecord = ::toggleRecord,
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                )
            }
        }
    }
}

@Composable
private fun Badge(text: String, color: Color) {
    Text(
        text,
        color = color,
        style = MaterialTheme.typography.labelMedium,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(Color.Black.copy(alpha = 0.5f))
            .padding(horizontal = 8.dp, vertical = 3.dp),
    )
}

@Composable
private fun RecButton(recording: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (recording) StatusAlert.copy(alpha = 0.85f) else Color.Black.copy(alpha = 0.5f))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(12.dp)
                .clip(if (recording) RoundedCornerShape(2.dp) else CircleShape)
                .background(if (recording) Color.White else StatusAlert.copy(alpha = if (enabled) 1f else 0.4f)),
        )
        Spacer(Modifier.width(6.dp))
        Text(if (recording) "Стоп" else "REC", color = Color.White, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun OverlayText(text: String, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(Color.Black.copy(alpha = 0.5f))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 9.dp),
    ) { Text(text, color = Color.White, style = MaterialTheme.typography.labelLarge) }
}

@Composable
private fun OverlayButton(icon: ImageVector, description: String, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(Color.Black.copy(alpha = 0.5f))
            .clickable(onClick = onClick)
            .padding(8.dp),
    ) {
        Icon(icon, contentDescription = description, tint = Color.White, modifier = Modifier.size(22.dp))
    }
}
