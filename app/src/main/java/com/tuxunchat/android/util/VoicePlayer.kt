package com.tuxunchat.android.util

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaDataSource
import android.media.MediaPlayer
import android.media.PlaybackParams
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** Playback state of the one voice clip that can be playing at a time. */
data class VoicePlayback(
    val messageId: String? = null,
    val playing: Boolean = false,
    val progress: Float = 0f,
    /** §94.2: the speed this clip plays at (1 / 1.5 / 2). */
    val speed: Float = 1f,
    /** §94.2: which conversation this clip belongs to ("dm:<peerId>" / "group:<id>" / ""). */
    val conversationKey: String = ""
)

/**
 * Single voice player for the whole app (design card §11.3): only
 * one clip plays at a time, starting another stops the previous.
 * Decrypted audio is fed to the player from memory through a
 * [MediaDataSource] — plaintext audio never touches the disk.
 * Default audio routing (speaker); no proximity-sensor earpiece
 * switching in v1.
 *
 * Audio etiquette (§54 F4): playback holds transient audio focus.
 * Before this, the player never asked for focus and set no audio
 * attributes, so a voice clip played over music, kept playing when
 * another app took the audio, and could even be started during a
 * phone call. Now: focus is requested before starting (denied —
 * e.g. mid-call — means the clip simply does not start), a
 * transient loss pauses (and a later gain resumes), a permanent
 * loss stops, and focus is handed back whenever playback ends,
 * pauses or is replaced. An in-app call taking the audio
 * (CallController's communication mode) goes through the same
 * focus system and makes the clip yield the same way.
 */
class VoicePlayer(context: Context) {

