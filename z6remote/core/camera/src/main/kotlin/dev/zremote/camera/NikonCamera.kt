package dev.zremote.camera

import dev.zremote.ptp.DeviceInfo
import dev.zremote.ptp.DevicePropDesc
import dev.zremote.ptp.NikonEvent
import dev.zremote.ptp.ObjectInfo
import dev.zremote.ptp.decodeU32Array
import dev.zremote.ptp.NikonOp
import dev.zremote.ptp.NikonResp
import dev.zremote.ptp.Op
import dev.zremote.ptp.PtpReader
import dev.zremote.ptp.PtpValue
import dev.zremote.ptp.Resp
import dev.zremote.ptp.decodeNikonEvents
import dev.zremote.ptp.decodeValue
import dev.zremote.ptp.encodeValue
import dev.zremote.ptpip.PtpTransport
import dev.zremote.ptpip.PtpResponseException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Façade haut niveau sur une session PTP avec un boîtier Nikon.
 * Les opérations Nikon sont vérifiées contre DeviceInfo avant envoi.
 */
class NikonCamera(val client: PtpTransport) {
    lateinit var deviceInfo: DeviceInfo
        private set

    /** Ouvre la session PTP et lit DeviceInfo. */
    suspend fun open(sessionId: Int = 1): DeviceInfo {
        val r = client.transaction(Op.OPEN_SESSION, listOf(sessionId))
        if (!r.isOk && r.code != Resp.SESSION_ALREADY_OPEN) throw PtpResponseException(r.code, Op.OPEN_SESSION)
        deviceInfo = DeviceInfo.decode(client.call(Op.GET_DEVICE_INFO).data)
        return deviceInfo
    }

    suspend fun close() {
        runCatching { client.transaction(Op.CLOSE_SESSION) }
        client.close()
    }

    fun supports(op: Int) = ::deviceInfo.isInitialized && deviceInfo.supportsOperation(op)

    private fun requireOp(op: Int) {
        if (!supports(op)) throw UnsupportedOperationException(Tr.t("ptp.unsupported_op", op))
    }

    suspend fun propDesc(code: Int): DevicePropDesc = DevicePropDesc.decode(client.call(Op.GET_DEVICE_PROP_DESC, code).data)

    suspend fun propValue(code: Int, dataType: Int): PtpValue = decodeValue(dataType, client.call(Op.GET_DEVICE_PROP_VALUE, code).data)

    /** Valeur brute (octets) d'une propriété, sans descripteur. */
    suspend fun propValueRaw(code: Int): ByteArray = client.call(Op.GET_DEVICE_PROP_VALUE, code).data

    suspend fun setPropRaw(code: Int, bytes: ByteArray) { client.call(Op.SET_DEVICE_PROP_VALUE, code, dataOut = bytes) }

    /** Écrit une propriété puis la relit : renvoie la valeur effectivement appliquée par l'appareil. */
    suspend fun setProp(code: Int, dataType: Int, value: PtpValue): PtpValue {
        client.call(Op.SET_DEVICE_PROP_VALUE, code, dataOut = encodeValue(dataType, value))
        return propValue(code, dataType)
    }

    /**
     * Pilotage par l'hôte (ChangeCameraMode 0x90C2, « full PC control mode » selon libgphoto2) : [host] vrai, le
     * téléphone a la main sur les réglages (le boîtier les rend modifiables) ; faux, les commandes du boîtier reprennent
     * la priorité. Rend false si le boîtier refuse (ChangeCameraModeFailed) ou ne connaît pas l'opération.
     * Hypothèse H27, à valider sur Z6 III.
     */
    suspend fun changeCameraMode(host: Boolean): Boolean {
        if (!supports(NikonOp.CHANGE_CAMERA_MODE)) return false
        return client.transaction(NikonOp.CHANGE_CAMERA_MODE, listOf(if (host) 1 else 0)).isOk
    }

    /** Propriétés Nikon propriétaires annoncées par GetVendorPropCodes (tableau u16). */
    suspend fun vendorPropCodes(): List<Int> {
        requireOp(NikonOp.GET_VENDOR_PROP_CODES)
        return PtpReader(client.call(NikonOp.GET_VENDOR_PROP_CODES).data).u16Array()
    }

    /**
     * Codes de réglages propres au boîtier par GetVendorCodes (0x9439, Z récents dont le Z6 III, qui n'ont plus 0x90CA).
     * Tableau de codes 32 bits (codes étendus 0x1Dxxx compris) ou, à défaut, 16 bits, selon la taille reçue.
     */
    suspend fun vendorCodes(): List<Int> = parseVendorCodes(vendorCodesRaw(0))

