package com.trailpeak.hikemap

import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.pow

/**
 * 纯 Kotlin Garmin / Coros / Suunto .FIT 二进制轨迹解析器。
 * 支持提取 Record 消息 (mesgNum=20) 中的 WGS-84 经纬度 (semicircles)、海拔、速度与时间戳。
 */
object FitParser {
    private val SEMICIRCLE_TO_DEG = 180.0 / 2.0.pow(31)
    private const val FIT_EPOCH_OFFSET_MS = 631065600000L // 1989-12-31T00:00:00Z

    private data class FieldDef(val num: Int, val size: Int, val baseType: Int)
    private data class MesgDef(val globalMesgNum: Int, val isLittleEndian: Boolean, val fields: List<FieldDef>)

    fun parse(inputStream: InputStream, fallbackName: String = "FIT 轨迹"): ParsedImport {
        val data = inputStream.readBytes()
        if (data.size < 14) return ParsedImport(fallbackName, emptyList(), emptyList())

        val headerSize = data[0].toInt() and 0xFF
        val dataSize = ByteBuffer.wrap(data, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
        val endPos = (headerSize + dataSize).coerceAtMost(data.size)

        val defs = HashMap<Int, MesgDef>()
        val points = mutableListOf<TrackPoint>()
        var pos = headerSize
        var lastTimestampSec = 0L

        while (pos < endPos) {
            val header = data[pos++].toInt() and 0xFF

            if ((header and 0x80) != 0) {
                // Compressed timestamp data message
                val localNum = (header shr 5) and 0x03
                val timeOffset = header and 0x1F
                val def = defs[localNum] ?: break
                if (lastTimestampSec > 0) {
                    val base = lastTimestampSec and 0x1FL.inv()
                    lastTimestampSec = if (timeOffset >= (lastTimestampSec and 0x1F)) base + timeOffset else base + 32 + timeOffset
                }
                val (nextPos, pt) = readDataMessage(data, pos, endPos, def, lastTimestampSec)
                pos = nextPos
                if (pt != null) points.add(pt)
            } else if ((header and 0x40) != 0) {
                // Definition message
                val localNum = header and 0x0F
                val hasDevFields = (header and 0x20) != 0
                if (pos + 5 > endPos) break
                pos++ // reserved
                val arch = data[pos++].toInt() and 0xFF
                val littleEndian = (arch == 0)
                val globalMesgNum = if (littleEndian) {
                    (data[pos].toInt() and 0xFF) or ((data[pos + 1].toInt() and 0xFF) shl 8)
                } else {
                    ((data[pos].toInt() and 0xFF) shl 8) or (data[pos + 1].toInt() and 0xFF)
                }
                pos += 2
                val numFields = data[pos++].toInt() and 0xFF
                val fields = mutableListOf<FieldDef>()
                for (i in 0 until numFields) {
                    if (pos + 3 > endPos) break
                    val fNum = data[pos++].toInt() and 0xFF
                    val fSize = data[pos++].toInt() and 0xFF
                    val fType = data[pos++].toInt() and 0xFF
                    fields.add(FieldDef(fNum, fSize, fType))
                }
                if (hasDevFields && pos < endPos) {
                    val numDev = data[pos++].toInt() and 0xFF
                    for (i in 0 until numDev) {
                        if (pos + 3 > endPos) break
                        pos++ // field num
                        val dSize = data[pos++].toInt() and 0xFF
                        pos++ // dev index
                        fields.add(FieldDef(-1, dSize, 0))
                    }
                }
                defs[localNum] = MesgDef(globalMesgNum, littleEndian, fields)
            } else {
                // Normal data message
                val localNum = header and 0x0F
                val def = defs[localNum] ?: break
                val (nextPos, pt) = readDataMessage(data, pos, endPos, def, lastTimestampSec)
                pos = nextPos
                if (pt != null) {
                    if (pt.timestampMs > FIT_EPOCH_OFFSET_MS) {
                        lastTimestampSec = (pt.timestampMs - FIT_EPOCH_OFFSET_MS) / 1000L
                    }
                    points.add(pt)
                }
            }
        }
        return ParsedImport(fallbackName.substringBeforeLast('.'), points, emptyList())
    }

    private fun readDataMessage(
        data: ByteArray,
        startPos: Int,
        endPos: Int,
        def: MesgDef,
        fallbackTsSec: Long
    ): Pair<Int, TrackPoint?> {
        var pos = startPos
        val order = if (def.isLittleEndian) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN
        var latSemi: Int? = null
        var lonSemi: Int? = null
        var altM: Double? = null
        var spdMps = 0f
        var tsSec = fallbackTsSec

        for (f in def.fields) {
            if (pos + f.size > endPos) return Pair(endPos, null)
            if (def.globalMesgNum == 20) { // Record message
                when (f.num) {
                    0 -> if (f.size == 4) {
                        val v = ByteBuffer.wrap(data, pos, 4).order(order).int
                        if (v != 0x7FFFFFFF) latSemi = v
                    }
                    1 -> if (f.size == 4) {
                        val v = ByteBuffer.wrap(data, pos, 4).order(order).int
                        if (v != 0x7FFFFFFF) lonSemi = v
                    }
                    2 -> if (f.size == 2 && altM == null) {
                        val v = ByteBuffer.wrap(data, pos, 2).order(order).short.toInt() and 0xFFFF
                        if (v != 0xFFFF) altM = v / 5.0 - 500.0
                    }
                    78 -> if (f.size == 4) { // enhanced_altitude
                        val v = ByteBuffer.wrap(data, pos, 4).order(order).int.toLong() and 0xFFFFFFFFL
                        if (v != 0xFFFFFFFFL) altM = v / 5.0 - 500.0
                    }
                    6 -> if (f.size == 2) {
                        val v = ByteBuffer.wrap(data, pos, 2).order(order).short.toInt() and 0xFFFF
                        if (v != 0xFFFF) spdMps = v / 1000f
                    }
                    73 -> if (f.size == 4) { // enhanced_speed
                        val v = ByteBuffer.wrap(data, pos, 4).order(order).int.toLong() and 0xFFFFFFFFL
                        if (v != 0xFFFFFFFFL) spdMps = (v / 1000.0).toFloat()
                    }
                    253 -> if (f.size == 4) { // timestamp
                        val v = ByteBuffer.wrap(data, pos, 4).order(order).int.toLong() and 0xFFFFFFFFL
                        if (v != 0xFFFFFFFFL) tsSec = v
                    }
                }
            }
            pos += f.size
        }

        val pt = if (def.globalMesgNum == 20 && latSemi != null && lonSemi != null) {
            TrackPoint(
                latitude = latSemi * SEMICIRCLE_TO_DEG,
                longitude = lonSemi * SEMICIRCLE_TO_DEG,
                altitude = altM ?: 0.0,
                speedMps = spdMps,
                timestampMs = if (tsSec > 0) FIT_EPOCH_OFFSET_MS + tsSec * 1000L else System.currentTimeMillis()
            )
        } else null
        return Pair(pos, pt)
    }
}
