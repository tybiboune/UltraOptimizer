package dev.zremote.ptpip

import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MdnsTest {
    private class W {
        val o = ByteArrayOutputStream()
        fun u16(v: Int) = apply { o.write(v shr 8 and 0xFF); o.write(v and 0xFF) }
        fun u32(v: Int) = apply { u16(v ushr 16); u16(v and 0xFFFF) }
        fun name(n: String) = apply { n.split('.').forEach { o.write(it.length); o.write(it.toByteArray()) }; o.write(0) }
        fun ptr(at: Int) = apply { o.write(0xC0 or (at shr 8)); o.write(at and 0xFF) }
        fun raw(b: ByteArray) = apply { o.write(b) }
        val size get() = o.size()
    }

    /** Réponse type d'un Z : PTR → instance, SRV (port 15740), TXT (apps=PAIR), A 192.168.1.1 ; noms compressés. */
    private fun response(apps: String): ByteArray {
        val w = W().u16(0).u16(0x8400).u16(0).u16(1).u16(0).u16(3)
        val svc = w.size; w.name("_ptp._tcp.local").u16(12).u16(1).u32(120)
        val inst = W().raw(byteArrayOf(9)).raw("Z6_3_2399".toByteArray()).ptr(svc).o.toByteArray()
        w.u16(inst.size); val instAt = w.size; w.raw(inst)
        val hostName = W().name("Z6-3.local").o.toByteArray()
        w.ptr(instAt).u16(33).u16(0x8001).u32(120).u16(6 + hostName.size).u16(0).u16(0).u16(15740); val hostAt = w.size; w.raw(hostName)
        val txt = listOf("apps=$apps", "guid=04b0").flatMap { listOf(it.length.toByte()) + it.toByteArray().toList() }.toByteArray()
        w.ptr(instAt).u16(16).u16(0x8001).u32(120).u16(txt.size).raw(txt)
        w.ptr(hostAt).u16(1).u16(0x8001).u32(120).u16(4).raw(byteArrayOf(192.toByte(), 168.toByte(), 1, 1))
        return w.o.toByteArray()
    }

    @Test
    fun `requete PTR _ptp _tcp`() {
        val q = Mdns.query()
        assertEquals(1, q[5].toInt()); assertTrue(String(q).contains("_ptp"))
        assertEquals(listOf(0, 12, 0, 1), q.takeLast(4).map { it.toInt() })
    }

    @Test
    fun `service annonce - adresse, port et etat d'appairage`() {
        val s = Mdns.parse(response("PAIR")).single()
        assertEquals("Z6_3_2399", s.instance)
        assertEquals("192.168.1.1", s.ip); assertEquals(15740, s.port); assertEquals(true, s.needsPairing)
        assertEquals(false, Mdns.parse(response("\$DSC")).single().needsPairing)
    }

    @Test
    fun `paquet illisible - rien`() {
        assertEquals(emptyList(), Mdns.parse(byteArrayOf(1, 2, 3)))
        assertNull(Mdns.Service("x").needsPairing)
    }
}
