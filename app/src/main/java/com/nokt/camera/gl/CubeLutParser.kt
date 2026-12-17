package com.nokt.camera.gl

import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import kotlin.math.roundToInt

class CubeLutParseException(message: String) : IllegalArgumentException(message)

object CubeLutParser {

    private const val MIN_LUT_SIZE = 2
    private const val MAX_LUT_SIZE = 65

    fun parse(
        inputStream: InputStream,
        id: String = "custom",
        fallbackTitle: String = "Custom LUT"
    ): CubeLut {
        BufferedReader(InputStreamReader(inputStream, Charsets.UTF_8)).use { reader ->
            return parseLines(reader.lineSequence(), id, fallbackTitle)
        }
    }

    fun parseText(
        text: String,
        id: String = "custom",
        fallbackTitle: String = "Custom LUT"
    ): CubeLut = parseLines(text.lineSequence(), id, fallbackTitle)

    private fun parseLines(
        lines: Sequence<String>,
        id: String,
        fallbackTitle: String
    ): CubeLut {
        var title = fallbackTitle
        var lutSize = -1
        var domainMin = floatArrayOf(0f, 0f, 0f)
        var domainMax = floatArrayOf(1f, 1f, 1f)
        var rgbaBytes: ByteArray? = null
        var expectedEntries = 0
        var writtenEntries = 0
        var byteCursor = 0

        for (rawLine in lines) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) continue

            val upper = line.uppercase()
            when {
                upper.startsWith("TITLE") -> {
                    val extracted = line.substring(5).trim().trim('"')
                    if (extracted.isNotEmpty()) title = extracted
                }

                upper.startsWith("LUT_1D_SIZE") -> {
                    throw CubeLutParseException("1D LUTs are not supported; please import a 3D .cube LUT.")
                }

                upper.startsWith("LUT_3D_SIZE") -> {
                    val tokens = line.split(Regex("\\s+"))
                    if (tokens.size < 2) {
                        throw CubeLutParseException("Missing LUT_3D_SIZE value.")
                    }
                    val parsedSize = tokens[1].toIntOrNull()
                        ?: throw CubeLutParseException("Invalid LUT_3D_SIZE: ${tokens[1]}")
                    if (parsedSize !in MIN_LUT_SIZE..MAX_LUT_SIZE) {
                        throw CubeLutParseException(
                            "Unsupported LUT_3D_SIZE $parsedSize (supported: $MIN_LUT_SIZE..$MAX_LUT_SIZE)."
                        )
                    }
                    lutSize = parsedSize
                    expectedEntries = parsedSize * parsedSize * parsedSize
                    rgbaBytes = ByteArray(expectedEntries * 4)
                }

                upper.startsWith("DOMAIN_MIN") -> {
                    domainMin = parseTriple(line.substring(10).trim(), "DOMAIN_MIN")
                }

                upper.startsWith("DOMAIN_MAX") -> {
                    domainMax = parseTriple(line.substring(10).trim(), "DOMAIN_MAX")
                }

                upper.startsWith("LUT_3D_INPUT_RANGE") -> {
                    val parts = line.split(Regex("\\s+"))
                    if (parts.size >= 3) {
                        val lo = parts[1].toFloatOrNull() ?: 0f
                        val hi = parts[2].toFloatOrNull() ?: 1f
                        domainMin = floatArrayOf(lo, lo, lo)
                        domainMax = floatArrayOf(hi, hi, hi)
                    }
                }

                else -> {
                    val buf = rgbaBytes
                        ?: throw CubeLutParseException("Encountered RGB entry before LUT_3D_SIZE header.")
                    if (writtenEntries >= expectedEntries) {
                        throw CubeLutParseException(
                            "Too many RGB entries: expected $expectedEntries for ${lutSize}x${lutSize}x$lutSize LUT."
                        )
                    }
                    val tokens = line.split(Regex("\\s+"))
                    if (tokens.size < 3) {
                        throw CubeLutParseException("Malformed RGB triplet: '$line'")
                    }
                    val r = tokens[0].toFloatOrNull()
                    val g = tokens[1].toFloatOrNull()
                    val b = tokens[2].toFloatOrNull()
                    if (r == null || g == null || b == null || r.isNaN() || g.isNaN() || b.isNaN()) {
                        throw CubeLutParseException("Non-numeric RGB triplet: '$line'")
                    }

                    buf[byteCursor++] = floatToUByte(r)
                    buf[byteCursor++] = floatToUByte(g)
                    buf[byteCursor++] = floatToUByte(b)
                    buf[byteCursor++] = 0xFF.toByte()
                    writtenEntries++
                }
            }
        }

        if (lutSize < MIN_LUT_SIZE || rgbaBytes == null) {
            throw CubeLutParseException("Missing valid LUT_3D_SIZE header.")
        }
        if (domainMax[0] <= domainMin[0] || domainMax[1] <= domainMin[1] || domainMax[2] <= domainMin[2]) {
            throw CubeLutParseException("Invalid DOMAIN_MIN / DOMAIN_MAX bounds.")
        }
        if (writtenEntries != expectedEntries) {
            throw CubeLutParseException(
                "Incomplete 3D LUT table: found $writtenEntries entries, expected $expectedEntries."
            )
        }

        return CubeLut(
            id = id,
            title = title,
            size = lutSize,
            domainMin = domainMin,
            domainMax = domainMax,
            rgbaBytes = rgbaBytes
        )
    }

    private fun parseTriple(payload: String, key: String): FloatArray {
        val parts = payload.split(Regex("\\s+"))
        if (parts.size < 3) throw CubeLutParseException("Malformed $key header.")
        val x = parts[0].toFloatOrNull()
        val y = parts[1].toFloatOrNull()
        val z = parts[2].toFloatOrNull()
        if (x == null || y == null || z == null) {
            throw CubeLutParseException("Non-numeric $key values.")
        }
        return floatArrayOf(x, y, z)
    }

    private fun floatToUByte(value: Float): Byte {
        val clamped = value.coerceIn(0f, 1f)
        return (clamped * 255f).roundToInt().coerceIn(0, 255).toByte()
    }
}
