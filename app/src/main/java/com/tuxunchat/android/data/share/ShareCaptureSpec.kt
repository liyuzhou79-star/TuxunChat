package com.tuxunchat.android.data.share

/**
 * The screen-share capture module's parameter sheet (§82.4) —
 * the single place the share's capture shape is defined.
 *
 * The in-house screen-share stack has four parts, and this
 * file is the boundary marker for the first two:
 *
 *  1. **Capture** — MediaProjection consent plus WebRTC's
 *     ScreenCapturerAndroid, created and destroyed by
 *     CallController's share section; its SurfaceTextureHelper
 *     thread lives and dies with the share.
 *  2. **Encoding parameters** — this object. The capturer is
 *     started at [WIDTH]×[HEIGHT] @ [FPS]; the video source is
 *     adaptive, so the encoder settles near this shape and
 *     follows the peer connection's bandwidth estimate from
 *     there. Raising the shape costs the sharer CPU and the
 *     viewer bandwidth roughly in proportion to the pixel
 *     count; 720×1280 is the portrait phone screen halved,
 *     which keeps text legible without pushing a full panel
 *     through a mobile uplink.
 *  3. **Payment-app auto-pause** — ScreenShareService polls
 *     the foreground app and CallController mutes the track;
 *     the package table lives in util/PaymentForegroundLogic.
 *  4. **Persistent notification** — ScreenShareService's
 *     foreground notification, its stop action and the
 *     floating stop pill: the always-available way out.
 *
 * NOTE: the call camera path (CallController.startVideoCapture)
 * starts its capturer at the same numbers from its own
 * constants. Same values, different source on purpose — the
 * camera's shape is a call-video choice and this one is a
 * screen-capture choice; they are free to diverge, so do not
 * merge them into one definition.
 */
object ShareCaptureSpec {

    /** Capture width in pixels (portrait panel halved). */
    const val WIDTH = 720

    /** Capture height in pixels. */
    const val HEIGHT = 1280

    /** Capture frame rate. */
    const val FPS = 30

    /** The video track id the screen source publishes under. */
    const val TRACK_ID = "screen1"
}
