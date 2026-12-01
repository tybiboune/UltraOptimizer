package dev.zremote.ptp

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.fail

/**
 * Données aléatoires ou tronquées : un décodeur ne doit jamais lever autre chose que
 * PtpFormatException (pas d'IndexOutOfBounds, d'OutOfMemory ni de NegativeArraySize).
 */
class FuzzTest {
    private val rnd = Random(20261201)

    private fun check(label: String, data: ByteArray, block: (ByteArray) -> Unit) {
        try {
            block(data)
        } catch (_: PtpFormatException) {
        } catch (t: Throwable) {
            fail("$label sur ${data.size} octets ${data.take(24).joinToString(" ") { "%02X".format(it) }} : $t")
        }
    }

    private fun samples(valid: ByteArray) = sequence {
        repeat(400) { yield(rnd.nextBytes(rnd.nextInt(0, 300))) }
        for (n in valid.indices) yield(valid.copyOf(n))                              // toutes les troncatures
        repeat(400) { yield(valid.copyOf().also { b -> repeat(1 + rnd.nextInt(4)) { b[rnd.nextInt(b.size)] = rnd.nextInt(256).toByte() } }) }
        yield(ByteArray(8) { 0xFF.toByte() })                                         // longueurs maximales
    }

    @Test
    fun `datasets PTP`() {
        val info = DeviceInfo(100, 10, 100, "x", 0, listOf(0x1001, 0x9201), listOf(0x4002), listOf(0x5007), listOf(0x3801), listOf(0x3801), "Nikon", "Z6III", "1.0", "123").encode()
        for (d in samples(info)) check("DeviceInfo", d) { DeviceInfo.decode(it) }
        val desc = DevicePropDesc(0x5007, DataType.UINT16, true, PtpValue.Num(400), PtpValue.Num(560), PropForm.Enumeration(listOf(PtpValue.Num(400), PtpValue.Num(560)))).encode()
        for (d in samples(desc)) check("DevicePropDesc", d) { DevicePropDesc.decode(it) }
        val obj = ObjectInfo(1, ObjectFormat.JPEG, compressedSize = 1234, filename = "DSC_0001.JPG", captureDate = "20261201T101010").encode()
        for (d in samples(obj)) check("ObjectInfo", d) { ObjectInfo.decode(it) }
        for (d in samples(encodeU32Array(listOf(1, 2, 3)))) check("u32[]", d) { decodeU32Array(it) }
        for (d in samples(PtpWriter().u16(1).u16(0x4006).u32(0x5007).toByteArray())) check("GetEvent", d) { decodeNikonEvents(it) }
        val types = listOf(DataType.INT8, DataType.UINT16, DataType.INT32, DataType.UINT64, DataType.UINT128, DataType.STR, DataType.ARRAY_FLAG or DataType.UINT16, 0x1234)
        repeat(2_000) { val t = types.random(rnd); check("valeur ${DataType.name(t)}", rnd.nextBytes(rnd.nextInt(0, 40))) { decodeValue(t, it) } }
    }
}
