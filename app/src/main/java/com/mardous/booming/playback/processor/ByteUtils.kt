package com.mardous.booming.playback.processor

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.roundToInt
import kotlin.math.roundToLong

@OptIn(UnstableApi::class)
object ByteUtils {

    const val BYTE_MASK = 0xFF

    const val PCM_8BIT_MIDPOINT = 128
    const val PCM_8BIT_MAX_VALUE = 255
    const val PCM_8BIT_SCALE = 128.0f

    const val PCM_16BIT_SCALE = 32768.0f
    const val PCM_24BIT_SCALE = 8388608.0f
    const val PCM_32BIT_SCALE = 2147483648.0

    const val INT24_MIN_VALUE = -8388608
    const val INT24_MAX_VALUE = 8388607
    const val INT24_SIGN_BIT = 0x800000
    const val INT24_SIGN_EXTENSION = -0x1000000

    fun isSupportedEncoding(encoding: Int): Boolean {
        return when (encoding) {
            C.ENCODING_PCM_8BIT,
            C.ENCODING_PCM_16BIT,
            C.ENCODING_PCM_16BIT_BIG_ENDIAN,
            C.ENCODING_PCM_24BIT,
            C.ENCODING_PCM_24BIT_BIG_ENDIAN,
            C.ENCODING_PCM_32BIT,
            C.ENCODING_PCM_32BIT_BIG_ENDIAN,
            C.ENCODING_PCM_FLOAT,
            C.ENCODING_PCM_FLOAT_BIG_ENDIAN -> true

            else -> false
        }
    }

    fun readSample(buffer: ByteBuffer, encoding: Int): Float {
        return when (encoding) {
            C.ENCODING_PCM_8BIT -> {
                // 8-bit PCM is unsigned with 128 as the zero point.
                ((buffer.get().toInt() and BYTE_MASK) - PCM_8BIT_MIDPOINT) / PCM_8BIT_SCALE
            }

            C.ENCODING_PCM_16BIT ->
                readInt16(buffer, bigEndian = false) / PCM_16BIT_SCALE

            C.ENCODING_PCM_16BIT_BIG_ENDIAN ->
                readInt16(buffer, bigEndian = true) / PCM_16BIT_SCALE

            C.ENCODING_PCM_24BIT ->
                readInt24(buffer, bigEndian = false) / PCM_24BIT_SCALE

            C.ENCODING_PCM_24BIT_BIG_ENDIAN ->
                readInt24(buffer, bigEndian = true) / PCM_24BIT_SCALE

            C.ENCODING_PCM_32BIT ->
                (readInt32(buffer, bigEndian = false) / PCM_32BIT_SCALE).toFloat()

            C.ENCODING_PCM_32BIT_BIG_ENDIAN ->
                (readInt32(buffer, bigEndian = true) / PCM_32BIT_SCALE).toFloat()

            C.ENCODING_PCM_FLOAT ->
                Float.fromBits(readInt32(buffer, bigEndian = false))

            C.ENCODING_PCM_FLOAT_BIG_ENDIAN ->
                Float.fromBits(readInt32(buffer, bigEndian = true))

            else -> 0.0f
        }
    }

    fun writeSample(buffer: ByteBuffer, sample: Float, encoding: Int) {
        when (encoding) {
            C.ENCODING_PCM_8BIT -> {
                val value = ((sample * PCM_8BIT_SCALE).roundToInt() + PCM_8BIT_MIDPOINT)
                    .coerceIn(0, PCM_8BIT_MAX_VALUE)
                buffer.put(value.toByte())
            }

            C.ENCODING_PCM_16BIT ->
                writeInt16(buffer, toInt16(sample), bigEndian = false)

            C.ENCODING_PCM_16BIT_BIG_ENDIAN ->
                writeInt16(buffer, toInt16(sample), bigEndian = true)

            C.ENCODING_PCM_24BIT ->
                writeInt24(buffer, toInt24(sample), bigEndian = false)

            C.ENCODING_PCM_24BIT_BIG_ENDIAN ->
                writeInt24(buffer, toInt24(sample), bigEndian = true)

            C.ENCODING_PCM_32BIT ->
                writeInt32(buffer, toInt32(sample), bigEndian = false)

            C.ENCODING_PCM_32BIT_BIG_ENDIAN ->
                writeInt32(buffer, toInt32(sample), bigEndian = true)

            C.ENCODING_PCM_FLOAT ->
                writeInt32(buffer, sample.toRawBits(), bigEndian = false)

            C.ENCODING_PCM_FLOAT_BIG_ENDIAN ->
                writeInt32(buffer, sample.toRawBits(), bigEndian = true)
        }
    }

