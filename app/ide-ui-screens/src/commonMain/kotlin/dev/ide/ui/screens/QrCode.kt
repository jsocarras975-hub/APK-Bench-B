package dev.ide.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import dev.ide.ui.dialog.AlertDialog
import kotlin.math.abs
import kotlin.math.max

/**
 * A small, dependency-free QR Code encoder (Model 2, byte mode, error
 * correction level M, versions 1-10). Written for Phase 5 so the app can
 * show a QR code for a built APK without adding a barcode library and
 * without uploading the APK anywhere: the encoded text is the local
 * FileProvider content URI of the file on this device.
 *
 * The encoder was verified off-device against the reference `qrcode`
 * Python library (identical modules for the same version and mask) and
 * against OpenCV's decoder, which reads the codes back exactly.
 * Maximum payload is 213 bytes of UTF-8 (version 10, level M).
 */

// ---------------------------------------------------------------------------
// Public model
// ---------------------------------------------------------------------------

/** An encoded QR code: its version, its side in modules, and its dark modules. */
data class QrCode(
    val version: Int,
    val size: Int,
    val modules: Array<BooleanArray>,
) {
    /** True when the module at column [x], row [y] is dark. */
    fun isDark(x: Int, y: Int): Boolean = modules[y][x]

    /** How many modules are dark (used by the desktop test). */
    fun darkCount(): Int {
        var count = 0
        for (row in modules) for (dark in row) if (dark) count++
        return count
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is QrCode) return false
        if (version != other.version || size != other.size) return false
        return modules.contentDeepEquals(other.modules)
    }

    override fun hashCode(): Int {
        var result = version
        result = 31 * result + size
        result = 31 * result + modules.contentDeepHashCode()
        return result
    }
}

/**
 * Encodes [text] (UTF-8) as a QR code. Picks the smallest version that fits
 * and the mask with the lowest penalty score.
 *
 * @throws IllegalArgumentException when the text is longer than 213 bytes
 * (the most version 10, level M holds).
 */
fun encodeQrCode(text: String): QrCode {
    val data = text.encodeToByteArray()
    val (version, codewords) = encodeData(data)
    var bestPenalty = Int.MAX_VALUE
    var best: QrCode? = null
    for (mask in 0..7) {
        val qr = QrBuilder(version, version * 4 + 17, codewords).build(mask)
        val penalty = qr.penaltyScore()
        if (penalty < bestPenalty) {
            bestPenalty = penalty
            best = qr
        }
    }
    return best ?: error("no mask evaluated")
}

// ---------------------------------------------------------------------------
// Tables (error correction level M only; index == version, index 0 unused)
// ---------------------------------------------------------------------------

private val eccCodewordsPerBlock = intArrayOf(-1, 10, 16, 26, 18, 24, 16, 18, 22, 22, 26)
private val numErrorCorrectionBlocks = intArrayOf(-1, 1, 1, 1, 2, 2, 4, 4, 4, 5, 5)
private val totalCodewords = intArrayOf(-1, 26, 44, 70, 100, 134, 172, 196, 242, 292, 346)
private val alignmentPatternPositions = arrayOf(
    intArrayOf(),
    intArrayOf(),
    intArrayOf(6, 18),
    intArrayOf(6, 22),
    intArrayOf(6, 26),
    intArrayOf(6, 30),
    intArrayOf(6, 34),
    intArrayOf(6, 22, 38),
    intArrayOf(6, 24, 42),
    intArrayOf(6, 26, 46),
    intArrayOf(6, 28, 50),
)

private const val PENALTY_N1 = 3
private const val PENALTY_N2 = 3
private const val PENALTY_N3 = 40
private const val PENALTY_N4 = 10

// ---------------------------------------------------------------------------
// Galois field GF(256) arithmetic (primitive polynomial 0x11D)
// ---------------------------------------------------------------------------

