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
import java.awt.Color
import java.awt.GradientPaint
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.sin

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
) {
    class SimObject(val info: ObjectInfo, val data: ByteArray, val thumb: ByteArray)

    private val objects = linkedMapOf<Int, SimObject>()
    private var fileNo = 1
    private var exposing = false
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
        Prop.WHITE_BALANCE to desc(Prop.WHITE_BALANCE, DataType.UINT16, true, 2, enumOf(2, 4, 6, 7, 0x8010, 0x8011)),
        Prop.FOCUS_MODE to desc(Prop.FOCUS_MODE, DataType.UINT16, true, 0x8010, enumOf(1, 0x8010, 0x8011)),
    )
    private val vendorProps = listOf(NikonProp.SHUTTER_SPEED)
    var sessionOpen = false
        private set
    var liveView = false
        private set
    private var nextHandle = 0x10000
    private var frameNo = 0
    private val pendingEvents = ArrayDeque<Pair<Int, Int>>()
    private var busyPolls = 0

    var captures = 0
        private set
    /** Dernière zone AF demandée (coordonnées de l'image de visée). */
    var lastAfArea: Pair<Int, Int>? = null
        private set
    /** Résultat des prochaines mises au point. */
    @Volatile var focusSucceeds = true
    private var afPending = false

    val supportedOps = buildList {
        addAll(listOf(Op.GET_DEVICE_INFO, Op.OPEN_SESSION, Op.CLOSE_SESSION, Op.GET_DEVICE_PROP_DESC, Op.GET_DEVICE_PROP_VALUE,
            Op.SET_DEVICE_PROP_VALUE, Op.INITIATE_CAPTURE, NikonOp.DEVICE_READY, NikonOp.GET_VENDOR_PROP_CODES,
            NikonOp.START_LIVE_VIEW, NikonOp.END_LIVE_VIEW, NikonOp.GET_LIVE_VIEW_IMG, NikonOp.INITIATE_CAPTURE_REC_IN_MEDIA,
            NikonOp.CHANGE_AF_AREA, NikonOp.AF_DRIVE, NikonOp.TERMINATE_CAPTURE,
            Op.GET_STORAGE_IDS, Op.GET_OBJECT_HANDLES, Op.GET_OBJECT_INFO, Op.GET_THUMB, Op.GET_OBJECT, Op.GET_PARTIAL_OBJECT,
            NikonOp.MF_DRIVE, NikonOp.START_MOVIE_REC_IN_CARD, NikonOp.END_MOVIE_REC))
        if (eventsViaGetEvent) add(NikonOp.GET_EVENT)
    }

    init {
        if (System.getProperty("java.awt.headless") == null) System.setProperty("java.awt.headless", "true")
        repeat(initialImages) { addShot() }
    }

    val objectCount: Int @Synchronized get() = objects.size

    @Synchronized
    fun objectData(handle: Int): ByteArray? = objects[handle]?.data

    /** Enregistre une vue sur la « carte » ; renvoie les handles créés (NEF puis JPEG). */
    private fun addShot(): List<Int> {
        val no = fileNo++
        val handles = mutableListOf<Int>()
        val thumb = jpeg(render(160, 106))
        if (rawPlusJpeg) {
            val raw = ByteArray(2 * 1024 * 1024) { (it * 31 + no).toByte() }
            handles += add(ObjectFormat.UNDEFINED, "DSC_%04d.NEF".format(no), raw, thumb, 6048, 4032)
        }
        handles += add(ObjectFormat.JPEG, "DSC_%04d.JPG".format(no), jpeg(render(1200, 800)), thumb, 1200, 800)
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
        devicePropertiesSupported = props.keys.filter { it !in vendorProps },
        captureFormats = listOf(0x3801), imageFormats = listOf(0x3801, 0x3000),
        manufacturer = "ZRemote Simulator", model = model, deviceVersion = "SIM 1.1", serialNumber = "0000001",
    )

    @Synchronized
    fun current(code: Int): PtpValue? = props[code]?.current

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
            Op.CLOSE_SESSION -> { sessionOpen = false; liveView = false; SimResult(Resp.OK) }
            Op.GET_DEVICE_INFO -> SimResult(Resp.OK, deviceInfo().encode())
            Op.GET_DEVICE_PROP_DESC -> props[params.firstOrNull()]?.let { SimResult(Resp.OK, it.encode()) } ?: SimResult(Resp.DEVICE_PROP_NOT_SUPPORTED)
            Op.GET_DEVICE_PROP_VALUE -> props[params.firstOrNull()]?.let { SimResult(Resp.OK, encodeValue(it.dataType, it.current)) } ?: SimResult(Resp.DEVICE_PROP_NOT_SUPPORTED)
            Op.SET_DEVICE_PROP_VALUE -> setProp(params.firstOrNull(), dataIn)
            NikonOp.DEVICE_READY -> deviceReady()
            NikonOp.GET_EVENT -> SimResult(Resp.OK, drainEvents())
            NikonOp.GET_VENDOR_PROP_CODES -> SimResult(Resp.OK, PtpWriter().u16Array(vendorProps).toByteArray())
            NikonOp.START_LIVE_VIEW -> { liveView = true; SimResult(Resp.OK) }
            NikonOp.END_LIVE_VIEW -> { liveView = false; SimResult(Resp.OK) }
            NikonOp.GET_LIVE_VIEW_IMG -> if (liveView) SimResult(Resp.OK, liveViewFrame()) else SimResult(NikonResp.NOT_LIVE_VIEW)
            NikonOp.CHANGE_AF_AREA -> if (params.size < 2) SimResult(Resp.INVALID_PARAMETER) else { lastAfArea = params[0] to params[1]; SimResult(Resp.OK) }
            NikonOp.AF_DRIVE -> { afPending = true; busyPolls = 1; SimResult(Resp.OK) }
            NikonOp.INITIATE_CAPTURE_REC_IN_MEDIA, Op.INITIATE_CAPTURE -> when {
                exposing -> SimResult(Resp.DEVICE_BUSY)
                props[NikonProp.SHUTTER_SPEED]?.current == n(0xFFFFFFFFL) -> { exposing = true; SimResult(Resp.OK) }
                recording -> SimResult(Resp.DEVICE_BUSY)
                else -> {
                    captures++
                    focusAtCapture += focusPosition
                    busyPolls = 2 // le boîtier reste occupé pendant l'enregistrement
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
                val h = add(ObjectFormat.MOV, "DSC_%04d.MOV".format(no), ByteArray(512 * 1024) { (it * 7).toByte() }, jpeg(render(160, 106)), 3840, 2160)
                SimResult(Resp.OK, events = shotEvents(listOf(h)))
            }
            Op.GET_STORAGE_IDS -> SimResult(Resp.OK, encodeU32Array(listOf(STORAGE)))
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
        if (exposing) return SimResult(Resp.DEVICE_BUSY)
        if (busyPolls > 0) { busyPolls--; return SimResult(Resp.DEVICE_BUSY) }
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
        if (!d.writable) return SimResult(Resp.ACCESS_DENIED)
        val v = runCatching { decodeValue(d.dataType, dataIn ?: ByteArray(0)) }.getOrNull() ?: return SimResult(Resp.INVALID_DEVICE_PROP_FORMAT)
        val valid = when (val f = d.form) {
            is PropForm.Enumeration -> v in f.values
            is PropForm.Range -> (v as PtpValue.Num).value in (f.min as PtpValue.Num).value..(f.max as PtpValue.Num).value
            PropForm.None -> true
        }
        if (!valid) return SimResult(Resp.INVALID_DEVICE_PROP_VALUE)
        props[d.code] = d.copy(current = v)
        return SimResult(Resp.OK, events = events(Evt.DEVICE_PROP_CHANGED to listOf(d.code)))
    }

    /** Image de visée : en-tête factice de 384 octets puis JPEG 640×426 animé, luminosité liée à l'exposition. */
    private fun liveViewFrame(): ByteArray {
        val img = render(640, 426)
        lastAfArea?.let { (x, y) -> img.createGraphics().apply { color = Color.WHITE; drawRect(x - 20, y - 20, 40, 40); dispose() } }
        frameNo++
        return ByteArray(384) + jpeg(img)
    }

    private fun jpeg(img: BufferedImage): ByteArray = ByteArrayOutputStream().also { ImageIO.write(img, "jpg", it) }.toByteArray()

    /** Scène de synthèse : ciel, sol, balle animée, luminosité liée à l'exposition. */
    private fun render(w: Int, h: Int): BufferedImage {
        val img = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
        val g = img.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        val b = brightness()
        fun shade(r: Int, gr: Int, bl: Int) = Color((r * b).toInt().coerceIn(0, 255), (gr * b).toInt().coerceIn(0, 255), (bl * b).toInt().coerceIn(0, 255))
        g.paint = GradientPaint(0f, 0f, shade(70, 110, 170), 0f, h.toFloat(), shade(200, 170, 120))
        g.fillRect(0, 0, w, h)
        g.color = shade(60, 90, 60)
        g.fillRect(0, (h * 0.7).toInt(), w, h)
        val t = frameNo / 15.0
        val r = w * 30 / 640
        g.color = shade(230, 90, 60)
        g.fillOval((w / 2 + w * 0.31 * cos(t)).toInt() - r, (h / 2 + h * 0.14 * sin(2 * t)).toInt() - r, 2 * r, 2 * r)
        g.dispose()
        return img
    }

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
        private fun n(v: Long) = PtpValue.Num(v)
        private fun frac(num: Long, den: Long) = (num shl 16) or den
        private fun enumOf(vararg v: Long) = PropForm.Enumeration(v.map { n(it) })
        private fun desc(code: Int, type: Int, writable: Boolean, current: Long, form: PropForm) =
            DevicePropDesc(code, type, writable, n(current), n(current), form)
    }
}
