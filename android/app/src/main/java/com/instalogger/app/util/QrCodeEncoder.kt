package com.instalogger.app.util

import java.nio.charset.StandardCharsets

/**
 * Immutable QR Code module matrix (ISO/IEC 18004, Error Correction Level M).
 */
data class QrMatrix(
    val version: Int,
    val size: Int,
    val modules: BooleanArray
) {
    fun get(x: Int, y: Int): Boolean {
        if (x !in 0 until size || y !in 0 until size) return false
        return modules[y * size + x]
    }

    fun isFinderZone(x: Int, y: Int): Boolean {
        val topLeft = x in 0..6 && y in 0..6
        val topRight = x in (size - 7) until size && y in 0..6
        val bottomLeft = x in 0..6 && y in (size - 7) until size
        return topLeft || topRight || bottomLeft
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is QrMatrix) return false
        return version == other.version && size == other.size && modules.contentEquals(other.modules)
    }

    override fun hashCode(): Int {
        var result = version
        result = 31 * result + size
        result = 31 * result + modules.contentHashCode()
        return result
    }
}

/**
 * Zero-dependency, ISO/IEC 18004 compliant QR Code encoder (Versions 1..10, Byte mode, ECC Level M).
 * Optimized for Instagram profile URLs and crisp Canvas rendering without external library overhead.
 */
object QrCodeEncoder {

    private data class VersionSpec(
        val version: Int,
        val totalDataCodewords: Int,
        val ecCodewordsPerBlock: Int,
        val group1Blocks: Int,
        val group1DataCw: Int,
        val group2Blocks: Int = 0,
        val group2DataCw: Int = 0,
        val alignmentCenters: IntArray = intArrayOf()
    )

    // Official ISO/IEC 18004 Version 1..10 Error Correction Level M specifications
    private val VERSION_SPECS_M = arrayOf(
        VersionSpec(1, 16, 10, 1, 16, alignmentCenters = intArrayOf()),
        VersionSpec(2, 28, 16, 1, 28, alignmentCenters = intArrayOf(6, 18)),
        VersionSpec(3, 44, 26, 1, 44, alignmentCenters = intArrayOf(6, 22)),
        VersionSpec(4, 64, 18, 2, 32, alignmentCenters = intArrayOf(6, 26)),
        VersionSpec(5, 86, 24, 2, 43, alignmentCenters = intArrayOf(6, 30)),
        VersionSpec(6, 108, 16, 4, 27, alignmentCenters = intArrayOf(6, 34)),
        VersionSpec(7, 124, 18, 4, 31, alignmentCenters = intArrayOf(6, 22, 38)),
        VersionSpec(8, 154, 22, 2, 38, 2, 39, alignmentCenters = intArrayOf(6, 24, 42)),
        VersionSpec(9, 182, 22, 3, 36, 2, 37, alignmentCenters = intArrayOf(6, 26, 46)),
        VersionSpec(10, 216, 26, 4, 43, 1, 44, alignmentCenters = intArrayOf(6, 28, 50))
    )

    // GF(256) lookup tables for primitive polynomial x^8 + x^4 + x^3 + x^2 + 1 (0x11D)
    private val gfExp = IntArray(512)
    private val gfLog = IntArray(256)

    init {
        var x = 1
        for (i in 0 until 255) {
            gfExp[i] = x
            gfLog[x] = i
            x = x shl 1
            if ((x and 0x100) != 0) x = x xor 0x11D
        }
        for (i in 255 until 512) {
            gfExp[i] = gfExp[i - 255]
        }
    }

    private fun gfMul(a: Int, b: Int): Int {
        if (a == 0 || b == 0) return 0
        return gfExp[gfLog[a] + gfLog[b]]
    }

    private fun rsGeneratorPoly(degree: Int): IntArray {
        var poly = intArrayOf(1)
        for (i in 0 until degree) {
            val next = IntArray(poly.size + 1)
            val root = gfExp[i]
            for (j in poly.indices) {
                next[j] = next[j] xor poly[j]
                next[j + 1] = next[j + 1] xor gfMul(poly[j], root)
            }
            poly = next
        }
        return poly
    }

    private fun rsComputeRemainder(data: IntArray, ecCount: Int): IntArray {
        val gen = rsGeneratorPoly(ecCount)
        val result = IntArray(ecCount)
        for (b in data) {
            val factor = b xor result[0]
            System.arraycopy(result, 1, result, 0, ecCount - 1)
            result[ecCount - 1] = 0
            if (factor != 0) {
                for (i in 0 until ecCount) {
                    result[i] = result[i] xor gfMul(gen[i + 1], factor)
                }
            }
        }
        return result
    }

