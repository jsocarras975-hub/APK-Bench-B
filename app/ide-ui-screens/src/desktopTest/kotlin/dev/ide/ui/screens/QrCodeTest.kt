package dev.ide.ui.screens

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * The Phase 5 QR encoder, checked against values produced by the reference
 * `qrcode` Python library for the same inputs (identical modules) and by
 * OpenCV's decoder, which reads the codes back exactly.
 */
class QrCodeTest {

    @Test
    fun helloIsVersionOneWithKnownFingerprint() {
        val qr = encodeQrCode("hello")
        assertEquals(1, qr.version)
        assertEquals(21, qr.size)
        // Dark-module count is a fingerprint of the whole matrix (version,
        // data, error correction and the mask the encoder picked).
        assertEquals(214, qr.darkCount())
    }

    @Test
    fun singleLetterIsVersionOneWithKnownFingerprint() {
        val qr = encodeQrCode("A")
        assertEquals(1, qr.version)
        assertEquals(226, qr.darkCount())
    }

    @Test
    fun contentUriIsVersionFourWithKnownFingerprint() {
        val qr = encodeQrCode("content://com.n3xus.apkbenchb.fileprovider/apk/app-debug.apk")
        assertEquals(4, qr.version)
        assertEquals(33, qr.size)
        assertEquals(542, qr.darkCount())
    }

    @Test
    fun capacityBoundariesMatchTheSpec() {
        // Byte mode, error correction level M: 14, 26, 42, 62, 84, 106, 122,
        // 152, 180 and 213 bytes are the largest payloads for versions 1-10.
        assertEquals(1, encodeQrCode("x".repeat(14)).version)
        assertEquals(2, encodeQrCode("x".repeat(15)).version)
        assertEquals(2, encodeQrCode("x".repeat(26)).version)
        assertEquals(3, encodeQrCode("x".repeat(27)).version)
        assertEquals(4, encodeQrCode("x".repeat(62)).version)
        assertEquals(5, encodeQrCode("x".repeat(63)).version)
        assertEquals(6, encodeQrCode("x".repeat(106)).version)
        assertEquals(7, encodeQrCode("x".repeat(107)).version)
        assertEquals(8, encodeQrCode("x".repeat(152)).version)
        assertEquals(9, encodeQrCode("x".repeat(153)).version)
        assertEquals(10, encodeQrCode("x".repeat(213)).version)
    }

    @Test
    fun tooLongThrowsInsteadOfMakingABrokenCode() {
        assertFailsWith<IllegalArgumentException> { encodeQrCode("x".repeat(214)) }
    }

    @Test
    fun encodingIsDeterministic() {
        val first = encodeQrCode("hello world")
        val second = encodeQrCode("hello world")
        assertEquals(first, second)
    }

    @Test
    fun finderPatternsTimingAndDarkModuleAreWhereTheSpecPutsThem() {
        val qr = encodeQrCode("hello")
        // Finder patterns: dark corners at (0, 0), (20, 0) and (0, 20).
        assertTrue(qr.isDark(0, 0))
        assertTrue(qr.isDark(20, 0))
        assertTrue(qr.isDark(0, 20))
        // Finder centres are dark, the rings one step out are light.
        assertTrue(qr.isDark(3, 3))
        assertTrue(!qr.isDark(7, 3))
        assertTrue(!qr.isDark(3, 7))
        // Timing pattern: row 6 and column 6 alternate, starting dark.
        assertTrue(qr.isDark(8, 6))
        assertTrue(!qr.isDark(9, 6))
        assertTrue(qr.isDark(6, 8))
        assertTrue(!qr.isDark(6, 9))
        // Dark module: column 8, row 4V+9.
        assertTrue(qr.isDark(8, 4 * qr.version + 9))
    }

    @Test
    fun formatInfoDecodesToLevelM() {
        val qr = encodeQrCode("hello")
        // Read the first copy of the format bits back out of the matrix.
        var bits = 0
        for (i in 0..5) if (qr.isDark(8, i)) bits = bits or (1 shl i)
        if (qr.isDark(8, 7)) bits = bits or (1 shl 6)
        if (qr.isDark(8, 8)) bits = bits or (1 shl 7)
        if (qr.isDark(7, 8)) bits = bits or (1 shl 8)
        for (i in 9..14) if (qr.isDark(14 - i, 8)) bits = bits or (1 shl i)
        val unmasked = bits xor 0x5412
        val data = unmasked ushr 10
        // Error correction level M is 00 (top two bits of the 5-bit field).
        assertEquals(0, data ushr 3)
        // The low 10 bits are the BCH remainder of the 5-bit field.
        var rem = data
        for (i in 0 until 10) rem = (rem shl 1) xor ((rem ushr 9) * 0x537)
        assertEquals(rem, unmasked and 0x3FF)
    }

    @Test
    fun versionInfoDecodesForVersionSevenAndUp() {
        val qr = encodeQrCode("x".repeat(107))
        assertEquals(7, qr.version)
        var bits = 0
        for (i in 0 until 18) {
            if (qr.isDark(qr.size - 11 + i % 3, i / 3)) bits = bits or (1 shl i)
        }
        assertEquals(7, bits ushr 12)
        var rem = 7
        for (i in 0 until 12) rem = (rem shl 1) xor ((rem ushr 11) * 0x1F25)
        assertEquals(rem, bits and 0xFFF)
    }
}
