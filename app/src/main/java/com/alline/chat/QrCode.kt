package com.alline.chat

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/**
 * Renders [content] (typically an invite URL) into a square QR-code [Bitmap]
 * using ZXing's pure-Java encoder. [sizePx] is the pixel edge of the output;
 * [dark]/[light] are the module and background colors (ARGB ints).
 *
 * Uses error-correction level M with a 1-module quiet zone so the code stays
 * scannable even when displayed small or over a slightly busy surface.
 * Returns null if encoding fails (never throws).
 */
fun qrBitmap(
    content: String,
    sizePx: Int,
    dark: Int = AndroidColor.BLACK,
    light: Int = AndroidColor.WHITE
): Bitmap? {
    if (content.isBlank() || sizePx <= 0) return null
    return try {
        val hints = mapOf(
            EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
            EncodeHintType.MARGIN to 1,
            EncodeHintType.CHARACTER_SET to "UTF-8"
        )
        val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
        val w = matrix.width
        val h = matrix.height
        val pixels = IntArray(w * h)
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                pixels[row + x] = if (matrix.get(x, y)) dark else light
            }
        }
        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            setPixels(pixels, 0, w, 0, 0, w, h)
        }
    } catch (_: Throwable) {
        null
    }
}

/** The canonical shareable invite link for a space's [code] — mirrors the web's inviteLinkFor. */
fun inviteLinkFor(code: String): String = "https://u.allinechat.com/join/$code"
