package dev.zremote.sim

import dev.zremote.ptp.DataType
import dev.zremote.ptp.DeviceInfo
import dev.zremote.ptp.DevicePropDesc
import dev.zremote.ptp.Evt
import dev.zremote.ptp.NikonOp
import dev.zremote.ptp.Op
import dev.zremote.ptp.Prop
import dev.zremote.ptp.PropForm
import dev.zremote.ptp.PtpValue
import dev.zremote.ptp.PtpWriter
import dev.zremote.ptp.Resp
import dev.zremote.ptp.decodeValue
import dev.zremote.ptp.encodeValue

/** Résultat d'une opération simulée. */
class SimResult(val code: Int, val data: ByteArray? = null, val params: List<Int> = emptyList(), val events: List<Pair<Int, List<Int>>> = emptyList())

/**
 * Modèle d'appareil simulé : réponses plausibles pour les opérations du MVP.
 * Les valeurs ne prétendent pas refléter un vrai Z6 III ; elles servent aux tests et à l'UI.
 */
class FakeCamera(val model: String = "Z6III-SIM") {
    private val props = linkedMapOf(
        Prop.BATTERY_LEVEL to desc(Prop.BATTERY_LEVEL, DataType.UINT8, false, 87, PropForm.Range(n(0), n(100), n(1))),
        Prop.F_NUMBER to desc(Prop.F_NUMBER, DataType.UINT16, true, 400, enumOf(180, 280, 400, 560, 800, 1100, 1600)),
        Prop.EXPOSURE_TIME to desc(Prop.EXPOSURE_TIME, DataType.UINT32, true, 80, enumOf(10, 40, 80, 125, 250, 10000)),
        Prop.EXPOSURE_INDEX to desc(Prop.EXPOSURE_INDEX, DataType.UINT16, true, 100, enumOf(100, 200, 400, 800, 1600, 3200, 6400)),
        Prop.EXPOSURE_BIAS_COMPENSATION to desc(Prop.EXPOSURE_BIAS_COMPENSATION, DataType.INT16, true, 0, PropForm.Range(n(-5000), n(5000), n(333))),
    )
    private var sessionOpen = false
    private var liveView = false
    private var nextHandle = 0x10000
    var captures = 0
        private set

    val supportedOps = listOf(
        Op.GET_DEVICE_INFO, Op.OPEN_SESSION, Op.CLOSE_SESSION, Op.GET_DEVICE_PROP_DESC, Op.GET_DEVICE_PROP_VALUE,
        Op.SET_DEVICE_PROP_VALUE, Op.INITIATE_CAPTURE, NikonOp.DEVICE_READY, NikonOp.GET_VENDOR_PROP_CODES,
        NikonOp.START_LIVE_VIEW, NikonOp.END_LIVE_VIEW, NikonOp.GET_LIVE_VIEW_IMG, NikonOp.INITIATE_CAPTURE_REC_IN_MEDIA,
    )

    fun deviceInfo() = DeviceInfo(
        standardVersion = 100, vendorExtensionId = 0x0000000A, vendorExtensionVersion = 100,
        vendorExtensionDesc = "microsoft.com: 1.0;", functionalMode = 0,
        operationsSupported = supportedOps,
        eventsSupported = listOf(Evt.OBJECT_ADDED, Evt.DEVICE_PROP_CHANGED, Evt.CAPTURE_COMPLETE),
        devicePropertiesSupported = props.keys.toList(),
        captureFormats = listOf(0x3801), imageFormats = listOf(0x3801, 0x3000),
        manufacturer = "ZRemote Simulator", model = model, deviceVersion = "SIM 1.0", serialNumber = "0000001",
    )

    @Synchronized
    fun handle(code: Int, params: List<Int>, dataIn: ByteArray?): SimResult {
        if (code != Op.OPEN_SESSION && code != Op.GET_DEVICE_INFO && !sessionOpen) return SimResult(Resp.SESSION_NOT_OPEN)
        return when (code) {
            Op.OPEN_SESSION -> if (sessionOpen) SimResult(Resp.SESSION_ALREADY_OPEN) else { sessionOpen = true; SimResult(Resp.OK) }
            Op.CLOSE_SESSION -> { sessionOpen = false; SimResult(Resp.OK) }
            Op.GET_DEVICE_INFO -> SimResult(Resp.OK, deviceInfo().encode())
            Op.GET_DEVICE_PROP_DESC -> props[params.firstOrNull()]?.let { SimResult(Resp.OK, it.encode()) } ?: SimResult(Resp.DEVICE_PROP_NOT_SUPPORTED)
            Op.GET_DEVICE_PROP_VALUE -> props[params.firstOrNull()]?.let { SimResult(Resp.OK, encodeValue(it.dataType, it.current)) } ?: SimResult(Resp.DEVICE_PROP_NOT_SUPPORTED)
            Op.SET_DEVICE_PROP_VALUE -> setProp(params.firstOrNull(), dataIn)
            NikonOp.DEVICE_READY -> SimResult(Resp.OK)
            NikonOp.GET_VENDOR_PROP_CODES -> SimResult(Resp.OK, PtpWriter().u16Array(listOf(0xD100, 0xD1A2)).toByteArray())
            NikonOp.START_LIVE_VIEW -> { liveView = true; SimResult(Resp.OK) }
            NikonOp.END_LIVE_VIEW -> { liveView = false; SimResult(Resp.OK) }
            NikonOp.GET_LIVE_VIEW_IMG -> if (liveView) SimResult(Resp.OK, liveViewFrame()) else SimResult(0xA00B)
            NikonOp.INITIATE_CAPTURE_REC_IN_MEDIA, Op.INITIATE_CAPTURE -> {
                captures++
                val h = nextHandle++
                SimResult(Resp.OK, events = listOf(Evt.OBJECT_ADDED to listOf(h), Evt.CAPTURE_COMPLETE to emptyList()))
            }
            else -> SimResult(Resp.OPERATION_NOT_SUPPORTED)
        }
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
        return SimResult(Resp.OK, events = listOf(Evt.DEVICE_PROP_CHANGED to listOf(d.code)))
    }

    /** En-tête factice de 384 octets suivi d'un JPEG minimal (marqueurs SOI/EOI). */
    private fun liveViewFrame(): ByteArray {
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0, 16) + ByteArray(14) + byteArrayOf(0xFF.toByte(), 0xD9.toByte())
        return ByteArray(384) + jpeg
    }

    companion object {
        private fun n(v: Long) = PtpValue.Num(v)
        private fun enumOf(vararg v: Long) = PropForm.Enumeration(v.map { n(it) })
        private fun desc(code: Int, type: Int, writable: Boolean, current: Long, form: PropForm) =
            DevicePropDesc(code, type, writable, n(current), n(current), form)
    }
}