    /** Réponse brute de GetVendorCodes (diagnostic : format encore à confirmer sur Z6 III). */
    suspend fun vendorCodesRaw(param: Int): ByteArray {
        requireOp(NikonOp.GET_VENDOR_CODES)
        return client.call(NikonOp.GET_VENDOR_CODES, param).data
    }

    private fun parseVendorCodes(data: ByteArray): List<Int> {
        if (data.size < 4) return emptyList()
        val r = PtpReader(data)
        val n = r.u32Unsigned()
        return when (data.size.toLong()) {
            4 + 4 * n -> List(n.toInt()) { r.u32() }
            4 + 2 * n -> List(n.toInt()) { r.u16() }
            else -> emptyList()
        }
    }

    /**
     * Attend que l'appareil ne soit plus occupé (DeviceReady renvoie DeviceBusy tant qu'il travaille). Au-delà de
     * [timeoutMs] : [CameraBusyTimeout], une vraie erreur (pas une annulation, qui arrêterait toute la série).
     */
    suspend fun waitReady(timeoutMs: Long = 10_000, pollMs: Long = 50) {
        if (!supports(NikonOp.DEVICE_READY)) return
        val deadline = System.nanoTime() + timeoutMs * 1_000_000
        while (true) {
            val r = client.transaction(NikonOp.DEVICE_READY)
            when {
                r.code == Resp.OK -> return
                NikonResp.isBusy(r.code) -> {   // 0xA201 : déclenchement silencieux en cours (Z6 III)
                    if (System.nanoTime() >= deadline) throw CameraBusyTimeout(timeoutMs)
                    delay(pollMs)
                }
                else -> throw PtpResponseException(r.code, NikonOp.DEVICE_READY)
            }
        }
    }

    /** Événements en attente, lus par interrogation (mode utilisé par les boîtiers Nikon). */
    suspend fun pollEvents(): List<NikonEvent> {
        requireOp(NikonOp.GET_EVENT)
        return decodeNikonEvents(client.call(NikonOp.GET_EVENT).data)
    }

    /**
     * Déclenchement. Préfère InitiateCaptureRecInMedia (enregistrement carte) puis repli sur
     * InitiateCapture standard. Paramètres de 0x9207 repris de libgphoto2 : à valider sur Z6 III.
     */
    suspend fun capture(autofocus: Boolean = true, onOpen: () -> Unit = {}, waitMs: Long = 10_000): CaptureTiming {
        val t0 = System.nanoTime()
        if (supports(NikonOp.INITIATE_CAPTURE_REC_IN_MEDIA)) {
            // libgphoto2 (ptp.h, ptp_nikon_capture2) : 0xFFFFFFFE = AF avant la vue, 0xFFFFFFFF = sans AF ; 0 = carte
            client.call(NikonOp.INITIATE_CAPTURE_REC_IN_MEDIA, if (autofocus) CAPTURE_AF else CAPTURE_NO_AF, 0)
        } else {
            requireOp(Op.INITIATE_CAPTURE)
            client.call(Op.INITIATE_CAPTURE, 0, 0)
        }
        val t1 = System.nanoTime()
        onOpen()
        waitReady(timeoutMs = waitMs)
        return CaptureTiming(commandMs = (t1 - t0) / 1_000_000, totalMs = (System.nanoTime() - t0) / 1_000_000)
    }

    /** Déplace le collimateur AF (coordonnées dans l'image de visée). Paramètres repris de libgphoto2. */
    suspend fun changeAfArea(x: Int, y: Int) {
        requireOp(NikonOp.CHANGE_AF_AREA)
        client.call(NikonOp.CHANGE_AF_AREA, x, y)
    }

    /** Lance l'autofocus ; false si le boîtier signale l'échec de mise au point. */
    /** Fin d'une mise au point lancée par [autofocus] (AfDriveCancel) ; rien si le boîtier ne l'a pas. */
    suspend fun afDriveCancel() {
        if (supports(NikonOp.AF_DRIVE_CANCEL)) client.call(NikonOp.AF_DRIVE_CANCEL)
    }

    suspend fun autofocus(): Boolean {
        requireOp(NikonOp.AF_DRIVE)
        client.call(NikonOp.AF_DRIVE)
        return try {
            waitReady()
            true
        } catch (e: PtpResponseException) {
            if (e.code == NikonResp.OUT_OF_FOCUS) false else throw e
        }
    }

