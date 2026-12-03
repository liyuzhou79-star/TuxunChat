package com.tuxunchat.android.util

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaDataSource
import android.media.MediaPlayer
import androidx.core.content.ContextCompat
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
    val progress: Float = 0f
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

    private val appContext = context.applicationContext
    private val audioManager =
        appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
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

    /**
     * §137.1: headphones unplugged mid-clip. Unplugging only
     * broadcasts ACTION_AUDIO_BECOMING_NOISY — it never produces
     * an audio-focus loss, so the focus listener above cannot
     * catch it, and the clip used to keep playing out of the
     * speaker for everyone nearby to hear. MusicPlayer has had
     * this receiver all along; the voice player gets the same
     * one. The pause deliberately does NOT arm
     * pausedByFocusLoss: plugging back in must not auto-resume —
     * the user taps the bubble to pick up where it stopped (the
     * resume path re-requests focus), and a pause never marks
     * the clip listened.
     */
    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                pauseForNoisy()
            }
        }
    }

    init {
        runCatching {
            ContextCompat.registerReceiver(
                appContext,
                noisyReceiver,
                IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
        }
    }

    private fun pauseForNoisy() {
        val p = player ?: return
        if (_state.value.playing) {
            runCatching { p.pause() }
            abandonFocus()
            _state.value = _state.value.copy(playing = false)
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var player: MediaPlayer? = null
    private var ticker: Job? = null

    private val _state = MutableStateFlow(VoicePlayback())
    val state: StateFlow<VoicePlayback> = _state

    /**
     * §94.3: fired when a clip plays all the way to the end. The
     * app wires this to mark the message listened in both stores;
     * a pause, a switch, a call or leaving the page never reaches
     * here, so a half-listened clip keeps its red dot.
     */
    var onPlaybackCompleted: ((String) -> Unit)? = null

    /** Toggles [messageId]: starts it, or pauses/resumes when it is the current clip. */
    fun toggle(messageId: String, bytesProvider: () -> ByteArray?) {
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
                p.start()
                _state.value = current.copy(playing = true)
            }
            return
        }
        val bytes = bytesProvider() ?: return
        startNew(messageId, bytes)
    }

    private fun startNew(messageId: String, bytes: ByteArray) {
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
            p.setOnCompletionListener {
                _state.value = VoicePlayback(
                    messageId = messageId, playing = false, progress = 1f
                )
                stopTicker()
                abandonFocus()
                onPlaybackCompleted?.invoke(messageId)
            }
            p.prepare()
            p.start()
            _state.value = VoicePlayback(
                messageId = messageId, playing = true, progress = 0f
            )
            startTicker(p, messageId)
        } catch (e: Exception) {
            releasePlayer()
            _state.value = VoicePlayback()
        }
    }

    private fun startTicker(
        p: MediaPlayer,
        messageId: String
    ) {
        stopTicker()
        ticker = scope.launch {
            while (true) {
                delay(100)
                if (player !== p) break
                val duration = runCatching { p.duration }.getOrDefault(0)
                val position = runCatching { p.currentPosition }.getOrDefault(0)
                if (duration > 0) {
                    _state.value = VoicePlayback(
                        messageId = messageId,
                        playing = p.isPlaying,
                        progress = (position.toFloat() / duration).coerceIn(0f, 1f)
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
