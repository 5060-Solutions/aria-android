package com.solutions5060.aria.ui.settings

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import androidx.annotation.RequiresApi
import java.io.ByteArrayOutputStream

/**
 * The picked photo made small on the device before it is sent: at most [MAX_EDGE] px on its longer
 * side, as JPEG, and always under the PBX's 5 MB (the PBX crops it square and encodes it again).
 */
object PhotoResize {

    const val MAX_EDGE = 1024
    const val MAX_BYTES = 5 * 1024 * 1024

    /** The photo at [uri] as JPEG, or null when it is not an image. Blocks: decode and encode. */
    fun prepare(context: Context, uri: Uri): PreparedPhoto? {
        val bitmap = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) decode(context, uri) else decodeLegacy(context, uri)
        } catch (_: Exception) {
            null
        } ?: return null
        return encode(bitmap)
    }

    /** Android 9+: scaled while decoding, turned upright as the camera recorded it. */
    @RequiresApi(Build.VERSION_CODES.P)
    private fun decode(context: Context, uri: Uri): Bitmap =
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
            val (w, h) = targetSize(info.size.width, info.size.height, MAX_EDGE)
            decoder.setTargetSize(w, h)
            // Software, so the bitmap can be compressed.
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }

    /** Android 8: sampled down by a power of two, then scaled to size. */
    private fun decodeLegacy(context: Context, uri: Uri): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_EDGE) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        val sampled = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) } ?: return null
        val (w, h) = targetSize(sampled.width, sampled.height, MAX_EDGE)
        return if (w == sampled.width && h == sampled.height) sampled else Bitmap.createScaledBitmap(sampled, w, h, true)
    }

    private fun encode(bitmap: Bitmap): PreparedPhoto? {
        var quality = 90
        while (quality >= 40) {
            val out = ByteArrayOutputStream()
            if (!bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)) return null
            if (out.size() < MAX_BYTES) return PreparedPhoto(out.toByteArray(), "image/jpeg")
            quality -= 15
        }
        return null
    }

    /** [width] x [height] scaled down (never up) so the longer side is at most [maxEdge]. */
    fun targetSize(width: Int, height: Int, maxEdge: Int): Pair<Int, Int> {
        val longer = maxOf(width, height)
        if (longer <= maxEdge || longer <= 0) return width.coerceAtLeast(1) to height.coerceAtLeast(1)
        val scale = maxEdge.toDouble() / longer
        return (width * scale).toInt().coerceAtLeast(1) to (height * scale).toInt().coerceAtLeast(1)
    }
}
