package dev.zremote.camera

import dev.zremote.ptp.ObjectFormat
import dev.zremote.ptp.ObjectInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.OutputStream

/** Transfert automatique (bloc 12.2) : non, JPEG réduit (~2 Mpx, [TransferManager.shrink]), JPEG, tout. */
enum class AutoTransfer { OFF, JPEG_SMALL, JPEG, ALL }

enum class TransferState { QUEUED, RUNNING, DONE, FAILED }

data class TransferItem(val handle: Int, val name: String, val size: Long, val transferred: Long, val state: TransferState, val error: String? = null) {
    val fraction: Float get() = if (size <= 0) 0f else (transferred.toFloat() / size).coerceIn(0f, 1f)
}

/** Destination d'un fichier : flux d'écriture, validation ou abandon (fichier partiel supprimé). */
interface TransferTarget {
    val out: OutputStream
    fun commit()
    fun abort()
    /** Où le fichier est rangé (adresse dans la galerie du téléphone), si la destination le dit. */
    val location: String? get() = null
}

/** Fournit la destination de chaque fichier (MediaStore sur Android, dossier sur JVM). */
fun interface TransferSink {
    fun open(info: ObjectInfo): TransferTarget
}

/**
 * File de transferts boîtier → téléphone, un fichier à la fois. En mode automatique, les vues
 * nouvellement enregistrées sont ajoutées dès l'événement ObjectAdded. Un transfert interrompu
 * par une coupure est repris depuis le début après reconnexion (3 tentatives).
 */
class TransferManager(
    private val scope: CoroutineScope,
    private val controller: CameraController,
    /** Destination des fichiers ; remplaçable à chaud (galerie du téléphone ou session studio). */
    @Volatile var sink: TransferSink,
    private val maxAttempts: Int = 3,
) {
    @Volatile var auto: AutoTransfer = AutoTransfer.OFF
    /** Réduction des JPEG en mode [AutoTransfer.JPEG_SMALL] (~2 Mpx sur Android) ; par défaut, fichier inchangé. */
    @Volatile var shrink: (ByteArray) -> ByteArray = { it }
    /** Fichiers à réduire (ajoutés par le mode automatique « JPEG réduit ») ; ceux demandés à la main restent entiers. */
    private val toShrink = java.util.Collections.synchronizedSet(HashSet<Int>())
    /** Transferts suspendus (pendant une série, bloc 0.5) : la file se remplit, rien ne part avant la reprise. */
    val paused = MutableStateFlow(false)
    /** Appelé après chaque fichier enregistré : numéro sur la carte, informations, emplacement ([TransferTarget.location]). */
    @Volatile var onStored: ((handle: Int, info: ObjectInfo, location: String?) -> Unit)? = null

    private val _items = MutableStateFlow<List<TransferItem>>(emptyList())
    val items: StateFlow<List<TransferItem>> = _items.asStateFlow()

    private val queue = Channel<Int>(Channel.UNLIMITED)

    init {
        scope.launch {
            controller.notices.filterIsInstance<CameraNotice.ObjectAdded>().collect { n ->
                val mode = auto
                // Vues de test (essai du boîtier) : effacées de la carte ensuite, jamais copiées sur le téléphone
                if (mode == AutoTransfer.OFF || controller.testShooting) return@collect
                val info = runCatching { controller.objectInfo(n.handle) }.getOrNull() ?: return@collect
                if (accepts(mode, info)) {
                    if (mode == AutoTransfer.JPEG_SMALL) toShrink += n.handle
                    enqueue(n.handle, info)
                }
            }
        }
        scope.launch { for (h in queue) process(h) }
    }

    fun accepts(mode: AutoTransfer, info: ObjectInfo) = when (mode) {
        AutoTransfer.OFF -> false
        AutoTransfer.JPEG, AutoTransfer.JPEG_SMALL -> info.format == ObjectFormat.JPEG
        AutoTransfer.ALL -> !ObjectFormat.isFolder(info.format)
    }

    /** Ajoute un fichier à la file (sans doublon tant qu'il n'a pas échoué). */
    fun enqueue(handle: Int, info: ObjectInfo? = null) {
        val existing = _items.value.firstOrNull { it.handle == handle }
        if (existing != null && existing.state != TransferState.FAILED) return
        val item = TransferItem(handle, info?.filename ?: "#$handle", info?.compressedSize ?: 0, 0, TransferState.QUEUED)
        _items.update { list -> list.filterNot { it.handle == handle } + item }
        queue.trySend(handle)
    }

    fun clearFinished() = _items.update { list -> list.filter { it.state == TransferState.QUEUED || it.state == TransferState.RUNNING } }

    private fun set(handle: Int, f: (TransferItem) -> TransferItem) = _items.update { list -> list.map { if (it.handle == handle) f(it) else it } }

    private suspend fun process(handle: Int) {
        var attempt = 0
        while (true) {
            attempt++
            controller.state.filterIsInstance<ControllerState.Connected>().first()
            paused.first { !it }
            var target: TransferTarget? = null
            try {
                val info = controller.objectInfo(handle)
                set(handle) { it.copy(name = info.filename, size = info.compressedSize, transferred = 0, state = TransferState.RUNNING, error = null) }
                target = sink.open(info)
                val t = target
                if (handle in toShrink) {
                    // JPEG réduit : reçu en mémoire, réduit, puis écrit
                    val whole = java.io.ByteArrayOutputStream(info.compressedSize.toInt().coerceIn(0, 64 shl 20))
                    controller.download(handle, whole) { pos -> set(handle) { it.copy(transferred = pos) } }
                    t.out.write(shrink(whole.toByteArray()))
                } else controller.download(handle, t.out) { pos -> set(handle) { it.copy(transferred = pos) } }
                t.out.close()
                t.commit()
                toShrink -= handle
                runCatching { onStored?.invoke(handle, info, t.location) }
                set(handle) { it.copy(transferred = it.size, state = TransferState.DONE) }
                return
            } catch (e: CancellationException) {
                target?.abort()
                throw e
            } catch (t: Throwable) {
                target?.abort()
                if (attempt >= maxAttempts) {
                    set(handle) { it.copy(state = TransferState.FAILED, error = t.message ?: t.javaClass.simpleName) }
                    return
                }
                set(handle) { it.copy(state = TransferState.QUEUED, transferred = 0, error = t.message) }
                delay(500)
            }
        }
    }
}