private fun gfMultiply(x: Int, y: Int): Int {
    var z = 0
    for (i in 7 downTo 0) {
        z = (z shl 1) xor ((z ushr 7) * 0x11D)
        z = z xor ((y ushr i) and 1) * x
    }
    return z
}

private object GfTables {
    val exp = IntArray(512)
    val log = IntArray(256)

    init {
        var x = 1
        for (i in 0 until 255) {
            exp[i] = x
            log[x] = i
            x = gfMultiply(x, 0x02)
        }
        for (i in 255 until 512) exp[i] = exp[i - 255]
    }
}

private fun gfMultiplyFast(x: Int, y: Int): Int {
    if (x == 0 || y == 0) return 0
    return GfTables.exp[GfTables.log[x] + GfTables.log[y]]
}

private fun reedSolomonComputeDivisor(degree: Int): IntArray {
    val result = IntArray(degree)
    result[degree - 1] = 1
    var root = 1
    for (i in 0 until degree) {
        for (j in result.indices) {
            result[j] = gfMultiplyFast(result[j], root)
            if (j + 1 < result.size) result[j] = result[j] xor result[j + 1]
        }
        root = gfMultiplyFast(root, 0x02)
    }
    return result
}

private fun reedSolomonComputeRemainder(data: IntArray, divisor: IntArray): IntArray {
    val result = IntArray(divisor.size)
    for (b in data) {
        val factor = b xor result[0]
        result.copyInto(result, 0, 1, result.size)
        result[result.size - 1] = 0
        for (i in result.indices) result[i] = result[i] xor gfMultiplyFast(divisor[i], factor)
    }
    return result
}

// ---------------------------------------------------------------------------
// Data encoding: byte mode, codewords, interleaving
// ---------------------------------------------------------------------------

private fun numDataCodewords(version: Int): Int =
    totalCodewords[version] - eccCodewordsPerBlock[version] * numErrorCorrectionBlocks[version]

private class BitBuffer {
    private val bits = mutableListOf<Int>()

    fun put(value: Int, length: Int) {
        for (i in length - 1 downTo 0) bits.add((value ushr i) and 1)
    }

    fun size(): Int = bits.size

    fun toBytes(): IntArray {
        val out = IntArray((bits.size + 7) / 8)
        for (i in bits.indices) {
            if (bits[i] == 1) out[i / 8] = out[i / 8] or (1 shl (7 - (i % 8)))
        }
        return out
    }
}

/** Picks the smallest version that fits [data] and returns (version, interleaved codewords). */
private fun encodeData(data: ByteArray): Pair<Int, IntArray> {
    var version = -1
    for (v in 1..10) {
        val countBits = if (v <= 9) 8 else 16
        val capacityBits = numDataCodewords(v) * 8
        if (4 + countBits + data.size * 8 <= capacityBits) {
            version = v
            break
        }
    }
    require(version != -1) { "text too long for a version 10 QR code (max 213 bytes)" }
    val countBits = if (version <= 9) 8 else 16
    val capacityBits = numDataCodewords(version) * 8
    val buffer = BitBuffer()
    buffer.put(0b0100, 4) // Byte mode
    buffer.put(data.size, countBits)
    for (b in data) buffer.put(b.toInt() and 0xFF, 8)
    buffer.put(0, minOf(4, capacityBits - buffer.size()))
    while (buffer.size() % 8 != 0) buffer.put(0, 1)
    val padBytes = intArrayOf(0xEC, 0x11)
    var padIndex = 0
    while (buffer.size() < capacityBits) {
        buffer.put(padBytes[padIndex], 8)
        padIndex = padIndex xor 1
    }
    val dataBytes = buffer.toBytes()

    // Split into blocks, compute error correction, interleave.
    val numBlocks = numErrorCorrectionBlocks[version]
    val ecPerBlock = eccCodewordsPerBlock[version]
    val shortBlockLen = dataBytes.size / numBlocks
    val numShortBlocks = numBlocks - dataBytes.size % numBlocks
    val blocks = Array(numBlocks) { IntArray(0) }
    val eccBlocks = Array(numBlocks) { IntArray(0) }
    val divisor = reedSolomonComputeDivisor(ecPerBlock)
    var offset = 0
    for (i in 0 until numBlocks) {
        val len = if (i < numShortBlocks) shortBlockLen else shortBlockLen + 1
        blocks[i] = dataBytes.copyOfRange(offset, offset + len)
        offset += len
        eccBlocks[i] = reedSolomonComputeRemainder(blocks[i], divisor)
    }
    val out = mutableListOf<Int>()
    val maxBlockLen = blocks.maxOf { it.size }
    for (i in 0 until maxBlockLen) {
        for (block in blocks) if (i < block.size) out.add(block[i])
    }
    for (i in 0 until ecPerBlock) {
        for (ecc in eccBlocks) out.add(ecc[i])
    }
    return version to out.toIntArray()
}

