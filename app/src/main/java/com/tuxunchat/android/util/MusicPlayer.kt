package com.tuxunchat.android.util

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import androidx.core.content.ContextCompat
import com.tuxunchat.android.data.MusicLogic
import com.tuxunchat.android.data.MusicPlaybackService
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** One song, local or remote (§87.5). */
data class MusicSong(
    val key: String,
    val ownerId: String,
    val title: String,
    val ownerName: String,
    val coverPath: String?,
    val durationMs: Long,
    val isLocalPreview: Boolean = false
)

/** What a song is played from (§87.5): a bucket path, or bytes already on this phone. */
sealed interface MusicSource {
    data class Remote(val path: String) : MusicSource
    data class Local(val bytes: ByteArray) : MusicSource
}

/** Playback state of the one song that can be playing at a time (§87.5). */
data class MusicPlaybackState(
    val song: MusicSong? = null,
    val playing: Boolean = false,
    val loading: Boolean = false,
    val positionMs: Long = 0,
    /** Measured length once the player has it; 0 while unknown (§87.4: the badge reads the profile row). */
    val durationMs: Long = 0,
    val error: Boolean = false,
    val loop: Boolean = false
) {
    /** True while this song is the one the player holds (playing, paused or errored). */
    fun isCurrent(key: String): Boolean = song?.key == key
}

/** Carries "open the music player for this owner" from a notification tap into navigation (§87.5). */
object OpenMusicBus {
    val pending = MutableStateFlow<String?>(null)
}

/**
 * Single music player for the whole app (§87.5): only one song
 * plays at a time, starting another stops the previous. The
 * player owns the MediaPlayer and the state; the foreground
 * service ([MusicPlaybackService]) is a thin shell that mirrors
 * this state into a notification.
 *
 * Audio etiquette: playback holds audio focus (USAGE_MEDIA).
 * Losing focus — a call starting, another app taking the audio
 * — pauses and never auto-resumes (the user taps play again, so
 * music never surprises anyone after a call). Pulling the
 * headphones pauses too (ACTION_AUDIO_BECOMING_NOISY). A pause
 * longer than [MusicLogic.PAUSED_AUTO_STOP_MS] stops playback
 * outright and the service goes away with it.
 */
