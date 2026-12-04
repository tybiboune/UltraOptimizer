package dev.zremote.app

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import dev.zremote.studio.StudioStorage
import java.io.FileNotFoundException
import java.io.InputStream
import java.io.OutputStream

/**
 * Dossier de session studio dans Téléchargements (visible par l'utilisateur, copiable sur
 * ordinateur), via MediaStore : pas de permission de stockage nécessaire.
 */
class MediaStoreStorage(private val context: Context, private val relativeDir: String) : StudioStorage {
    private val resolver = context.contentResolver
    private val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
    private val dir = relativeDir.trimEnd('/') + "/"

    private fun find(name: String): Uri? = resolver.query(
        collection, arrayOf(MediaStore.MediaColumns._ID),
        "${MediaStore.MediaColumns.RELATIVE_PATH} = ? AND ${MediaStore.MediaColumns.DISPLAY_NAME} = ?", arrayOf(dir, name), null,
    )?.use { c -> if (c.moveToFirst()) ContentUris.withAppendedId(collection, c.getLong(0)) else null }

    private fun mime(name: String) = MediaStoreSink.MIME[name.substringAfterLast('.', "").lowercase()]
        ?: when (name.substringAfterLast('.', "").lowercase()) { "csv" -> "text/csv"; "xmp" -> "application/rdf+xml"; else -> "application/octet-stream" }

    override fun create(name: String): OutputStream {
        find(name)?.let { resolver.delete(it, null, null) }
        val uri = resolver.insert(collection, ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime(name))
            put(MediaStore.MediaColumns.RELATIVE_PATH, dir)
        }) ?: throw FileNotFoundException(context.getString(R.string.err_write, "$dir$name"))
        return resolver.openOutputStream(uri, "w") ?: throw FileNotFoundException(name)
    }

    override fun append(name: String): OutputStream {
        val uri = find(name) ?: return create(name)
        return resolver.openOutputStream(uri, "wa") ?: throw FileNotFoundException(name)
    }

    override fun open(name: String): InputStream =
        find(name)?.let { resolver.openInputStream(it) } ?: throw FileNotFoundException("$dir$name")

    override fun exists(name: String) = find(name) != null

    override fun size(name: String): Long {
        val uri = find(name) ?: return -1
        return resolver.openFileDescriptor(uri, "r")?.use { it.statSize } ?: -1
    }

    override fun rename(from: String, to: String) {
        val uri = find(from) ?: throw FileNotFoundException(from)
        resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, to) }, null, null)
    }

    override fun delete(name: String) { find(name)?.let { resolver.delete(it, null, null) } }

    override fun list(): List<String> = resolver.query(
        collection, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), "${MediaStore.MediaColumns.RELATIVE_PATH} = ?", arrayOf(dir), null,
    )?.use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }?.sorted() ?: emptyList()
}
