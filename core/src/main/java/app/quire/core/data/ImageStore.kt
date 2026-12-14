package app.quire.core.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import app.quire.core.model.newId
import java.io.File
import java.io.InputStream
import kotlin.math.max

/**
 * Images live as JPEG files in filesDir/images, named by their id. Notes reference them by id only
 * (a relative name), so the store survives reinstalls and backups.
 *
 * Every picture is decoded, rotated upright, downscaled and re-encoded on import: re-encoding drops
 * all EXIF metadata, GPS position included, and keeps the files small enough to send to the watch.
 */
class ImageStore(context: Context) {
    private val dir = File(context.filesDir, "images").apply { mkdirs() }
    private val tmp = File(context.cacheDir, "image-tmp").apply { mkdirs() }
    private val resolver = context.contentResolver

    data class Imported(val id: String, val width: Int, val height: Int)

    fun file(id: String): File = File(dir, "$id.jpg")

    fun exists(id: String): Boolean = file(id).exists()

    /** Imports an image picked from the gallery or taken with the camera. Call off the main thread. */
    fun import(uri: Uri): Imported {
        val orientation = resolver.openInputStream(uri)?.use { exifOrientation(it) }
            ?: ExifInterface.ORIENTATION_NORMAL

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        require(bounds.outWidth > 0 && bounds.outHeight > 0) { "Not an image" }

        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_SIDE) sample *= 2
        val decoded = resolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: error("Cannot read image")

        val scaled = scaleDown(decoded, MAX_SIDE)
        val upright = rotate(scaled, orientation)
        val id = newId()
        writeAtomically(id) { out -> upright.compress(Bitmap.CompressFormat.JPEG, QUALITY, out) }
        return Imported(id, upright.width, upright.height)
    }

    /** Saves bytes received from another device (already processed by the sender). */
    fun saveReceived(id: String, input: InputStream) {
        if (exists(id)) return
        writeAtomically(id) { out -> input.copyTo(out) }
    }

    fun delete(id: String) {
        file(id).delete()
    }

    /** Write to a temp file, then rename into place: a half-written image is never visible. */
    private fun writeAtomically(id: String, write: (java.io.OutputStream) -> Unit) {
        val part = File(tmp, "$id.part")
        part.outputStream().use(write)
        if (!part.renameTo(file(id))) {
            part.copyTo(file(id), overwrite = true)
            part.delete()
        }
    }

    private fun exifOrientation(input: InputStream): Int = runCatching {
        ExifInterface(input).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
    }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

    private fun scaleDown(src: Bitmap, maxSide: Int): Bitmap {
        val longSide = max(src.width, src.height)
        if (longSide <= maxSide) return src
        val ratio = maxSide.toFloat() / longSide
        return Bitmap.createScaledBitmap(src, (src.width * ratio).toInt(), (src.height * ratio).toInt(), true)
    }

    private fun rotate(src: Bitmap, orientation: Int): Bitmap {
        val m = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { m.postRotate(90f); m.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_TRANSVERSE -> { m.postRotate(270f); m.postScale(-1f, 1f) }
            else -> return src
        }
        return Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
    }

    private companion object {
        /** Long side in pixels: sharp on a phone screen, light enough for the watch link. */
        const val MAX_SIDE = 1600
        const val QUALITY = 85
    }
}
