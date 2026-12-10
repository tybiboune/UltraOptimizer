package dev.zremote.sony

import dev.zremote.ptp.BridgeOp
import dev.zremote.ptp.DataType
import dev.zremote.ptp.DeviceInfo
import dev.zremote.ptp.DevicePropDesc
import dev.zremote.ptp.Evt
import dev.zremote.ptp.NikonOp
import dev.zremote.ptp.NikonProp
import dev.zremote.ptp.NikonResp
import dev.zremote.ptp.ObjectFormat
import dev.zremote.ptp.ObjectInfo
import dev.zremote.ptp.Op
import dev.zremote.ptp.Prop
import dev.zremote.ptp.PropForm
import dev.zremote.ptp.PtpValue
import dev.zremote.ptp.Resp
import dev.zremote.ptp.decodeValue
import dev.zremote.ptp.encodeU32Array
import dev.zremote.ptp.encodeValue
import dev.zremote.ptp.PtpWriter
import dev.zremote.ptpip.ConnectionState
import dev.zremote.ptpip.PtpEvent
import dev.zremote.ptpip.PtpIpException
import dev.zremote.ptpip.PtpResponse
import dev.zremote.ptpip.PtpTransport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * Appareil Sony présenté comme un boîtier PTP : toute l'interface de pilotage (visée plein écran, lecture et réglettes de
 * l'exposition, menu rapide, séries, galerie) sert telle quelle. Chaque opération PTP est traduite en appels de la
 * Camera Remote API ; seuls les réglages, opérations et événements que l'appareil sait rendre sont annoncés.
 *
 *  - Réglages : mode, ouverture, vitesse, ISO (et ISO auto), correction, balance des blancs, mise au point, flash,
 *    cadence, batterie — codés comme ceux d'un boîtier Nikon ; modifiables si l'appareil offre la méthode d'écriture ;
 *  - déclenchement : actTakePicture, puis l'aperçu (postview) devient un fichier de la « carte » (vignette, galerie) ;
 *  - visée : le flux JPEG de l'appareil, une image par GetLiveViewImg ;
 *  - zoom optique : opération [BridgeOp.ZOOM] (1 : téléobjectif, 0 : grand-angle) ;
 *  - événements : getEvent interrogé chaque seconde, changements traduits en DevicePropChanged.
 *
 * [fetch] télécharge une URL de l'appareil (aperçu) sur son réseau ; [frames] lit le flux de visée.
 */