class MusicPlayer(
    context: Context,
    private val downloadMusic: suspend (String) -> ByteArray?
) {

    private val appContext = context.applicationContext
    private val audioManager =
        appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val musicAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
        .build()
    private var focusRequest: AudioFocusRequest? = null

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var player: MediaPlayer? = null
    private var ticker: Job? = null
    private var pauseTimeout: Job? = null
    private var playJob: Job? = null

    private val _state = MutableStateFlow(MusicPlaybackState())
    val state: StateFlow<MusicPlaybackState> = _state

    /** Set by the Application: starting music stops any voice clip first (§87.5, no overlap). */
    var onPlaybackStarted: (() -> Unit)? = null

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                // §87.5: pause on any loss and never auto-resume —
                // a call ending must not make music start by itself.
                pauseInternal()
            }
            AudioManager.AUDIOFOCUS_GAIN -> Unit
        }
    }

    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                pauseInternal()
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

    private fun requestFocus(): Boolean {
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(musicAttributes)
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
     * Toggles [song]: starts it, or pauses/resumes when it is the
     * current song. [source] tells the player where the bytes
     * come from; a remote song is downloaded (15 s timeout) into
     * the private music cache first (§87.5). [startPositionMs]
     * (§88 F-M6) starts a fresh play at that position — the
     * fullscreen slider's "play from here".
     */
    fun toggle(song: MusicSong, source: MusicSource, startPositionMs: Long = 0L) {
        val current = _state.value
        if (current.isCurrent(song.key) && player != null && !current.error) {
            if (current.playing) {
                pauseInternal()
            } else if (!current.loading) {
                resumeInternal()
            }
            return
        }
        play(song, source, startPositionMs)
    }

    fun play(song: MusicSong, source: MusicSource, startPositionMs: Long = 0L) {
        playJob?.cancel()
        playJob = scope.launch {
            releasePlayer()
            // §88 F-M5: a pause-timeout auto-stop keeps the song
            // and its position in state — replaying the same song
            // resumes where it stopped, it does not restart.
            val resumeAt = if (startPositionMs > 0) {
                startPositionMs
            } else if (_state.value.song?.key == song.key) {
                _state.value.positionMs
            } else {
                0L
            }
            _state.value = MusicPlaybackState(
                song = song, loading = true, loop = _state.value.loop
            )
            startService()
            val bytes = when (source) {
                is MusicSource.Local -> source.bytes
                is MusicSource.Remote -> withTimeoutOrNull(MusicLogic.LOAD_TIMEOUT_MS) {
                    downloadMusic(source.path)
                }
            }
            if (bytes == null || bytes.isEmpty()) {
                _state.value = _state.value.copy(loading = false, error = true)
                stopService()
                return@launch
            }
            if (!requestFocus()) {
                _state.value = _state.value.copy(loading = false)
                stopService()
                return@launch
            }
            val file = cacheFile(song)
            runCatching { file.parentFile?.mkdirs() }
            val wrote = runCatching { file.writeBytes(bytes) }.isSuccess
            if (!wrote) {
                abandonFocus()
                _state.value = _state.value.copy(loading = false, error = true)
                stopService()
                return@launch
            }
            val p = MediaPlayer()
            player = p
            try {
                p.setAudioAttributes(musicAttributes)
                p.setDataSource(file.absolutePath)
                p.isLooping = _state.value.loop
                p.setOnCompletionListener {
                    // Looping never reaches here (isLooping handles
                    // it); a finished song goes back to idle.
                    _state.value = _state.value.copy(
                        playing = false, positionMs = 0, loading = false
                    )
                    stopTicker()
                    abandonFocus()
                    stopService()
                }
                p.setOnErrorListener { _, _, _ ->
                    // §88 F-M1: an errored player is dead — release
                    // it, or the retry button would "resume" a
                    // player whose start() only throws.
                    releasePlayer()
                    _state.value = _state.value.copy(
                        playing = false, loading = false, error = true
                    )
                    stopService()
                    true
                }
                p.prepare()
                p.start()
                // §88 F-M2: only now is music really playing — the
                // voice clip stops here, not on a focus grant that
                // may still end in a failed start.
                onPlaybackStarted?.invoke()
                val measuredMs = runCatching { p.duration }.getOrDefault(0).toLong()
                val safeResumeAt = resumeAt.coerceIn(0L, measuredMs.coerceAtLeast(0L))
                if (safeResumeAt > 0) {
                    runCatching { p.seekTo(safeResumeAt.toInt()) }
                }
                _state.value = _state.value.copy(
                    playing = true, loading = false, error = false,
                    positionMs = safeResumeAt,
                    durationMs = measuredMs
                )
                startTicker(p, song)
            } catch (e: Exception) {
                releasePlayer()
                _state.value = _state.value.copy(loading = false, error = true)
                stopService()
            }
        }
    }

    /** Pauses the current song; the position is kept (§87.4). */
    fun pause() = pauseInternal()

    /** Resumes the current song from its paused position. */
    fun resume() = resumeInternal()

    /** Seeks (fullscreen slider, §87.4): the drag updates the label, the release seeks. */
    fun seekTo(positionMs: Long) {
        val p = player ?: return
        val duration = runCatching { p.duration }.getOrDefault(0)
        val target = positionMs.coerceIn(0L, duration.toLong().coerceAtLeast(0L))
        runCatching { p.seekTo(target.toInt()) }
        _state.value = _state.value.copy(positionMs = target)
    }

    /** Loop switch (fullscreen only, §87.4). */
    fun setLoop(loop: Boolean) {
        _state.value = _state.value.copy(loop = loop)
        runCatching { player?.isLooping = loop }
    }

    /** Stops whatever is playing and clears the song (close button, account switch). */
    fun stop() {
        playJob?.cancel()
        releasePlayer()
        _state.value = MusicPlaybackState(loop = _state.value.loop)
        stopService()
    }

    private fun pauseInternal() {
        val p = player ?: return
        if (_state.value.playing) {
            runCatching { p.pause() }
            abandonFocus()
            _state.value = _state.value.copy(playing = false)
            schedulePauseTimeout()
        }
    }

    private fun resumeInternal() {
        val p = player ?: return
        // §88 F-M1: an errored song never "resumes" — its player
        // is dead, and start() on it only throws.
        if (_state.value.error) return
        if (_state.value.playing || _state.value.loading) return
        if (!requestFocus()) return
        cancelPauseTimeout()
        runCatching { p.start() }
        _state.value = _state.value.copy(playing = true, error = false)
        startTicker(p, _state.value.song ?: return)
    }

    private fun schedulePauseTimeout() {
        cancelPauseTimeout()
        pauseTimeout = scope.launch {
            delay(MusicLogic.PAUSED_AUTO_STOP_MS)
            // Still paused after ten minutes: stop outright (§87.5).
            if (!_state.value.playing && _state.value.song != null) autoStop()
        }
    }

    /**
     * The ten-minute pause timeout (§88 F-M5): the player, the
     * focus and the service all go away, but the song and its
     * position stay in state — §87.5 says the position is not
     * cleared, so the next tap resumes where it stopped instead
     * of restarting. An explicit stop() still clears everything.
     */
    private fun autoStop() {
        releasePlayer()
        _state.value = _state.value.copy(playing = false, loading = false)
        stopService()
    }

    private fun cancelPauseTimeout() {
        pauseTimeout?.cancel()
        pauseTimeout = null
    }

    private fun startTicker(p: MediaPlayer, song: MusicSong) {
        stopTicker()
        ticker = scope.launch {
            while (true) {
                delay(250)
                if (player !== p) break
                val duration = runCatching { p.duration }.getOrDefault(0)
                val position = runCatching { p.currentPosition }.getOrDefault(0)
                _state.value = _state.value.copy(
                    playing = p.isPlaying,
                    positionMs = position.toLong().coerceIn(0L, duration.toLong().coerceAtLeast(0L)),
                    durationMs = duration.toLong().coerceAtLeast(0L)
                )
            }
        }
    }

    private fun stopTicker() {
        ticker?.cancel()
        ticker = null
    }

    private fun releasePlayer() {
        stopTicker()
        cancelPauseTimeout()
        abandonFocus()
        runCatching { player?.stop() }
        runCatching { player?.release() }
        player = null
    }

    private fun cacheFile(song: MusicSong): File {
        // filesDir, not cacheDir (§87.5): the system may purge
        // cacheDir mid-playback; this file is the song itself
        // while it plays.
        val dir = File(appContext.filesDir, "music-cache")
        val name = if (song.isLocalPreview) {
            "preview.mp3"
        } else {
            song.ownerId.replace(Regex("[^A-Za-z0-9_-]"), "_") + ".mp3"
        }
        return File(dir, name)
    }

    private fun startService() {
        runCatching {
            ContextCompat.startForegroundService(
                appContext,
                Intent(appContext, MusicPlaybackService::class.java)
                    .setAction(MusicPlaybackService.ACTION_SYNC)
            )
        }
    }

    private fun stopService() {
        runCatching {
            appContext.stopService(
                Intent(appContext, MusicPlaybackService::class.java)
            )
        }
    }
}
