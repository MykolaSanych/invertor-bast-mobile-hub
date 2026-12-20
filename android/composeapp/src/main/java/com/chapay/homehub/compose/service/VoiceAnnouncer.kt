package com.chapay.homehub.compose.service

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.audiofx.LoudnessEnhancer
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.chapay.homehub.compose.data.AlertMode
import com.chapay.homehub.compose.data.AppConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.security.MessageDigest
import java.util.ArrayDeque
import java.util.Calendar
import java.util.Locale

/** Голос системного TTS для вибору в налаштуваннях. */
data class SystemVoiceInfo(val name: String, val label: String)

/**
 * Озвучення сповіщень. Фрази з [VoicePhrases] мають готові нейронні записи
 * (Поліна/Остап, assets/voice/...) - звучать як у дроні; будь-що інше (або голос
 * "system") читає рушій TTS телефона українською.
 *
 * Черга послідовна на власному потоці: кілька подій одночасно не накладаються,
 * музика/відео на час фрази приглушуються (transient duck focus). Беззвучний чи
 * вібро-режим телефона поважаємо - тоді мовчимо.
 */
object VoiceAnnouncer {
    private const val MAX_QUEUE = 6
    private const val AFTER_SOUND_DELAY_MS = 1_400L

    private data class Item(
        val text: String,
        val critical: Boolean,
        val voice: String,
        val systemVoice: String,
        val rate: Float,
        val volume: Float,
        val stream: String,
        val boostDb: Int,
    )

    private val thread = HandlerThread("homehub-voice").also { it.start() }
    private val handler = Handler(thread.looper)
    private val queue = ArrayDeque<Item>()
    private var busy = false
    private var player: MediaPlayer? = null
    private var focus: AudioFocusRequest? = null

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private val pendingTts = ArrayList<Item>()
    private val _systemVoices = MutableStateFlow<List<SystemVoiceInfo>>(emptyList())
    val systemVoices: StateFlow<List<SystemVoiceInfo>> = _systemVoices

    private var currentAttrs: AudioAttributes = attrsFor("alarm")
    private var ttsSession = 0
    private var ttsEnhancer: LoudnessEnhancer? = null
    private var playerEnhancer: LoudnessEnhancer? = null

    /** Гучність якого каналу телефона керує голосом (будильник зазвичай на максимумі). */
    private fun attrsFor(stream: String): AudioAttributes = AudioAttributes.Builder()
        .setUsage(
            when (stream) {
                "notification" -> AudioAttributes.USAGE_NOTIFICATION_EVENT
                "media" -> AudioAttributes.USAGE_MEDIA
                else -> AudioAttributes.USAGE_ALARM
            },
        )
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    /** Програмне підсилення з обмежувачем (не хрипить), на аудіосесію. */
    private fun enhancer(session: Int, boostDb: Int): LoudnessEnhancer? {
        if (boostDb <= 0 || session == 0) return null
        return runCatching {
            LoudnessEnhancer(session).apply {
                setTargetGain(boostDb * 100)
                enabled = true
            }
        }.getOrNull()
    }

    /** Чи зараз нічна тиша (некритичні події - без звуку й голосу). */
    fun isQuietNow(cfg: AppConfig, cal: Calendar = Calendar.getInstance()): Boolean {
        if (!cfg.quietNight || cfg.quietFromHour == cfg.quietToHour) return false
        val h = cal.get(Calendar.HOUR_OF_DAY)
        return if (cfg.quietFromHour < cfg.quietToHour) h in cfg.quietFromHour until cfg.quietToHour
        else h >= cfg.quietFromHour || h < cfg.quietToHour
    }

    /** Озвучити подію згідно з налаштуваннями (режим сповіщень, нічна тиша, беззвучний режим). */
    fun announce(context: Context, cfg: AppConfig, text: String, critical: Boolean) {
        if (!AlertMode.speaks(cfg.alertMode)) return
        if (!critical && isQuietNow(cfg)) return
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        if (am.ringerMode != AudioManager.RINGER_MODE_NORMAL) return
        val delay = if (AlertMode.rings(cfg.alertMode)) AFTER_SOUND_DELAY_MS else 0L
        enqueue(context.applicationContext, itemOf(cfg, text, critical), delay)
    }

    /** Кнопка «Перевірити» в налаштуваннях: без перевірки режимів, одразу. */
    fun preview(context: Context, cfg: AppConfig, text: String = VoicePhrases.TEST) {
        handler.post { queue.clear() }
        enqueue(context.applicationContext, itemOf(cfg, text, critical = true), 0L)
    }

    /** Підготувати системний TTS і список його голосів (для екрана налаштувань). */
    fun warmUpSystem(context: Context) {
        val app = context.applicationContext
        handler.post { ensureTts(app) }
    }

    private fun itemOf(cfg: AppConfig, text: String, critical: Boolean) =
        Item(text, critical, cfg.voiceName, cfg.systemVoice, cfg.voiceRate, cfg.voiceVolume, cfg.voiceStream, cfg.voiceBoostDb)

