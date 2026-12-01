package com.tuxunchat.android.util

/**
 * Pure math for the global chat background (design card §12.6): one
 * image for every chat page, centre-cropped to a portrait 9:16 frame
 * before it is stored, and dimmed under a mostly-opaque surface scrim
 * so bubbles and text stay readable in both colour schemes.
 */
object ChatBackgroundLogic {

    /** Opacity of the surface-colour scrim laid over the photo. */
    const val SCRIM_ALPHA = 0.82f

    /** Stored frame aspect: width / height (portrait phone screens). */
    const val TARGET_ASPECT = 9f / 16f

    data class CropRect(val x: Int, val y: Int, val width: Int, val height: Int)

    /**
     * The largest centred rectangle of [srcWidth]×[srcHeight] whose
     * aspect equals [targetAspect] (width/height). Degenerate inputs
     * (non-positive sizes) return an empty rect at the origin.
     */
    fun centerCropRect(
        srcWidth: Int,
        srcHeight: Int,
        targetAspect: Float = TARGET_ASPECT
    ): CropRect {
        if (srcWidth <= 0 || srcHeight <= 0 || targetAspect <= 0f) {
            return CropRect(0, 0, 0, 0)
        }
        val srcAspect = srcWidth.toFloat() / srcHeight.toFloat()
        return if (srcAspect > targetAspect) {
            // Too wide: keep the height, trim the sides.
            val width = (srcHeight * targetAspect).toInt().coerceIn(1, srcWidth)
            CropRect(x = (srcWidth - width) / 2, y = 0, width = width, height = srcHeight)
        } else {
            // Too tall (or exact): keep the width, trim top and bottom.
            val height = (srcWidth / targetAspect).toInt().coerceIn(1, srcHeight)
            CropRect(x = 0, y = (srcHeight - height) / 2, width = srcWidth, height = height)
        }
    }
}
