package com.chapay.homehub.compose.ui.components

import android.view.TextureView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.mediacodec.MediaCodecRenderer
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.rtsp.RtspMediaSource
import kotlinx.coroutines.delay

private const val RETRY_DELAY_MS = 8_000L

/**
 * Живе RTSP-відео з камери (Media3). TCP-транспорт RTP (надійніше через Tailscale/NAT,
 * ніж UDP), малий буфер (живий потік, а не фільм), TextureView замість SurfaceView -
 * щоб у прокручуваному списку не було "дірок"/мерехтіння. Відео вписується в бокс
 * зі збереженням пропорцій. Плеєр живе лише поки composable на екрані і застосунок
 * на передньому плані (згорнули - з'єднання з камерою закривається). Після помилки
 * сам пробує знову через 8 с.
 */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun RtspPlayer(
    url: String,
    muted: Boolean,
    modifier: Modifier = Modifier,
    /** Поворот картинки 0/90/180/270 (камера змонтована боком/догори дриґом). */
    rotation: Int = 0,
    mirror: Boolean = false,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var foreground by remember {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
    }
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> foreground = true
                Lifecycle.Event.ON_STOP -> foreground = false
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    var attempt by remember(url) { mutableIntStateOf(0) }
    var buffering by remember(url) { mutableStateOf(true) }
    var error by remember(url) { mutableStateOf<String?>(null) }
    var aspect by remember(url) { mutableFloatStateOf(16f / 9f) }

    Box(modifier.background(Color.Black), contentAlignment = Alignment.Center) {
        if (foreground) {
            val player = remember(url, attempt) {
                // Запасний декодер: якщо апаратний не бере потік (напр. H.265 2880x1620 понад
                // його рівень), Media3 спробує наступний, зокрема програмний c2.android.hevc.
                ExoPlayer.Builder(context, DefaultRenderersFactory(context).setEnableDecoderFallback(true))
                    .setLoadControl(
                        DefaultLoadControl.Builder()
                            .setBufferDurationsMs(500, 3_000, 250, 500)
                            .build(),
                    )
                    .build()
                    .apply {
                        val source = RtspMediaSource.Factory()
                            .setForceUseRtpTcp(true)
                            .setTimeoutMs(8_000)
                            .createMediaSource(MediaItem.fromUri(url))
                        setMediaSource(source)
                        playWhenReady = true
                        prepare()
                    }
            }
            DisposableEffect(player) {
                val listener = object : Player.Listener {
                    override fun onPlaybackStateChanged(state: Int) {
                        buffering = state == Player.STATE_BUFFERING || state == Player.STATE_IDLE
                        if (state == Player.STATE_READY) error = null
                    }

                    override fun onVideoSizeChanged(videoSize: VideoSize) {
                        if (videoSize.width > 0 && videoSize.height > 0) {
                            aspect = videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height
                        }
                    }

                    override fun onPlayerError(e: PlaybackException) {
                        error = describe(e)
                        buffering = false
                    }
                }
                player.addListener(listener)
                onDispose {
                    player.removeListener(listener)
                    player.release()
                }
            }
            LaunchedEffect(player, muted) { player.volume = if (muted) 0f else 1f }
            LaunchedEffect(error, attempt) {
                if (error != null) {
                    delay(RETRY_DELAY_MS)
                    error = null
                    buffering = true
                    attempt++
                }
            }

            // Вписуємо в бокс уже ПОВЕРНУТУ картинку: для 90/270 сторони міняються місцями,
            // тож TextureView має розмір (h × w) і обертається на місці.
            BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                val rot = ((rotation % 360) + 360) % 360
                val swapped = rot == 90 || rot == 270
                val a = aspect.coerceIn(0.3f, 4f)
                val shown = if (swapped) 1f / a else a
                var w = maxWidth
                var h = w / shown
                if (maxHeight != Dp.Infinity && h > maxHeight) { h = maxHeight; w = h * shown }
                val vw = if (swapped) h else w
                val vh = if (swapped) w else h
                AndroidView(
                    factory = { ctx -> TextureView(ctx) },
                    update = { tv -> player.setVideoTextureView(tv) },
                    onRelease = { tv -> player.clearVideoTextureView(tv) },
                    modifier = Modifier
                        .requiredSize(vw, vh)
                        .graphicsLayer {
                            rotationZ = rot.toFloat()
                            scaleX = if (mirror) -1f else 1f
                        },
                )
            }
        }

        val err = error
        when {
            err != null -> Column(
                Modifier.padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(err, color = Color.White, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
                TextButton(onClick = {
                    error = null
                    buffering = true
                    attempt++
                }) { Text("Повторити зараз") }
            }
            buffering && foreground -> CircularProgressIndicator(Modifier.size(32.dp), color = Color.White.copy(alpha = 0.8f), strokeWidth = 3.dp)
        }
    }
}

private fun describe(e: PlaybackException): String {
    val msg = (e.cause?.message ?: e.message ?: "").lowercase()
    return when {
        "401" in msg || "unauthorized" in msg -> "Камера не прийняла логін/пароль RTSP (Налаштування → Камери)"
        e.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
            e.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ||
            "timeout" in msg || "connect" in msg -> "Немає зв'язку з камерою (порт 554). Повтор за 8 с…"
        e.errorCode == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED ||
            e.errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED ||
            e.errorCode == PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED -> {
            // Деталі: який декодер і формат не пішли - для діагностики (видно в картці камери).
            val di = generateSequence(e as Throwable) { it.cause }
                .filterIsInstance<MediaCodecRenderer.DecoderInitializationException>().firstOrNull()
            val detail = listOfNotNull(
                di?.mimeType,
                di?.codecInfo?.name,
                e.cause?.message?.take(120),
            ).joinToString(" · ")
            "Телефон не декодує цей потік (${e.errorCodeName})" + (if (detail.isNotEmpty()) ": $detail" else "") +
                ". Спробуйте SD"
        }
        else -> "Відео: ${e.errorCodeName}" + (e.cause?.message?.let { " – $it" } ?: "")
    }
}
