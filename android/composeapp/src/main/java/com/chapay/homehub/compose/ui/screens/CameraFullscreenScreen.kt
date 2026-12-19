package com.chapay.homehub.compose.ui.screens

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.OpenWith
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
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
import com.chapay.homehub.compose.data.MqttHub
import com.chapay.homehub.compose.ui.components.LockLandscapeOrientation
import com.chapay.homehub.compose.ui.components.RtspPlayer
import com.chapay.homehub.compose.ui.theme.StatusAlert
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private tailrec fun Context.activity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.activity()
    else -> null
}

/** Одна камера на весь екран: справжній ландшафт, без системних смуг, HD-потік. */
@Composable
fun CameraFullscreenScreen(
    config: AppConfig,
    camId: String,
    onBack: () -> Unit,
) {
    LockLandscapeOrientation()
    val activity = LocalContext.current.activity()
    DisposableEffect(activity) {
        val window = activity?.window
        val ctl = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        ctl?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        ctl?.hide(WindowInsetsCompat.Type.systemBars())
        onDispose { ctl?.show(WindowInsetsCompat.Type.systemBars()) }
    }
    // ensure() може закривати старе з'єднання (запис у сокет) - не на головному потоці.
    LaunchedEffect(config) { withContext(Dispatchers.IO) { MqttHub.ensure(config) } }

    val cameras by MqttHub.cameras.collectAsState()
    val cam = cameras[camId]
    var hd by rememberSaveable { mutableStateOf(true) }
    var muted by rememberSaveable { mutableStateOf(true) }
    var showPtz by rememberSaveable { mutableStateOf(false) }
    var cmdError by rememberSaveable { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        val url = cam?.let { CameraCatalog.streamUrl(it, config, hd) }
        if (url != null) {
            RtspPlayer(url = url, muted = muted, modifier = Modifier.fillMaxSize())
        } else {
            Text(
                if (cam == null) "Камера $camId зараз невідома мосту" else "Немає адреси потоку",
                color = Color.White,
                modifier = Modifier.align(Alignment.Center),
            )
        }

        Row(
            Modifier.align(Alignment.TopStart).padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            OverlayButton(Icons.AutoMirrored.Filled.ArrowBack, "Назад", onBack)
            Spacer(Modifier.width(4.dp))
            Text(cam?.name ?: camId, color = Color.White, style = MaterialTheme.typography.titleMedium)
            cam?.alarms?.forEach { a ->
                Text(
                    "● " + CameraCatalog.eventTitle(a),
                    color = StatusAlert,
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color.Black.copy(alpha = 0.5f))
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
        }
        Row(
            Modifier.align(Alignment.TopEnd).padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            OverlayButton(if (muted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp, "Звук") { muted = !muted }
            Box(
                Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color.Black.copy(alpha = 0.5f))
                    .clickable { hd = !hd }
                    .padding(horizontal = 12.dp, vertical = 9.dp),
            ) { Text(if (hd) "HD" else "SD", color = Color.White, style = MaterialTheme.typography.labelLarge) }
            if (cam?.online == true) OverlayButton(Icons.Filled.OpenWith, "Поворот") { showPtz = !showPtz }
        }
        if (showPtz && cam?.online == true) {
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .padding(16.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color.Black.copy(alpha = 0.45f))
                    .padding(10.dp),
            ) {
                PtzPad(
                    compact = true,
                    onMove = { dir ->
                        scope.launch {
                            val r = MqttHub.command(camId, "ptz", dir, mapOf("speed" to "4", "duration_ms" to "600"))
                            cmdError = CameraCatalog.commandError(r)?.let { "Поворот: $it" }
                        }
                    },
                    onPreset = {},
                )
            }
        }
        cmdError?.let {
            Text(
                it,
                color = StatusAlert,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.align(Alignment.BottomStart).padding(16.dp),
            )
        }
    }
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
