package com.solutions5060.aria.video

import java.nio.ByteBuffer

/** Y, U and V can have independent offsets, interleaved chroma and padded rows on either side. */
internal class Plane(val data: ByteBuffer, val row: Int, val pixel: Int) {
    private val start = data.position()
    private fun offset(x: Int, y: Int) = start + y * row + x * pixel

    fun copyTo(dest: Plane, left: Int, top: Int, width: Int, height: Int) {
        val read = data.duplicate()
        val write = dest.data.duplicate()
        for (y in 0 until height) {
            var r = offset(left, top + y)
            var w = dest.offset(0, y)
            if (pixel == 1 && dest.pixel == 1) {
                read.limit(r + width).position(r)
                write.position(w)
                write.put(read)
            } else {
                repeat(width) {
                    write.put(w, read.get(r))
                    r += pixel
                    w += dest.pixel
                }
            }
        }
    }
}

/** CameraX rotates the pixels before this crop. Always leave chroma on an even boundary. */
internal class Picture(
    val planes: List<Plane>,
    val width: Int,
    val height: Int,
    val left: Int = 0,
    val top: Int = 0,
) {
    fun centerCropTo(dest: List<Plane>, outWidth: Int, outHeight: Int) {
        require(width >= outWidth && height >= outHeight && planes.size == 3 && dest.size == 3)
        val x = (left + (width - outWidth) / 2) and -2
        val y = (top + (height - outHeight) / 2) and -2
        for (n in 0..2) {
            val scale = if (n == 0) 1 else 2
            planes[n].copyTo(dest[n], x / scale, y / scale, outWidth / scale, outHeight / scale)
        }
    }
}

/** MediaCodec AVC access units use start codes or 4-byte big-endian lengths. RTP expects Annex B. */
internal object Avc {
    private val startCode = byteArrayOf(0, 0, 0, 1)

    fun annexB(bytes: ByteArray): ByteArray? {
        if (bytes.size < 4) return null
        if (bytes[0] == 0.toByte() && bytes[1] == 0.toByte() &&
            (bytes[2] == 1.toByte() || (bytes[2] == 0.toByte() && bytes[3] == 1.toByte()))
        ) return bytes
        val converted = ByteBuffer.wrap(bytes.copyOf())
        while (converted.hasRemaining()) {
            if (converted.remaining() < 4) return null
            val size = converted.int
            if (size !in 1..converted.remaining()) return null
            startCode.copyInto(converted.array(), converted.position() - 4)
            converted.position(converted.position() + size)
        }
        return converted.array()
    }

    fun hasParameters(bytes: ByteArray): Boolean {
        var seen = 0
        var zeros = 0
        for (i in 0 until bytes.lastIndex) {
            val value = bytes[i].toInt()
            if (value == 1 && zeros >= 2) {
                when (bytes[i + 1].toInt() and 31) {
                    7 -> seen = seen or 1
                    8 -> seen = seen or 2
                }
                if (seen == 3) return true
            }
            zeros = if (value == 0) zeros + 1 else 0
        }
        return false
    }
}
