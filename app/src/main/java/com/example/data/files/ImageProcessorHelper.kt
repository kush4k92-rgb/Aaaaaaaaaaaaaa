package com.example.data.files

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.util.Base64
import androidx.exifinterface.media.ExifInterface
import com.example.domain.files.AttachmentLimits
import com.example.domain.files.PreparedVisionImage
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class ImageBounds(
    val width: Int,
    val height: Int,
)

data class ImageQualityAssessment(
    val width: Int,
    val height: Int,
    val isLowResolution: Boolean,
    val isBlurryOrLowContrast: Boolean,
    val warnings: List<String>,
)

object ImageProcessorHelper {

    fun readImageBounds(imageFile: File): ImageBounds? {
        if (!imageFile.exists()) return null
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(imageFile.absolutePath, opts)
        if (opts.outWidth <= 0 || opts.outHeight <= 0) return null
        return ImageBounds(opts.outWidth, opts.outHeight)
    }

    fun calculateInSampleSize(
        srcWidth: Int,
        srcHeight: Int,
        maxDimension: Int,
        maxPixels: Long = AttachmentLimits.DEFAULT_MAX_RAW_PIXELS,
    ): Int {
        var sampleSize = 1
        while ((srcWidth / sampleSize) > maxDimension ||
            (srcHeight / sampleSize) > maxDimension ||
            ((srcWidth.toLong() / sampleSize) * (srcHeight.toLong() / sampleSize)) > maxPixels
        ) {
            sampleSize *= 2
        }
        return sampleSize.coerceAtLeast(1)
    }

    fun decodeDownsampledAndOrientedBitmap(
        imageFile: File,
        maxDimension: Int,
        maxRawPixels: Long = AttachmentLimits.DEFAULT_MAX_RAW_PIXELS,
    ): Pair<Bitmap?, Boolean> {
        val bounds = readImageBounds(imageFile) ?: return null to false
        val sampleSize = calculateInSampleSize(
            srcWidth = bounds.width,
            srcHeight = bounds.height,
            maxDimension = maxDimension,
            maxPixels = maxRawPixels,
        )
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val rawBitmap = BitmapFactory.decodeFile(imageFile.absolutePath, decodeOpts)
            ?: return null to false

        val orientation = runCatching {
            ExifInterface(imageFile.absolutePath).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL,
            )
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

        val oriented = applyExifOrientationAndScale(rawBitmap, orientation, maxDimension)
        val orientationApplied = orientation != ExifInterface.ORIENTATION_NORMAL &&
            orientation != ExifInterface.ORIENTATION_UNDEFINED
        return oriented to orientationApplied
    }

    internal fun applyExifOrientationAndScale(
        source: Bitmap,
        exifOrientation: Int,
        maxDimension: Int,
    ): Bitmap {
        val matrix = Matrix()
        when (exifOrientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.postScale(-1f, 1f)
            }
            else -> Unit
        }

        val oriented = if (!matrix.isIdentity) {
            val rotated = Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
            if (rotated !== source) source.recycle()
            rotated
        } else {
            source
        }

