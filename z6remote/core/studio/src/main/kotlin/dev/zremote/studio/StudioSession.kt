package dev.zremote.studio

import dev.zremote.camera.AutoTransfer
import dev.zremote.camera.CameraController
import dev.zremote.camera.TransferManager
import dev.zremote.camera.TransferSink
import dev.zremote.camera.TransferTarget
import dev.zremote.camera.Tr
import dev.zremote.ptp.ObjectFormat
import dev.zremote.ptp.ObjectInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

data class StudioConfig(
    val session: String,
    val pattern: String = "{session}_{n:0000}",
    val meta: StudioMeta = StudioMeta(),
    /** Fichier .xmp à côté des RAW (Lightroom, Capture One, darktable le lisent). */
    val sidecars: Boolean = true,
    val formats: AutoTransfer = AutoTransfer.ALL,
)

data class StudioFile(val n: Int, val name: String, val original: String, val size: Long)

class StudioIntegrityException(message: String) : IOException(message)

/**
 * Session studio : destination des transferts. Chaque fichier est vérifié (taille annoncée par
 * le boîtier), renommé selon le modèle, enrichi de ses métadonnées, consigné dans journal.csv,
 * puis confié à l'envoi réseau s'il est configuré. Une session rouverte reprend sa numérotation.
 */
class StudioSession(
    val storage: StudioStorage,
    val config: StudioConfig,
    private val uploads: UploadQueue? = null,
    /** Réglages au moment du transfert (journal) : « f/8 · 1/125 · ISO 100 ». */
    private val settingsSnapshot: () -> String = { "" },
    private val clock: () -> LocalDateTime = LocalDateTime::now,
) : TransferSink {
    private val _files = MutableStateFlow(readJournal())
    val files: StateFlow<List<StudioFile>> = _files.asStateFlow()
    private val lock = Any()

    init {
        NamePattern.validate(config.pattern)?.let { throw IllegalArgumentException(it) }
        if (!storage.exists(JOURNAL)) storage.create(JOURNAL).use { it.write("n;fichier;original;taille;heure;reglages\n".toByteArray()) }
        // Fichiers partiels laissés par une interruption brutale
        storage.list().filter { it.startsWith(PART) }.forEach { storage.delete(it) }
    }

    private fun readJournal(): List<StudioFile> = if (!storage.exists(JOURNAL)) emptyList() else
        storage.open(JOURNAL).bufferedReader().useLines { lines ->
            lines.drop(1).mapNotNull { l -> l.split(';').takeIf { it.size >= 4 }?.let { StudioFile(it[0].toInt(), it[1], it[2], it[3].toLong()) } }.toList()
        }

    /** Fichier déjà enregistré dans la session (même nom d'origine et même taille). */
    fun contains(info: ObjectInfo) = _files.value.any { it.original == info.filename && it.size == info.compressedSize }

    override fun open(info: ObjectInfo): TransferTarget {
        val isJpeg = info.format == ObjectFormat.JPEG
        val part = PART + info.filename
        val buffer = if (isJpeg && !config.meta.isEmpty) ByteArrayOutputStream(info.compressedSize.toInt().coerceAtLeast(1024)) else null
        val stream: OutputStream = buffer ?: storage.create(part)
        return object : TransferTarget {
            override val out = stream
            override fun commit() = finish(info, part, buffer)
            override fun abort() {
                runCatching { stream.close() }
                if (buffer == null) runCatching { storage.delete(part) }
            }
        }
    }

    private fun finish(info: ObjectInfo, part: String, buffer: ByteArrayOutputStream?) = synchronized(lock) {
        val received = buffer?.size()?.toLong() ?: storage.size(part)
        if (received != info.compressedSize) {
            if (buffer == null) storage.delete(part)
            throw StudioIntegrityException(Tr.t("studio.integrity", info.filename, received, info.compressedSize))
        }
        if (contains(info)) { if (buffer == null) storage.delete(part); return@synchronized } // doublon (reprise)
        val n = (_files.value.maxOfOrNull { it.n } ?: 0) + 1
        val at = clock()
        val name = uniqueName(NamePattern.render(config.pattern, config.session, n, info.filename, at))
        if (buffer != null) {
            storage.create(name).use { it.write(Xmp.injectJpeg(buffer.toByteArray(), Xmp.packet(config.meta))) }
        } else {
            storage.rename(part, name)
            if (config.sidecars && !config.meta.isEmpty && info.format != ObjectFormat.JPEG) {
                storage.create(name.substringBeforeLast('.') + ".xmp").use { it.write(Xmp.packet(config.meta).toByteArray()) }
            }
        }
        val line = listOf(n.toString(), name, info.filename, info.compressedSize.toString(),
            at.format(DateTimeFormatter.ISO_LOCAL_DATE_TIME), settingsSnapshot().replace(';', ','))
        storage.append(JOURNAL).use { it.write((line.joinToString(";") + "\n").toByteArray()) }
        _files.value = _files.value + StudioFile(n, name, info.filename, info.compressedSize)
        uploads?.enqueue(name)
        if (buffer == null && config.sidecars && !config.meta.isEmpty && info.format != ObjectFormat.JPEG) uploads?.enqueue(name.substringBeforeLast('.') + ".xmp")
    }

    private fun uniqueName(name: String): String {
        if (!storage.exists(name)) return name
        val base = name.substringBeforeLast('.'); val ext = name.substringAfterLast('.', "")
        var k = 2
        while (storage.exists("${base}_$k.$ext")) k++
        return "${base}_$k.$ext"
    }

    /**
     * Rapprochement avec la carte : tout fichier apparu depuis le début de session ([baseline])
     * et absent du dossier est remis en file. Rattrape les événements perdus pendant une coupure.
     * Renvoie le nombre de fichiers remis en file.
     */
    suspend fun reconcile(controller: CameraController, transfers: TransferManager, baseline: Set<Int>): Int {
        val pending = transfers.items.value.filter { it.state != dev.zremote.camera.TransferState.FAILED }.map { it.handle }.toSet()
        var n = 0
        for (h in controller.objectHandles()) {
            if (h in baseline || h in pending) continue
            val info = controller.objectInfo(h)
            if (ObjectFormat.isFolder(info.format) || !transfers.accepts(config.formats, info) || contains(info)) continue
            transfers.enqueue(h, info); n++
        }
        return n
    }

    companion object {
        const val JOURNAL = "journal.csv"
        const val PART = "zpart_" // sans point initial : refusé par MediaStore
    }
}