    private fun enqueue(app: Context, item: Item, delayMs: Long) {
        handler.postDelayed({
            if (queue.any { it.text == item.text }) return@postDelayed
            while (queue.size >= MAX_QUEUE) {
                val drop = queue.firstOrNull { !it.critical } ?: queue.first()
                queue.remove(drop)
            }
            queue.addLast(item)
            if (!busy) playNext(app)
        }, delayMs)
    }

    private fun playNext(app: Context) {
        val item = queue.pollFirst()
        if (item == null) {
            busy = false
            abandonFocus(app)
            return
        }
        busy = true
        currentAttrs = attrsFor(item.stream)
        requestFocus(app)
        val clip = if (item.voice == "system") null else clipPath(item.voice, item.text)
        if (clip != null && playClip(app, clip, item)) return
        speakSystem(app, item)
    }

    private fun clipPath(voice: String, text: String): String {
        val sha = MessageDigest.getInstance("SHA-1").digest(text.toByteArray(Charsets.UTF_8))
        val hex = sha.joinToString("") { "%02x".format(it) }.take(12)
        return "voice/$voice/$hex.mp3"
    }

    private fun playClip(app: Context, path: String, item: Item): Boolean = runCatching {
        val afd = app.assets.openFd(path)
        val mp = MediaPlayer()
        mp.setAudioAttributes(currentAttrs)
        mp.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
        afd.close()
        mp.setVolume(item.volume, item.volume)
        mp.setOnCompletionListener { done(app, it) }
        mp.setOnErrorListener { p, _, _ -> done(app, p); true }
        mp.prepare()
        playerEnhancer = enhancer(mp.audioSessionId, item.boostDb)
        if (item.rate != 1.0f) {
            runCatching { mp.playbackParams = mp.playbackParams.setSpeed(item.rate) }
        }
        mp.start()
        player = mp
        true
    }.getOrDefault(false)

    private fun done(app: Context, mp: MediaPlayer) {
        runCatching { playerEnhancer?.release() }
        playerEnhancer = null
        runCatching { mp.release() }
        if (player === mp) player = null
        handler.postDelayed({ playNext(app) }, 250L)
    }

    // ---- Системний TTS ---------------------------------------------------------

    private fun ensureTts(app: Context) {
        if (tts != null) return
        tts = TextToSpeech(app) { status ->
            handler.post {
                ttsReady = status == TextToSpeech.SUCCESS
                if (ttsReady) {
                    val t = tts!!
                    t.setAudioAttributes(currentAttrs)
                    runCatching { t.language = Locale("uk", "UA") }
                    t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) {}
                        override fun onDone(utteranceId: String?) { handler.postDelayed({ playNext(app) }, 250L) }
                        @Deprecated("Deprecated in Java")
                        override fun onError(utteranceId: String?) { handler.post { playNext(app) } }
                    })
                    _systemVoices.value = runCatching {
                        t.voices.orEmpty()
                            .filter { it.locale.language == "uk" && !it.isNetworkConnectionRequired }
                            .sortedWith(compareByDescending<android.speech.tts.Voice> { it.quality }.thenBy { it.name })
                            .mapIndexed { i, v -> SystemVoiceInfo(v.name, "Голос ${i + 1} (${v.name.substringAfter("-x-").substringBefore("-")})") }
                    }.getOrDefault(emptyList())
                }
                val waiting = ArrayList(pendingTts)
                pendingTts.clear()
                waiting.forEach { speakSystem(app, it) }
            }
        }
    }

    private fun speakSystem(app: Context, item: Item) {
        ensureTts(app)
        val t = tts
        if (t == null) { playNext(app); return }
        if (!ttsReady) {
            // Ініціалізація ще йде (або не вдалась - тоді черга просто піде далі).
            if (pendingTts.size < MAX_QUEUE) pendingTts.add(item) else playNext(app)
            return
        }
        runCatching {
            val best = t.voices.orEmpty().filter { it.locale.language == "uk" }
            val pick = best.firstOrNull { it.name == item.systemVoice }
                ?: best.filter { !it.isNetworkConnectionRequired }.maxByOrNull { it.quality }
            if (pick != null && t.voice?.name != pick.name) t.voice = pick
        }
        t.setSpeechRate(item.rate)
        t.setAudioAttributes(currentAttrs)
        if (ttsSession == 0) {
            ttsSession = (app.getSystemService(Context.AUDIO_SERVICE) as AudioManager).generateAudioSessionId()
        }
        runCatching { ttsEnhancer?.release() }
        ttsEnhancer = enhancer(ttsSession, item.boostDb)
        val params = Bundle().apply {
            putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, item.volume)
            if (ttsSession > 0) putInt(TextToSpeech.Engine.KEY_PARAM_SESSION_ID, ttsSession)
        }
        val r = t.speak(item.text, TextToSpeech.QUEUE_ADD, params, "hh-${System.nanoTime()}")
        if (r != TextToSpeech.SUCCESS) playNext(app)
    }

    // ---- Аудіофокус --------------------------------------------------------------

    private fun requestFocus(app: Context) {
        if (focus != null) return
        val am = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(currentAttrs)
            .build()
        runCatching { am.requestAudioFocus(req) }
        focus = req
    }

    private fun abandonFocus(app: Context) {
        val req = focus ?: return
        val am = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        runCatching { am.abandonAudioFocusRequest(req) }
        focus = null
    }
}
