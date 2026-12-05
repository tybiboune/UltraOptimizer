package dev.zremote.camera

import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AutoTriggerTest {
    private val w = 160; private val h = 106
    private val rnd = java.util.Random(1)
    private val scene = IntArray(w * h) { 60 + rnd.nextInt(120) }

    private fun frame(gain: Int = 0, noise: Int = 4, box: Pair<Int, Int>? = null) = Luma(w, h, IntArray(w * h) { i ->
        val x = i % w; val y = i / w
        if (box != null && x in box.first until box.first + 20 && y in box.second until box.second + 20) 250
        else (scene[i] + gain + rnd.nextInt(2 * noise + 1) - noise).coerceIn(0, 255)
    })

    @Test
    fun `mouvement detecte, bruit et exposition ignores`() {
        val t = AutoTrigger(TriggerKind.MOTION, 3)
        assertFalse(t.feed(frame()))
        repeat(20) { assertFalse(t.feed(frame()), "bruit") }
        // L'exposition automatique éclaircit toute l'image : pas un mouvement
        repeat(5) { assertFalse(t.feed(frame(gain = 25)), "exposition") }
        // Un sujet (20 × 20 px, 2,4 % de l'image) entre dans le champ
        assertTrue(t.feed(frame(gain = 25, box = 40 to 40)))
        assertTrue(t.level >= 100)
        // Peu sensible : le même petit sujet ne suffit pas
        val calm = AutoTrigger(TriggerKind.MOTION, 1)
        calm.feed(frame()); assertFalse(calm.feed(frame(box = 40 to 40)))
    }

    @Test
    fun `eclair detecte, lever du jour ignore`() {
        val t = AutoTrigger(TriggerKind.LIGHTNING, 3)
        t.feed(frame())
        // Lumière qui monte lentement : la référence suit
        for (g in 0..40 step 2) assertFalse(t.feed(frame(gain = g)), "progressif $g")
        assertTrue(t.feed(frame(gain = 40 + 60)))
    }

    @Test
    fun `son detecte au-dessus du bruit ambiant`() {
        fun tone(amp: Double) = ShortArray(1600) { (amp * sin(2 * PI * 440 * it / 16_000.0) + rnd.nextGaussian() * 200).toInt().toShort() }
        val t = AutoTrigger(TriggerKind.SOUND, 3)
        repeat(10) { assertFalse(t.feed(tone(0.0))) }
        assertFalse(t.feed(tone(800.0)), "à peine plus fort")
        assertTrue(t.feed(tone(20_000.0)), "claquement")
        assertEquals(-90f, AutoTrigger.dbfs(0.0))
    }
}
