package com.tuxunchat.android.util

import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.widget.ImageView
import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.viewinterop.AndroidView

/**
 * Animated images (§59.2): GIF and animated WebP bytes actually
 * play. Detection is by container bytes, not file extension —
 * GIF magic, or a WebP RIFF header with an ANIM chunk. Animated
 * bytes decode through the platform [ImageDecoder] (zero new
 * dependencies) into an [AnimatedImageDrawable] hosted in an
 * ImageView; anything else — including a failed animated decode —
 * falls back to the exact static bounded-decode path the bubbles
 * have always used, so a still image renders bit-for-bit as
 * before.
 */
object AnimDetect {

    fun isAnimated(bytes: ByteArray): Boolean {
        if (bytes.size < 12) return false
        // GIF87a / GIF89a
        if (bytes[0] == 'G'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() && bytes[3] == '8'.code.toByte()
        ) {
            return true
        }
        // WebP: RIFF....WEBP with an ANIM chunk anywhere in the head.
        if (bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() && bytes[3] == 'F'.code.toByte() &&
            bytes[8] == 'W'.code.toByte() && bytes[9] == 'E'.code.toByte() &&
            bytes[10] == 'B'.code.toByte() && bytes[11] == 'P'.code.toByte()
        ) {
            val head = minOf(bytes.size, 4096)
            for (i in 12 until head - 3) {
                if (bytes[i] == 'A'.code.toByte() && bytes[i + 1] == 'N'.code.toByte() &&
                    bytes[i + 2] == 'I'.code.toByte() && bytes[i + 3] == 'M'.code.toByte()
                ) {
                    return true
                }
            }
        }
        return false
    }
}

/**
 * Renders [bytes] as an image: animated containers play, static
 * bytes take the bounded static decode at [bound] px. Callers
 * keep owning their loading/failed states, exactly as before.
 */
@Composable
fun AnimatableImage(
    bytes: ByteArray,
    bound: Int,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Fit
) {
    val animated = remember(bytes) {
        if (AnimDetect.isAnimated(bytes)) {
            runCatching {
                val source = ImageDecoder.createSource(bytes)
                ImageDecoder.decodeDrawable(source) as? AnimatedImageDrawable
            }.getOrNull()
        } else {
            null
        }
    }
    if (animated != null) {
        AndroidView(
            factory = { context ->
                ImageView(context).apply {
                    setImageDrawable(animated)
                    scaleType = when (contentScale) {
                        ContentScale.Crop -> ImageView.ScaleType.CENTER_CROP
                        ContentScale.FillBounds -> ImageView.ScaleType.FIT_XY
                        else -> ImageView.ScaleType.FIT_CENTER
                    }
                    animated.start()
                }
            },
            modifier = modifier
        )
        return
    }
    val bitmap = remember(bytes, bound) {
        runCatching { ImageShrink.decodeBounded(bytes, bound)?.asImageBitmap() }.getOrNull()
    }
    if (bitmap != null) {
        Image(
            bitmap = bitmap,
            contentDescription = contentDescription,
            contentScale = contentScale,
            modifier = modifier
        )
    }
}
