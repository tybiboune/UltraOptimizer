package dev.zremote.app

import android.content.ContentValues
import android.content.Context
import android.provider.MediaStore
import dev.zremote.camera.TransferSink
import dev.zremote.camera.TransferTarget
import dev.zremote.ptp.ObjectFormat
import dev.zremote.ptp.ObjectInfo
import java.io.IOException

/** Enregistre les fichiers transférés dans la galerie du téléphone (Images, Vidéos ou Téléchargements › ZRemote). */
class MediaStoreSink(private val context: Context) : TransferSink {
    override fun open(info: ObjectInfo): TransferTarget {
        val resolver = context.contentResolver
        val ext = ObjectFormat.extension(info.format, info.filename)
        val mime = MIME[ext] ?: "application/octet-stream"
        val volume = MediaStore.VOLUME_EXTERNAL_PRIMARY
        val (collection, dir) = when {
            mime.startsWith("image/") -> MediaStore.Images.Media.getContentUri(volume) to "Pictures/ZRemote"
            mime.startsWith("video/") -> MediaStore.Video.Media.getContentUri(volume) to "Movies/ZRemote"
            else -> MediaStore.Downloads.getContentUri(volume) to "Download/ZRemote"
        }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, info.filename)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, dir)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(collection, values) ?: throw IOException(context.getString(R.string.err_write, dir))
        val out = resolver.openOutputStream(uri) ?: run { resolver.delete(uri, null, null); throw IOException(context.getString(R.string.err_stream)) }
        return object : TransferTarget {
            override val out = out
            override val location = uri.toString()
            override fun commit() {
                if (mime == "image/jpeg") Geotag.current?.let { Geotag.write(resolver, uri, it) }
                resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            }
            override fun abort() {
                runCatching { out.close() }
                runCatching { resolver.delete(uri, null, null) }
            }
        }
    }

    companion object {
        val MIME = mapOf(
            "jpg" to "image/jpeg", "jpeg" to "image/jpeg", "nef" to "image/x-nikon-nef", "tif" to "image/tiff",
            "heif" to "image/heif", "hif" to "image/heif", "mov" to "video/quicktime", "mp4" to "video/mp4",
        )
    }
}