    /**
     * Pose B : ouvre l'obturateur (réglé sur Bulb), attend [durationMs], puis le referme par
     * TerminateCapture (0x920C), selon libgphoto2. Hypothèse H14, à valider sur Z6 III.
     * [onOpen] : appelé dès l'obturateur ouvert (synchronisation du pinceau lumineux). [stop] : refermer avant le terme
     * (la photo est gardée) ; [onClosed] : obturateur refermé, avec la durée réelle (ms), avant l'écriture (et la
     * réduction du bruit). Rend la durée réelle (ms).
     */
    suspend fun bulb(durationMs: Long, stop: Deferred<Unit>? = null, onClosed: (Long) -> Unit = {}, onOpen: () -> Unit = {}): Long {
        requireOp(NikonOp.INITIATE_CAPTURE_REC_IN_MEDIA)
        requireOp(NikonOp.TERMINATE_CAPTURE)
        client.call(NikonOp.INITIATE_CAPTURE_REC_IN_MEDIA, CAPTURE_NO_AF, 0)
        val t0 = System.nanoTime()
        var ms = durationMs
        onOpen()
        try {
            if (stop == null) delay(durationMs) else withTimeoutOrNull(durationMs) { stop.await() }
        } finally {
            // Interrompue (annulée, arrêtée) ou à terme : refermer, puis attendre l'écriture, pour que la suite (réglages) passe
            withContext(NonCancellable) {
                client.call(NikonOp.TERMINATE_CAPTURE, 0, 0)
                ms = (System.nanoTime() - t0) / 1_000_000
                onClosed(ms)
                // Réduction du bruit des poses longues : le boîtier refait une pose noire aussi longue
                waitReady(timeoutMs = durationMs + 60_000)
            }
        }
        return ms
    }

    /** Vidéo : enregistrement sur carte (0x920A) ; la visée doit être active sur les boîtiers Nikon. */
    suspend fun startMovie() {
        requireOp(NikonOp.START_MOVIE_REC_IN_CARD)
        client.call(NikonOp.START_MOVIE_REC_IN_CARD)
    }

    suspend fun stopMovie() {
        requireOp(NikonOp.END_MOVIE_REC)
        client.call(NikonOp.END_MOVIE_REC)
        waitReady(timeoutMs = 30_000)
    }

    /**
     * Mise au point manuelle motorisée (0x9204) : [direction] 1 = vers le proche, 2 = vers l'infini,
     * [steps] pas moteur (libgphoto2). Renvoie false si la butée est atteinte (0xA00C).
     * La visée doit être active. Hypothèse H18, à valider sur Z6 III.
     */
    suspend fun mfDrive(direction: Int, steps: Int): Boolean {
        requireOp(NikonOp.MF_DRIVE)
        val r = client.transaction(NikonOp.MF_DRIVE, listOf(direction, steps))
        if (r.code == NikonResp.MF_DRIVE_STEP_END) return false
        if (!r.isOk) throw PtpResponseException(r.code, NikonOp.MF_DRIVE)
        return try {
            waitReady(); true
        } catch (e: PtpResponseException) {
            if (e.code == NikonResp.MF_DRIVE_STEP_END) false else throw e
        }
    }

    suspend fun storageIds(): List<Int> = decodeU32Array(client.call(Op.GET_STORAGE_IDS).data)

    /** Espace d'une carte (GetStorageInfo standard) : capacité, octets et vues restants. */
    suspend fun storageInfo(id: Int): StorageSpace = PtpReader(client.call(Op.GET_STORAGE_INFO, id).data).run {
        u16(); u16(); u16()                         // type, système de fichiers, accès
        val max = u64(); val free = u64(); val images = u32Unsigned()
        val description = runCatching { string() }.getOrDefault("")
        val label = runCatching { string() }.getOrDefault("")
        StorageSpace(id, label.ifBlank { description }, max, free, if (images == 0xFFFF_FFFFL) -1 else images)
    }

    /** Tous les objets d'un stockage (dossiers compris). */
    suspend fun objectHandles(storageId: Int): List<Int> = decodeU32Array(client.call(Op.GET_OBJECT_HANDLES, storageId, 0, 0).data)

    suspend fun objectInfo(handle: Int): ObjectInfo = ObjectInfo.decode(client.call(Op.GET_OBJECT_INFO, handle).data)

    suspend fun thumbnail(handle: Int): ByteArray = client.call(Op.GET_THUMB, handle).data

    /** Aperçu JPEG grand format (GetLargeThumb Nikon, RAW compris) ; à défaut, la vignette standard. */
    suspend fun largeThumbnail(handle: Int): ByteArray =
        if (!supports(NikonOp.GET_LARGE_THUMB)) thumbnail(handle)
        else try { client.call(NikonOp.GET_LARGE_THUMB, handle).data.takeIf { it.isNotEmpty() } ?: thumbnail(handle) }
        catch (_: dev.zremote.ptpip.PtpResponseException) { thumbnail(handle) }

