package dev.zremote.ptp

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class PtpCodecTest {
    @Test
    fun `entiers little-endian`() {
        val b = PtpWriter().u8(0xAB).u16(0x1234).u32(0x89ABCDEF.toInt()).u64(0x0102030405060708).toByteArray()
        assertContentEquals(
            byteArrayOf(0xAB.toByte(), 0x34, 0x12, 0xEF.toByte(), 0xCD.toByte(), 0xAB.toByte(), 0x89.toByte(), 8, 7, 6, 5, 4, 3, 2, 1),
            b,
        )
        val r = PtpReader(b)
        assertEquals(0xAB, r.u8()); assertEquals(0x1234, r.u16()); assertEquals(0x89ABCDEFL, r.u32Unsigned()); assertEquals(0x0102030405060708, r.u64())
        assertEquals(0, r.remaining)
    }

    @Test
    fun `chaine PTP avec terminateur et chaine vide`() {
        val b = PtpWriter().string("Z6").string("").toByteArray()
        assertContentEquals(byteArrayOf(3, 'Z'.code.toByte(), 0, '6'.code.toByte(), 0, 0, 0, 0), b)
        val r = PtpReader(b)
        assertEquals("Z6", r.string()); assertEquals("", r.string())
    }

    @Test
    fun `lecture hors limite rejetee`() {
        assertFailsWith<PtpFormatException> { PtpReader(byteArrayOf(1, 2, 3)).u32() }
        // Tableau annonçant plus d'éléments que de données disponibles
        assertFailsWith<PtpFormatException> { PtpReader(PtpWriter().u32(1000).toByteArray()).u16Array() }
    }

    @Test
    fun `valeurs typees signees, tableaux et chaines`() {
        val cases = listOf(
            DataType.INT8 to PtpValue.Num(-5), DataType.UINT8 to PtpValue.Num(250),
            DataType.INT16 to PtpValue.Num(-1000), DataType.UINT16 to PtpValue.Num(65000),
            DataType.INT32 to PtpValue.Num(-70000), DataType.UINT32 to PtpValue.Num(0xFFFFFFF0L),
            DataType.UINT64 to PtpValue.Num(1L shl 40), DataType.STR to PtpValue.Str("Nikon"),
            (DataType.ARRAY_FLAG or DataType.UINT16) to PtpValue.Arr(listOf(1, 2, 65535)),
            DataType.UINT128 to PtpValue.Big(ByteArray(16) { it.toByte() }),
        )
        for ((type, v) in cases) assertEquals(v, decodeValue(type, encodeValue(type, v)), DataType.name(type))
    }

    @Test
    fun `DeviceInfo aller-retour`() {
        val info = DeviceInfo(100, 0xA, 100, "microsoft.com: 1.0;", 0, listOf(0x1001, 0x9201), listOf(0x4002), listOf(0x5007, 0xD100),
            listOf(0x3801), listOf(0x3801, 0x3000), "Fabricant", "Modèle", "1.00", "123456")
        assertEquals(info, DeviceInfo.decode(info.encode()))
        assertTrue(info.supportsOperation(0x9201))
    }

    @Test
    fun `DevicePropDesc plage, enumeration et sans forme`() {
        val range = DevicePropDesc(0x5010, DataType.INT16, true, PtpValue.Num(0), PtpValue.Num(-333),
            PropForm.Range(PtpValue.Num(-5000), PtpValue.Num(5000), PtpValue.Num(333)))
        val enum = DevicePropDesc(0x5007, DataType.UINT16, true, PtpValue.Num(400), PtpValue.Num(560),
            PropForm.Enumeration(listOf(400, 560, 800).map { PtpValue.Num(it.toLong()) }))
        val none = DevicePropDesc(0x5011, DataType.STR, true, PtpValue.Str(""), PtpValue.Str("20261130T120000"), PropForm.None)
        for (d in listOf(range, enum, none)) assertEquals(d, DevicePropDesc.decode(d.encode()))
    }

    @Test
    fun `DevicePropDesc sans octet FormFlag tolere`() {
        val full = DevicePropDesc(0x5001, DataType.UINT8, false, PtpValue.Num(0), PtpValue.Num(80), PropForm.None).encode()
        assertEquals(PropForm.None, DevicePropDesc.decode(full.copyOf(full.size - 1)).form)
    }

    @Test
    fun `evenements Nikon GetEvent`() {
        val data = PtpWriter().u16(2).u16(Evt.DEVICE_PROP_CHANGED).u32(Prop.F_NUMBER).u16(Evt.OBJECT_ADDED).u32(0x10001).toByteArray()
        assertEquals(listOf(NikonEvent(Evt.DEVICE_PROP_CHANGED, Prop.F_NUMBER), NikonEvent(Evt.OBJECT_ADDED, 0x10001)), decodeNikonEvents(data))
        assertEquals(emptyList(), decodeNikonEvents(ByteArray(0)))
    }

    @Test
    fun `libelles lisibles`() {
        assertEquals("START_LIVE_VIEW(0x9201)", PtpNames.op(0x9201))
        assertEquals("DEVICE_BUSY(0x2019)", PtpNames.resp(0x2019))
        assertEquals("0xD1A2", PtpNames.prop(0xD1A2))
    }
}
