package dev.zremote.ptp

/** Dataset DeviceInfo (ISO 15740 §5.5.1). */
data class DeviceInfo(
    val standardVersion: Int,
    val vendorExtensionId: Int,
    val vendorExtensionVersion: Int,
    val vendorExtensionDesc: String,
    val functionalMode: Int,
    val operationsSupported: List<Int>,
    val eventsSupported: List<Int>,
    val devicePropertiesSupported: List<Int>,
    val captureFormats: List<Int>,
    val imageFormats: List<Int>,
    val manufacturer: String,
    val model: String,
    val deviceVersion: String,
    val serialNumber: String,
) {
    fun supportsOperation(code: Int) = code in operationsSupported

    fun encode(): ByteArray = PtpWriter()
        .u16(standardVersion).u32(vendorExtensionId).u16(vendorExtensionVersion).string(vendorExtensionDesc)
        .u16(functionalMode).u16Array(operationsSupported).u16Array(eventsSupported)
        .u16Array(devicePropertiesSupported).u16Array(captureFormats).u16Array(imageFormats)
        .string(manufacturer).string(model).string(deviceVersion).string(serialNumber)
        .toByteArray()

    companion object {
        fun decode(data: ByteArray): DeviceInfo = PtpReader(data).run {
            DeviceInfo(
                standardVersion = u16(),
                vendorExtensionId = u32(),
                vendorExtensionVersion = u16(),
                vendorExtensionDesc = string(),
                functionalMode = u16(),
                operationsSupported = u16Array(),
                eventsSupported = u16Array(),
                devicePropertiesSupported = u16Array(),
                captureFormats = u16Array(),
                imageFormats = u16Array(),
                manufacturer = string(),
                model = string(),
                deviceVersion = string(),
                serialNumber = string(),
            )
        }
    }
}

/** Forme des valeurs autorisées d'une propriété. */
sealed interface PropForm {
    data object None : PropForm
    data class Range(val min: PtpValue, val max: PtpValue, val step: PtpValue) : PropForm
    data class Enumeration(val values: List<PtpValue>) : PropForm
}

/** Dataset DevicePropDesc (ISO 15740 §5.5.3). */
data class DevicePropDesc(
    val code: Int,
    val dataType: Int,
    val writable: Boolean,
    val factoryDefault: PtpValue,
    val current: PtpValue,
    val form: PropForm,
) {
    fun encode(): ByteArray = PtpWriter().apply {
        u16(code); u16(dataType); u8(if (writable) 1 else 0)
        value(dataType, factoryDefault); value(dataType, current)
        when (form) {
            PropForm.None -> u8(0)
            is PropForm.Range -> { u8(1); value(dataType, form.min); value(dataType, form.max); value(dataType, form.step) }
            is PropForm.Enumeration -> { u8(2); u16(form.values.size); form.values.forEach { value(dataType, it) } }
        }
    }.toByteArray()

    companion object {
        fun decode(data: ByteArray): DevicePropDesc = PtpReader(data).run {
            val code = u16()
            val type = u16()
            val writable = u8() == 1
            val factory = value(type)
            val current = value(type)
            // Certains appareils omettent l'octet FormFlag : on le traite comme "aucune forme".
            val form = when (if (remaining > 0) u8() else 0) {
                1 -> PropForm.Range(value(type), value(type), value(type))
                2 -> PropForm.Enumeration(List(u16()) { value(type) })
                else -> PropForm.None
            }
            DevicePropDesc(code, type, writable, factory, current, form)
        }
    }
}

/** Événement remonté par l'opération Nikon GetEvent (0x90C7) : u16 nombre, puis (u16 code, u32 param). */
data class NikonEvent(val code: Int, val param: Int)

fun decodeNikonEvents(data: ByteArray): List<NikonEvent> = PtpReader(data).run {
    if (remaining < 2) return emptyList()
    List(u16()) { NikonEvent(u16(), u32()) }
}
