package com.tuxunchat.android.util

import android.content.Context
import android.media.MediaRecorder
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.File

/** Live state of an ongoing recording, for the recording panel. */
data class RecordingState(
    val active: Boolean = false,
    val elapsedMs: Long = 0L,
    /** Latest microphone amplitude, 0..1 — drives the panel's live bars only. */
    val amplitude: Float = 0f
)

/**
 * Thin MediaRecorder wrapper (design card §11.2): AAC in an .m4a
 * file in the app cache, hard cap of [VoiceLogic.MAX_DURATION_SEC]
 * seconds. The recorded file is deleted on cancel; on finish its
 * bytes are handed to the caller and the file removed.
 */
class VoiceRecorder(context: Context, private val scope: CoroutineScope) {

    private val appContext = context.applicationContext
    private var recorder: MediaRecorder? = null
    private var file: File? = null
    private var ticker: Job? = null
    private var startedAtMs: Long = 0L

    private val _state = MutableStateFlow(RecordingState())
    val state: StateFlow<RecordingState> = _state

    /** Fires once when the cap is reached; the UI finishes as a send. */
    var onAutoStop: (() -> Unit)? = null

    /** Starts recording. Returns false when the recorder could not start. */
    fun start(): Boolean {
        stopInternal(deleteFile = true)
        val out = File(appContext.cacheDir, "voice-${System.currentTimeMillis()}.m4a")
        val r = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MediaRecorder(appContext)
        } else {
            @Suppress("DEPRECATION")
            MediaRecorder()
        }
        return try {
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioEncodingBitRate(64_000)
            r.setAudioSamplingRate(44_100)
            r.setMaxDuration(VoiceLogic.MAX_DURATION_SEC * 1000)
            r.setOutputFile(out.absolutePath)
            r.prepare()
            r.start()
            recorder = r
            file = out
            startedAtMs = System.currentTimeMillis()
            _state.value = RecordingState(active = true)
            startTicker()
            true
        } catch (e: Exception) {
            runCatching { r.release() }
            runCatching { out.delete() }
            false
        }
    }

    private fun startTicker() {
        ticker?.cancel()
        ticker = scope.launch {
            while (true) {
                delay(100)
                val r = recorder ?: break
                val elapsed = System.currentTimeMillis() - startedAtMs
                val amp = runCatching { r.maxAmplitude }.getOrDefault(0)
                _state.value = RecordingState(
                    active = true,
                    elapsedMs = elapsed,
                    amplitude = (amp / 32767f).coerceIn(0f, 1f)
                )
                if (VoiceLogic.shouldAutoStop(elapsed)) {
                    onAutoStop?.invoke()
                    break
                }
            }
        }
    }

    /** Stops and returns (bytes, elapsedMs); null when there was nothing usable. */
    fun finish(): Pair<ByteArray, Long>? {
        val r = recorder ?: return null
        val out = file
        val elapsed = System.currentTimeMillis() - startedAtMs
        ticker?.cancel()
        recorder = null
        file = null
        _state.value = RecordingState()
        val stopped = runCatching { r.stop(); true }.getOrDefault(false)
        runCatching { r.release() }
        if (out == null) return null
        // §137.2: a stop() that throws before the cap means the
        // take is unusable — drop it as before. At (or past) the
        // cap the recorder stopped itself on
        // MEDIA_RECORDER_INFO_MAX_DURATION_REACHED and stop()
        // throws even though the file is already finalised — keep
        // that take instead of silently losing a full minute.
        if (!stopped && !VoiceLogic.keepTakeAfterStopFailure(elapsed)) {
            runCatching { out.delete() }
            return null
        }
        val bytes = runCatching { out.readBytes() }.getOrNull()
        runCatching { out.delete() }
        return bytes?.takeIf { it.isNotEmpty() }?.let { it to elapsed }
    }

    /** Stops and throws the take away. */
    fun cancel() {
        stopInternal(deleteFile = true)
        _state.value = RecordingState()
    }

    private fun stopInternal(deleteFile: Boolean) {
        ticker?.cancel()
        recorder?.let { r ->
            runCatching { r.stop() }
            runCatching { r.release() }
        }
        recorder = null
        if (deleteFile) runCatching { file?.delete() }
        file = null
    }
}