    fun encode(content: String): QrMatrix {
        val payload = content.toByteArray(StandardCharsets.UTF_8)
        val spec = selectVersion(payload.size)
        val dataCodewords = buildDataCodewords(payload, spec)
        val allCodewords = addEcAndInterleave(dataCodewords, spec)
        return buildMatrix(spec, allCodewords)
    }

    private fun selectVersion(byteLength: Int): VersionSpec {
        for (spec in VERSION_SPECS_M) {
            val countBits = if (spec.version <= 9) 8 else 16
            val neededBits = 4 + countBits + (byteLength * 8)
            if (neededBits <= spec.totalDataCodewords * 8) {
                return spec
            }
        }
        throw IllegalArgumentException("QR payload too long ($byteLength bytes); max supported is 213 UTF-8 bytes")
    }

    private fun buildDataCodewords(payload: ByteArray, spec: VersionSpec): IntArray {
        val bits = ArrayList<Boolean>(spec.totalDataCodewords * 8)
        fun appendBits(value: Int, length: Int) {
            for (i in (length - 1) downTo 0) {
                bits.add(((value ushr i) and 1) != 0)
            }
        }

        // Mode indicator: Byte mode = 0100
        appendBits(0b0100, 4)
        // Character count indicator
        val countBits = if (spec.version <= 9) 8 else 16
        appendBits(payload.size, countBits)
        // Data bytes
        for (b in payload) {
            appendBits(b.toInt() and 0xFF, 8)
        }

        val capacityBits = spec.totalDataCodewords * 8
        // Terminator (up to 4 zero bits)
        val terminator = minOf(4, capacityBits - bits.size)
        appendBits(0, terminator)
        // Pad to byte boundary
        while (bits.size % 8 != 0) {
            bits.add(false)
        }
        // Alternating pad codewords 0xEC, 0x11
        var padToggle = true
        while (bits.size < capacityBits) {
            appendBits(if (padToggle) 0xEC else 0x11, 8)
            padToggle = !padToggle
        }

        val codewords = IntArray(spec.totalDataCodewords)
        for (i in codewords.indices) {
            var v = 0
            for (bit in 0 until 8) {
                v = (v shl 1) or if (bits[i * 8 + bit]) 1 else 0
            }
            codewords[i] = v
        }
        return codewords
    }

    private fun addEcAndInterleave(dataCodewords: IntArray, spec: VersionSpec): IntArray {
        val dataBlocks = ArrayList<IntArray>(spec.group1Blocks + spec.group2Blocks)
        val ecBlocks = ArrayList<IntArray>(spec.group1Blocks + spec.group2Blocks)
        var offset = 0

        repeat(spec.group1Blocks) {
            val block = dataCodewords.copyOfRange(offset, offset + spec.group1DataCw)
            offset += spec.group1DataCw
            dataBlocks.add(block)
            ecBlocks.add(rsComputeRemainder(block, spec.ecCodewordsPerBlock))
        }
        repeat(spec.group2Blocks) {
            val block = dataCodewords.copyOfRange(offset, offset + spec.group2DataCw)
            offset += spec.group2DataCw
            dataBlocks.add(block)
            ecBlocks.add(rsComputeRemainder(block, spec.ecCodewordsPerBlock))
        }

        val maxDataLen = maxOf(spec.group1DataCw, spec.group2DataCw)
        val totalLen = spec.totalDataCodewords + (dataBlocks.size * spec.ecCodewordsPerBlock)
        val result = IntArray(totalLen)
        var idx = 0

        for (i in 0 until maxDataLen) {
            for (block in dataBlocks) {
                if (i < block.size) {
                    result[idx++] = block[i]
                }
            }
        }
        for (i in 0 until spec.ecCodewordsPerBlock) {
            for (ec in ecBlocks) {
                result[idx++] = ec[i]
            }
        }
        return result
    }

