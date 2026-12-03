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

/**
 * Audio-focus etiquette, as pure decisions (§127.9 ①): a
 * transient loss (a notification ding, the Home transition)
 * is worth auto-resuming from, but only while it was brief —
 * a long transient loss is a phone call, and §87.5 still says
 * music must never surprise anyone after a call. A permanent
 * loss (another app took over) never resumes. Ducking never
 * pauses at all — it only lowers the volume.
 */
object MusicFocusLogic {
    /** A transient loss longer than this is treated as a call: no auto-resume. */
    const val TRANSIENT_RESUME_WINDOW_MS: Long = 60_000L
    /** Volume while ducked for another app's short sound (§127.9 ①). */
    const val DUCK_VOLUME: Float = 0.25f

    enum class Loss { PERMANENT, TRANSIENT }

    fun shouldResumeOnGain(loss: Loss, lossDurationMs: Long): Boolean =
        loss == Loss.TRANSIENT && lossDurationMs in 0 until TRANSIENT_RESUME_WINDOW_MS

    /**
     * §132.2 F5: a focus loss only arms the auto-resume flag when
     * it actually pauses a playing song. A loss arriving while the
     * player is already paused must never arm it — the system's
     * LOSS_TRANSIENT is delivered asynchronously, so a call's loss
     * lands AFTER CallController's synchronous pause() already
     * cleared the flag (the 66 F1 fix was order-dependent and the
     * race goes the wrong way: a sub-60s call still auto-resumed
     * the song). The same hole let a notification ding restart a
     * song the user had deliberately paused.
     */
    fun armOnLoss(playing: Boolean, loss: Loss): Loss? =
        if (playing) loss else null
}

/**
 * The breakpoint that survives a killed process (§127.9 ①):
 * the in-memory position dies with the process, so the current
 * song key + position are also kept in SharedPreferences.
 * [resumePositionMs] is the pure decision — memory first,
 * disk second, only for the same song.
 */
object MusicResumeLogic {
    fun resumePositionMs(
        inMemoryPositionMs: Long,
        persistedKey: String?,
        persistedPositionMs: Long,
        songKey: String
    ): Long = when {
        inMemoryPositionMs > 0 -> inMemoryPositionMs
        persistedKey == songKey && persistedPositionMs > 0 -> persistedPositionMs
        else -> 0L
    }
}

/**
 * §132.2 F6: seek-inside-the-loaded-song vs start-at-position.
 * Seeking only works while the player is alive; after the
 * ten-minute pause auto-stop (or an error) the player is gone,
 * so a seek is a silent no-op and the drag must start playback
 * from the dragged position instead — the rule the capsule's
 * seekOrPlayFrom already follows, which the fullscreen slider
 * did not.
 */
object MusicSeekLogic {
    fun seekInsteadOfPlay(
        isCurrent: Boolean,
        playerAlive: Boolean,
        error: Boolean
    ): Boolean = isCurrent && playerAlive && !error
}

/** Thin SharedPreferences wrapper behind [MusicResumeLogic]. */
internal object MusicResumeStore {
    private const val PREFS = "music_resume"
    private const val KEY_SONG = "song_key"
    private const val KEY_POS = "position_ms"

    fun load(context: Context): Pair<String?, Long> {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return prefs.getString(KEY_SONG, null) to prefs.getLong(KEY_POS, 0L)
    }

