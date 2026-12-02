package com.coppertrace.viewer.core

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import kotlin.math.max

/** Decodes the buffer produced by the native exporter (see BoardExporter.h). */
object BoardDecoder {

    private const val MAGIC = 0x4B42564F // 'OVBK'
    private const val VERSION = 1
    private const val HEADER_INTS = 16

    class DecodeException(message: String) : IllegalArgumentException(message)

    fun decode(buffer: ByteBuffer, formatName: String = "BRD"): BoardModel {
        val buf = buffer.order(ByteOrder.LITTLE_ENDIAN)

        fun i32() = buf.int
        fun f32() = buf.float

        val magic = i32()
        if (magic != MAGIC) throw DecodeException("Bad board buffer magic 0x%08X".format(magic))
        val version = i32()
        if (version != VERSION) throw DecodeException("Unsupported board buffer version $version")

        val numComponents = i32()
        val numPins = i32()
        val numNets = i32()
        val numOutlinePoints = i32()
        val numOutlineSegments = i32()
        val stringPoolSize = i32()
        val minX = i32()
        val minY = i32()
        val maxX = i32()
        val maxY = i32()
        i32() // board width, unused
        i32() // board height, unused
        val unitsPerMm = f32()
        i32() // flags

        if (numComponents < 0 || numPins < 0 || numNets < 0 ||
            numOutlinePoints < 0 || numOutlineSegments < 0 || stringPoolSize < 0
        ) {
            throw DecodeException("Negative table sizes in board buffer header")
        }

        // Every table is sized straight from the header, so a damaged header would
        // ask for gigabytes of IntArrays before anything noticed. Each component
        // record is at least 15 ints + 4 floats, each pin 8 ints + 3 floats, each
        // net 5 ints; reject a header that promises more than the buffer holds.
        val minimumBytes = numComponents.toLong() * 76L +
            numPins.toLong() * 44L +
            numNets.toLong() * 20L +
            numOutlinePoints.toLong() * 8L +
            numOutlineSegments.toLong() * 16L +
            stringPoolSize.toLong()
        if (minimumBytes > buf.remaining()) {
            throw DecodeException(
                "Board buffer header asks for $minimumBytes bytes but only ${buf.remaining()} are present"
            )
        }

        val compName = IntArray(numComponents)
        val compMfg = IntArray(numComponents)
        val compPinCount = IntArray(numComponents)
        val compType = IntArray(numComponents)
        val compFlags = IntArray(numComponents)
        val compCenterX = FloatArray(numComponents)
        val compCenterY = FloatArray(numComponents)
        val compExpanse = FloatArray(numComponents)
        val compHullCount = IntArray(numComponents)
        val compPolyOffset = IntArray(numComponents)
        val compMinX = FloatArray(numComponents)
        val compMinY = FloatArray(numComponents)
        val compMaxX = FloatArray(numComponents)
        val compMaxY = FloatArray(numComponents)
        var poly = FloatArray(numComponents * 8)
        var polySize = 0
        var polyCapacity = poly.size

        for (i in 0 until numComponents) {
            i32() // index
            compName[i] = i32()
            compMfg[i] = i32()
            compPinCount[i] = i32()
            compType[i] = i32()
            compFlags[i] = i32()
            i32(); i32(); i32(); i32() // p1/p2, only used by pin-less parts upstream
            compHullCount[i] = i32()
            i32(); i32() // centerpoint.x / centerpoint.y as ints (upstream parity)
            i32(); i32() // omin.x / omin.y
            compCenterX[i] = f32()
            compCenterY[i] = f32()
            compExpanse[i] = f32()
            f32() // reserved

            val hull = compHullCount[i]

            val hasOutline = compFlags[i] and BoardModel.FLAG_COMP_HAS_OUTLINE != 0
            val floats = (if (hasOutline) 8 else 0) + hull * 2
            if (polySize + floats > polyCapacity) {
                poly = poly.copyOf(maxOf(polyCapacity * 2, polySize + floats))
                polyCapacity = poly.size
            }
            compPolyOffset[i] = polySize
            var cMinX = Float.MAX_VALUE
            var cMinY = Float.MAX_VALUE
            var cMaxX = -Float.MAX_VALUE
            var cMaxY = -Float.MAX_VALUE
            for (k in 0 until floats) {
                val v = f32()
                poly[polySize++] = v
                if (k % 2 == 0) {
                    if (v < cMinX) cMinX = v
                    if (v > cMaxX) cMaxX = v
                } else {
                    if (v < cMinY) cMinY = v
                    if (v > cMaxY) cMaxY = v
                }
            }
            if (floats == 0) {
                cMinX = compCenterX[i]; cMaxX = cMinX
                cMinY = compCenterY[i]; cMaxY = cMinY
            }
            compMinX[i] = cMinX
            compMinY[i] = cMinY
            compMaxX[i] = cMaxX
            compMaxY[i] = cMaxY
        }

        val pinComp = IntArray(numPins)
        val pinNet = IntArray(numPins)
        val pinNumber = IntArray(numPins)
        val pinName = IntArray(numPins)
        val pinFlags = IntArray(numPins)
        val pinX = FloatArray(numPins)
        val pinY = FloatArray(numPins)
        val pinDiameter = FloatArray(numPins)

        for (i in 0 until numPins) {
            i32() // index
            pinComp[i] = i32()
            pinNet[i] = i32()
            pinNumber[i] = i32()
            pinName[i] = i32()
            pinFlags[i] = i32()
            i32(); i32() // reserved
            pinX[i] = f32()
            pinY[i] = f32()
            pinDiameter[i] = f32()
        }

        val netName = IntArray(numNets)
        val netNumber = IntArray(numNets)
        val netPinCount = IntArray(numNets)
        val netFlags = IntArray(numNets)
        for (i in 0 until numNets) {
            i32() // index
            netName[i] = i32()
            netNumber[i] = i32()
            netPinCount[i] = i32()
            netFlags[i] = i32()
        }

        val outlinePoints = IntArray(numOutlinePoints * 2)
        for (i in 0 until numOutlinePoints * 2) outlinePoints[i] = i32()

        val outlineSegments = IntArray(numOutlineSegments * 4)
        for (i in 0 until numOutlineSegments * 4) outlineSegments[i] = i32()

        val (strings, poolIndex) = readStringPool(buf, stringPoolSize)
        if (buf.remaining() != 0)
            throw DecodeException("Board buffer truncated or oversized: ${buf.remaining()} bytes left")

        // Name columns hold pool byte offsets, not array indices.
        fun toIndex(table: IntArray) {
            for (i in table.indices) table[i] = poolIndex[table[i]] ?: -1
        }
        toIndex(compName)
        toIndex(compMfg)
        toIndex(pinNumber)
        toIndex(pinName)
        toIndex(netName)

        return BoardModel(
            formatName = formatName,
            unitsPerMm = unitsPerMm,
            minX = minX, minY = minY, maxX = maxX, maxY = maxY,
            componentCount = numComponents,
            compName = compName, compMfg = compMfg, compPinCount = compPinCount,
            compType = compType, compFlags = compFlags,
            compCenterX = compCenterX, compCenterY = compCenterY, compExpanse = compExpanse,
            compPoly = poly.copyOf(polySize), compPolyOffset = compPolyOffset,
            compHullCount = compHullCount,
            compMinX = compMinX, compMinY = compMinY, compMaxX = compMaxX, compMaxY = compMaxY,
            pinCount = numPins,
            pinComp = pinComp, pinNet = pinNet, pinNumber = pinNumber, pinName = pinName,
            pinFlags = pinFlags, pinX = pinX, pinY = pinY, pinDiameter = pinDiameter,
            netCount = numNets,
            netName = netName, netNumber = netNumber, netPinCount = netPinCount, netFlags = netFlags,
            outlinePoints = outlinePoints, outlineSegments = outlineSegments,
            strings = strings,
        )
    }

    /**
     * The pool is addressed by byte offset (upstream stores `char *` pointers
     * into it), so offsets are mapped to array indices here; an offset that is
     * not a string start becomes the empty string.
     */
    private fun readStringPool(buf: ByteBuffer, size: Int): Pair<Array<String>, Map<Int, Int>> {
        if (size <= 0) return arrayOf("") to mapOf(0 to 0)
        val bytes = ByteArray(size)
        buf.get(bytes)
        val starts = HashMap<Int, Int>(64)
        val ordered = ArrayList<Int>(64)
        var i = 0
        while (i < size) {
            starts[i] = ordered.size
            ordered.add(i)
            while (i < size && bytes[i] != 0.toByte()) i++
            i++
        }
        return Array(ordered.size) { idx ->
            val from = ordered[idx]
            var to = from
            while (to < size && bytes[to] != 0.toByte()) to++
            String(bytes, from, to - from, StandardCharsets.UTF_8)
        } to starts
    }
}