    private fun toInt16(sample: Float): Int =
        (sample * PCM_16BIT_SCALE).roundToInt()
            .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())

    private fun toInt24(sample: Float): Int =
        (sample * PCM_24BIT_SCALE).roundToInt().coerceIn(INT24_MIN_VALUE, INT24_MAX_VALUE)

    private fun toInt32(sample: Float): Int =
        (sample.toDouble() * PCM_32BIT_SCALE).roundToLong()
            .coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong())
            .toInt()

    private fun readInt16(buffer: ByteBuffer, bigEndian: Boolean): Int {
        val first = buffer.get().toInt() and BYTE_MASK
        val second = buffer.get().toInt() and BYTE_MASK
        val raw = if (bigEndian) {
            (first shl 8) or second
        } else {
            first or (second shl 8)
        }
        return raw.toShort().toInt()
    }

    private fun writeInt16(buffer: ByteBuffer, value: Int, bigEndian: Boolean) {
        if (bigEndian) {
            buffer.put((value shr 8 and BYTE_MASK).toByte())
            buffer.put((value and BYTE_MASK).toByte())
        } else {
            buffer.put((value and BYTE_MASK).toByte())
            buffer.put((value shr 8 and BYTE_MASK).toByte())
        }
    }

    private fun readInt24(buffer: ByteBuffer, bigEndian: Boolean): Int {
        val b0 = buffer.get().toInt() and BYTE_MASK
        val b1 = buffer.get().toInt() and BYTE_MASK
        val b2 = buffer.get().toInt() and BYTE_MASK
        val raw = if (bigEndian) {
            (b0 shl 16) or (b1 shl 8) or b2
        } else {
            b0 or (b1 shl 8) or (b2 shl 16)
        }
        return if ((raw and INT24_SIGN_BIT) != 0) raw or INT24_SIGN_EXTENSION else raw
    }

    private fun writeInt24(buffer: ByteBuffer, value: Int, bigEndian: Boolean) {
        if (bigEndian) {
            buffer.put((value shr 16 and BYTE_MASK).toByte())
            buffer.put((value shr 8 and BYTE_MASK).toByte())
            buffer.put((value and BYTE_MASK).toByte())
        } else {
            buffer.put((value and BYTE_MASK).toByte())
            buffer.put((value shr 8 and BYTE_MASK).toByte())
            buffer.put((value shr 16 and BYTE_MASK).toByte())
        }
    }

    private fun readInt32(buffer: ByteBuffer, bigEndian: Boolean): Int {
        val b0 = buffer.get().toInt() and BYTE_MASK
        val b1 = buffer.get().toInt() and BYTE_MASK
        val b2 = buffer.get().toInt() and BYTE_MASK
        val b3 = buffer.get().toInt() and BYTE_MASK
        return if (bigEndian) {
            (b0 shl 24) or (b1 shl 16) or (b2 shl 8) or b3
        } else {
            b0 or (b1 shl 8) or (b2 shl 16) or (b3 shl 24)
        }
    }

    private fun writeInt32(buffer: ByteBuffer, value: Int, bigEndian: Boolean) {
        if (bigEndian) {
            buffer.put((value shr 24 and BYTE_MASK).toByte())
            buffer.put((value shr 16 and BYTE_MASK).toByte())
            buffer.put((value shr 8 and BYTE_MASK).toByte())
            buffer.put((value and BYTE_MASK).toByte())
        } else {
            buffer.put((value and BYTE_MASK).toByte())
            buffer.put((value shr 8 and BYTE_MASK).toByte())
            buffer.put((value shr 16 and BYTE_MASK).toByte())
            buffer.put((value shr 24 and BYTE_MASK).toByte())
        }
    }
}
