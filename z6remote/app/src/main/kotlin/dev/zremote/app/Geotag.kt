// ExifInterface du système (Android 10 et plus, minSdk 29) : la version androidx n'est pas disponible ici
@file:SuppressLint("ExifInterface")

package dev.zremote.app

import android.annotation.SuppressLint
import android.content.ContentResolver
import android.location.Location
import android.media.ExifInterface
import android.net.Uri
import java.io.FileDescriptor

/**
 * Géolocalisation des photos par le téléphone : la position courante ([current], tenue à jour tant que l'option est
 * active) est inscrite dans l'EXIF GPS des JPEG enregistrés sur le téléphone, s'ils n'en ont pas déjà (boîtier relié
 * à un GPS). Les RAW ne sont pas modifiés.
 */
object Geotag {
    @Volatile var current: Location? = null

    /** Inscrit [loc] dans le JPEG [uri] (ouvert en lecture-écriture) ; false si rien n'a été écrit. */
    fun write(resolver: ContentResolver, uri: Uri, loc: Location): Boolean = runCatching {
        resolver.openFileDescriptor(uri, "rw")?.use { write(it.fileDescriptor, loc) } ?: false
    }.getOrDefault(false)

    fun write(fd: FileDescriptor, loc: Location): Boolean = apply(ExifInterface(fd), loc)

    fun write(path: String, loc: Location): Boolean = apply(ExifInterface(path), loc)

    private fun apply(e: ExifInterface, loc: Location): Boolean {
        if (e.getLatLong(FloatArray(2))) return false
        e.setAttribute(ExifInterface.TAG_GPS_LATITUDE, dms(loc.latitude))
        e.setAttribute(ExifInterface.TAG_GPS_LATITUDE_REF, if (loc.latitude >= 0) "N" else "S")
        e.setAttribute(ExifInterface.TAG_GPS_LONGITUDE, dms(loc.longitude))
        e.setAttribute(ExifInterface.TAG_GPS_LONGITUDE_REF, if (loc.longitude >= 0) "E" else "W")
        if (loc.hasAltitude()) {
            e.setAttribute(ExifInterface.TAG_GPS_ALTITUDE, "${Math.round(kotlin.math.abs(loc.altitude) * 100)}/100")
            e.setAttribute(ExifInterface.TAG_GPS_ALTITUDE_REF, if (loc.altitude >= 0) "0" else "1")
        }
        // Horodatage GPS (UTC) de la position
        val utc = java.time.Instant.ofEpochMilli(loc.time).atZone(java.time.ZoneOffset.UTC)
        e.setAttribute(ExifInterface.TAG_GPS_DATESTAMP, "%04d:%02d:%02d".format(java.util.Locale.ROOT, utc.year, utc.monthValue, utc.dayOfMonth))
        e.setAttribute(ExifInterface.TAG_GPS_TIMESTAMP, "%d/1,%d/1,%d/1".format(java.util.Locale.ROOT, utc.hour, utc.minute, utc.second))
        e.saveAttributes()
        return true
    }

    /** Degrés, minutes, secondes en rationnels EXIF (« 48/1,51/1,23760/1000 »), valeur absolue. */
    internal fun dms(v: Double): String {
        val a = kotlin.math.abs(v)
        val d = a.toInt(); val mf = (a - d) * 60; val m = mf.toInt(); val ms = Math.round((mf - m) * 60_000)
        return "$d/1,$m/1,$ms/1000"
    }
}
