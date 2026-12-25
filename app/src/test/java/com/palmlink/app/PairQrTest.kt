package com.palmlink.app

import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import org.junit.Assert.*
import org.junit.Test

class PairQrTest {
    private val code = "0123456789abcdef0123456789abcdef"

    @Test fun canonicalPairRoundTrip() {
        for (address in listOf("100.64.0.1", "100.127.255.254")) {
            val raw = PairQr.encode(address, code)
            assertEquals("palmlink:v1:$address:$code", raw)
            val pair = PairQr.parse(raw)!!
            assertEquals(address, pair.address)
            assertEquals(code, pair.code)
            assertFalse(pair.toString().contains(code))
        }
    }

    @Test fun rejectsNoncanonicalOrUnsafePayloads() {
        val canonical = "palmlink:v1:100.64.0.1:$code"
        for (raw in listOf(
            null, "", " $canonical", "$canonical ", "$canonical\n", "$canonical\u0000",
            "https://100.64.0.1/$code", "palmlink:v2:100.64.0.1:$code",
            "PalmLink:v1:100.64.0.1:$code", "$canonical:38467", "$canonical?extra=true",
            "palmlink:v1:100.64.0.1:38467:$code",
            "palmlink:v1:100.64.0.1:${code.uppercase()}",
            "palmlink:v1:100.64.0.1:${code.dropLast(1)}",
            "palmlink:v1:100.64.0.1:${code}0", "palmlink:v1:100.64.0.1:${code.replace('a', 'g')}",
            "palmlink:v1:100.64.0.1:$code".repeat(1000)
        )) assertNull(PairQr.parse(raw))
        for (address in listOf(
            "", "100.63.0.1", "100.128.0.1", "100.064.0.1", "100.64.0.01",
            "100.64.256.1", "100.64.0", "100.64.0.1.", "100.64.0.1/32",
            "100.64.0.1@10.0.0.1", "100.64.0.1\n", "100.64.0.１",
            "192.168.0.1", "10.0.0.1", "127.0.0.1", "8.8.8.8",
            "example.com", "fd7a:115c:a1e0::1", "0.0.0.0"
        )) {
            assertNull(PairQr.encode(address, code))
            assertNull(PairQr.parse("palmlink:v1:$address:$code"))
            assertNull(PairQr.matrix(address, code))
        }
        assertNull(PairQr.encode("100.64.0.1", code.uppercase()))
    }

    @Test fun offlineQrModulesDecodeBackToCanonicalPayload() {
        val address = "100.100.20.40"
        val matrix = PairQr.matrix(address, code)!!
        // Use pixel-perfect enlarged modules just as a handset displays a QR.
        // QRCodeReader tests the actual pixels; no camera or network dependency.
        val scale = 8
        val width = matrix.width * scale
        val height = matrix.height * scale
        val pixels = IntArray(width * height) { index ->
            if (matrix[index % width / scale, index / width / scale]) 0xff000000.toInt()
            else 0xffffffff.toInt()
        }
        // The QR generator must give the camera a four-module quiet zone.
        for (i in 0 until 4) {
            for (j in 0 until matrix.width) {
                assertFalse(matrix[j, i])
                assertFalse(matrix[j, matrix.height - i - 1])
            }
            for (j in 0 until matrix.height) {
                assertFalse(matrix[i, j])
                assertFalse(matrix[matrix.width - i - 1, j])
            }
        }
        val result = QRCodeReader().decode(BinaryBitmap(HybridBinarizer(RGBLuminanceSource(width, height, pixels))))
        assertEquals(PairQr.encode(address, code), result.text)
        assertEquals(code, PairQr.parse(result.text)!!.code)
    }
}