// ---------------------------------------------------------------------------
// Drawing
// ---------------------------------------------------------------------------

private fun getBit(x: Int, i: Int): Int = (x ushr i) and 1

private class QrBuilder(
    val version: Int,
    val size: Int,
    val data: IntArray,
) {
    val modules: Array<BooleanArray> = Array(size) { BooleanArray(size) }
    val isFunction: Array<BooleanArray> = Array(size) { BooleanArray(size) }

    fun setFunction(x: Int, y: Int, dark: Boolean) {
        modules[y][x] = dark
        isFunction[y][x] = true
    }

    fun build(mask: Int): QrCode {
        drawFunctionPatterns()
        drawData(mask)
        drawFormatBits(mask)
        if (version >= 7) drawVersionBits()
        return QrCode(version, size, modules)
    }

    private fun drawFunctionPatterns() {
        reserveFormatAreas()
        // Timing patterns.
        for (i in 0 until size) {
            setFunction(6, i, i % 2 == 0)
            setFunction(i, 6, i % 2 == 0)
        }
        // Finder patterns (with separators).
        drawFinderPattern(3, 3)
        drawFinderPattern(size - 4, 3)
        drawFinderPattern(3, size - 4)
        // Alignment patterns.
        val positions = alignmentPatternPositions[version]
        for (i in positions.indices) {
            for (j in positions.indices) {
                if (i == 0 && j == 0) continue
                if (i == 0 && j == positions.size - 1) continue
                if (i == positions.size - 1 && j == 0) continue
                drawAlignmentPattern(positions[i], positions[j])
            }
        }
    }

    /**
     * Marks the format/version info cells as function modules (placeholder
     * value) so [drawData] skips them; [drawFormatBits] and [drawVersionBits]
     * fill in the real values afterwards.
     */
    private fun reserveFormatAreas() {
        for (i in 0..5) setFunction(8, i, false)
        setFunction(8, 7, false)
        setFunction(8, 8, false)
        setFunction(7, 8, false)
        for (i in 9..14) setFunction(14 - i, 8, false)
        for (i in 0..7) setFunction(size - 1 - i, 8, false)
        for (i in 8..14) setFunction(8, size - 15 + i, false)
        setFunction(8, size - 8, false) // Dark module: column 8, row 4V+9.
        if (version >= 7) {
            for (i in 0 until 18) {
                val a = size - 11 + i % 3
                val b = i / 3
                setFunction(a, b, false)
                setFunction(b, a, false)
            }
        }
    }

    private fun drawFinderPattern(x: Int, y: Int) {
        for (dy in -4..4) {
            for (dx in -4..4) {
                val dist = max(abs(dx), abs(dy))
                val xx = x + dx
                val yy = y + dy
                if (xx in 0 until size && yy in 0 until size) {
                    setFunction(xx, yy, dist != 2 && dist != 4)
                }
            }
        }
    }

    private fun drawAlignmentPattern(x: Int, y: Int) {
        for (dy in -2..2) {
            for (dx in -2..2) {
                setFunction(x + dx, y + dy, max(abs(dx), abs(dy)) != 1)
            }
        }
    }

    private fun maskFunction(mask: Int, x: Int, y: Int): Boolean = when (mask) {
        0 -> (x + y) % 2 == 0
        1 -> y % 2 == 0
        2 -> x % 3 == 0
        3 -> (x + y) % 3 == 0
        4 -> (y / 2 + x / 3) % 2 == 0
        5 -> (x * y) % 2 + (x * y) % 3 == 0
        6 -> ((x * y) % 2 + (x * y) % 3) % 2 == 0
        else -> ((x + y) % 2 + (x * y) % 3) % 2 == 0
    }

    private fun drawData(mask: Int) {
        var i = 0 // Bit index into the data.
        val totalBits = data.size * 8
        var right = size - 1
        while (right >= 1) {
            if (right == 6) right = 5
            for (vert in 0 until size) {
                for (j in 0..1) {
                    val x = right - j
                    val upward = ((right + 1) and 2) == 0
                    val y = if (upward) size - 1 - vert else vert
                    if (!isFunction[y][x]) {
                        val bit = if (i < totalBits) {
                            val b = getBit(data[i ushr 3], 7 - (i and 7)) == 1
                            i++
                            b
                        } else {
                            false // Remainder bit; still masked like the rest.
                        }
                        modules[y][x] = bit xor maskFunction(mask, x, y)
                    }
                }
            }
            right -= 2
        }
    }

    private fun drawFormatBits(mask: Int) {
        // Error correction level M is 00; pack (level, mask) and add the BCH code.
        val formatData = mask // (0b00 shl 3) or mask
        var rem = formatData
        for (i in 0 until 10) rem = (rem shl 1) xor ((rem ushr 9) * 0x537)
        val bits = (formatData shl 10 or rem) xor 0x5412
        // First copy (around the top-left finder).
        for (i in 0..5) setFunction(8, i, getBit(bits, i) == 1)
        setFunction(8, 7, getBit(bits, 6) == 1)
        setFunction(8, 8, getBit(bits, 7) == 1)
        setFunction(7, 8, getBit(bits, 8) == 1)
        for (i in 9..14) setFunction(14 - i, 8, getBit(bits, i) == 1)
        // Second copy.
        for (i in 0..7) setFunction(size - 1 - i, 8, getBit(bits, i) == 1)
        for (i in 8..14) setFunction(8, size - 15 + i, getBit(bits, i) == 1)
        setFunction(8, size - 8, true) // Dark module: always black.
    }

    private fun drawVersionBits() {
        var rem = version
        for (i in 0 until 12) rem = (rem shl 1) xor ((rem ushr 11) * 0x1F25)
        val bits = version shl 12 or rem
        for (i in 0 until 18) {
            val bit = getBit(bits, i) == 1
            val a = size - 11 + i % 3
            val b = i / 3
            setFunction(a, b, bit)
            setFunction(b, a, bit)
        }
    }
}

