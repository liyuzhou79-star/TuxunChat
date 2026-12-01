package com.tuxunchat.android.util

/**
 * Maps an EXIF orientation tag to the geometric transform that makes
 * the picture upright. The integer values match
 * androidx.exifinterface.media.ExifInterface.ORIENTATION_* so the
 * Android side can pass the tag straight in; the mapping itself is
 * pure and unit-tested.
 */
object ExifOrientation {

    data class Transform(
        val rotateDegrees: Int,
        val flipHorizontal: Boolean,
        val flipVertical: Boolean
    )

    private val IDENTITY = Transform(0, flipHorizontal = false, flipVertical = false)

    fun transformFor(orientation: Int): Transform = when (orientation) {
        // ORIENTATION_NORMAL / ORIENTATION_UNDEFINED
        1, 0 -> IDENTITY
        // ORIENTATION_FLIP_HORIZONTAL
        2 -> Transform(0, flipHorizontal = true, flipVertical = false)
        // ORIENTATION_ROTATE_180
        3 -> Transform(180, flipHorizontal = false, flipVertical = false)
        // ORIENTATION_FLIP_VERTICAL
        4 -> Transform(0, flipHorizontal = false, flipVertical = true)
        // ORIENTATION_TRANSPOSE
        5 -> Transform(90, flipHorizontal = true, flipVertical = false)
        // ORIENTATION_ROTATE_90
        6 -> Transform(90, flipHorizontal = false, flipVertical = false)
        // ORIENTATION_TRANSVERSE
        7 -> Transform(270, flipHorizontal = true, flipVertical = false)
        // ORIENTATION_ROTATE_270
        8 -> Transform(270, flipHorizontal = false, flipVertical = false)
        else -> IDENTITY
    }

    /** True when the stored pixels are already upright. */
    fun isUpright(orientation: Int): Boolean = transformFor(orientation) == IDENTITY
}
