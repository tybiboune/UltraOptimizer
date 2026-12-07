package dev.zremote.sim

import dev.zremote.ptp.DataType
import dev.zremote.ptp.DeviceInfo
import dev.zremote.ptp.DevicePropDesc
import dev.zremote.ptp.Evt
import dev.zremote.ptp.NikonOp
import dev.zremote.ptp.NikonProp
import dev.zremote.ptp.NikonResp
import dev.zremote.ptp.ObjectFormat
import dev.zremote.ptp.ObjectInfo
import dev.zremote.ptp.encodeU32Array
import dev.zremote.ptp.Op
import dev.zremote.ptp.Prop
import dev.zremote.ptp.PropForm
import dev.zremote.ptp.PtpValue
import dev.zremote.ptp.PtpWriter
import dev.zremote.ptp.Resp
import dev.zremote.ptp.decodeValue
import dev.zremote.ptp.encodeValue
import kotlin.math.ln

/** Résultat d'une opération simulée. */
class SimResult(val code: Int, val data: ByteArray? = null, val params: List<Int> = emptyList(), val events: List<Pair<Int, List<Int>>> = emptyList())

/**
 * Appareil simulé : réponses plausibles pour les opérations du MVP.
 * Les codes Nikon suivent libgphoto2 ; les valeurs ne prétendent pas refléter un vrai Z6 III.
 *
 * @param programModeWritable false = mode fixé par la molette du boîtier (cas probable sur Z6 III)
 * @param eventsViaGetEvent true = événements uniquement par interrogation GetEvent (comportement Nikon)
 */
