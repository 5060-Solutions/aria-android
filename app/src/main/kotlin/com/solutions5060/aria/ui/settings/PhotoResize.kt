package com.solutions5060.aria.ui.settings

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.exifinterface.media.ExifInterface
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

    /**
     * Android 8: sampled down by a power of two, then scaled to size and turned upright by its EXIF
     * orientation (BitmapFactory, unlike ImageDecoder, ignores it: a portrait camera photo would be
     * sent lying on its side).
     */
    private fun decodeLegacy(context: Context, uri: Uri): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_EDGE) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        val sampled = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) } ?: return null
        val (w, h) = targetSize(sampled.width, sampled.height, MAX_EDGE)
        val scaled = if (w == sampled.width && h == sampled.height) sampled else Bitmap.createScaledBitmap(sampled, w, h, true)
        return upright(scaled, exifOrientation(context, uri))
    }

    /** The EXIF orientation of the image at [uri]; normal when it has none or it cannot be read. */
    private fun exifOrientation(context: Context, uri: Uri): Int = try {
        context.contentResolver.openInputStream(uri)?.use {
            ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        } ?: ExifInterface.ORIENTATION_NORMAL
    } catch (_: Exception) {
        ExifInterface.ORIENTATION_NORMAL
    }

    /** [bitmap] turned as [orientation] says; the same bitmap when it is already upright. */
    private fun upright(bitmap: Bitmap, orientation: Int): Bitmap {
        val turn = turn(orientation) ?: return bitmap
        val matrix = Matrix().apply {
            setRotate(turn.degrees.toFloat())
            if (turn.mirrored) postScale(-1f, 1f)
        }
        val turned = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        if (turned !== bitmap) bitmap.recycle()
        return turned
    }

    /** How a photo is turned upright: rotated clockwise by [degrees], then mirrored left to right when [mirrored]. */
    internal data class Turn(val degrees: Int, val mirrored: Boolean)

    /** The turn that makes a photo with EXIF [orientation] upright; null when it already is (or the value is unknown). */
    internal fun turn(orientation: Int): Turn? = when (orientation) {
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> Turn(0, mirrored = true)
        ExifInterface.ORIENTATION_ROTATE_180 -> Turn(180, mirrored = false)
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> Turn(180, mirrored = true)
        ExifInterface.ORIENTATION_TRANSPOSE -> Turn(90, mirrored = true)
        ExifInterface.ORIENTATION_ROTATE_90 -> Turn(90, mirrored = false)
        ExifInterface.ORIENTATION_TRANSVERSE -> Turn(270, mirrored = true)
        ExifInterface.ORIENTATION_ROTATE_270 -> Turn(270, mirrored = false)
        else -> null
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