        val longest = max(oriented.width, oriented.height)
        if (longest <= maxDimension || maxDimension <= 0) {
            return oriented
        }
        val scale = maxDimension.toFloat() / longest.toFloat()
        val targetW = max(1, (oriented.width * scale).toInt())
        val targetH = max(1, (oriented.height * scale).toInt())
        val scaled = Bitmap.createScaledBitmap(oriented, targetW, targetH, true)
        if (scaled !== oriented) oriented.recycle()
        return scaled
    }

    /**
     * Re-encodes an oriented, bounded bitmap to JPEG without any EXIF metadata,
     * stripping GPS coordinates, camera serial numbers, and timestamps.
     */
    fun prepareCleanVisionPayload(
        imageFile: File,
        limits: AttachmentLimits,
        cacheOutputDir: File,
        attachmentId: String,
    ): PreparedVisionImage {
        val (bitmap, rotated) = decodeDownsampledAndOrientedBitmap(
            imageFile = imageFile,
            maxDimension = limits.maxImageDimensionPx,
            maxRawPixels = limits.maxImageRawDecodePixels,
        )
        if (bitmap == null) {
            return PreparedVisionImage(
                success = false,
                errorMessage = "Could not decode image file safely.",
            )
        }

        val width = bitmap.width
        val height = bitmap.height
        val baos = ByteArrayOutputStream()
        var quality = 88
        bitmap.compress(Bitmap.CompressFormat.JPEG, quality, baos)
        while (baos.size() > 3_500_000 && quality > 55) {
            baos.reset()
            quality -= 10
            bitmap.compress(Bitmap.CompressFormat.JPEG, quality, baos)
        }
        bitmap.recycle()

        val jpegBytes = baos.toByteArray()
        // Explicitly double-check/strip any EXIF metadata via ExifInterface if present on temp file
        val cleanFile = File(cacheOutputDir, "vision_${attachmentId}.jpg")
        cleanFile.writeBytes(jpegBytes)
        stripSensitiveExifTags(cleanFile)

        val cleanBytes = cleanFile.readBytes()
        val base64 = Base64.encodeToString(cleanBytes, Base64.NO_WRAP)
        val dataUri = "data:image/jpeg;base64,$base64"

        return PreparedVisionImage(
            success = true,
            mimeType = "image/jpeg",
            width = width,
            height = height,
            encodedByteSize = cleanBytes.size,
            exifOrientationApplied = rotated,
            exifGpsStripped = true,
            base64CachePath = cleanFile.absolutePath,
            base64DataUri = dataUri,
        )
    }

    fun createThumbnailFile(
        imageFile: File,
        cacheOutputDir: File,
        attachmentId: String,
        maxThumbPx: Int = 256,
    ): File? {
        val (bitmap, _) = decodeDownsampledAndOrientedBitmap(
            imageFile = imageFile,
            maxDimension = maxThumbPx,
        )
        bitmap ?: return null
        val thumbFile = File(cacheOutputDir, "thumb_${attachmentId}.jpg")
        return runCatching {
            thumbFile.outputStream().use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 80, out)
            }
            bitmap.recycle()
            thumbFile
        }.getOrElse {
            bitmap.recycle()
            null
        }
    }

    fun stripSensitiveExifTags(file: File) {
        runCatching {
            val exif = ExifInterface(file.absolutePath)
            val tagsToStrip = listOf(
                ExifInterface.TAG_GPS_LATITUDE,
                ExifInterface.TAG_GPS_LATITUDE_REF,
                ExifInterface.TAG_GPS_LONGITUDE,
                ExifInterface.TAG_GPS_LONGITUDE_REF,
                ExifInterface.TAG_GPS_ALTITUDE,
                ExifInterface.TAG_GPS_ALTITUDE_REF,
                ExifInterface.TAG_GPS_TIMESTAMP,
                ExifInterface.TAG_GPS_DATESTAMP,
                ExifInterface.TAG_GPS_PROCESSING_METHOD,
                ExifInterface.TAG_CAMERA_OWNER_NAME,
                ExifInterface.TAG_BODY_SERIAL_NUMBER,
                ExifInterface.TAG_USER_COMMENT,
                ExifInterface.TAG_IMAGE_DESCRIPTION,
            )
            var modified = false
            for (tag in tagsToStrip) {
                if (exif.getAttribute(tag) != null) {
                    exif.setAttribute(tag, null)
                    modified = true
                }
            }
            if (modified) {
                exif.saveAttributes()
            }
        }
    }

    fun assessQualityForOcr(bitmap: Bitmap): ImageQualityAssessment {
        val w = bitmap.width
        val h = bitmap.height
        val isLowRes = min(w, h) < 360 || max(w, h) < 500
        val warnings = mutableListOf<String>()
        if (isLowRes) {
            warnings.add("Low image resolution (${w}x${h}px) — small text may be misread.")
        }

        // Fast edge-sharpness & contrast check on downsampled grid
        val stepX = max(1, w / 64)
        val stepY = max(1, h / 64)
        var edgeSum = 0L
        var samples = 0
        var minLum = 255
        var maxLum = 0

        var y = 0
        while (y < h - stepY) {
            var x = 0
            while (x < w - stepX) {
                val p = bitmap.getPixel(x, y)
                val pr = bitmap.getPixel(x + stepX, y)
                val pd = bitmap.getPixel(x, y + stepY)
                val lum = luminance(p)
                val lumR = luminance(pr)
                val lumD = luminance(pd)
                minLum = min(minLum, lum)
                maxLum = max(maxLum, lum)
                edgeSum += abs(lum - lumR) + abs(lum - lumD)
                samples++
                x += stepX
            }
            y += stepY
        }

        val avgEdge = if (samples > 0) edgeSum.toDouble() / samples else 0.0
        val contrastRange = maxLum - minLum
        val isBlurryOrLowContrast = samples > 20 && (avgEdge < 6.5 || contrastRange < 35)
        if (isBlurryOrLowContrast) {
            warnings.add("Image appears blurry or low contrast — retry with a sharper, well-lit crop if text is inaccurate.")
        }

        return ImageQualityAssessment(
            width = w,
            height = h,
            isLowResolution = isLowRes,
            isBlurryOrLowContrast = isBlurryOrLowContrast,
            warnings = warnings,
        )
    }

    private fun luminance(color: Int): Int {
        val r = (color shr 16) and 0xFF
        val g = (color shr 8) and 0xFF
        val b = color and 0xFF
        return (r * 299 + g * 587 + b * 114) / 1000
    }
}
