package com.tuxunchat.android.ui.common

import android.content.Context
import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * Downloads and caches the small public-to-friends images (avatars
 * and covers) that live in the moments bucket. Memory first, then a
 * disk cache under filesDir/mediacache, then the network through the
 * downloader wired up by the Application class. Chat photos do NOT
 * go through here — those are ciphertext and handled by the chat
 * layer.
 */
object RemoteImageCache {

    private val memory = ConcurrentHashMap<String, ImageBitmap>()
    @Volatile
    private var cacheDir: File? = null
    @Volatile
    private var downloader: (suspend (String) -> ByteArray?)? = null

    fun init(context: Context, downloader: suspend (String) -> ByteArray?) {
        cacheDir = File(context.applicationContext.filesDir, "mediacache").apply { mkdirs() }
        this.downloader = downloader
    }

    fun cached(path: String): ImageBitmap? = memory[path]

    suspend fun load(path: String): ImageBitmap? {
        memory[path]?.let { return it }
        val file = cacheDir?.let { File(it, fileNameFor(path)) }
        // §19.1: a torn or unreadable cache file is a cache miss,
        // never a crash — this read used to run unguarded, on the
        // first-frame path of every avatar and the Moments cover.
        val diskBytes = if (file != null && file.exists()) {
            runCatching { file.readBytes() }.getOrNull()
        } else {
            null
        }
        if (diskBytes != null) {
            decode(diskBytes)?.let {
                memory[path] = it
                return it
            }
        }
        val bytes = downloader?.invoke(path) ?: return null
        if (file != null) {
            runCatching { file.writeBytes(bytes) }
        }
        return decode(bytes)?.also { memory[path] = it }
    }

    /** Drops every cached copy of [path] (after it was re-uploaded). */
    fun evict(path: String) {
        memory.remove(path)
        cacheDir?.let { runCatching { File(it, fileNameFor(path)).delete() } }
    }

    /** Decodes a local file (the on-device-only avatar fallback). */
    fun decodeLocal(file: File): ImageBitmap? {
        if (!file.exists()) return null
        return runCatching { decode(file.readBytes()) }.getOrNull()
    }

    /**
     * Sampled decode (design card §17.1): avatars and covers never
     * need more than ~1024px, and a full-size decode of a large
     * upload can OOM — an Error the old Exception-only catch missed.
     */
    private fun decode(bytes: ByteArray): ImageBitmap? = try {
        com.tuxunchat.android.util.ImageShrink.decodeBounded(bytes, targetEdge = 1024)
            ?.asImageBitmap()
    } catch (e: Throwable) {
        null
    }

    private fun fileNameFor(path: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(path.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) } + ".jpg"
    }
}