    private val audioManager =
        context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val speechAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()
    private var focusRequest: AudioFocusRequest? = null
    private var pausedByFocusLoss = false

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS -> {
                pausedByFocusLoss = false
                stop()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                val p = player
                if (p != null && _state.value.playing) {
                    runCatching { p.pause() }
                    pausedByFocusLoss = true
                    _state.value = _state.value.copy(playing = false)
                }
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                if (pausedByFocusLoss) {
                    pausedByFocusLoss = false
                    val p = player
                    if (p != null) {
                        runCatching { p.start() }
                        _state.value = _state.value.copy(playing = true)
                    }
                }
            }
        }
    }

    private fun requestFocus(): Boolean {
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(speechAttributes)
            .setOnAudioFocusChangeListener(focusListener)
            .build()
        focusRequest = request
        return runCatching {
            audioManager.requestAudioFocus(request)
        }.getOrDefault(AudioManager.AUDIOFOCUS_REQUEST_FAILED) ==
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    private fun abandonFocus() {
        focusRequest?.let { runCatching { audioManager.abandonAudioFocusRequest(it) } }
        focusRequest = null
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var player: MediaPlayer? = null
    private var ticker: Job? = null

    private val _state = MutableStateFlow(VoicePlayback())
    val state: StateFlow<VoicePlayback> = _state

    /**
     * §94.2: the remembered speed per conversation ("dm:<peerId>" /
     * "group:<id>"; "" is the shared slot for the non-conversation
     * players — favorites / files / history). In-memory only: killing
     * the app resets every conversation to 1x (design card §94.2).
     */
    private val _speeds = MutableStateFlow<Map<String, Float>>(emptyMap())
    val speeds: StateFlow<Map<String, Float>> = _speeds

    fun speedFor(conversationKey: String): Float =
        _speeds.value[conversationKey] ?: 1f

    /**
     * Cycles [conversationKey] to its next speed and returns it.
     * When the clip now playing (or paused) belongs to that
     * conversation, the live player retunes at once — mid-playback
     * included; otherwise the new speed simply applies to the next
     * clip started in that conversation.
     */
    fun cycleSpeed(conversationKey: String): Float {
        val next = VoiceLogic.nextSpeed(speedFor(conversationKey))
        _speeds.value = _speeds.value + (conversationKey to next)
        val current = _state.value
        if (current.messageId != null && current.conversationKey == conversationKey) {
            player?.let { applySpeed(it, next) }
            _state.value = current.copy(speed = next)
        }
        return next
    }

    /**
     * §94.2: speed and pitch are set separately — pitch is pinned
     * to 1x so the voice only gets faster, never chipmunk-high
     * (relying on each vendor's default would let the pitch follow
     * the speed on some devices). Setting it can fail on a player
     * in the wrong state; that only loses this retune, never the
     * playback — the remembered speed still applies at the next
     * start.
     */
    private fun applySpeed(p: MediaPlayer, speed: Float) {
        runCatching {
            p.playbackParams = PlaybackParams().setSpeed(speed).setPitch(1f)
        }
    }

    /**
     * §94.3: fired when a clip plays all the way to the end. The
     * app wires this to mark the message listened in both stores;
     * a pause, a switch, a call or leaving the page never reaches
     * here, so a half-listened clip keeps its red dot.
     */
    var onPlaybackCompleted: ((String) -> Unit)? = null

    /** Toggles [messageId]: starts it, or pauses/resumes when it is the current clip. */
    fun toggle(messageId: String, bytesProvider: () -> ByteArray?, conversationKey: String = "") {
        val current = _state.value
        if (current.messageId == messageId && player != null) {
            val p = player ?: return
            if (p.isPlaying) {
                p.pause()
                abandonFocus()
                _state.value = current.copy(playing = false)
            } else {
                // Resuming re-asks for focus: it may have been taken
                // (a call started) while this clip sat paused.
                if (!requestFocus()) return
                // Re-apply the speed: the player keeps its params
                // across a pause, but re-asserting costs nothing and
                // covers a speed change made while paused.
                applySpeed(p, current.speed)
                p.start()
                _state.value = current.copy(playing = true)
            }
            return
        }
        val bytes = bytesProvider() ?: return
        startNew(messageId, bytes, conversationKey)
    }

    private fun startNew(messageId: String, bytes: ByteArray, conversationKey: String) {
        releasePlayer()
        // §54 F4: no focus, no playback — during a call (or when
        // another app holds the audio for good reason) the tap
        // simply does not start the clip.
        if (!requestFocus()) return
        val source = object : MediaDataSource() {
            override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
                if (position >= bytes.size) return -1
                val count = minOf(size.toLong(), bytes.size - position).toInt()
                System.arraycopy(bytes, position.toInt(), buffer, offset, count)
                return count
            }

            override fun getSize(): Long = bytes.size.toLong()
            override fun close() = Unit
        }
        val p = MediaPlayer()
        player = p
        try {
            p.setAudioAttributes(speechAttributes)
            p.setDataSource(source)
            val speed = speedFor(conversationKey)
            p.setOnCompletionListener {
                // §100.1: read the speed live — a mid-playback
                // cycleSpeed must survive to the end of the clip,
                // not be overwritten by the speed captured at start.
                _state.value = VoicePlayback(
                    messageId = messageId, playing = false, progress = 1f,
                    speed = speedFor(conversationKey), conversationKey = conversationKey
                )
                stopTicker()
                abandonFocus()
                onPlaybackCompleted?.invoke(messageId)
            }
            p.prepare()
            applySpeed(p, speed)
            p.start()
            _state.value = VoicePlayback(
                messageId = messageId, playing = true, progress = 0f,
                speed = speed, conversationKey = conversationKey
            )
            startTicker(p, messageId, conversationKey)
        } catch (e: Exception) {
            releasePlayer()
            _state.value = VoicePlayback()
        }
    }

    private fun startTicker(
        p: MediaPlayer,
        messageId: String,
        conversationKey: String
    ) {
        stopTicker()
        ticker = scope.launch {
            while (true) {
                delay(100)
                if (player !== p) break
                val duration = runCatching { p.duration }.getOrDefault(0)
                val position = runCatching { p.currentPosition }.getOrDefault(0)
                if (duration > 0) {
                    // Carry the speed + conversation along: a bare
                    // VoicePlayback here would reset the pill to 1x
                    // on every tick. The speed is read live (§100.1):
                    // a mid-playback cycleSpeed must not be
                    // overwritten by the speed captured at start.
                    _state.value = VoicePlayback(
                        messageId = messageId,
                        playing = p.isPlaying,
                        progress = (position.toFloat() / duration).coerceIn(0f, 1f),
                        speed = speedFor(conversationKey),
                        conversationKey = conversationKey
                    )
                }
            }
        }
    }

    private fun stopTicker() {
        ticker?.cancel()
        ticker = null
    }

    private fun releasePlayer() {
        stopTicker()
        pausedByFocusLoss = false
        abandonFocus()
        runCatching { player?.stop() }
        runCatching { player?.release() }
        player = null
    }

    /** Stops whatever is playing (leaving a chat page calls this). */
    fun stop() {
        releasePlayer()
        _state.value = VoicePlayback()
    }
}
