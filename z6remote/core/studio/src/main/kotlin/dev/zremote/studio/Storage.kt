package dev.zremote.studio

import dev.zremote.camera.Tr
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream

/** Dossier de session : fichiers nommés, écrits, ajoutés, relus, renommés. */
interface StudioStorage {
    fun create(name: String): OutputStream
    fun append(name: String): OutputStream
    fun open(name: String): InputStream
    fun exists(name: String): Boolean
    fun size(name: String): Long
    fun rename(from: String, to: String)
    fun delete(name: String)
    fun list(): List<String>
}

/** Stockage sur disque (JVM, tests, dossier d'application). */
class FileStorage(val dir: File) : StudioStorage {
    init { dir.mkdirs() }
    private fun f(name: String) = File(dir, name).also { require(it.parentFile.canonicalPath == dir.canonicalPath) { Tr.t("studio.bad_name", name) } }
    override fun create(name: String): OutputStream = FileOutputStream(f(name))
    override fun append(name: String): OutputStream = FileOutputStream(f(name), true)
    override fun open(name: String): InputStream = f(name).inputStream()
    override fun exists(name: String) = f(name).exists()
    override fun size(name: String) = f(name).length()
    override fun rename(from: String, to: String) { check(f(from).renameTo(f(to))) { Tr.t("studio.rename", from, to) } }
    override fun delete(name: String) { f(name).delete() }
    override fun list(): List<String> = dir.list()?.sorted() ?: emptyList()
}