    /** Les [length] premiers octets d'un fichier (GetPartialObject), pour en lire l'EXIF ; null si le boîtier ne sait pas. */
    suspend fun head(handle: Int, length: Int): ByteArray? =
        if (!supports(Op.GET_PARTIAL_OBJECT) || length <= 0) null else client.call(Op.GET_PARTIAL_OBJECT, handle, 0, length).data

    /** Supprime un fichier de la carte (DeleteObject standard, format 0 = tout format). */
    suspend fun deleteObject(handle: Int) {
        requireOp(Op.DELETE_OBJECT)
        client.call(Op.DELETE_OBJECT, handle, 0)
    }

    /**
     * Télécharge un objet par blocs (GetPartialObject) pour suivre la progression et reprendre
     * après une coupure ; repli sur GetObject en un seul transfert.
     */
    suspend fun download(handle: Int, size: Long, out: java.io.OutputStream, offset: Long = 0, chunk: Int = 1 shl 20, progress: (Long) -> Unit = {}) {
        if (!supports(Op.GET_PARTIAL_OBJECT) || size > 0xFFFF_FFFFL) {
            out.write(client.call(Op.GET_OBJECT, handle).data); progress(size); return
        }
        var pos = offset
        while (pos < size) {
            val n = minOf(chunk.toLong(), size - pos).toInt()
            val data = client.call(Op.GET_PARTIAL_OBJECT, handle, pos.toInt(), n).data
            if (data.isEmpty()) throw java.io.IOException(Tr.t("ptp.empty_block", pos))
            out.write(data)
            pos += data.size
            progress(pos)
        }
    }

    suspend fun startLiveView() {
        requireOp(NikonOp.START_LIVE_VIEW)
        client.call(NikonOp.START_LIVE_VIEW)
        waitReady()
    }

    suspend fun stopLiveView() {
        if (supports(NikonOp.END_LIVE_VIEW)) client.transaction(NikonOp.END_LIVE_VIEW)
    }

    /** Image de visée : en-tête Nikon (taille variable selon le modèle) suivi d'un JPEG. */
    suspend fun liveViewFrame(): LiveViewFrame {
        requireOp(NikonOp.GET_LIVE_VIEW_IMG)
        return LiveViewFrame.parse(client.call(NikonOp.GET_LIVE_VIEW_IMG).data)
    }
}

/** Durées d'un déclenchement : réponse à la commande, puis boîtier de nouveau prêt. */
data class CaptureTiming(val commandMs: Long, val totalMs: Long)

/** Le boîtier est resté occupé plus de [timeoutMs] ms (vue pas encore enregistrée, pose plus longue que prévu). */
class CameraBusyTimeout(val timeoutMs: Long) : java.io.IOException(Tr.t("err.busy_timeout", (timeoutMs + 999) / 1000))

/**
 * Attente de fin de vue pour une pose de [exposureS] secondes (null : inconnue ou pose B) : la pose, autant pour la
 * réduction du bruit des poses longues, plus une marge pour l'enregistrement sur carte.
 */
fun captureWaitMs(exposureS: Double?): Long =
    if (exposureS == null || exposureS <= 0) 10_000 else (exposureS * 2_000).toLong() + 15_000

class LiveViewFrame(val header: ByteArray, val jpeg: ByteArray) {
    /** Largeur et hauteur du JPEG, ou null si illisibles. */
    val size: Pair<Int, Int>? by lazy { JpegInfo.size(jpeg) }

    /** Repère du boîtier (image entière, zone affichée) lu dans l'en-tête (hypothèse H28), null si illisible. */
    val space: LvSpace? by lazy { LvSpace.parse(header) }

    /** Zone AF du boîtier lue dans l'en-tête (hypothèse H24), null si absente ou incohérente. */
    val af: AfFrame? by lazy { AfFrame.parse(header) }

    companion object {
        /** Repère le début JPEG (FF D8 FF) plutôt que de supposer une taille d'en-tête fixe. */
        fun parse(data: ByteArray): LiveViewFrame {
            val soi = findJpegStart(data)
            require(soi >= 0) { Tr.t("ptp.no_jpeg", data.size) }
            return LiveViewFrame(data.copyOfRange(0, soi), data.copyOfRange(soi, data.size))
        }

        fun findJpegStart(data: ByteArray): Int {
            for (i in 0..data.size - 3) {
                if (data[i] == 0xFF.toByte() && data[i + 1] == 0xD8.toByte() && data[i + 2] == 0xFF.toByte()) return i
            }
            return -1
        }
    }
}

/** Premier paramètre d'InitiateCaptureRecInMedia (0x9207). */
internal const val CAPTURE_AF = 0xFFFFFFFE.toInt()
internal const val CAPTURE_NO_AF = -1
