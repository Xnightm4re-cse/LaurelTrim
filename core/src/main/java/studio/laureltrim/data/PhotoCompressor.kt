package studio.laureltrim.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import studio.laureltrim.domain.SalonRules

data class CompressedPhoto(
    val bytes: ByteArray,
    val mime: String = "image/jpeg",
    val extension: String = "jpg"
)

/**
 * Decodes camera/gallery images (including Samsung HEIC/HEIF and >5 MB photos) on Dispatchers.IO,
 * respects EXIF orientation, downscales to <= 1600px longest edge, and re-encodes as JPEG <= 4.5 MB.
 */
object PhotoCompressor {
    suspend fun compress(context: Context, uri: Uri): CompressedPhoto = withContext(Dispatchers.IO) {
        val bitmap = decodeScaledBitmap(context, uri)
        try {
            val encoded = encodeWithinLimit(bitmap)
            CompressedPhoto(bytes = encoded, mime = "image/jpeg", extension = "jpg")
        } finally {
            if (!bitmap.isRecycled) bitmap.recycle()
        }
    }

    private fun decodeScaledBitmap(context: Context, uri: Uri): Bitmap {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val source = ImageDecoder.createSource(context.contentResolver, uri)
            return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val size = info.size
                if (size.width > 0 && size.height > 0) {
                    val (targetW, targetH) = SalonRules.photoTargetDimensions(size.width, size.height)
                    decoder.setTargetSize(targetW, targetH)
                }
            }
        }

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            ?: error("Image unavailable")
        require(bounds.outWidth > 0 && bounds.outHeight > 0) { "Unsupported or unreadable image" }

        val sample = SalonRules.photoSampleSize(bounds.outWidth, bounds.outHeight)
        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
        val raw = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, decodeOpts) }
            ?: error("Image unavailable")

        val orientation = runCatching {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                ExifInterface(stream).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            } ?: ExifInterface.ORIENTATION_NORMAL
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

        val oriented = applyExifOrientation(raw, orientation)
        if (oriented !== raw && !raw.isRecycled) raw.recycle()

        val (targetW, targetH) = SalonRules.photoTargetDimensions(oriented.width, oriented.height)
        if (oriented.width == targetW && oriented.height == targetH) return oriented
        val scaled = Bitmap.createScaledBitmap(oriented, targetW, targetH, true)
        if (scaled !== oriented && !oriented.isRecycled) oriented.recycle()
        return scaled
    }

    private fun applyExifOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { matrix.postRotate(90f); matrix.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_TRANSVERSE -> { matrix.postRotate(270f); matrix.postScale(-1f, 1f) }
            else -> return bitmap
        }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }

    private fun encodeWithinLimit(initial: Bitmap): ByteArray {
        var working = initial
        var ownsWorking = false
        try {
            repeat(3) { attempt ->
                for (quality in SalonRules.jpegQualitySteps()) {
                    val out = ByteArrayOutputStream()
                    check(working.compress(Bitmap.CompressFormat.JPEG, quality, out)) { "Unable to encode JPEG image" }
                    val bytes = out.toByteArray()
                    if (bytes.size in 1..SalonRules.MAX_PHOTO_UPLOAD_BYTES) return bytes
                }
                if (attempt < 2) {
                    val nextW = maxOf(1, (working.width * 0.75).toInt())
                    val nextH = maxOf(1, (working.height * 0.75).toInt())
                    val next = Bitmap.createScaledBitmap(working, nextW, nextH, true)
                    if (ownsWorking && !working.isRecycled) working.recycle()
                    working = next
                    ownsWorking = true
                }
            }
            error("Image is too large to upload. Choose a smaller photograph.")
        } finally {
            if (ownsWorking && !working.isRecycled) working.recycle()
        }
    }
}
