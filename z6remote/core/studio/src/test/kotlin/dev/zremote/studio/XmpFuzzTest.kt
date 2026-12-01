package dev.zremote.studio

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.fail

/** JPEG corrompus : lecture XMP sans plantage, insertion refusée proprement. */
class XmpFuzzTest {
    @Test
    fun `segments JPEG aleatoires`() {
        val rnd = Random(9)
        repeat(5_000) {
            val b = rnd.nextBytes(rnd.nextInt(4, 200)).also { b ->
                b[0] = 0xFF.toByte(); b[1] = 0xD8.toByte()
                if (rnd.nextBoolean()) { b[2] = 0xFF.toByte(); b[3] = 0xE1.toByte() }
            }
            try { Xmp.readJpeg(b) } catch (t: Throwable) { fail("readJpeg ${b.size} o : $t") }
            try { Xmp.injectJpeg(b, "<x/>") } catch (_: IllegalArgumentException) {} catch (t: Throwable) { fail("injectJpeg ${b.size} o : $t") }
        }
    }
}
