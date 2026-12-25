package com.palmlink.app

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/**
 * An ephemeral pairing value, strictly bounded to PalmLink's existing
 * 128-bit lowercase-hex code and canonical Tailscale IPv4 addresses.
 * It is not a URI and never dispatches/opens anything by itself.
 */
class PairQr private constructor(val address: String, val code: String) {
    // Prevent inadvertent code leakage in logs or diagnostic stringification.
    override fun toString(): String = "PairQr([redacted])"

    companion object {
        private const val PREFIX = "palmlink:v1:"
        // 12-character prefix, at most 15-character IPv4, colon, 32-character code.
        private const val MAX_LENGTH = 60

        /** Accept only the exact, case-sensitive, canonical payload. */
        fun parse(raw: String?): PairQr? {
            if (raw == null || raw.length > MAX_LENGTH || !raw.startsWith(PREFIX)) return null
            val separator = raw.indexOf(':', PREFIX.length)
            if (separator < 0) return null
            val address = raw.substring(PREFIX.length, separator)
            val code = raw.substring(separator + 1)
            if (!tailnetIp(address) || !validCode(code)) return null
            return PairQr(address, code)
        }

        /** No normalization or lossy decoding; invalid input is refused. */
        fun encode(address: String, code: String): String? =
            if (address.length <= 15 && validCode(code) && tailnetIp(address)) "$PREFIX$address:$code" else null

        /**
         * Generate the QR entirely offline. Natural module-sized grid,
         * including a four-module quiet zone. Render black/white at an
         * integer scale, with no interpolated filtering or network calls.
         */
        fun matrix(address: String, code: String): BitMatrix? {
            val payload = encode(address, code) ?: return null
            return QRCodeWriter().encode(
                payload, BarcodeFormat.QR_CODE, 0, 0,
                mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M, EncodeHintType.MARGIN to 4)
            )
        }
    }
}
