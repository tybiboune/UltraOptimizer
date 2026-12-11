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
 *  - événements : getEvent interrogé chaque seconde, changements traduits en DevicePropChanged ;
 *  - modes simulés (appareil en M, [meter] fourni) : P, A, S, Auto et programmes sujets ; la visée sert de cellule et
 *    le pont choisit ouverture, vitesse et ISO ([SonyExposure]) ; correction et ISO auto sont tenus par le pont.
 *
 * [fetch] télécharge une URL de l'appareil (aperçu) sur son réseau ; [frames] lit le flux de visée ; [meter] rend la
 * grille de luminances d'une image de visée ; [onMode] mémorise le mode simulé choisi ; [note] journal de connexion.
 */
class SonyPtpBridge(
    private val camera: SonyCamera,
    private val fetch: suspend (String) -> ByteArray,
    private val frames: (String) -> Flow<ByteArray> = { camera.liveview(it) },
    private val model: String = "Sony",
    private val pollMs: Long = 1_000,
    /** Aperçus gardés en mémoire (les plus anciens sont retirés de la « carte »). */
    private val keep: Int = 60,
    private val meter: ((ByteArray) -> FloatArray?)? = null,
    initialMode: Long = SonyExposure.M,
    private val onMode: (Long) -> Unit = {},
    private val note: (String) -> Unit = {},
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

    // --- Modes simulés ---
    /** Mode simulé (codes [SonyExposure]) ; M : l'appareil est piloté tel quel. */
    @Volatile var simMode: Long = initialMode.takeIf { it in SonyExposure.MODES } ?: SonyExposure.M; private set
    /** Correction simulée (index 1/3 IL) et ISO auto simulé, valables hors M. */
    @Volatile private var comp = 0
    @Volatile private var autoIso = true
    /** La visée est demandée par l'interface (sinon gardée pour la seule mesure). */
    @Volatile private var appLive = false
    @Volatile private var meterLive = false
    private val exposeLock = Mutex()
    /** Changement de mode ou de réglage : nouvelle exposition calculée même dans la tolérance. */
    private val kick = MutableStateFlow(0)
    /** Exposition stable (mesure dans la tolérance ou butée) : le déclenchement n'attend plus. */
    private val settled = MutableStateFlow(true)
    @Volatile private var settleFrame = 0L
    @Volatile private var settleAt = 0L
    @Volatile private var lastFrameAt = 0L
    /** Dernier écart mesuré (IL, positif : trop clair). */
    @Volatile var lastOffset: Double? = null; private set
    /** Contrôle de la visée : décalage attendu après une correction, écart d'avant, corrections restées sans effet. */
    private var expected: Double? = null
    private var offsetBefore = 0.0
    private var strikes = 0
    /** La visée ne suit pas les réglages (« Effet des réglages » coupé) : plus de correction. */
    @Volatile var blind = false; private set
    /** Une correction s'est vue dans la visée : la mesure est fiable pour la session. */
    @Volatile private var verified = false
    @Volatile private var lastSimOn: Boolean? = null

    // --- Mise au point, vidéo, balance K ---
    /** Demi-appui tenu (AfDrive) et attente de son verdict ; point non trouvé : rendu une fois par DeviceReady. */
    @Volatile private var halfHeld = false
    @Volatile private var afJob: Job? = null
    @Volatile private var afFailed = false
    /** Appareil passé en mode vidéo pour l'enregistrement : remis en photo à la fin. */
    @Volatile private var movieSwitched = false
    /** Température choisie (K) quand la balance n'est pas en « Color Temperature » : appliquée en y passant. */
    @Volatile private var kelvin: Int? = null

    override suspend fun connect() {
        _state.value = ConnectionState.Connecting
        try { camera.connect() } catch (e: SonyException) { _state.value = ConnectionState.Failed(e); throw PtpIpException(e.message ?: "Sony", e) }
        previous = props()
        _state.value = ConnectionState.Connected(1, model)
        noteSim()
        scope.launch { poll() }
        if (meter != null) scope.launch { expose() }
    }

    /** getEvent régulier : changements faits sur l'appareil → DevicePropChanged ; liaison perdue → échec. */
    private suspend fun poll() {
        var lost = 0
        while (scope.isActive) {
            delay(pollMs)
            try { camera.refresh(); lost = 0; noteSim(); publishChanges() }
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
        NikonOp.DEVICE_READY -> when {
            busy || afJob?.isActive == true -> no(Resp.DEVICE_BUSY)
            afFailed -> { afFailed = false; no(NikonResp.OUT_OF_FOCUS) }
            else -> ok()
        }
        NikonOp.AF_DRIVE -> { autofocus(); ok() }
        NikonOp.AF_DRIVE_CANCEL -> { releaseHalf(); ok() }
        NikonOp.CHANGE_AF_AREA -> touchAf(p)
        NikonOp.START_MOVIE_REC_IN_CARD -> { startMovie(); ok() }
        NikonOp.END_MOVIE_REC -> { stopMovie(); ok() }
        Op.INITIATE_CAPTURE, NikonOp.INITIATE_CAPTURE_REC_IN_MEDIA -> capture()
        NikonOp.START_LIVE_VIEW -> { appLive = true; startLive(); ok() }
        NikonOp.END_LIVE_VIEW -> { appLive = false; if (!simActive()) stopLive(); ok() }
        NikonOp.GET_LIVE_VIEW_IMG -> liveFrame()
        BridgeOp.ZOOM -> { camera.zoom(if (p.firstOrNull() == 1) "in" else "out", "1shot"); ok() }
        Op.GET_STORAGE_IDS -> ok(encodeU32Array(if (camera.state.value.noCard && lock.withLock { shots.isEmpty() }) emptyList() else listOf(STORAGE)))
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
            if (s.can("actHalfPressShutter")) addAll(listOf(NikonOp.AF_DRIVE, NikonOp.AF_DRIVE_CANCEL))
            if (s.can("setTouchAFPosition")) add(NikonOp.CHANGE_AF_AREA)
            if (s.can("startMovieRec") || (s.can("setShootMode") && s.param("shootMode")?.candidates?.contains("movie") == true))
                addAll(listOf(NikonOp.START_MOVIE_REC_IN_CARD, NikonOp.END_MOVIE_REC))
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
        // Appareil en M : le mode présenté est celui que le pont simule
        val sim = simOn()
        val active = sim && simMode != SonyExposure.M
        if (sim) add(Prop.EXPOSURE_PROGRAM_MODE, DataType.UINT16, true, simMode, SonyExposure.MODES)
        else enumProp(Prop.EXPOSURE_PROGRAM_MODE, "exposureMode", "setExposureMode", PROGRAMS)
        // Hors M, ouverture (A) et vitesse (S) restent à la main ; le reste est calculé
        s.param("fNumber")?.let { p -> add(Prop.F_NUMBER, DataType.UINT16, s.can("setFNumber") && (!active || simMode == SonyExposure.A),
            fNumber(p.current), p.candidates.mapNotNull(::fNumber)) }
        s.param("shutter")?.let { p -> add(NikonProp.SHUTTER_SPEED, DataType.UINT32, s.can("setShutterSpeed") && (!active || simMode == SonyExposure.S),
            shutter(p.current), p.candidates.mapNotNull(::shutter)) }
        s.param("iso")?.let { p ->
            val auto = p.current.equals("AUTO", true)
            if (!auto) p.current.toLongOrNull()?.let { lastIso = p.current }
            val numbers = p.candidates.mapNotNull { it.toLongOrNull() }
            val shown = (if (auto) lastIso else p.current)?.toLongOrNull() ?: numbers.firstOrNull()
            add(Prop.EXPOSURE_INDEX, DataType.UINT16, s.can("setIsoSpeedRate") && !(active && autoIso), shown, numbers)
            if (active) add(NikonProp.ISO_AUTO, DataType.UINT8, s.can("setIsoSpeedRate"), if (autoIso) 1 else 0, listOf(0, 1))
            else if (auto || p.candidates.any { it.equals("AUTO", true) })
                add(NikonProp.ISO_AUTO, DataType.UINT8, s.can("setIsoSpeedRate"), if (auto) 1 else 0, listOf(0, 1))
        }
        if (active) add(Prop.EXPOSURE_BIAS_COMPENSATION, DataType.INT16, true, ev(comp), (-9..9).map(::ev))
        // Posemètre du mode M : écart mesuré dans la visée, en sixièmes d'IL (positif : trop clair), arrondi au tiers
        if (sim && !active) lastOffset?.let { o -> add(NikonProp.EXPOSURE_INDICATE, DataType.INT8, false, ((o * 3).roundToLong() * 2).coerceIn(-126, 126), emptyList()) }
        else s.param(SonyParams.EV)?.let { p ->
            add(Prop.EXPOSURE_BIAS_COMPENSATION, DataType.INT16, s.can("setExposureCompensation"), p.current.toIntOrNull()?.let(::ev),
                p.candidates.mapNotNull { it.toIntOrNull()?.let(::ev) })
        }
        enumProp(Prop.WHITE_BALANCE, SonyParams.WB, "setWhiteBalance", WB)
        // Balance « K » : température de l'appareil, ou celle choisie d'avance (appliquée en passant en « K »)
        s.param(SonyParams.WB)?.takeIf { KELVIN_WB in it.candidates || it.current == KELVIN_WB }?.let { wb ->
            val (lo, hi, step) = s.kelvinRange ?: listOf(2500, 9900, 100)
            val k = (if (wb.current == KELVIN_WB) s.kelvin else null) ?: kelvin ?: s.kelvin ?: 5500
            out[NikonProp.WB_COLOR_TEMPERATURE] = DevicePropDesc(NikonProp.WB_COLOR_TEMPERATURE, DataType.UINT16, s.can("setWhiteBalance"),
                PtpValue.Num(k.toLong()), PtpValue.Num(k.toLong()), PropForm.Range(PtpValue.Num(lo.toLong()), PtpValue.Num(hi.toLong()), PtpValue.Num(step.toLong())))
        }
        enumProp(Prop.FOCUS_MODE, "focusMode", "setFocusMode", FOCUS)
        enumProp(Prop.FLASH_MODE, "flashMode", "setFlashMode", FLASH)
        // Cadence : celles de l'appareil, plus « retardateur » (délai de l'appareil non nul)
        val timer = s.param("selfTimer")
        val timerOn = timer != null && timer.current != "0"
        s.param("contShootingMode")?.let { p ->
            val cur = if (timerOn) SELF_TIMER_DRIVE else named(Prop.STILL_CAPTURE_MODE, DRIVE, p.current)
            val canTimer = timer != null && s.can("setSelfTimer") && timer.candidates.any { it != "0" }
            add(Prop.STILL_CAPTURE_MODE, DataType.UINT16, s.can("setContShootingMode") || canTimer, cur,
                p.candidates.map { named(Prop.STILL_CAPTURE_MODE, DRIVE, it) }.filter { it < EXTRA || it == cur } + (if (canTimer) listOf(SELF_TIMER_DRIVE) else emptyList()))
        }
        timer?.let { p -> add(SELF_TIMER_DELAY, DataType.UINT8, s.can("setSelfTimer"), p.current.toLongOrNull(), p.candidates.mapNotNull { it.toLongOrNull() }) }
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
        val active = simActive()
        when {
            code == Prop.EXPOSURE_PROGRAM_MODE && simOn() -> { if (v !in SonyExposure.MODES) return bad(); setMode(v) }
            code == NikonProp.ISO_AUTO && active -> { autoIso = v == 1L; nudge() }
            code == Prop.EXPOSURE_BIAS_COMPENSATION && active -> {
                comp = (-9..9).firstOrNull { ev(it) == v } ?: return bad(); nudge()
            }
            else -> setCamera(code, v, ::pick)
        }
        publishChanges()
        return ok()
    }

    private suspend fun setCamera(code: Int?, v: Long, pick: (String, (String) -> Long?) -> String?) {
        val s = camera.state.value
        when (code) {
            Prop.EXPOSURE_PROGRAM_MODE -> camera.set("exposureMode", nameOf(code, PROGRAMS, "exposureMode", v) ?: throw SonyException(3, "mode"))
            Prop.F_NUMBER -> exposeLock.withLock { camera.set("fNumber", pick("fNumber", ::fNumber) ?: bad()) }.also { nudge() }
            NikonProp.SHUTTER_SPEED -> exposeLock.withLock { camera.set("shutter", pick("shutter", ::shutter) ?: bad()) }.also { nudge() }
            Prop.EXPOSURE_INDEX -> exposeLock.withLock { camera.set("iso", pick("iso") { it.toLongOrNull() } ?: bad()) }.also { nudge() }
            NikonProp.ISO_AUTO -> camera.set("iso", if (v == 1L) "AUTO" else lastIso ?: s.param("iso")?.candidates?.firstOrNull { it.toLongOrNull() != null } ?: bad())
            Prop.EXPOSURE_BIAS_COMPENSATION -> camera.setExposureCompensation(pick(SonyParams.EV) { it.toIntOrNull()?.let(::ev) }?.toInt() ?: bad())
            Prop.WHITE_BALANCE -> (nameOf(code, WB, SonyParams.WB, v) ?: bad()).let { name ->
                camera.setWhiteBalance(name, if (name == KELVIN_WB) kelvin ?: s.kelvin ?: 5500 else null)
            }
            NikonProp.WB_COLOR_TEMPERATURE -> {
                val (lo, hi, step) = s.kelvinRange ?: listOf(2500, 9900, 100)
                val k = (lo + ((v - lo).toDouble() / step).roundToInt() * step).coerceIn(lo, hi)
                kelvin = k
                if (s.param(SonyParams.WB)?.current == KELVIN_WB) camera.setWhiteBalance(KELVIN_WB, k)
            }
            SELF_TIMER_DELAY -> camera.set("selfTimer", s.param("selfTimer")?.candidates?.firstOrNull { it.toLongOrNull() == v } ?: bad())
            Prop.FOCUS_MODE -> camera.set("focusMode", nameOf(code, FOCUS, "focusMode", v) ?: bad())
            Prop.FLASH_MODE -> camera.set("flashMode", nameOf(code, FLASH, "flashMode", v) ?: bad())
            Prop.STILL_CAPTURE_MODE -> setDrive(v)
            else -> throw SonyException(12, "réglage non modifiable")
        }
    }

    /**
     * Cadence : « retardateur » met le délai de l'appareil (10 s de préférence, ou celui déjà choisi) et le vue par vue ;
     * une autre cadence coupe le retardateur.
     */
    private suspend fun setDrive(v: Long) {
        val s = camera.state.value
        val timer = s.param("selfTimer")
        val cont = s.param("contShootingMode")
        if (v == SELF_TIMER_DRIVE) {
            if (timer == null || !s.can("setSelfTimer")) bad()
            if (timer.current == "0") camera.set("selfTimer", timer.candidates.firstOrNull { it == "10" }
                ?: timer.candidates.filter { it != "0" }.maxByOrNull { it.toIntOrNull() ?: 0 } ?: bad())
            if (cont != null && cont.current != "Single" && "Single" in cont.candidates && s.can("setContShootingMode")) camera.set("contShootingMode", "Single")
            return
        }
        val name = nameOf(Prop.STILL_CAPTURE_MODE, DRIVE, "contShootingMode", v) ?: bad()
        if (timer != null && timer.current != "0" && s.can("setSelfTimer")) camera.set("selfTimer", "0")
        if (name != camera.state.value.param("contShootingMode")?.current) camera.set("contShootingMode", name)
    }

    // --- Mise au point et vidéo ---

    /** AfDrive : demi-appui tenu ; DeviceReady occupé jusqu'au verdict de l'appareil (« Focused », « Failed »), 4 s au plus. */
    private suspend fun autofocus() {
        afJob?.cancel()
        afFailed = false
        camera.halfPress(true)
        halfHeld = true
        afJob = scope.launch {
            var verdict: String? = null
            withTimeoutOrNull(AF_MS) {
                while (verdict == null) {
                    verdict = runCatching { camera.refresh() }.getOrNull()?.focusStatus?.takeIf { it == "Focused" || it == "Failed" }
                    if (verdict == null) delay(150)
                }
            }
            afFailed = verdict == "Failed"
        }
    }

    private suspend fun releaseHalf() {
        afJob?.cancel()
        if (!halfHeld) return
        halfHeld = false
        runCatching { camera.halfPress(false) }
    }

    /** ChangeAfArea : point en pixels de l'image de visée → pour-cent pour setTouchAFPosition. */
    private suspend fun touchAf(p: List<Int>): PtpResponse {
        val (w, h) = frame?.let(::jpegSize) ?: (640 to 480)
        val x = p.getOrElse(0) { w / 2 }.toDouble() * 100 / w
        val y = p.getOrElse(1) { h / 2 }.toDouble() * 100 / h
        camera.touchAf(x.coerceIn(0.0, 100.0), y.coerceIn(0.0, 100.0))
        return ok()
    }

    /** Vidéo : directement si l'appareil le permet en photo (RX10 IV), sinon en passant par le mode vidéo. */
    private suspend fun startMovie() {
        val s = camera.state.value
        if (!s.can("startMovieRec") && s.param("shootMode")?.current != "movie") {
            camera.set("shootMode", "movie")
            movieSwitched = true
            camera.awaitApi("startMovieRec", 5_000)
        }
        camera.startMovie()
    }

    private suspend fun stopMovie() {
        try { camera.stopMovie() } finally {
            if (movieSwitched) { movieSwitched = false; runCatching { camera.set("shootMode", "still") } }
        }
    }

    /** Valeur sans équivalent sur l'appareil : refus « valeur invalide » (erreur 3 traduite par [transaction]). */
    private fun bad(): Nothing = throw SonyException(3, "valeur refusée")

    // --- Modes simulés ---

    /** Appareil en M avec ISO ou vitesse modifiables, et mesure disponible : le pont peut simuler les autres modes. */
    fun simOn(): Boolean {
        val s = camera.state.value
        // Les API de réglage disparaissent un instant (prise de vue, mise au point) : acquises tant que l'appareil reste en M.
        settable = s.param("exposureMode")?.current == "Manual" && (settable || s.can("setIsoSpeedRate") || s.can("setShutterSpeed"))
        return meter != null && settable
    }
    @Volatile private var settable = false

    private fun simActive() = simOn() && simMode != SonyExposure.M

    /** Journal : simulation possible ou non (sélecteur de l'appareil), annoncé à chaque changement. */
    private fun noteSim() {
        if (meter == null) return
        val on = simOn()
        if (on == lastSimOn) return
        lastSimOn = on
        val s = camera.state.value
        note(if (on) "Modes simulés : disponibles (appareil en M) · ouverture ${if (s.can("setFNumber")) "pilotée" else "à la bague"}" +
            " · vitesse ${if (s.can("setShutterSpeed")) "pilotée" else "fixe"} · ISO ${if (s.can("setIsoSpeedRate")) "piloté" else "fixe"}"
        else if (s.param("exposureMode")?.current == "Manual") "Modes simulés : indisponibles, ni ISO ni vitesse modifiables à distance"
        else "Modes simulés : indisponibles, appareil en ${s.param("exposureMode")?.current ?: "?"} (mettre le sélecteur sur M)")
    }

    private suspend fun setMode(v: Long) {
        val before = simMode
        simMode = v
        onMode(v)
        if (v != SonyExposure.M) { blind = false; strikes = 0; expected = null }
        sceneExtras(v, before)
        nudge()
    }

    /** Programmes sujets : mise au point et cadence qui vont avec (Sport : AF-C et rafale ; retour au vue par vue ensuite). */
    private suspend fun sceneExtras(mode: Long, before: Long) {
        suspend fun maybe(key: String, setter: String, value: String) {
            val s = camera.state.value
            val p = s.param(key) ?: return
            if (s.can(setter) && p.current != value && value in p.candidates) runCatching { camera.set(key, value) }
        }
        when {
            mode == SonyExposure.SPORT -> { maybe("focusMode", "setFocusMode", "AF-C"); maybe("contShootingMode", "setContShootingMode", "Continuous") }
            before == SonyExposure.SPORT -> { maybe("focusMode", "setFocusMode", "AF-S"); maybe("contShootingMode", "setContShootingMode", "Single") }
            mode in SCENES -> maybe("focusMode", "setFocusMode", "AF-S")
        }
    }

    /** Réglage changé : nouvelle exposition calculée (même dans la tolérance) sur une image prise après le changement. */
    private fun nudge() { settle(); kick.value++ }

    /** Les prochaines images précèdent peut-être le changement : la mesure reprend deux images et 300 ms plus tard. */
    private fun settle() {
        settleFrame = frameNo + 2; settleAt = System.currentTimeMillis() + 300
        settled.value = false
    }

    /** Réglages en place (ISO « AUTO » de l'appareil : dernière ISO chiffrée). */
    private fun current(): SonyExposure.Exposure? {
        val s = camera.state.value
        val f = s.param("fNumber")?.current?.toDoubleOrNull() ?: return null
        val t = s.param("shutter")?.current?.let(SonyExposure::seconds) ?: return null
        val iso = s.param("iso")?.current?.toIntOrNull() ?: lastIso?.toIntOrNull() ?: 100
        return SonyExposure.Exposure(f, t, iso)
    }

    private fun choices(): SonyExposure.Choices {
        val s = camera.state.value
        fun <T> of(key: String, setter: String, conv: (String) -> T?) = if (s.can(setter)) s.param(key)?.candidates.orEmpty().mapNotNull(conv) else emptyList()
        return SonyExposure.Choices(of("fNumber", "setFNumber") { it.toDoubleOrNull() }, of("shutter", "setShutterSpeed", SonyExposure::seconds),
            of("iso", "setIsoSpeedRate") { it.toIntOrNull() })
    }

    /**
     * Boucle de mesure : à chaque image de visée (une fois la dernière correction visible), écart au gris moyen,
     * puis réglages du mode ([SonyExposure.plan]) écrits sur l'appareil s'ils changent. La visée tourne tant qu'un
     * mode simulé est actif, même si l'interface ne l'affiche pas.
     */
    private suspend fun expose() {
        var seen = 0L; var force = true; var kicked = kick.value
        while (scope.isActive) {
            // En M (simulé), la mesure sert de posemètre tant que la visée est affichée
            val gauge = simOn() && simMode == SonyExposure.M && appLive && live?.isActive == true
            if ((!simActive() || blind) && !gauge) {
                settled.value = true; force = true
                if (meterLive && !appLive && live?.isActive == true) stopLive()
                delay(300); continue
            }
            if (live?.isActive != true) { meterLive = true; startLive() }
            val n = withTimeoutOrNull(2_000) { frameFlow.first { it > seen } } ?: continue
            seen = n
            if (kick.value != kicked) { kicked = kick.value; force = true }
            if (n <= settleFrame || System.currentTimeMillis() < settleAt) continue
            val jpeg = frame ?: continue
            val grid = try { meter?.invoke(jpeg) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null } ?: continue
            val mode = simMode
            val offset = SonyExposure.offset(grid, mode) ?: continue
            lastOffset = offset
            if (mode == SonyExposure.M) { publishChanges(); continue }
            val wasVerified = verified
            checkResponse(offset)
            // Essai réussi : les réglages reviennent à ceux du mode (l'essai a pu laisser un cran d'ISO de trop)
            if (verified && !wasVerified) force = true
            if (blind) { note("Modes simulés suspendus : la visée ne suit pas les réglages (activer « Effet des réglages » de l'affichage Live View)"); continue }
            val now = current() ?: continue
            // ISO auto de l'appareil : remplacé par une valeur chiffrée avant toute mesure (le pont tient l'ISO auto)
            if (camera.state.value.param("iso")?.current.equals("AUTO", true)) {
                try { apply(now, now, true) } catch (e: CancellationException) { throw e } catch (_: SonyException) { continue }
                settle(); publishChanges(); continue
            }
            // Première fois : un cran d'ISO doit se voir dans la visée, sinon elle ne montre pas l'exposition
            if (!verified && kotlin.math.abs(offset) <= 2) {
                val probe = probe(now)
                if (probe != null) {
                    try { apply(now, probe, false) } catch (e: CancellationException) { throw e } catch (_: SonyException) { continue }
                    expected = probe.ev100 - now.ev100; offsetBefore = offset
                    settle(); publishChanges(); continue
                }
            }
            val bias = comp / 3.0
            if (!force && kotlin.math.abs(offset - bias) < SonyExposure.DEADBAND) { settled.value = true; continue }
            force = false
            val target = SonyExposure.plan(mode, now.ev100 + offset - bias, now, choices(), autoIso, SonyExposure.safeShutter(camera.state.value.zoom))
            if (target == now) { settled.value = true; continue }
            try { apply(now, target, false) } catch (e: CancellationException) { throw e } catch (_: SonyException) { continue }
            expected = target.ev100 - now.ev100; offsetBefore = offset
            settle()
            publishChanges()
        }
    }

    private suspend fun apply(now: SonyExposure.Exposure, target: SonyExposure.Exposure, isoAuto: Boolean) = exposeLock.withLock {
        val s = camera.state.value
        fun text(key: String, conv: (String) -> Double?, v: Double) = s.param(key)?.candidates?.firstOrNull { conv(it) == v }
        if (target.f != now.f) text("fNumber", { it.toDoubleOrNull() }, target.f)?.let { camera.set("fNumber", it) }
        if (target.t != now.t) text("shutter", SonyExposure::seconds, target.t)?.let { camera.set("shutter", it) }
        if (target.iso != now.iso || isoAuto) camera.set("iso", target.iso.toString())
    }

    /** Essai : ISO d'un cran d'1 IL (vers le haut jusqu'à 1600, vers le bas au-delà) ; null si l'ISO n'est pas modifiable. */
    private fun probe(now: SonyExposure.Exposure): SonyExposure.Exposure? {
        val isos = choices().isos.filter { it >= 100 }.ifEmpty { return null }
        val want = if (now.iso <= 1600) now.iso * 2.0 else now.iso / 2.0
        val iso = isos.minBy { kotlin.math.abs(kotlin.math.ln(it / want)) }
        return if (iso == now.iso) null else now.copy(iso = iso)
    }

    /**
     * Une correction d'au moins 1 IL doit se voir dans la visée (lectures non écrêtées) : vue, la mesure est fiable ;
     * deux sans effet avant toute réussite : la visée ne montre pas l'exposition, la simulation s'arrête.
     */
    private fun checkResponse(offset: Double) {
        val e = expected ?: return
        expected = null
        if (verified || kotlin.math.abs(e) < 0.9 || kotlin.math.abs(offsetBefore) > 2.2 || kotlin.math.abs(offset) > 2.2) return
        val seen = offsetBefore - offset
        if (seen * e > 0 && kotlin.math.abs(seen) >= 0.5 * kotlin.math.abs(e)) { verified = true; strikes = 0 }
        else if (++strikes >= 2) blind = true
    }

    // --- Déclenchement et fichiers ---

    private suspend fun capture(): PtpResponse {
        if (busy) return no(Resp.DEVICE_BUSY)
        // Mode simulé : la correction en cours aboutit avant la vue (visée active, au plus 1,5 s)
        if (simActive() && System.currentTimeMillis() - lastFrameAt < 1_500) withTimeoutOrNull(1_500) { settled.first { it } }
        busy = true
        val urls = try { camera.takePicture() } catch (t: Throwable) { busy = false; throw t } finally { releaseHalf() }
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
                    frames(camera.startLiveview()).collect { j -> frame = j; frameNo++; lastFrameAt = System.currentTimeMillis(); frameFlow.value = frameNo }
                } catch (e: CancellationException) { throw e } catch (_: Throwable) { }
                delay(1_000)
            }
        }
    }

    private suspend fun stopLive() {
        live?.cancel(); live = null; frame = null; meterLive = false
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
        /** Cadence « retardateur » (code Nikon) et délai du retardateur en secondes (0xD06A, comme le Z6 III). */
        const val SELF_TIMER_DRIVE = 0x8011L
        const val SELF_TIMER_DELAY = 0xD06A
        const val KELVIN_WB = "Color Temperature"
        /** Attente du verdict de la mise au point (ms). */
        const val AF_MS = 4_000L
        /** Programmes sujets simulés. */
        private val SCENES = setOf(SonyExposure.AUTO, SonyExposure.PORTRAIT, SonyExposure.LANDSCAPE, SonyExposure.MACRO, SonyExposure.NIGHT)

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