class SonyPtpBridge(
    private val camera: SonyCamera,
    private val fetch: suspend (String) -> ByteArray,
    private val frames: (String) -> Flow<ByteArray> = { camera.liveview(it) },
    private val model: String = "Sony",
    private val pollMs: Long = 1_000,
    /** Aperçus gardés en mémoire (les plus anciens sont retirés de la « carte »). */
    private val keep: Int = 60,
) : PtpTransport {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    override val state: StateFlow<ConnectionState> = _state.asStateFlow()
    private val _events = MutableSharedFlow<PtpEvent>(extraBufferCapacity = 256)
    override val events: SharedFlow<PtpEvent> = _events.asSharedFlow()

    private class Shot(val info: ObjectInfo, val data: ByteArray)
    private val shots = linkedMapOf<Int, Shot>()
    private var nextHandle = 0x10001
    private var fileNo = 1
    @Volatile private var busy = false
    private val lock = Mutex()

    @Volatile private var live: Job? = null
    @Volatile private var frame: ByteArray? = null
    @Volatile private var frameNo = 0L
    @Volatile private var servedNo = 0L
    private val frameFlow = MutableStateFlow(0L)

    /** Codes attribués aux valeurs sans équivalent PTP (balance des blancs « Fluorescent… », modes « Superior Auto »…). */
    private val extra = HashMap<Int, MutableMap<String, Long>>()
    /** Dernière ISO chiffrée : valeur montrée en ISO auto, rétablie quand on le coupe. */
    @Volatile private var lastIso: String? = null
    private var previous: Map<Int, DevicePropDesc> = emptyMap()

    override suspend fun connect() {
        _state.value = ConnectionState.Connecting
        try { camera.connect() } catch (e: SonyException) { _state.value = ConnectionState.Failed(e); throw PtpIpException(e.message ?: "Sony", e) }
        previous = props()
        _state.value = ConnectionState.Connected(1, model)
        scope.launch { poll() }
    }

    /** getEvent régulier : changements faits sur l'appareil → DevicePropChanged ; liaison perdue → échec. */
    private suspend fun poll() {
        var lost = 0
        while (scope.isActive) {
            delay(pollMs)
            try { camera.refresh(); lost = 0; publishChanges() }
            catch (e: CancellationException) { throw e }
            catch (e: SonyException) {
                if (e.code == -1 && ++lost >= 3) { _state.value = ConnectionState.Failed(PtpIpException(e.message ?: "Sony", e)); return }
            }
        }
    }

    private fun publishChanges() {
        val now = props()
        val changed = now.filter { (c, d) -> previous[c] != d }.keys + previous.keys.filter { it !in now }
        previous = now
        changed.forEach { _events.tryEmit(PtpEvent(Evt.DEVICE_PROP_CHANGED, 0, listOf(it))) }
    }

    override fun close() {
        live?.cancel(); live = null
        scope.cancel()
        if (_state.value is ConnectionState.Connected) _state.value = ConnectionState.Disconnected
    }

    override suspend fun transaction(code: Int, params: List<Int>, dataOut: ByteArray?): PtpResponse = try {
        answer(code, params, dataOut)
    } catch (e: CancellationException) { throw e } catch (e: SonyException) {
        if (e.code == -1) throw PtpIpException(e.message ?: "Sony", e)
        PtpResponse(when (e.code) { 3 -> Resp.INVALID_DEVICE_PROP_VALUE; 12, 40401 -> Resp.ACCESS_DENIED; 1 -> Resp.DEVICE_BUSY; else -> Resp.GENERAL_ERROR }, emptyList(), ByteArray(0))
    }

    private fun ok(data: ByteArray = ByteArray(0), params: List<Int> = emptyList()) = PtpResponse(Resp.OK, params, data)
    private fun no(code: Int) = PtpResponse(code, emptyList(), ByteArray(0))

    private suspend fun answer(code: Int, p: List<Int>, dataOut: ByteArray?): PtpResponse = when (code) {
        Op.OPEN_SESSION, Op.CLOSE_SESSION -> ok()
        Op.GET_DEVICE_INFO -> ok(deviceInfo().encode())
        Op.GET_DEVICE_PROP_DESC -> props()[p.firstOrNull()]?.let { ok(it.encode()) } ?: no(Resp.DEVICE_PROP_NOT_SUPPORTED)
        Op.GET_DEVICE_PROP_VALUE -> props()[p.firstOrNull()]?.let { ok(encodeValue(it.dataType, it.current)) } ?: no(Resp.DEVICE_PROP_NOT_SUPPORTED)
        Op.SET_DEVICE_PROP_VALUE -> setProp(p.firstOrNull(), dataOut)
        NikonOp.DEVICE_READY -> if (busy) no(Resp.DEVICE_BUSY) else ok()
        Op.INITIATE_CAPTURE, NikonOp.INITIATE_CAPTURE_REC_IN_MEDIA -> capture()
        NikonOp.START_LIVE_VIEW -> { startLive(); ok() }
        NikonOp.END_LIVE_VIEW -> { stopLive(); ok() }
        NikonOp.GET_LIVE_VIEW_IMG -> liveFrame()
        BridgeOp.ZOOM -> { camera.zoom(if (p.firstOrNull() == 1) "in" else "out", "1shot"); ok() }
        Op.GET_STORAGE_IDS -> ok(encodeU32Array(listOf(STORAGE)))
        Op.GET_STORAGE_INFO -> if (p.firstOrNull() != STORAGE) no(Resp.INVALID_PARAMETER) else ok(storageInfo())
        Op.GET_OBJECT_HANDLES -> ok(encodeU32Array(lock.withLock { shots.keys.toList() }))
        Op.GET_OBJECT_INFO -> shot(p)?.let { ok(it.info.encode()) } ?: no(Resp.INVALID_OBJECT_HANDLE)
        Op.GET_THUMB, Op.GET_OBJECT -> shot(p)?.let { ok(it.data) } ?: no(Resp.INVALID_OBJECT_HANDLE)
        Op.GET_PARTIAL_OBJECT -> shot(p)?.let { s ->
            val off = p.getOrElse(1) { 0 }; val len = p.getOrElse(2) { 0 }
            if (off < 0 || off > s.data.size || len <= 0) no(Resp.INVALID_PARAMETER)
            else s.data.copyOfRange(off, minOf(s.data.size, off + len)).let { ok(it, listOf(it.size)) }
        } ?: no(Resp.INVALID_OBJECT_HANDLE)
        Op.DELETE_OBJECT -> {
            val h = p.firstOrNull()
            if (lock.withLock { shots.remove(h) } == null) no(Resp.INVALID_OBJECT_HANDLE)
            else { _events.tryEmit(PtpEvent(Evt.OBJECT_REMOVED, 0, listOf(h!!))); ok() }
        }
        else -> no(Resp.OPERATION_NOT_SUPPORTED)
    }

    private suspend fun shot(p: List<Int>) = lock.withLock { shots[p.firstOrNull()] }

    fun deviceInfo(): DeviceInfo {
        val s = camera.state.value
        val ops = buildList {
            addAll(listOf(Op.GET_DEVICE_INFO, Op.OPEN_SESSION, Op.CLOSE_SESSION, Op.GET_DEVICE_PROP_DESC, Op.GET_DEVICE_PROP_VALUE,
                Op.SET_DEVICE_PROP_VALUE, NikonOp.DEVICE_READY, Op.GET_STORAGE_IDS, Op.GET_STORAGE_INFO, Op.GET_OBJECT_HANDLES,
                Op.GET_OBJECT_INFO, Op.GET_THUMB, Op.GET_OBJECT, Op.GET_PARTIAL_OBJECT, Op.DELETE_OBJECT))
            if (s.can("actTakePicture")) add(Op.INITIATE_CAPTURE)
            // La visée est annoncée d'emblée : l'appareil ne propose startLiveview qu'après quelques secondes
            addAll(listOf(NikonOp.START_LIVE_VIEW, NikonOp.END_LIVE_VIEW, NikonOp.GET_LIVE_VIEW_IMG))
            if (s.can("actZoom")) add(BridgeOp.ZOOM)
        }
        return DeviceInfo(
            standardVersion = 100, vendorExtensionId = SONY_VENDOR, vendorExtensionVersion = 100, vendorExtensionDesc = "Sony Camera Remote API",
            functionalMode = 0, operationsSupported = ops,
            eventsSupported = listOf(Evt.OBJECT_ADDED, Evt.OBJECT_REMOVED, Evt.DEVICE_PROP_CHANGED, Evt.CAPTURE_COMPLETE),
            devicePropertiesSupported = props().keys.toList(), captureFormats = listOf(ObjectFormat.JPEG), imageFormats = listOf(ObjectFormat.JPEG),
            manufacturer = "Sony", model = model, deviceVersion = listOf(camera.appName, camera.appVersion).filter { it.isNotEmpty() }.joinToString(" "),
            serialNumber = "",
        )
    }

    // --- Réglages ---

    /** Réglages de l'appareil, codés comme ceux d'un boîtier Nikon. */
    fun props(): Map<Int, DevicePropDesc> {
        val s = camera.state.value
        val out = linkedMapOf<Int, DevicePropDesc>()
        fun add(code: Int, type: Int, writable: Boolean, current: Long?, values: List<Long>) {
            if (current == null) return
            val vs = values.ifEmpty { listOf(current) }.distinct()
            out[code] = DevicePropDesc(code, type, writable, PtpValue.Num(current), PtpValue.Num(current), PropForm.Enumeration(vs.map { PtpValue.Num(it) }))
        }
        fun enumProp(code: Int, key: String, setter: String, table: Map<String, Long>) {
            val p = s.param(key) ?: return
            // Valeurs permises sans équivalent (pas de libellé dans l'interface) écartées ; la valeur en cours reste montrée
            val cur = named(code, table, p.current)
            add(code, DataType.UINT16, s.can(setter), cur, p.candidates.map { named(code, table, it) }.filter { it < EXTRA || it == cur })
        }
        enumProp(Prop.EXPOSURE_PROGRAM_MODE, "exposureMode", "setExposureMode", PROGRAMS)
        s.param("fNumber")?.let { p -> add(Prop.F_NUMBER, DataType.UINT16, s.can("setFNumber"), fNumber(p.current), p.candidates.mapNotNull(::fNumber)) }
        s.param("shutter")?.let { p -> add(NikonProp.SHUTTER_SPEED, DataType.UINT32, s.can("setShutterSpeed"), shutter(p.current), p.candidates.mapNotNull(::shutter)) }
        s.param("iso")?.let { p ->
            val auto = p.current.equals("AUTO", true)
            if (!auto) p.current.toLongOrNull()?.let { lastIso = p.current }
            val numbers = p.candidates.mapNotNull { it.toLongOrNull() }
            val shown = (if (auto) lastIso else p.current)?.toLongOrNull() ?: numbers.firstOrNull()
            add(Prop.EXPOSURE_INDEX, DataType.UINT16, s.can("setIsoSpeedRate"), shown, numbers)
            if (auto || p.candidates.any { it.equals("AUTO", true) })
                add(NikonProp.ISO_AUTO, DataType.UINT8, s.can("setIsoSpeedRate"), if (auto) 1 else 0, listOf(0, 1))
        }
        s.param(SonyParams.EV)?.let { p ->
            add(Prop.EXPOSURE_BIAS_COMPENSATION, DataType.INT16, s.can("setExposureCompensation"), p.current.toIntOrNull()?.let(::ev),
                p.candidates.mapNotNull { it.toIntOrNull()?.let(::ev) })
        }
        enumProp(Prop.WHITE_BALANCE, SonyParams.WB, "setWhiteBalance", WB)
        enumProp(Prop.FOCUS_MODE, "focusMode", "setFocusMode", FOCUS)
        enumProp(Prop.FLASH_MODE, "flashMode", "setFlashMode", FLASH)
        enumProp(Prop.STILL_CAPTURE_MODE, "contShootingMode", "setContShootingMode", DRIVE)
        s.batteryPercent?.let { b ->
            out[Prop.BATTERY_LEVEL] = DevicePropDesc(Prop.BATTERY_LEVEL, DataType.UINT8, false, PtpValue.Num(b.toLong()), PtpValue.Num(b.toLong()),
                PropForm.Range(PtpValue.Num(0), PtpValue.Num(100), PtpValue.Num(1)))
        }
        return out
    }

    /**
     * Code PTP d'une valeur nommée ; sans équivalent, un code propre au pont (0x9000 et suivants), stable pendant la
     * session. Variantes (« Fluorescent: … ») : la première vue prend le code standard, les autres un code propre.
     */
    private fun named(code: Int, table: Map<String, Long>, name: String): Long {
        table[name]?.let { return it }
        synchronized(extra) {
            val m = extra.getOrPut(code) { linkedMapOf() }
            m[name]?.let { return it }
            val wild = table.entries.firstOrNull { it.key.endsWith("*") && name.startsWith(it.key.dropLast(1)) }?.value
            val v = if (wild != null && wild !in m.values) wild else EXTRA + m.values.count { it >= EXTRA }
            m[name] = v
            return v
        }
    }

    private fun nameOf(code: Int, table: Map<String, Long>, key: String, v: Long): String? {
        val p = camera.state.value.param(key) ?: return null
        return (p.candidates + p.current).firstOrNull { named(code, table, it) == v }
    }

    private suspend fun setProp(code: Int?, data: ByteArray?): PtpResponse {
        val d = props()[code] ?: return no(Resp.DEVICE_PROP_NOT_SUPPORTED)
        if (!d.writable) return no(Resp.ACCESS_DENIED)
        val v = (runCatching { decodeValue(d.dataType, data ?: ByteArray(0)) }.getOrNull() as? PtpValue.Num)?.value
            ?: return no(Resp.INVALID_DEVICE_PROP_FORMAT)
        val s = camera.state.value
        fun pick(key: String, conv: (String) -> Long?) = s.param(key)?.let { p -> (p.candidates + p.current).firstOrNull { conv(it) == v } }
        when (code) {
            Prop.EXPOSURE_PROGRAM_MODE -> camera.set("exposureMode", nameOf(code, PROGRAMS, "exposureMode", v) ?: return bad())
            Prop.F_NUMBER -> camera.set("fNumber", pick("fNumber", ::fNumber) ?: return bad())
            NikonProp.SHUTTER_SPEED -> camera.set("shutter", pick("shutter", ::shutter) ?: return bad())
            Prop.EXPOSURE_INDEX -> camera.set("iso", pick("iso") { it.toLongOrNull() } ?: return bad())
            NikonProp.ISO_AUTO -> camera.set("iso", if (v == 1L) "AUTO" else lastIso ?: s.param("iso")?.candidates?.firstOrNull { it.toLongOrNull() != null } ?: return bad())
            Prop.EXPOSURE_BIAS_COMPENSATION -> camera.setExposureCompensation(pick(SonyParams.EV) { it.toIntOrNull()?.let(::ev) }?.toInt() ?: return bad())
            Prop.WHITE_BALANCE -> camera.setWhiteBalance(nameOf(code, WB, SonyParams.WB, v) ?: return bad())
            Prop.FOCUS_MODE -> camera.set("focusMode", nameOf(code, FOCUS, "focusMode", v) ?: return bad())
            Prop.FLASH_MODE -> camera.set("flashMode", nameOf(code, FLASH, "flashMode", v) ?: return bad())
            Prop.STILL_CAPTURE_MODE -> camera.set("contShootingMode", nameOf(code, DRIVE, "contShootingMode", v) ?: return bad())
            else -> return no(Resp.ACCESS_DENIED)
        }
        publishChanges()
        return ok()
    }

    private fun bad() = no(Resp.INVALID_DEVICE_PROP_VALUE)

    // --- Déclenchement et fichiers ---

    private suspend fun capture(): PtpResponse {
        if (busy) return no(Resp.DEVICE_BUSY)
        busy = true
        val urls = try { camera.takePicture() } catch (t: Throwable) { busy = false; throw t }
        // L'aperçu est rapatrié avant de rendre la main (DeviceReady occupé d'ici là) : la vue existe quand on l'annonce
        scope.launch {
            try {
                urls.firstOrNull()?.let { url ->
                    val jpeg = runCatching { fetch(url) }.getOrNull()
                    if (jpeg != null && jpeg.isNotEmpty()) addShot(jpeg)
                }
            } finally {
                busy = false
                _events.tryEmit(PtpEvent(Evt.CAPTURE_COMPLETE, 0, emptyList()))
            }
        }
        return ok()
    }

    private suspend fun addShot(jpeg: ByteArray) {
        val (w, h) = jpegSize(jpeg) ?: (0 to 0)
        val removed = mutableListOf<Int>()
        val handle = lock.withLock {
            val hnd = nextHandle++
            val date = SimpleDateFormat("yyyyMMdd'T'HHmmss", Locale.ROOT).format(Date())
            shots[hnd] = Shot(ObjectInfo(storageId = STORAGE, format = ObjectFormat.JPEG, compressedSize = jpeg.size.toLong(),
                thumbFormat = ObjectFormat.JPEG, thumbSize = jpeg.size.toLong(), thumbWidth = w, thumbHeight = h, imageWidth = w, imageHeight = h,
                bitDepth = 24, filename = "DSC%05d.JPG".format(fileNo++), captureDate = date, modificationDate = date), jpeg)
            while (shots.size > keep) shots.keys.first().let { shots.remove(it); removed += it }
            hnd
        }
        removed.forEach { _events.tryEmit(PtpEvent(Evt.OBJECT_REMOVED, 0, listOf(it))) }
        _events.tryEmit(PtpEvent(Evt.OBJECT_ADDED, 0, listOf(handle)))
    }

    /**
     * Carte de l'appareil vue par l'interface : vues restantes selon l'appareil (getEvent), place estimée à 10 Mo la vue
     * (JPEG 20 Mpx). Inconnues : capacité nulle, l'interface la dit inconnue au lieu de bloquer une série.
     */
    private fun storageInfo(): ByteArray {
        val left = camera.state.value.recordable
        val bytes = (left ?: 0).toLong() * SHOT_BYTES
        return PtpWriter().u16(4).u16(2).u16(0).u64(bytes).u64(bytes).u32(left ?: -1).string(camera.state.value.storage.ifEmpty { "Memory Card" })
            .string(model).toByteArray()
    }

    // --- Visée ---

    private fun startLive() {
        if (live?.isActive == true) return
        live = scope.launch {
            while (isActive) {
                try {
                    if (!camera.awaitApi("startLiveview")) continue
                    frames(camera.startLiveview()).collect { j -> frame = j; frameNo++; frameFlow.value = frameNo }
                } catch (e: CancellationException) { throw e } catch (_: Throwable) { }
                delay(1_000)
            }
        }
    }

    private suspend fun stopLive() {
        live?.cancel(); live = null; frame = null
        runCatching { camera.stopLiveview() }
    }

    /** Image suivante du flux (attend une image plus récente que la dernière rendue, au plus 3 s). */
    private suspend fun liveFrame(): PtpResponse {
        if (live?.isActive != true) return no(NikonResp.NOT_LIVE_VIEW)
        val seen = servedNo
        withTimeoutOrNull(3_000) { frameFlow.first { it > seen } } ?: return no(Resp.DEVICE_BUSY)
        val f = frame ?: return no(Resp.DEVICE_BUSY)
        servedNo = frameNo
        return ok(f)
    }

    companion object {
        const val STORAGE = 0x00010001
        /** Identifiant d'extension Sony (PTP) annoncé dans DeviceInfo. */
        const val SONY_VENDOR = 0x11
        /** Premier code attribué aux valeurs sans équivalent PTP. */
        const val EXTRA = 0x9000L
        /** Taille estimée d'une vue sur la carte (JPEG 20 Mpx). */
        const val SHOT_BYTES = 10L shl 20

        /** Modes d'exposition : codes PTP (M, P, A, S) ; automatismes en codes Nikon « Auto ». */
        val PROGRAMS = mapOf("Manual" to 1L, "Program Auto" to 2L, "Aperture" to 3L, "Shutter" to 4L, "Intelligent Auto" to 0x8010L)
        /** Balance des blancs (codes PTP et Nikon) ; une seule variante fluorescente prend le code standard. */
        val WB = mapOf("Auto WB" to 2L, "Daylight" to 4L, "Fluorescent*" to 5L, "Incandescent" to 6L, "Flash" to 7L, "Cloudy" to 0x8010L,
            "Shade" to 0x8011L, "Color Temperature" to 0x8012L, "Custom" to 0x8013L)
        val FOCUS = mapOf("MF" to 1L, "AF-S" to 0x8010L, "AF-C" to 0x8011L, "AF-A" to 0x8012L)
        val FLASH = mapOf("auto" to 1L, "off" to 2L, "on" to 3L, "wireless" to 6L, "slowSync" to 0x8011L, "rearSync" to 0x8012L)
        val DRIVE = mapOf("Single" to 1L, "Spd Priority Cont." to 2L, "Continuous" to 0x8010L)

        /** « 2.8 » → 280. */
        fun fNumber(s: String): Long? = s.toDoubleOrNull()?.let { (it * 100).roundToLong() }

        /** Vitesse Sony (« 1/250 », « 2.5" », « BULB ») → code Nikon 32 bits (numérateur << 16 | dénominateur). */
        fun shutter(s: String): Long? {
            val t = s.trim()
            if (t.equals("BULB", true)) return 0xFFFF_FFFFL
            if (t.startsWith("1/")) return t.removePrefix("1/").toLongOrNull()?.takeIf { it in 1..0xFFFF }?.let { (1L shl 16) or it }
            val sec = t.removeSuffix("\"").toDoubleOrNull() ?: return null
            val den = if (sec == sec.roundToLong().toDouble()) 1L else 10L
            return ((sec * den).roundToLong() shl 16) or den
        }

        /** Index de correction (pas de 1/3 IL) → millièmes d'IL, comme un boîtier Nikon. */
        fun ev(index: Int): Long = (index * 1000 / 3.0).roundToInt().toLong()

        /** Largeur et hauteur d'un JPEG (premier segment SOF). */
        fun jpegSize(b: ByteArray): Pair<Int, Int>? {
            var i = 2
            while (i + 9 < b.size) {
                if (b[i] != 0xFF.toByte()) return null
                val m = b[i + 1].toInt() and 0xFF
                val len = ((b[i + 2].toInt() and 0xFF) shl 8) or (b[i + 3].toInt() and 0xFF)
                if (m in 0xC0..0xCF && m != 0xC4 && m != 0xC8 && m != 0xCC)
                    return (((b[i + 7].toInt() and 0xFF) shl 8) or (b[i + 8].toInt() and 0xFF)) to (((b[i + 5].toInt() and 0xFF) shl 8) or (b[i + 6].toInt() and 0xFF))
                i += 2 + len
            }
            return null
        }
    }
}
