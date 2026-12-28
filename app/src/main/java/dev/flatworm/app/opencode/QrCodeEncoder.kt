package dev.flatworm.app.opencode

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/** Thin ZXing wrapper that returns a plain boolean module matrix (JVM-testable). */
object QrCodeEncoder {
    fun encode(text: String, size: Int = 420): Array<BooleanArray>? {
        if (text.isBlank() || size <= 0) return null
        return runCatching {
            val hints = mapOf(
                EncodeHintType.MARGIN to 2,
                EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
            )
            val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, hints)
            Array(matrix.height) { y -> BooleanArray(matrix.width) { x -> matrix.get(x, y) } }
        }.getOrNull()
    }
}