class FakeCamera(
    val model: String = "Z6III-SIM",
    programModeWritable: Boolean = true,
    val eventsViaGetEvent: Boolean = false,
    /** Chaque vue produit un NEF (format « Undefined ») en plus du JPEG. */
    val rawPlusJpeg: Boolean = false,
    initialImages: Int = 3,
    /** Comme un vrai boîtier : ses commandes ont la priorité (réglages en lecture seule) jusqu'à ChangeCameraMode(1). */
    val bodyPriority: Boolean = false,
    /** Comme le Z6 III : codes Nikon listés par GetVendorCodes (0x9439, codes 32 bits), sans GetVendorPropCodes (0x90CA). */
    val vendorCodesOp: Boolean = false,
    /** Comme un Z récent en Wi-Fi : code d'appairage demandé tant que l'hôte n'est pas appairé (null = aucun appairage). */
    val pairingCode: String? = null,
    renderer: FrameRenderer? = null,
    /** Horloge de l'animation (ms) : la balle avance avec le temps, pas avec le nombre d'images. */
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    private val t0 = clockMs()
    /** Rendu des images ; AWT par défaut (JVM). Déclaré en premier : le bloc init s'en sert. */
    private val renderer: FrameRenderer = renderer ?: AwtRenderer()

    class SimObject(val info: ObjectInfo, val data: ByteArray, val thumb: ByteArray)

    private val objects = linkedMapOf<Int, SimObject>()
    private var fileNo = 1
    private var exposing = false
    /** L'hôte a validé le code d'appairage (survit à la fermeture des sockets, comme sur le boîtier). */
    @Volatile var paired = false
        private set
    /** Appelé à chaque GetPartialObject (les tests y simulent une coupure). */
    @Volatile var onPartialObject: ((offset: Int) -> Unit)? = null
    var bulbExposures = 0
        private set
    /** Position de mise au point (0 = proche, 10 000 = infini) et positions relevées à chaque vue. */
    var focusPosition = 5_000
        private set
    val focusAtCapture = mutableListOf<Int>()
    var recording = false
        private set

    /** Pilotage par l'hôte (ChangeCameraMode) ; modes reçus, dans l'ordre (tests). */
    private var hostMode = false
    val cameraModes = mutableListOf<Int>()
    private val locked get() = bodyPriority && !hostMode

    private val props = linkedMapOf(
        Prop.BATTERY_LEVEL to desc(Prop.BATTERY_LEVEL, DataType.UINT8, false, 87, PropForm.Range(n(0), n(100), n(1))),
        Prop.EXPOSURE_PROGRAM_MODE to desc(Prop.EXPOSURE_PROGRAM_MODE, DataType.UINT16, programModeWritable, 2, enumOf(1, 2, 3, 4)),
        Prop.F_NUMBER to desc(Prop.F_NUMBER, DataType.UINT16, true, 400, enumOf(180, 200, 280, 400, 560, 800, 1100, 1600, 2200)),
        Prop.EXPOSURE_TIME to desc(Prop.EXPOSURE_TIME, DataType.UINT32, true, 80, enumOf(1, 10, 40, 80, 125, 250, 10000)),
        NikonProp.SHUTTER_SPEED to desc(NikonProp.SHUTTER_SPEED, DataType.UINT32, true, frac(1, 125),
            enumOf(frac(1, 8000), frac(1, 4000), frac(1, 2000), frac(1, 1000), frac(1, 500), frac(1, 250), frac(1, 125),
                frac(1, 60), frac(1, 30), frac(1, 15), frac(1, 4), frac(1, 1), frac(30, 1), 0xFFFFFFFFL)),
        Prop.EXPOSURE_INDEX to desc(Prop.EXPOSURE_INDEX, DataType.UINT16, true, 100, enumOf(100, 200, 400, 800, 1600, 3200, 6400, 12800)),
        Prop.EXPOSURE_BIAS_COMPENSATION to desc(Prop.EXPOSURE_BIAS_COMPENSATION, DataType.INT16, true, 0, PropForm.Range(n(-2997), n(2997), n(333))),
        Prop.WHITE_BALANCE to desc(Prop.WHITE_BALANCE, DataType.UINT16, true, 2, enumOf(2, 4, 6, 7, 0x8010, 0x8011, 0x8012)),
        Prop.FOCUS_MODE to desc(Prop.FOCUS_MODE, DataType.UINT16, true, 0x8010, enumOf(1, 0x8010, 0x8011)),
        // Mise au point Nikon Z (valeurs selon l'hypothèse H23, comme le cœur de l'application)
        NikonProp.STILL_FOCUS_MODE to desc(NikonProp.STILL_FOCUS_MODE, DataType.UINT8, true, SERVO_S, enumOf(SERVO_S, SERVO_C, 2, SERVO_MF)),
        NikonProp.AF_AREA_MODE to desc(NikonProp.AF_AREA_MODE, DataType.UINT8, true, AREA_SINGLE, enumOf(*(0L..11L).toList().toLongArray())),
        NikonProp.AF_SUBJECT_DETECTION to desc(NikonProp.AF_SUBJECT_DETECTION, DataType.UINT8, true, SUBJECT_AUTO, enumOf(*(0L..6L).toList().toLongArray())),
        // Réglages en tuiles (valeurs selon l'hypothèse H24, comme le cœur de l'application)
        Prop.EXPOSURE_METERING_MODE to desc(Prop.EXPOSURE_METERING_MODE, DataType.UINT16, true, 3, enumOf(2, 3, 4, 0x8010)),
        Prop.COMPRESSION_SETTING to desc(Prop.COMPRESSION_SETTING, DataType.UINT8, true, 7, enumOf(2, 4, 5, 7, 0x0A, 0x0C)),
        NikonProp.ISO_AUTO to desc(NikonProp.ISO_AUTO, DataType.UINT8, true, 0, enumOf(0, 1)),
        // Sous-réglages (hypothèse H25) : plafond et vitesse minimale de l'ISO auto, température « K », éclair
        NikonProp.ISO_AUTO_HI_LIMIT to desc(NikonProp.ISO_AUTO_HI_LIMIT, DataType.UINT8, true, 16,
            enumOf(0, 1, 3, 4, 5, 7, 8, 9, 11, 12, 13, 15, 16, 17, 19, 20, 21, 23, 24, 25, 26)),
        NikonProp.ISO_AUTO_SHUTTER_TIME to desc(NikonProp.ISO_AUTO_SHUTTER_TIME, DataType.UINT8, true, 0x12, enumOf(*(0L..0x34L).toList().toLongArray())),
        NikonProp.WB_COLOR_TEMPERATURE to desc(NikonProp.WB_COLOR_TEMPERATURE, DataType.UINT16, true, 5000, PropForm.Range(n(2500), n(10000), n(100))),
        Prop.FLASH_MODE to desc(Prop.FLASH_MODE, DataType.UINT16, true, 2, enumOf(2, 0x8010, 3, 0x8011, 0x8012)),
        NikonProp.FLASH_EXPOSURE_COMPENSATION to desc(NikonProp.FLASH_EXPOSURE_COMPENSATION, DataType.INT8, true, 0, PropForm.Range(n(-18), n(6), n(2))),
        NikonProp.ACTIVE_D_LIGHTING to desc(NikonProp.ACTIVE_D_LIGHTING, DataType.UINT8, true, 1, enumOf(0, 1, 2, 3, 4, 5)),
        NikonProp.ACTIVE_PIC_CTRL to desc(NikonProp.ACTIVE_PIC_CTRL, DataType.UINT8, true, 1, enumOf(1, 2, 3, 4, 5, 6, 7, 8)),
        NikonProp.CAPTURE_AREA_CROP to desc(NikonProp.CAPTURE_AREA_CROP, DataType.UINT8, true, 0, enumOf(0, 1)),
        NikonProp.VIBRATION_REDUCTION to desc(NikonProp.VIBRATION_REDUCTION, DataType.UINT8, true, 1, enumOf(0, 1, 2)),
        NikonProp.SILENT_PHOTOGRAPHY to desc(NikonProp.SILENT_PHOTOGRAPHY, DataType.UINT8, true, 0, enumOf(0, 1)),
        // Cadence et retardateur (codes libgphoto2 : délai 0xD063 = 2, 5, 10, 20 s ; vues par décompte 0xD0F5)
        Prop.STILL_CAPTURE_MODE to desc(Prop.STILL_CAPTURE_MODE, DataType.UINT16, true, 1, enumOf(1, 2, 0x8010, 0x8011)),
        0xD063 to desc(0xD063, DataType.UINT8, true, 1, enumOf(0, 1, 2, 3)),
        0xD0F5 to desc(0xD0F5, DataType.UINT8, true, 3, PropForm.Range(n(1), n(9), n(1))),
        NikonProp.AFC_PRIORITY to desc(NikonProp.AFC_PRIORITY, DataType.UINT8, true, 0, enumOf(0, 1, 2)),
        NikonProp.AFS_PRIORITY to desc(NikonProp.AFS_PRIORITY, DataType.UINT8, true, 1, enumOf(0, 1)),
        NikonProp.AF_ACTIVATION to desc(NikonProp.AF_ACTIVATION, DataType.UINT8, true, 0, enumOf(0, 1)),
        NikonProp.AF_LOCK_ON to desc(NikonProp.AF_LOCK_ON, DataType.UINT8, true, 2, enumOf(0, 1, 2, 3, 4, 5)),
        NikonProp.LOW_LIGHT_AF to desc(NikonProp.LOW_LIGHT_AF, DataType.UINT8, true, 0, enumOf(0, 1)),
        NikonProp.LV_ZOOM_RATIO to desc(NikonProp.LV_ZOOM_RATIO, DataType.UINT8, true, 0, enumOf(0, 4, 6, 7)),
    )
    /** Propriétés annoncées par GetVendorPropCodes ; les codes 32 bits ne sont annoncés nulle part (le client les essaie). */
    private val vendorProps = listOf(NikonProp.SHUTTER_SPEED, NikonProp.STILL_FOCUS_MODE, NikonProp.AF_AREA_MODE)
    var sessionOpen = false
        private set
    var liveView = false
        private set
    /** Comportement relevé sur Z6 III : MfDrive refusé en AF-C. */
    @Volatile var mfDriveNeedsAfs = false
    /** Comportement relevé sur Z6 III : la visée se coupe après une vue (NotLiveView jusqu'à sa relance). */
    @Volatile var liveViewStopsOnCapture = false
    /** Comportement relevé sur Z6 III : en AF-S avec priorité à la mise au point, une vue sans AF est refusée (0xA002). */
    @Volatile var afsFocusPriorityRefuses = false
    /** Comportement relevé sur Z6 III (obturateur silencieux) : DeviceReady répond 0xA201 tant que la vue s'enregistre. */
    @Volatile var silentRelease = false
    /** Boîtier qui reste occupé (DeviceReady toujours occupé) : délai d'attente dépassé. */
    @Volatile var stuckBusy = false
    private var nextHandle = 0x10000
    private var frameNo = 0
    private val pendingEvents = ArrayDeque<Pair<Int, Int>>()
    private var busyPolls = 0
    /** Nombre d'écritures de réglage refusées « occupé » avant d'être acceptées (boîtier qui finit une tâche). */
    @Volatile var busySets = 0

    var captures = 0
        private set
    /** Dernière zone AF demandée (coordonnées de l'image de visée). */
    var lastAfArea: Pair<Int, Int>? = null
        private set
    /** Résultat des prochaines mises au point. */
    @Volatile var focusSucceeds = true
    /** Refus du déplacement du collimateur (zone AF automatique sur certains boîtiers). */
    @Volatile var afAreaRefused = false
    private var afPending = false
    /** Collimateur (coordonnées normalisées) et suivi du sujet en cours (AF-C). */
    var afPoint = 0.5 to 0.5
        private set
    var tracking = false
        private set
    private var driving = false
    /** Fichiers protégés et carte verrouillée : refus de suppression (tests). */
    val protectedHandles = mutableSetOf<Int>()
    @Volatile var cardLocked = false

    val supportedOps = buildList {
        addAll(listOf(Op.GET_DEVICE_INFO, Op.OPEN_SESSION, Op.CLOSE_SESSION, Op.GET_DEVICE_PROP_DESC, Op.GET_DEVICE_PROP_VALUE,
            Op.SET_DEVICE_PROP_VALUE, Op.INITIATE_CAPTURE, Op.DELETE_OBJECT, NikonOp.DEVICE_READY,
            if (vendorCodesOp) NikonOp.GET_VENDOR_CODES else NikonOp.GET_VENDOR_PROP_CODES,
            NikonOp.START_LIVE_VIEW, NikonOp.END_LIVE_VIEW, NikonOp.GET_LIVE_VIEW_IMG, NikonOp.INITIATE_CAPTURE_REC_IN_MEDIA,
            NikonOp.CHANGE_AF_AREA, NikonOp.AF_DRIVE, NikonOp.TERMINATE_CAPTURE,
            Op.GET_STORAGE_IDS, Op.GET_STORAGE_INFO, Op.GET_OBJECT_HANDLES, Op.GET_OBJECT_INFO, Op.GET_THUMB, Op.GET_OBJECT, Op.GET_PARTIAL_OBJECT,
            NikonOp.MF_DRIVE, NikonOp.START_MOVIE_REC_IN_CARD, NikonOp.END_MOVIE_REC, NikonOp.CHANGE_CAMERA_MODE))
        if (eventsViaGetEvent) add(NikonOp.GET_EVENT)
    }

    init {
        repeat(initialImages) { addShot() }
    }

    val objectCount: Int @Synchronized get() = objects.size

    @Synchronized
    fun objectData(handle: Int): ByteArray? = objects[handle]?.data

    /** Enregistre une vue sur la « carte » ; renvoie les handles créés (NEF puis JPEG). */
    private fun addShot(): List<Int> {
        val no = fileNo++
        val handles = mutableListOf<Int>()
        val thumb = jpeg(160, 106)
        // Réglages et zone AF dans l'EXIF, comme sur le boîtier (la zone se déplace d'une vue à l'autre)
        val exif = ExifBuilder.Shot(af = intArrayOf(6048, 4032, 1500 + (no * 700) % 3000, 1300 + (no * 400) % 1400, 560, 560))
        if (rawPlusJpeg) {
            val head = ExifBuilder.tiff(exif)
            val raw = ByteArray(2 * 1024 * 1024) { if (it < head.size) head[it] else (it * 31 + no).toByte() }
            handles += add(ObjectFormat.UNDEFINED, "DSC_%04d.NEF".format(no), raw, thumb, 6048, 4032)
        }
        handles += add(ObjectFormat.JPEG, "DSC_%04d.JPG".format(no), ExifBuilder.jpeg(jpeg(1200, 800), exif), thumb, 1200, 800)
        return handles
    }

    private fun add(format: Int, name: String, data: ByteArray, thumb: ByteArray, w: Int, h: Int): Int {
        val handle = nextHandle++
        val date = java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss"))
        objects[handle] = SimObject(
            ObjectInfo(STORAGE, format, compressedSize = data.size.toLong(), thumbFormat = ObjectFormat.JPEG, thumbSize = thumb.size.toLong(),
                thumbWidth = 160, thumbHeight = 106, imageWidth = w, imageHeight = h, bitDepth = 24, sequenceNumber = 0,
                filename = name, captureDate = date, modificationDate = date),
            data, thumb,
        )
        return handle
    }

    fun deviceInfo() = DeviceInfo(
        standardVersion = 100, vendorExtensionId = 0x0000000A, vendorExtensionVersion = 100,
        vendorExtensionDesc = "microsoft.com: 1.0;", functionalMode = 0,
        operationsSupported = supportedOps,
        eventsSupported = listOf(Evt.OBJECT_ADDED, Evt.DEVICE_PROP_CHANGED, Evt.CAPTURE_COMPLETE),
        devicePropertiesSupported = props.keys.filter { it !in vendorProps && it <= 0xFFFF },
        captureFormats = listOf(0x3801), imageFormats = listOf(0x3801, 0x3000),
        manufacturer = "ZRemote Simulator", model = model, deviceVersion = "SIM 1.1", serialNumber = "0000001",
    )

    @Synchronized
    fun current(code: Int): PtpValue? = props[code]?.current

    /** Vue prise avec le déclencheur du boîtier : renvoie les événements à diffuser (fichiers ajoutés). */
    @Synchronized
    fun shutterOnBody(): List<Pair<Int, List<Int>>> = shotEvents(addShot())

    /** Changement fait sur le boîtier (molette) : renvoie les événements à diffuser. */
    @Synchronized
    fun changeFromCamera(code: Int, value: PtpValue): List<Pair<Int, List<Int>>> {
        val d = props.getValue(code)
        props[code] = d.copy(current = value)
        return events(Evt.DEVICE_PROP_CHANGED to listOf(code))
    }

    @Synchronized
    fun handle(code: Int, params: List<Int>, dataIn: ByteArray?): SimResult {
        if (code != Op.OPEN_SESSION && code != Op.GET_DEVICE_INFO && !sessionOpen) return SimResult(Resp.SESSION_NOT_OPEN)
        return when (code) {
            Op.OPEN_SESSION -> if (sessionOpen) SimResult(Resp.SESSION_ALREADY_OPEN) else { sessionOpen = true; SimResult(Resp.OK) }
            Op.CLOSE_SESSION -> { sessionOpen = false; liveView = false; hostMode = false; SimResult(Resp.OK) }
            NikonOp.CHANGE_CAMERA_MODE -> when (val m = params.firstOrNull()) {
                0, 1 -> { hostMode = m == 1; cameraModes += m; SimResult(Resp.OK) }
                else -> SimResult(NikonResp.CHANGE_CAMERA_MODE_FAILED)
            }
            Op.GET_DEVICE_INFO -> SimResult(Resp.OK, deviceInfo().encode())
            Op.GET_DEVICE_PROP_DESC -> props[params.firstOrNull()]?.let { SimResult(Resp.OK, (if (locked) it.copy(writable = false) else it).encode()) }
                ?: SimResult(Resp.DEVICE_PROP_NOT_SUPPORTED)
            Op.GET_DEVICE_PROP_VALUE -> props[params.firstOrNull()]?.let { SimResult(Resp.OK, encodeValue(it.dataType, it.current)) } ?: SimResult(Resp.DEVICE_PROP_NOT_SUPPORTED)
            Op.SET_DEVICE_PROP_VALUE -> setProp(params.firstOrNull(), dataIn)
            NikonOp.DEVICE_READY -> deviceReady()
            NikonOp.GET_EVENT -> SimResult(Resp.OK, drainEvents())
            NikonOp.GET_VENDOR_PROP_CODES -> SimResult(Resp.OK, PtpWriter().u16Array(vendorProps).toByteArray())
            NikonOp.GET_VENDOR_CODES -> if (params.firstOrNull() != 0) SimResult(Resp.INVALID_PARAMETER)
                else SimResult(Resp.OK, PtpWriter().u32(vendorProps.size).apply { vendorProps.forEach { u32(it) } }.toByteArray())
            NikonOp.GET_PAIRING_CODE -> if (pairingCode == null || paired) SimResult(Resp.OPERATION_NOT_SUPPORTED)
                else SimResult(Resp.OK, PtpWriter().u32(pairingCode.length).apply { pairingCode.forEach { u8(it - '0') } }.toByteArray())
            NikonOp.SET_PAIRING_RESULT -> if (pairingCode == null) SimResult(Resp.OPERATION_NOT_SUPPORTED)
                else { paired = params.firstOrNull() == 0x2001; SimResult(Resp.OK, events = if (paired) events(Evt.DEVICE_INFO_CHANGED to emptyList()) else emptyList()) }
            NikonOp.START_LIVE_VIEW -> { liveView = true; SimResult(Resp.OK) }
            NikonOp.END_LIVE_VIEW -> { liveView = false; SimResult(Resp.OK) }
            NikonOp.GET_LIVE_VIEW_IMG -> if (liveView) SimResult(Resp.OK, liveViewFrame()) else SimResult(NikonResp.NOT_LIVE_VIEW)
            NikonOp.CHANGE_AF_AREA -> if (params.size < 2) SimResult(Resp.INVALID_PARAMETER) else if (afAreaRefused) SimResult(0xA002) else { moveAfPoint(params[0], params[1]); SimResult(Resp.OK) }
            NikonOp.AF_DRIVE -> if (servo() == SERVO_MF) SimResult(NikonResp.INVALID_STATUS) else { driveAf(); afPending = true; busyPolls = 1; SimResult(Resp.OK) }
            Op.DELETE_OBJECT -> {
                val h = params.firstOrNull()
                when {
                    h == null || h !in objects -> SimResult(Resp.INVALID_OBJECT_HANDLE)
                    cardLocked -> SimResult(Resp.STORE_READ_ONLY)
                    h in protectedHandles -> SimResult(Resp.OBJECT_WRITE_PROTECTED)
                    else -> { objects.remove(h); SimResult(Resp.OK, events = events(Evt.OBJECT_REMOVED to listOf(h))) }
                }
            }
            NikonOp.INITIATE_CAPTURE_REC_IN_MEDIA, Op.INITIATE_CAPTURE -> when {
                exposing -> SimResult(Resp.DEVICE_BUSY)
                props[NikonProp.SHUTTER_SPEED]?.current == n(0xFFFFFFFFL) -> { exposing = true; SimResult(Resp.OK) }
                recording -> SimResult(Resp.DEVICE_BUSY)
                afsFocusPriorityRefuses && servo() == SERVO_S && prop(NikonProp.AFS_PRIORITY) == 1L && params.firstOrNull() == AF_BEFORE ->
                    SimResult(NikonResp.OUT_OF_FOCUS)
                else -> {
                    // 0x9207 avec 0xFFFFFFFE : mise au point avant la prise de vue (hors MF) ; 0xFFFFFFFF : sans AF
                    if (code == NikonOp.INITIATE_CAPTURE_REC_IN_MEDIA && params.firstOrNull() == AF_BEFORE && servo() != SERVO_MF && servo() != SERVO_C) driveAf()
                    captures++
                    focusAtCapture += focusPosition
                    busyPolls = 2 // le boîtier reste occupé pendant l'enregistrement
                    if (liveViewStopsOnCapture) liveView = false
                    SimResult(Resp.OK, events = shotEvents(addShot()))
                }
            }
            NikonOp.TERMINATE_CAPTURE -> if (!exposing) SimResult(NikonResp.INVALID_STATUS) else {
                exposing = false
                captures++
                bulbExposures++
                busyPolls = 1
                SimResult(Resp.OK, events = shotEvents(addShot()))
            }
            NikonOp.MF_DRIVE -> when {
                !liveView -> SimResult(NikonResp.NOT_LIVE_VIEW)
                mfDriveNeedsAfs && servo() == SERVO_C -> SimResult(NikonResp.INVALID_STATUS)
                params.size < 2 || params[0] !in 1..2 || params[1] <= 0 -> SimResult(Resp.INVALID_PARAMETER)
                params[0] == 2 && focusPosition >= 10_000 || params[0] == 1 && focusPosition <= 0 -> SimResult(NikonResp.MF_DRIVE_STEP_END)
                else -> {
                    focusPosition = (focusPosition + if (params[0] == 2) params[1] else -params[1]).coerceIn(0, 10_000)
                    busyPolls = 1
                    SimResult(Resp.OK)
                }
            }
            NikonOp.START_MOVIE_REC_IN_CARD -> when {
                !liveView -> SimResult(NikonResp.NOT_LIVE_VIEW)
                recording -> SimResult(NikonResp.INVALID_STATUS)
                else -> { recording = true; SimResult(Resp.OK) }
            }
            NikonOp.END_MOVIE_REC -> if (!recording) SimResult(NikonResp.INVALID_STATUS) else {
                recording = false
                val no = fileNo++
                val h = add(ObjectFormat.MOV, "DSC_%04d.MOV".format(no), ByteArray(512 * 1024) { (it * 7).toByte() }, jpeg(160, 106), 3840, 2160)
                SimResult(Resp.OK, events = shotEvents(listOf(h)))
            }
            Op.GET_STORAGE_IDS -> SimResult(Resp.OK, encodeU32Array(listOf(STORAGE)))
            // Carte SD de 64 Go à moitié pleine (type, système de fichiers, accès, capacité, libre, vues, description, nom)
            Op.GET_STORAGE_INFO -> if (params.firstOrNull() != STORAGE) SimResult(0x2008) else SimResult(Resp.OK,
                PtpWriter().u16(4).u16(2).u16(0).u64(64_000_000_000L).u64(32_000_000_000L).u32(1234).string("SD").string("NIKON Z6_3").toByteArray())
            Op.GET_OBJECT_HANDLES -> if (params.firstOrNull() !in listOf(STORAGE, -1)) SimResult(0x2008) else SimResult(Resp.OK, encodeU32Array(objects.keys.toList()))
            Op.GET_OBJECT_INFO -> objects[params.firstOrNull()]?.let { SimResult(Resp.OK, it.info.encode()) } ?: SimResult(Resp.INVALID_OBJECT_HANDLE)
            Op.GET_THUMB -> objects[params.firstOrNull()]?.let { SimResult(Resp.OK, it.thumb) } ?: SimResult(Resp.INVALID_OBJECT_HANDLE)
            Op.GET_OBJECT -> objects[params.firstOrNull()]?.let { SimResult(Resp.OK, it.data) } ?: SimResult(Resp.INVALID_OBJECT_HANDLE)
            Op.GET_PARTIAL_OBJECT -> {
                val o = objects[params.getOrNull(0)] ?: return SimResult(Resp.INVALID_OBJECT_HANDLE)
                val off = params.getOrElse(1) { 0 }
                val len = params.getOrElse(2) { 0 }
                if (off < 0 || off > o.data.size || len <= 0) return SimResult(Resp.INVALID_PARAMETER)
                onPartialObject?.invoke(off)
                val chunk = o.data.copyOfRange(off, minOf(o.data.size, off + len))
                SimResult(Resp.OK, chunk, params = listOf(chunk.size))
            }
            else -> SimResult(Resp.OPERATION_NOT_SUPPORTED)
        }
    }

    private fun shotEvents(handles: List<Int>) = events(*(handles.map { Evt.OBJECT_ADDED to listOf(it) } + (Evt.CAPTURE_COMPLETE to emptyList<Int>())).toTypedArray())

    private fun deviceReady(): SimResult {
        if (exposing || stuckBusy) return SimResult(Resp.DEVICE_BUSY)
        if (busyPolls > 0) { busyPolls--; return SimResult(if (silentRelease) NikonResp.SILENT_RELEASE_BUSY else Resp.DEVICE_BUSY) }
        if (afPending) { afPending = false; if (!focusSucceeds) return SimResult(NikonResp.OUT_OF_FOCUS) }
        return SimResult(Resp.OK)
    }

    /** En mode GetEvent, les événements sont mis en file au lieu d'être diffusés sur le canal. */
    private fun events(vararg e: Pair<Int, List<Int>>): List<Pair<Int, List<Int>>> {
        if (!eventsViaGetEvent) return e.toList()
        e.forEach { (code, p) -> pendingEvents.addLast(code to (p.firstOrNull() ?: 0)) }
        return emptyList()
    }

    private fun drainEvents(): ByteArray {
        val w = PtpWriter().u16(pendingEvents.size)
        while (pendingEvents.isNotEmpty()) pendingEvents.removeFirst().let { (c, p) -> w.u16(c).u32(p) }
        return w.toByteArray()
    }

    private fun setProp(code: Int?, dataIn: ByteArray?): SimResult {
        val d = props[code] ?: return SimResult(Resp.DEVICE_PROP_NOT_SUPPORTED)
        if (!d.writable || locked) return SimResult(Resp.ACCESS_DENIED)
        if (busySets > 0) { busySets--; return SimResult(Resp.DEVICE_BUSY) }
        val v = runCatching { decodeValue(d.dataType, dataIn ?: ByteArray(0)) }.getOrNull() ?: return SimResult(Resp.INVALID_DEVICE_PROP_FORMAT)
        val valid = when (val f = d.form) {
            is PropForm.Enumeration -> v in f.values
            is PropForm.Range -> (v as PtpValue.Num).value in (f.min as PtpValue.Num).value..(f.max as PtpValue.Num).value
            PropForm.None -> true
        }
        if (!valid) return SimResult(Resp.INVALID_DEVICE_PROP_VALUE)
        props[d.code] = d.copy(current = v)
        if (d.code == NikonProp.AF_AREA_MODE || d.code == NikonProp.STILL_FOCUS_MODE) tracking = false
        return SimResult(Resp.OK, events = events(Evt.DEVICE_PROP_CHANGED to listOf(d.code)))
    }

    // --- Mise au point simulée ---
    // La balle est le sujet : elle se déplace et change de profondeur. La position de mise au point
    // (0 proche … 10 000 horizon) fixe la profondeur nette ; l'image est floue ailleurs.

    private fun prop(code: Int) = (props[code]?.current as? PtpValue.Num)?.value ?: -1L
    private fun servo() = prop(NikonProp.STILL_FOCUS_MODE)
    private fun area() = prop(NikonProp.AF_AREA_MODE)
    /** La balle est reconnue par la détection du sujet, sauf si celle-ci est désactivée. */
    private fun detects() = prop(NikonProp.AF_SUBJECT_DETECTION) != SUBJECT_OFF
    private fun phase() = (clockMs() - t0) / 1000.0 * 0.6
    private fun geometry() = SceneFrame(LV_W, LV_H, 1.0, phase())
    private fun ballPoint(g: SceneFrame = geometry()) = g.ballX.toDouble() / LV_W to g.ballY.toDouble() / LV_H

    private fun onBall(p: Pair<Double, Double>, g: SceneFrame = geometry()): Boolean {
        val (bx, by) = ballPoint(g)
        val dx = (p.first - bx) * LV_W; val dy = (p.second - by) * LV_H
        return dx * dx + dy * dy <= (g.ballRadius * 1.6).let { it * it }
    }

    /** Profondeur visée en un point : balle, sol (de plus en plus loin vers l'horizon) ou horizon. */
    private fun depthAt(p: Pair<Double, Double>, g: SceneFrame = geometry()): Double = when {
        onBall(p, g) -> g.ballDepth
        p.second * LV_H > g.groundTop -> 0.1 + 0.9 * (1 - (p.second * LV_H - g.groundTop) / (LV_H - g.groundTop))
        else -> 1.0
    }

    private fun moveAfPoint(x: Int, y: Int) {
        lastAfArea = x to y
        afPoint = (x.toDouble() / WHOLE_W).coerceIn(0.0, 1.0) to (y.toDouble() / WHOLE_H).coerceIn(0.0, 1.0)
        // Toucher le sujet en zone de suivi l'accroche ; toucher ailleurs décroche
        tracking = area() in TRACKING_AREAS && onBall(afPoint)
    }

    /** AF-ON : la zone automatique choisit le sujet reconnu ; sinon le point sous le collimateur. */
    private fun driveAf() {
        val g = geometry()
        if (area() == AREA_AUTO && detects()) afPoint = ballPoint(g)
        if (area() in TRACKING_AREAS && onBall(afPoint, g)) tracking = true
        focusPosition = (depthAt(afPoint, g) * 10_000).toInt()
    }

    /** AF-C : le collimateur suit le sujet accroché et la mise au point suit sa profondeur. */
    private fun continuousAf(g: SceneFrame) {
        val s = servo()
        if (s != SERVO_C && s != 2L) { driving = false; return }
        if (area() == AREA_AUTO && detects()) tracking = true
        if (tracking && area() in TRACKING_AREAS) afPoint = ballPoint(g)
        val target = (depthAt(afPoint, g) * 10_000).toInt()
        driving = kotlin.math.abs(target - focusPosition) > 150
        focusPosition += ((target - focusPosition) * 0.6).toInt()
    }

    /** Taille de la zone AF dessinée par l'application, selon le mode de zone (fractions de l'image). */
    private fun afBox(): Pair<Double, Double> = when (area()) {
        4L -> 0.04 to 0.06
        AREA_SINGLE -> 0.07 to 0.1
        6L -> 0.12 to 0.17; 7L -> 0.18 to 0.25; 8L -> 0.25 to 0.33
        5L -> 0.16 to 0.12; 1L -> 0.3 to 0.22; 10L, 11L -> 0.22 to 0.1
        AREA_AUTO -> if (tracking) 0.1 to 0.15 else 0.9 to 0.85
        else -> 0.09 to 0.13
    }

    /**
     * En-tête Nikon simulé comme celui du Z6 III (relevé sur le boîtier) : taille de l'en-tête et des données en 0..7,
     * puis JPEG de visée en 8..11, image entière (repère AF) en 12..15, zone affichée en 16..23, zone AF en 24..31,
     * mise au point en cours en 38.
     */
    private fun header(dataSize: Int): ByteArray {
        val b = ByteArray(384)
        fun put(o: Int, v: Int) { b[o] = (v shr 8).toByte(); b[o + 1] = v.toByte() }
        val (bw, bh) = afBox()
        val (cx, cy) = if (area() == AREA_AUTO && !tracking) 0.5 to 0.5 else afPoint
        put(2, b.size); put(4, dataSize shr 16); put(6, dataSize and 0xFFFF)
        val z = 8
        put(z, LV_W); put(z + 2, LV_H); put(z + 4, WHOLE_W); put(z + 6, WHOLE_H)
        put(z + 8, WHOLE_W); put(z + 10, WHOLE_H); put(z + 12, WHOLE_W / 2); put(z + 14, WHOLE_H / 2)
        put(z + 16, (bw * WHOLE_W).toInt()); put(z + 18, (bh * WHOLE_H).toInt())
        put(z + 20, (cx * WHOLE_W).toInt()); put(z + 22, (cy * WHOLE_H).toInt())
        b[z + 30] = if (driving) 1 else 0
        return b
    }

    private fun scene(w: Int, h: Int) = SceneFrame(w, h, brightness(), phase(), focusPosition / 10_000.0)

    /** Image de visée : en-tête Nikon puis JPEG 640×426 ; luminosité liée à l'exposition, netteté à la mise au point. */
    private fun liveViewFrame(): ByteArray {
        continuousAf(geometry())
        val data = renderer.jpeg(scene(LV_W, LV_H))
        frameNo++
        return header(data.size) + data
    }

    /** Scène de synthèse au format JPEG : photo nette là où était la mise au point au déclenchement. */
    private fun jpeg(w: Int, h: Int): ByteArray = renderer.jpeg(scene(w, h))

    private fun brightness(): Double {
        fun num(code: Int) = (props[code]?.current as? PtpValue.Num)?.value?.toDouble()
        val f = (num(Prop.F_NUMBER) ?: 400.0) / 100
        val sv = num(NikonProp.SHUTTER_SPEED)?.let { v -> val nn = (v.toLong() ushr 16) and 0xFFFF; val dd = v.toLong() and 0xFFFF; if (dd == 0L) null else nn.toDouble() / dd } ?: (1 / 125.0)
        val iso = num(Prop.EXPOSURE_INDEX) ?: 100.0
        val ev = ln(sv * iso / 100 / (f * f) * 125 * 16) / ln(2.0) + (num(Prop.EXPOSURE_BIAS_COMPENSATION) ?: 0.0) / 1000
        return (1.0 + 0.25 * ev).coerceIn(0.15, 1.6)
    }

    companion object {
        const val STORAGE = 0x00010001
        const val LV_W = 640
        const val LV_H = 426
        /** Image entière du Z6 III (6048 × 4032) : repère de la zone AF et de ChangeAfArea. */
        const val WHOLE_W = 6048
        const val WHOLE_H = 4032
        /** 0x9207 : AF avant la vue (libgphoto2). */
        const val AF_BEFORE = 0xFFFFFFFE.toInt()
        const val SERVO_S = 0L; const val SERVO_C = 1L; const val SERVO_MF = 3L
        const val AREA_AUTO = 0L; const val AREA_SINGLE = 2L
        /** Zones qui suivent le sujet : automatique, suivi du sujet, suivi 3D. */
        val TRACKING_AREAS = setOf(0L, 3L, 9L)
        const val SUBJECT_AUTO = 0L; const val SUBJECT_OFF = 6L
        private fun n(v: Long) = PtpValue.Num(v)
        private fun frac(num: Long, den: Long) = (num shl 16) or den
        private fun enumOf(vararg v: Long) = PropForm.Enumeration(v.map { n(it) })
        private fun desc(code: Int, type: Int, writable: Boolean, current: Long, form: PropForm) =
            DevicePropDesc(code, type, writable, n(current), n(current), form)
    }
}
