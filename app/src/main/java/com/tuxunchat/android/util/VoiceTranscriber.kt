package com.tuxunchat.android.util

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * Voice-message transcription (design card §18.3): hands the
 * decrypted audio file to the device's own speech-recognition
 * service (on-device recogniser preferred) and shows the result
 * locally — nothing is uploaded by this app and nothing is stored.
 *
 * Honest limits: Android's public speech API is built around live
 * microphone input; whether a given device's recognition service
 * accepts an audio file varies by vendor. Services that refuse
 * file input (or devices with no recognition service at all) end
 * in [Outcome.Unavailable], which the UI turns into a plain
 * "this phone can't transcribe this one" line — never a crash and
 * never a fake result.
 */
object VoiceTranscriber {

    sealed interface Outcome {
        data class Ok(val text: String) : Outcome
        data object Unavailable : Outcome
        data object Failed : Outcome
    }

    suspend fun transcribe(context: Context, audioBytes: ByteArray): Outcome {
        val appContext = context.applicationContext
        val file = runCatching {
            val dir = File(appContext.cacheDir, "transcribe").apply { mkdirs() }
            File(dir, "voice-${System.currentTimeMillis()}.m4a")
                .apply { writeBytes(audioBytes) }
        }.getOrNull() ?: return Outcome.Failed
        return try {
            withTimeoutOrNull(25_000) {
                recognize(appContext, file)
            } ?: Outcome.Failed
        } finally {
            runCatching { file.delete() }
        }
    }

    private suspend fun recognize(context: Context, file: File): Outcome =
        withContext(Dispatchers.Main) {
            if (!SpeechRecognizer.isRecognitionAvailable(context)) {
                return@withContext Outcome.Unavailable
            }
            suspendCancellableCoroutine<Outcome> { cont ->
                val recognizer = try {
                    if (android.os.Build.VERSION.SDK_INT >=
                        android.os.Build.VERSION_CODES.S &&
                        SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
                    ) {
                        SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
                    } else {
                        SpeechRecognizer.createSpeechRecognizer(context)
                    }
                } catch (e: Exception) {
                    null
                }
                if (recognizer == null) {
                    if (cont.isActive) cont.resume(Outcome.Unavailable)
                    return@suspendCancellableCoroutine
                }
                cont.invokeOnCancellation { runCatching { recognizer.destroy() } }
                recognizer.setRecognitionListener(object : RecognitionListener {
                    override fun onResults(results: Bundle?) {
                        val text = results
                            ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()
                            ?.takeIf { it.isNotBlank() }
                        runCatching { recognizer.destroy() }
                        if (cont.isActive) {
                            val outcome: Outcome =
                                if (text != null) Outcome.Ok(text) else Outcome.Unavailable
                            cont.resume(outcome)
                        }
                    }

                    override fun onError(error: Int) {
                        runCatching { recognizer.destroy() }
                        if (cont.isActive) cont.resume(Outcome.Unavailable)
                    }

                    override fun onReadyForSpeech(params: Bundle?) = Unit
                    override fun onBeginningOfSpeech() = Unit
                    override fun onRmsChanged(rmsdB: Float) = Unit
                    override fun onBufferReceived(buffer: ByteArray?) = Unit
                    override fun onEndOfSpeech() = Unit
                    override fun onPartialResults(partialResults: Bundle?) = Unit
                    override fun onEvent(eventType: Int, params: Bundle?) = Unit
                })
                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(
                        RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                        RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                    )
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                    // File input: honoured by some vendor services,
                    // ignored (then refused) by microphone-only ones.
                    val uri = Uri.fromFile(file)
                    putExtra("android.speech.extra.AUDIO_SOURCE", uri.toString())
                    data = uri
                }
                try {
                    recognizer.startListening(intent)
                } catch (e: Exception) {
                    runCatching { recognizer.destroy() }
                    if (cont.isActive) cont.resume(Outcome.Unavailable)
                }
            }
        }
}