    fun save(context: Context, songKey: String, positionMs: Long) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_SONG, songKey)
            .putLong(KEY_POS, positionMs)
            .apply()
    }

    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .clear().apply()
    }
}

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
 * Losing focus pauses — a permanent loss (another app took
 * over) stays paused, a brief transient loss (a notification
 * ding, the Home transition) auto-resumes on gain while it
 * lasted under a minute, and ducking only lowers the volume
 * (§127.9 ①; a long transient loss is a call, and a call
 * ending must not make music start by itself, §87.5).
 * Pulling the headphones pauses too (ACTION_AUDIO_BECOMING_NOISY).
 * A pause longer than [MusicLogic.PAUSED_AUTO_STOP_MS] stops playback
 * outright and the service goes away with it — but the breakpoint
 * stays on disk, so the next tap resumes where it stopped.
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

    // §127.9 ①: what the last focus loss was, so AUDIOFOCUS_GAIN
    // can tell a brief transient loss (resume) from a call or a
    // permanent takeover (stay paused). Null = no loss pending.
    private var focusLoss: MusicFocusLogic.Loss? = null
    private var focusLossAtMs: Long = 0L
    private var ducked: Boolean = false
    private var lastPersistMs: Long = 0L

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS -> {
                // Another app took over for good — pause and stay
                // paused (§87.5, unchanged). §132.2 F5: only arm
                // the resume flag when this loss actually pauses
                // a playing song (see armOnLoss).
                focusLoss = MusicFocusLogic.armOnLoss(
                    _state.value.playing, MusicFocusLogic.Loss.PERMANENT
                )
                focusLossAtMs = System.currentTimeMillis()
                pauseInternal()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                // A notification ding, the Home transition: pause
                // now, resume on gain only while it was brief
                // (§127.9 ① — a long one is a call, never resume).
                // §132.2 F5: same arming rule as above.
                focusLoss = MusicFocusLogic.armOnLoss(
                    _state.value.playing, MusicFocusLogic.Loss.TRANSIENT
                )
                focusLossAtMs = System.currentTimeMillis()
                pauseInternal()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                // §127.9 ①: ducking used to pause outright and
                // never come back — now it only lowers the
                // volume, the song keeps playing.
                ducked = true
                runCatching { player?.setVolume(
                    MusicFocusLogic.DUCK_VOLUME, MusicFocusLogic.DUCK_VOLUME
                ) }
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                if (ducked) {
                    ducked = false
                    runCatching { player?.setVolume(1f, 1f) }
                }
                val loss = focusLoss
                if (loss != null) {
                    val lasted = System.currentTimeMillis() - focusLossAtMs
                    focusLoss = null
                    if (MusicFocusLogic.shouldResumeOnGain(loss, lasted)) {
                        resumeInternal()
                    }
                }
            }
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
                userPause()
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
            // §127.9 ①: the same rule now reaches past a killed
            // process — the persisted breakpoint is the fallback
            // when the in-memory position is gone (cold start).
            val persisted = MusicResumeStore.load(appContext)
            val resumeAt = if (startPositionMs > 0) {
                startPositionMs
            } else {
                MusicResumeLogic.resumePositionMs(
                    if (_state.value.song?.key == song.key) {
                        _state.value.positionMs
                    } else {
                        0L
                    },
                    persisted.first, persisted.second, song.key
                )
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
                // §127.9 ①: a fresh play starts at full volume —
                // a ducked song must not stay quiet forever.
                ducked = false
                runCatching { p.setVolume(1f, 1f) }
                p.setDataSource(file.absolutePath)
                p.isLooping = _state.value.loop
                p.setOnCompletionListener {
                    // Looping never reaches here (isLooping handles
                    // it); a finished song goes back to idle.
                    _state.value = _state.value.copy(
                        playing = false, positionMs = 0, loading = false
                    )
                    // §127.9 ①: a finished song has no breakpoint
                    // to resume from.
                    runCatching { MusicResumeStore.clear(appContext) }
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
    fun pause() = userPause()

    /** Resumes the current song from its paused position. */
    fun resume() = resumeInternal()

    /**
     * A pause the user asked for (§127.9 ①): it clears any
     * pending focus-loss resume, so a later AUDIOFOCUS_GAIN
     * never restarts a song the user deliberately paused.
     */
    private fun userPause() {
        focusLoss = null
        pauseInternal()
    }

    /** Seeks (fullscreen slider, §87.4): the drag updates the label, the release seeks. */
    fun seekTo(positionMs: Long) {
        val p = player ?: return
        val duration = runCatching { p.duration }.getOrDefault(0)
        val target = positionMs.coerceIn(0L, duration.toLong().coerceAtLeast(0L))
        runCatching { p.seekTo(target.toInt()) }
        _state.value = _state.value.copy(positionMs = target)
    }

    /**
     * Capsule progress tap (§127.9 ②): seek inside the loaded
     * song, or start it at that position when it is not loaded
     * (a paused-out player, a fresh tap) — the fullscreen
     * slider's F-M6 rule, shared by the capsule.
     */
    fun seekOrPlayFrom(song: MusicSong, source: MusicSource, positionMs: Long) {
        val current = _state.value
        if (MusicSeekLogic.seekInsteadOfPlay(
                current.isCurrent(song.key), player != null, current.error
            )
        ) {
            seekTo(positionMs)
        } else {
            toggle(song, source, startPositionMs = positionMs)
        }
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
        focusLoss = null
        ducked = false
        // §127.9 ①: an explicit close means "start over next
        // time" — the breakpoint goes with it.
        runCatching { MusicResumeStore.clear(appContext) }
        _state.value = MusicPlaybackState(loop = _state.value.loop)
        stopService()
    }

    private fun pauseInternal() {
        val p = player ?: return
        if (_state.value.playing) {
            runCatching { p.pause() }
            abandonFocus()
            _state.value = _state.value.copy(playing = false)
            // §127.9 ①: the breakpoint is written down at once,
            // so even a kill in the next second keeps it.
            persistBreakpoint()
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
        focusLoss = null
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
        // §127.9 ①: the player is gone but the breakpoint stays
        // (in state and on disk) — the next tap resumes.
        persistBreakpoint()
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
                // §127.9 ①: while playing, the breakpoint is
                // written down every two seconds at most — a
                // kill mid-song still leaves a recent position.
                val now = System.currentTimeMillis()
                if (now - lastPersistMs >= 2_000L) {
                    lastPersistMs = now
                    persistBreakpoint()
                }
            }
        }
    }

    /** Writes the current song + position to disk (§127.9 ①); no-op with no song. */
    private fun persistBreakpoint() {
        val song = _state.value.song ?: return
        val pos = _state.value.positionMs
        if (pos <= 0L) return
        runCatching { MusicResumeStore.save(appContext, song.key, pos) }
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
