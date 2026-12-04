package dev.zremote.camera

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.fail

/** Entrées utilisateur et fichiers importés : refus propre (IllegalArgumentException), jamais de plantage. */
class ParserFuzzTest {
    private val rnd = Random(77)

    private fun text(n: Int) = buildString { repeat(n) { append("{}[]\":,0123456789abc \nLUT_3D_SIZE TITLE format presets type steps -.e".random(rnd)) } }

    private fun admits(label: String, input: String, block: (String) -> Unit) {
        try { block(input) } catch (_: IllegalArgumentException) {} catch (t: Throwable) { fail("$label « ${input.take(80)} » : $t") }
    }

    @Test
    fun `presets, scenarios, sauvegardes et LUT`() {
        val preset = PresetCodec.encode(listOf(Preset("x", listOf(PresetValue(0x5007, 400)))))
        val script = ScriptCodec.encode(Script("s", listOf(Step.Capture(2, 100), Step.Repeat(2, listOf(Step.Wait(5))))))
        val lut = "LUT_3D_SIZE 2\n" + "0 0 0\n".repeat(8)
        repeat(1_500) {
            val mutate = { s: String -> s.toCharArray().also { c -> repeat(3) { c[rnd.nextInt(c.size)] = "{}\"0-x\n".random(rnd) } }.concatToString() }
            admits("preset", if (it % 2 == 0) text(rnd.nextInt(0, 200)) else mutate(preset)) { PresetCodec.decode(it) }
            admits("scénario", if (it % 2 == 0) text(rnd.nextInt(0, 200)) else mutate(script)) { ScriptCodec.decode(it) }
            admits("sauvegarde", text(rnd.nextInt(0, 200))) { ConfigBackup.decode(it) }
            admits("LUT", if (it % 2 == 0) text(rnd.nextInt(0, 200)) else mutate(lut)) { CubeLut.parse(it) }
        }
    }

    @Test
    fun `JPEG et grilles aleatoires`() {
        repeat(3_000) {
            val b = rnd.nextBytes(rnd.nextInt(0, 120)).also { if (it.size > 2 && rnd.nextBoolean()) { it[0] = 0xFF.toByte(); it[1] = 0xD8.toByte() } }
            try { JpegInfo.size(b); LiveViewFrame.findJpegStart(b) } catch (t: Throwable) { fail("JPEG ${b.size} o : $t") }
        }
    }
}