// ---------------------------------------------------------------------------
// Mask penalty scoring (ISO/IEC 18004 rules N1-N4)
// ---------------------------------------------------------------------------

private fun QrCode.penaltyScore(): Int {
    var result = 0
    val runHistory = IntArray(7)
    // Rows: runs of one colour (N1) and finder-like patterns (N3).
    for (y in 0 until size) {
        var runColor = false
        var runX = 0
        runHistory.fill(0)
        for (x in 0 until size) {
            if (modules[y][x] == runColor) {
                runX++
                if (runX == 5) result += PENALTY_N1 else if (runX > 5) result += 1
            } else {
                finderPenaltyAddHistory(runX, runHistory)
                if (!runColor) result += finderPenaltyCountPatterns(runHistory) * PENALTY_N3
                runColor = modules[y][x]
                runX = 1
            }
        }
        result += finderPenaltyTerminateAndCount(runColor, runX, runHistory) * PENALTY_N3
    }
    // Columns: same two rules.
    for (x in 0 until size) {
        var runColor = false
        var runY = 0
        runHistory.fill(0)
        for (y in 0 until size) {
            if (modules[y][x] == runColor) {
                runY++
                if (runY == 5) result += PENALTY_N1 else if (runY > 5) result += 1
            } else {
                finderPenaltyAddHistory(runY, runHistory)
                if (!runColor) result += finderPenaltyCountPatterns(runHistory) * PENALTY_N3
                runColor = modules[y][x]
                runY = 1
            }
        }
        result += finderPenaltyTerminateAndCount(runColor, runY, runHistory) * PENALTY_N3
    }
    // 2x2 blocks of one colour (N2).
    for (y in 0 until size - 1) {
        for (x in 0 until size - 1) {
            val color = modules[y][x]
            if (color == modules[y][x + 1] && color == modules[y + 1][x] && color == modules[y + 1][x + 1]) {
                result += PENALTY_N2
            }
        }
    }
    // Balance of dark and light modules (N4).
    var dark = 0
    for (row in modules) for (color in row) if (color) dark++
    val total = size * size
    val k = (abs(dark * 20 - total * 10) + total - 1) / total - 1
    result += k * PENALTY_N4
    return result
}