    private fun buildMatrix(spec: VersionSpec, codewords: IntArray): QrMatrix {
        val size = 17 + 4 * spec.version
        val baseModules = BooleanArray(size * size)
        val isFunction = BooleanArray(size * size)

        fun setFunction(x: Int, y: Int, dark: Boolean) {
            if (x in 0 until size && y in 0 until size) {
                val p = y * size + x
                baseModules[p] = dark
                isFunction[p] = true
            }
        }

        // 1. Timing patterns
        for (i in 0 until size) {
            val dark = (i % 2 == 0)
            setFunction(6, i, dark)
            setFunction(i, 6, dark)
        }

        // 2. Finder patterns + 1-module white separators
        fun drawFinder(cx: Int, cy: Int) {
            for (dy in -4..4) {
                for (dx in -4..4) {
                    val dist = maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy))
                    val x = cx + dx
                    val y = cy + dy
                    if (x in 0 until size && y in 0 until size) {
                        setFunction(x, y, dist != 2 && dist != 4)
                    }
                }
            }
        }
        drawFinder(3, 3)
        drawFinder(size - 4, 3)
        drawFinder(3, size - 4)

        // 3. Alignment patterns
        val centers = spec.alignmentCenters
        for (i in centers.indices) {
            for (j in centers.indices) {
                val cx = centers[i]
                val cy = centers[j]
                // Skip corners overlapping the 3 finder patterns
                if ((i == 0 && j == 0) ||
                    (i == 0 && j == centers.lastIndex) ||
                    (i == centers.lastIndex && j == 0)
                ) continue
                for (dy in -2..2) {
                    for (dx in -2..2) {
                        val dist = maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy))
                        setFunction(cx + dx, cy + dy, dist != 1)
                    }
                }
            }
        }

        // 4. Reserve format information strips + dark module
        for (i in 0..5) setFunction(8, i, false)
        setFunction(8, 7, false)
        setFunction(8, 8, false)
        setFunction(7, 8, false)
        for (i in 9 until 15) setFunction(14 - i, 8, false)
        for (i in 0 until 8) setFunction(size - 1 - i, 8, false)
        for (i in 8 until 15) setFunction(8, size - 15 + i, false)
        setFunction(8, size - 8, true) // Mandatory dark module

        // 5. Version information (Versions 7..10)
        if (spec.version >= 7) {
            val versionBits = computeVersionBits(spec.version)
            for (i in 0 until 18) {
                val dark = ((versionBits ushr i) and 1) != 0
                val a = size - 11 + (i % 3)
                val b = i / 3
                setFunction(a, b, dark)
                setFunction(b, a, dark)
            }
        }

        // 6. Place data + EC bits in standard zigzag order
        var bitIdx = 0
        val totalBits = codewords.size * 8
        var right = size - 1
        var upward = true
        while (right >= 1) {
            if (right == 6) right-- // Skip vertical timing column
            for (vert in 0 until size) {
                val y = if (upward) (size - 1 - vert) else vert
                for (j in 0..1) {
                    val x = right - j
                    val p = y * size + x
                    if (!isFunction[p]) {
                        val dark = if (bitIdx < totalBits) {
                            ((codewords[bitIdx ushr 3] ushr (7 - (bitIdx and 7))) and 1) != 0
                        } else {
                            false
                        }
                        baseModules[p] = dark
                        bitIdx++
                    }
                }
            }
            right -= 2
            upward = !upward
        }

        // 7. Try all 8 mask patterns and select the minimum-penalty matrix
        var bestMask = 0
        var bestPenalty = Int.MAX_VALUE
        var bestModules = baseModules

        for (mask in 0 until 8) {
            val candidate = baseModules.copyOf()
            applyMask(candidate, isFunction, size, mask)
            drawFormatBits(candidate, size, mask)
            val penalty = computePenalty(candidate, size)
            if (penalty < bestPenalty) {
                bestPenalty = penalty
                bestMask = mask
                bestModules = candidate
            }
        }
        // Keep bestMask referenced cleanly
        if (bestMask < 0) bestModules = baseModules

        return QrMatrix(
            version = spec.version,
            size = size,
            modules = bestModules
        )
    }

    private fun applyMask(modules: BooleanArray, isFunction: BooleanArray, size: Int, mask: Int) {
        for (y in 0 until size) {
            for (x in 0 until size) {
                val p = y * size + x
                if (isFunction[p]) continue
                val invert = when (mask) {
                    0 -> (x + y) % 2 == 0
                    1 -> y % 2 == 0
                    2 -> x % 3 == 0
                    3 -> (x + y) % 3 == 0
                    4 -> ((y / 2) + (x / 3)) % 2 == 0
                    5 -> ((x * y) % 2) + ((x * y) % 3) == 0
                    6 -> (((x * y) % 2) + ((x * y) % 3)) % 2 == 0
                    7 -> (((x + y) % 2) + ((x * y) % 3)) % 2 == 0
                    else -> false
                }
                if (invert) modules[p] = !modules[p]
            }
        }
    }

    private fun drawFormatBits(modules: BooleanArray, size: Int, mask: Int) {
        // Error Correction Level M indicator = 00
        val data = (0b00 shl 3) or (mask and 0x7)
        var rem = data
        repeat(10) {
            rem = (rem shl 1) xor ((rem ushr 9) * 0x537)
        }
        val bits = ((data shl 10) or rem) xor 0x5412

        // First copy around top-left finder
        for (i in 0..5) modules[i * size + 8] = ((bits ushr i) and 1) != 0
        modules[7 * size + 8] = ((bits ushr 6) and 1) != 0
        modules[8 * size + 8] = ((bits ushr 7) and 1) != 0
        modules[8 * size + 7] = ((bits ushr 8) and 1) != 0
        for (i in 9 until 15) modules[8 * size + (14 - i)] = ((bits ushr i) and 1) != 0

        // Second copy around top-right and bottom-left finders
        for (i in 0 until 8) modules[8 * size + (size - 1 - i)] = ((bits ushr i) and 1) != 0
        for (i in 8 until 15) modules[(size - 15 + i) * size + 8] = ((bits ushr i) and 1) != 0
        modules[(size - 8) * size + 8] = true
    }

    private fun computeVersionBits(version: Int): Int {
        var rem = version
        repeat(12) {
            rem = (rem shl 1) xor ((rem ushr 11) * 0x1F25)
        }
        return (version shl 12) or rem
    }

    private fun computePenalty(modules: BooleanArray, size: Int): Int {
        var penalty = 0

        // Rule 1: Runs of >= 5 same-colored modules in rows and columns
        for (y in 0 until size) {
            var runColor = modules[y * size]
            var runLen = 1
            for (x in 1 until size) {
                val c = modules[y * size + x]
                if (c == runColor) {
                    runLen++
                } else {
                    if (runLen >= 5) penalty += 3 + (runLen - 5)
                    runColor = c
                    runLen = 1
                }
            }
            if (runLen >= 5) penalty += 3 + (runLen - 5)
        }
        for (x in 0 until size) {
            var runColor = modules[x]
            var runLen = 1
            for (y in 1 until size) {
                val c = modules[y * size + x]
                if (c == runColor) {
                    runLen++
                } else {
                    if (runLen >= 5) penalty += 3 + (runLen - 5)
                    runColor = c
                    runLen = 1
                }
            }
            if (runLen >= 5) penalty += 3 + (runLen - 5)
        }

        // Rule 2: 2x2 blocks of same color
        for (y in 0 until size - 1) {
            for (x in 0 until size - 1) {
                val c = modules[y * size + x]
                if (c == modules[y * size + x + 1] &&
                    c == modules[(y + 1) * size + x] &&
                    c == modules[(y + 1) * size + x + 1]
                ) {
                    penalty += 3
                }
            }
        }

        // Rule 3: Finder-like patterns 1:1:3:1:1 with 4 light modules on either side
        for (y in 0 until size) {
            for (x in 0..size - 11) {
                val row = y * size + x
                if (matchesFinderLikePattern(modules, row, 1)) penalty += 40
            }
        }
        for (x in 0 until size) {
            for (y in 0..size - 11) {
                val col = y * size + x
                if (matchesFinderLikePattern(modules, col, size)) penalty += 40
            }
        }

        // Rule 4: Balance of dark vs light modules
        var darkCount = 0
        for (m in modules) if (m) darkCount++
        val total = size * size
        val k = kotlin.math.abs(darkCount * 20 - total * 10) / total
        penalty += k * 10

        return penalty
    }

    private fun matchesFinderLikePattern(modules: BooleanArray, start: Int, step: Int): Boolean {
        // 10111010000 or 00001011101
        val m0 = modules[start]
        val m1 = modules[start + step]
        val m2 = modules[start + 2 * step]
        val m3 = modules[start + 3 * step]
        val m4 = modules[start + 4 * step]
        val m5 = modules[start + 5 * step]
        val m6 = modules[start + 6 * step]
        val m7 = modules[start + 7 * step]
        val m8 = modules[start + 8 * step]
        val m9 = modules[start + 9 * step]
        val m10 = modules[start + 10 * step]
        val p1 = m0 && !m1 && m2 && m3 && m4 && !m5 && m6 && !m7 && !m8 && !m9 && !m10
        val p2 = !m0 && !m1 && !m2 && !m3 && m4 && !m5 && m6 && m7 && m8 && !m9 && m10
        return p1 || p2
    }
}
