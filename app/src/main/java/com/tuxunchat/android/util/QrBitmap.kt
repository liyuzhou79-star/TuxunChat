package com.tuxunchat.android.util

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import com.tuxunchat.android.R
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/** ZXing-backed QR rendering. Encoding failures return null, never throw. */
object QrBitmap {

    /** Plain QR bitmap (black modules on white, quiet zone included). */
    fun encode(content: String, sizePx: Int = 720): Bitmap? {
        if (content.isBlank() || sizePx <= 0) return null
        return try {
            val hints = mapOf(
                EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
                EncodeHintType.MARGIN to 2,
                EncodeHintType.CHARACTER_SET to "UTF-8"
            )
            val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
            val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
            val pixels = IntArray(sizePx * sizePx)
            for (y in 0 until sizePx) {
                val row = y * sizePx
                for (x in 0 until sizePx) {
                    pixels[row + x] = if (matrix.get(x, y)) Color.BLACK else Color.WHITE
                }
            }
            bitmap.setPixels(pixels, 0, sizePx, 0, 0, sizePx, sizePx)
            bitmap
        } catch (e: Exception) {
            null
        }
    }

    /**
     * The saveable card image: app name on top, the QR in the middle,
     * the handle under it — drawn on a plain bitmap so saving never
     * depends on Compose capture. §59.11 addendum: the QR payload
     * carries [payloadId] — the account's TChatID for new codes
     * (see QrContent.friendCodeId) — and the DRAWN line shows the
     * same handle.
     */
    fun cardBitmap(
        payloadId: String,
        displayName: String,
        sizePx: Int = 1080,
        handle: String = payloadId
    ): Bitmap? {
        val qr = encode(QrContent.build(payloadId), (sizePx * 0.78f).toInt()) ?: return null
        val card = Bitmap.createBitmap(sizePx, (sizePx * 1.18f).toInt(), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(card)
        canvas.drawColor(Color.WHITE)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(0x33, 0x33, 0x33)
            textAlign = Paint.Align.CENTER
        }
        val centerX = sizePx / 2f
        paint.textSize = sizePx * 0.062f
        paint.isFakeBoldText = true
        canvas.drawText(displayName.ifBlank { payloadId }, centerX, sizePx * 0.11f, paint)
        paint.textSize = sizePx * 0.04f
        paint.isFakeBoldText = false
        paint.color = Color.rgb(0x77, 0x77, 0x77)
        // §34.3 F3: card text follows the UI language via resources
        // (was hardcoded Chinese even in the English UI).
        canvas.drawText(Str.get(R.string.qr_card_username, handle), centerX, sizePx * 0.175f, paint)
        val qrLeft = (sizePx - qr.width) / 2f
        canvas.drawBitmap(qr, qrLeft, sizePx * 0.22f, null)
        paint.textSize = sizePx * 0.036f
        canvas.drawText(Str.get(R.string.qr_card_scan_hint), centerX, sizePx * 1.10f, paint)
        return card
    }
}