private fun finderPenaltyAddHistory(currentRunLength: Int, runHistory: IntArray) {
    if (runHistory[0] == 0) {
        runHistory[0] = currentRunLength
    } else {
        runHistory.copyInto(runHistory, 1, 0, runHistory.size - 1)
        runHistory[0] = currentRunLength
    }
}

private fun finderPenaltyCountPatterns(runHistory: IntArray): Int {
    val n = runHistory[1]
    val core = n > 0 && runHistory[2] == n && runHistory[3] == n * 3 &&
        runHistory[4] == n && runHistory[5] == n
    return (if (core && runHistory[0] >= n * 4 && runHistory[6] >= n) 1 else 0) +
        (if (core && runHistory[6] >= n * 4 && runHistory[0] >= n) 1 else 0)
}

private fun finderPenaltyTerminateAndCount(
    currentRunColor: Boolean,
    currentRunLength: Int,
    runHistory: IntArray,
): Int {
    if (currentRunColor) {
        finderPenaltyAddHistory(currentRunLength, runHistory)
        finderPenaltyAddHistory(0, runHistory)
    } else {
        finderPenaltyAddHistory(0, runHistory)
        finderPenaltyAddHistory(currentRunLength, runHistory)
    }
    return finderPenaltyCountPatterns(runHistory)
}

// ---------------------------------------------------------------------------
// UI
// ---------------------------------------------------------------------------

/** Renders [qrCode] as black modules on white, with a 4-module quiet zone. */
@Composable
fun QrCodeImage(qrCode: QrCode, modifier: Modifier = Modifier) {
    val quietZone = 4
    val cells = qrCode.size + quietZone * 2
    Canvas(modifier = modifier) {
        val cell = size.width / cells
        drawRect(color = Color.White, size = Size(size.width, size.height))
        for (y in 0 until qrCode.size) {
            for (x in 0 until qrCode.size) {
                if (qrCode.isDark(x, y)) {
                    drawRect(
                        color = Color.Black,
                        topLeft = Offset((x + quietZone) * cell, (y + quietZone) * cell),
                        size = Size(cell, cell),
                    )
                }
            }
        }
    }
}

/**
 * A dialog showing the QR code for [qrText] (a local content URI). The code
 * only works on this phone: it points at the APK file on this device, and
 * nothing is uploaded anywhere. [note] explains that in plain words.
 */
@Composable
fun QrCodeDialog(
    title: String,
    qrText: String,
    note: String,
    onDismiss: () -> Unit,
) {
    val qrCode = remember(qrText) { runCatching { encodeQrCode(qrText) }.getOrNull() }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
        title = { Text(title) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (qrCode != null) {
                    QrCodeImage(
                        qrCode = qrCode,
                        modifier = Modifier.size(264.dp).padding(vertical = 8.dp),
                    )
                }
                Text(note)
            }
        },
    )
}
