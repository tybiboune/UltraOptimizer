// ExifInterface du système (Android 10 et plus, minSdk 29) : la version androidx n'est pas disponible ici
@file:SuppressLint("ExifInterface")

package dev.zremote.app

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.ExifInterface
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Transfert « JPEG réduit » (bloc 12.2) : JPEG ramené à environ [TARGET_PIXELS] pixels, qualité [QUALITY], avec les
 * informations de prise (date, boîtier, objectif, exposition, orientation, GPS) recopiées. Rend le fichier tel quel
 * s'il est déjà petit ou illisible.
 */
class JpegShrink(private val tmpDir: File) {
    fun shrink(bytes: ByteArray): ByteArray = runCatching { reduce(bytes) }.getOrNull() ?: bytes

    private fun reduce(bytes: ByteArray): ByteArray? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val w = bounds.outWidth; val h = bounds.outHeight
        if (w <= 0 || h <= 0 || w.toLong() * h <= TARGET_PIXELS * 5 / 4) return null
        var sample = 1
        while ((w / (sample * 2)).toLong() * (h / (sample * 2)) >= TARGET_PIXELS) sample *= 2
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val k = sqrt(TARGET_PIXELS.toDouble() / (w.toLong() * h))
        val tw = (w * k).roundToInt().coerceAtLeast(1); val th = (h * k).roundToInt().coerceAtLeast(1)
        val scaled = if (decoded.width == tw && decoded.height == th) decoded else Bitmap.createScaledBitmap(decoded, tw, th, true)
        val jpeg = ByteArrayOutputStream().also { scaled.compress(Bitmap.CompressFormat.JPEG, QUALITY, it) }.toByteArray()
        if (scaled !== decoded) scaled.recycle()
        decoded.recycle()
        return withExif(bytes, jpeg, tw, th)
    }

    /** Recopie les informations de prise de [from] dans [to] (par un fichier temporaire : ExifInterface écrit sur fichier). */
    private fun withExif(from: ByteArray, to: ByteArray, w: Int, h: Int): ByteArray {
        val src = ExifInterface(ByteArrayInputStream(from))
        val tmp = File.createTempFile("small", ".jpg", tmpDir)
        try {
            tmp.writeBytes(to)
            val dst = ExifInterface(tmp.absolutePath)
            TAGS.forEach { tag -> src.getAttribute(tag)?.let { dst.setAttribute(tag, it) } }
            dst.setAttribute(ExifInterface.TAG_PIXEL_X_DIMENSION, w.toString())
            dst.setAttribute(ExifInterface.TAG_PIXEL_Y_DIMENSION, h.toString())
            dst.saveAttributes()
            return tmp.readBytes()
        } finally {
            tmp.delete()
        }
    }

    companion object {
        const val TARGET_PIXELS = 2_000_000L
        const val QUALITY = 90
        /** Informations recopiées ; noms EXIF en clair pour ceux que l'ExifInterface du système ne nomme pas. */
        private val TAGS = listOf(
            ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_DATETIME_DIGITIZED,
            ExifInterface.TAG_SUBSEC_TIME_ORIGINAL,
            ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL, "LensMake", "LensModel",
            ExifInterface.TAG_ORIENTATION, ExifInterface.TAG_F_NUMBER, ExifInterface.TAG_EXPOSURE_TIME,
            "PhotographicSensitivity", ExifInterface.TAG_EXPOSURE_BIAS_VALUE, ExifInterface.TAG_FOCAL_LENGTH,
            ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, ExifInterface.TAG_WHITE_BALANCE, ExifInterface.TAG_EXPOSURE_PROGRAM,
            ExifInterface.TAG_METERING_MODE, ExifInterface.TAG_FLASH, ExifInterface.TAG_ARTIST, ExifInterface.TAG_COPYRIGHT,
            ExifInterface.TAG_GPS_LATITUDE, ExifInterface.TAG_GPS_LATITUDE_REF, ExifInterface.TAG_GPS_LONGITUDE,
            ExifInterface.TAG_GPS_LONGITUDE_REF, ExifInterface.TAG_GPS_ALTITUDE, ExifInterface.TAG_GPS_ALTITUDE_REF,
            ExifInterface.TAG_GPS_TIMESTAMP, ExifInterface.TAG_GPS_DATESTAMP,
        )
    }
}
