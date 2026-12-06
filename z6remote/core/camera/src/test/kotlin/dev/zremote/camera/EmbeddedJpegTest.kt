package dev.zremote.camera

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class EmbeddedJpegTest {
    /** TIFF petit-boutiste : IFD0 (vignette de 100 octets), sous-IFD (JPEG de 5 000 octets), données brutes. */
    private fun nef(little: Boolean = true): ByteArray {
        val out = ByteArray(8_000)
        fun put16(o: Int, v: Int) { if (little) { out[o] = v.toByte(); out[o + 1] = (v shr 8).toByte() } else { out[o] = (v shr 8).toByte(); out[o + 1] = v.toByte() } }
        fun put32(o: Int, v: Int) { if (little) { put16(o, v and 0xFFFF); put16(o + 2, v ushr 16) } else { put16(o, v ushr 16); put16(o + 2, v and 0xFFFF) } }
        fun entry(o: Int, tag: Int, type: Int, count: Int, value: Int) { put16(o, tag); put16(o + 2, type); put32(o + 4, count); if (type == 3) put16(o + 8, value) else put32(o + 8, value) }
        out[0] = if (little) 'I'.code.toByte() else 'M'.code.toByte(); out[1] = out[0]
        put16(2, 42); put32(4, 8)
        // IFD0 : vignette en 1 000, sous-IFD en 200
        put16(8, 3)
        entry(10, 0x201, 4, 1, 1_000); entry(22, 0x202, 4, 1, 100); entry(34, 0x14A, 4, 1, 200)
        put32(46, 0)
        // Sous-IFD : JPEG pleine définition en 2 000
        put16(200, 2)
        entry(202, 0x201, 4, 1, 2_000); entry(214, 0x202, 3, 1, 5_000)
        put32(226, 0)
        for (o in intArrayOf(1_000, 2_000)) { out[o] = 0xFF.toByte(); out[o + 1] = 0xD8.toByte() }
        return out
    }

    private fun src(b: ByteArray) = EmbeddedJpeg.Source { pos, n -> if (pos >= b.size) null else b.copyOfRange(pos.toInt(), minOf(b.size, pos.toInt() + n)) }

    @Test fun `le plus grand JPEG, dans le sous-IFD`() {
        val b = nef()
        assertEquals(2_000L to 5_000, EmbeddedJpeg.largest(src(b), b.size.toLong()))
        val m = nef(little = false)
        assertEquals(2_000L to 5_000, EmbeddedJpeg.largest(src(m), m.size.toLong()))
    }

    @Test fun `pas un TIFF, ou JPEG sans en-tete`() {
        assertNull(EmbeddedJpeg.largest(src(ByteArray(100)), 100))
        val b = nef().also { it[2_000] = 0 }
        assertEquals(1_000L to 100, EmbeddedJpeg.largest(src(b), b.size.toLong()))
    }
}
