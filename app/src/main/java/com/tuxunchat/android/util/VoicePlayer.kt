package com.tuxunchat.android.util

import android.media.MediaDataSource
import android.media.MediaPlayer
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
 */
class VoicePlayer {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var player: MediaPlayer? = null
    private var ticker: Job? = null

    private val _state = MutableStateFlow(VoicePlayback())
    val state: StateFlow<VoicePlayback> = _state

    /** Toggles [messageId]: starts it, or pauses/resumes when it is the current clip. */
    fun toggle(messageId: String, bytesProvider: () -> ByteArray?) {
        val current = _state.value
        if (current.messageId == messageId && player != null) {
            val p = player ?: return
            if (p.isPlaying) {
                p.pause()
                _state.value = current.copy(playing = false)
            } else {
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
            p.setDataSource(source)
            p.setOnCompletionListener {
                _state.value = VoicePlayback(messageId = messageId, playing = false, progress = 1f)
                stopTicker()
            }
            p.prepare()
            p.start()
            _state.value = VoicePlayback(messageId = messageId, playing = true, progress = 0f)
            startTicker(p, messageId)
        } catch (e: Exception) {
            releasePlayer()
            _state.value = VoicePlayback()
        }
    }

    private fun startTicker(p: MediaPlayer, messageId: String) {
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
