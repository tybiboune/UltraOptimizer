package dev.zremote.ptp

/** Codes de types de données PTP (ISO 15740 tableau 3). */
object DataType {
    const val UNDEF = 0x0000
    const val INT8 = 0x0001
    const val UINT8 = 0x0002
    const val INT16 = 0x0003
    const val UINT16 = 0x0004
    const val INT32 = 0x0005
    const val UINT32 = 0x0006
    const val INT64 = 0x0007
    const val UINT64 = 0x0008
    const val INT128 = 0x0009
    const val UINT128 = 0x000A
    const val ARRAY_FLAG = 0x4000
    const val STR = 0xFFFF

    fun isArray(type: Int) = type != STR && (type and ARRAY_FLAG) != 0
    fun baseOf(type: Int) = type and ARRAY_FLAG.inv()

    fun name(type: Int): String = when {
        type == STR -> "STR"
        isArray(type) -> "A" + name(baseOf(type))
        else -> when (type) {
            INT8 -> "INT8"; UINT8 -> "UINT8"; INT16 -> "INT16"; UINT16 -> "UINT16"
            INT32 -> "INT32"; UINT32 -> "UINT32"; INT64 -> "INT64"; UINT64 -> "UINT64"
            INT128 -> "INT128"; UINT128 -> "UINT128"; UNDEF -> "UNDEF"
            else -> "0x%04X".format(type)
        }
    }
}

/** Valeur typée d'une propriété PTP. */
sealed interface PtpValue {
    data class Num(val value: Long) : PtpValue { override fun toString() = value.toString() }
    data class Str(val value: String) : PtpValue { override fun toString() = "\"$value\"" }
    data class Arr(val values: List<Long>) : PtpValue { override fun toString() = values.toString() }
    class Big(val bytes: ByteArray) : PtpValue {
        override fun equals(other: Any?) = other is Big && other.bytes.contentEquals(bytes)
        override fun hashCode() = bytes.contentHashCode()
        override fun toString() = bytes.joinToString("") { "%02X".format(it) }
    }
}

private fun PtpReader.scalar(type: Int): Long = when (type) {
    DataType.INT8 -> u8().toByte().toLong()
    DataType.UINT8 -> u8().toLong()
    DataType.INT16 -> u16().toShort().toLong()
    DataType.UINT16 -> u16().toLong()
    DataType.INT32 -> u32().toLong()
    DataType.UINT32 -> u32Unsigned()
    DataType.INT64, DataType.UINT64 -> u64()
    else -> throw PtpFormatException("Type scalaire non pris en charge : ${DataType.name(type)}")
}

private fun PtpWriter.scalar(type: Int, v: Long) {
    when (type) {
        DataType.INT8, DataType.UINT8 -> u8(v.toInt())
        DataType.INT16, DataType.UINT16 -> u16(v.toInt())
        DataType.INT32, DataType.UINT32 -> u32(v)
        DataType.INT64, DataType.UINT64 -> u64(v)
        else -> throw PtpFormatException("Type scalaire non pris en charge : ${DataType.name(type)}")
    }
}

fun PtpReader.value(type: Int): PtpValue = when {
    type == DataType.STR -> PtpValue.Str(string())
    type == DataType.INT128 || type == DataType.UINT128 -> PtpValue.Big(bytes(16))
    DataType.isArray(type) -> {
        val n = u32Unsigned()
        if (n > remaining) throw PtpFormatException("Tableau de $n éléments hors limite")
        PtpValue.Arr(List(n.toInt()) { scalar(DataType.baseOf(type)) })
    }
    else -> PtpValue.Num(scalar(type))
}

fun PtpWriter.value(type: Int, v: PtpValue): PtpWriter = apply {
    when (v) {
        is PtpValue.Str -> { require(type == DataType.STR) { "Type ${DataType.name(type)} attendu" }; string(v.value) }
        is PtpValue.Big -> { require(v.bytes.size == 16); bytes(v.bytes) }
        is PtpValue.Arr -> { require(DataType.isArray(type)) { "Type ${DataType.name(type)} attendu" }; u32(v.values.size); v.values.forEach { scalar(DataType.baseOf(type), it) } }
        is PtpValue.Num -> scalar(type, v.value)
    }
}

fun encodeValue(type: Int, v: PtpValue): ByteArray = PtpWriter().value(type, v).toByteArray()
fun decodeValue(type: Int, data: ByteArray): PtpValue = PtpReader(data).value(type)
