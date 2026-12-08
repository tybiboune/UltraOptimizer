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
        val t = AutoTrigger(TriggerKind.MOTION)
        assertFalse(t.feed(frame()))
        repeat(20) { assertFalse(t.feed(frame()), "bruit") }
        // L'exposition automatique éclaircit toute l'image : pas un mouvement
        repeat(5) { assertFalse(t.feed(frame(gain = 25)), "exposition") }
        // Un sujet (20 × 20 px, 2,4 % de l'image) entre dans le champ
        assertTrue(t.feed(frame(gain = 25, box = 40 to 40)))
        assertTrue(t.level >= t.threshold)
        // Seuil relevé : le même petit sujet ne suffit pas
        val calm = AutoTrigger(TriggerKind.MOTION, threshold = 80)
        calm.feed(frame()); assertFalse(calm.feed(frame(box = 40 to 40)))
        // Seuil abaissé pendant la surveillance : il suffit
        calm.threshold = 40
        assertTrue(calm.feed(frame(box = 40 to 40)))
    }

    @Test
    fun `eclair detecte, lever du jour ignore`() {
        val t = AutoTrigger(TriggerKind.LIGHTNING)
        t.feed(frame())
        // Lumière qui monte lentement : la référence suit
        for (g in 0..40 step 2) assertFalse(t.feed(frame(gain = g)), "progressif $g")
        assertTrue(t.feed(frame(gain = 40 + 60)))
    }

    @Test
    fun `son detecte au-dessus du bruit ambiant`() {
        fun tone(amp: Double) = ShortArray(1600) { (amp * sin(2 * PI * 440 * it / 16_000.0) + rnd.nextGaussian() * 200).toInt().toShort() }
        val t = AutoTrigger(TriggerKind.SOUND)
        repeat(10) { assertFalse(t.feed(tone(0.0))) }
        assertFalse(t.feed(tone(800.0)), "à peine plus fort")
        assertTrue(t.feed(tone(20_000.0)), "claquement")
        assertEquals(-90f, AutoTrigger.dbfs(0.0))
    }

    @Test
    fun `zone de detection, le reste du cadre ignore`() {
        // Moitié droite seulement : un sujet à gauche ne compte pas, à droite oui
        val t = AutoTrigger(TriggerKind.MOTION, zone = TriggerZone(left = 0.5f))
        t.feed(frame())
        assertFalse(t.feed(frame(box = 20 to 40)), "hors zone")
        assertTrue(t.feed(frame(box = 110 to 40)), "dans la zone")
        // Zone changée : nouvelle référence, puis détection à gauche
        t.zone = TriggerZone(right = 0.5f)
        assertFalse(t.feed(frame()))
        assertTrue(t.feed(frame(box = 20 to 40)))
        // Éclair dans le haut du cadre seulement : un flash en bas est ignoré
        val sky = AutoTrigger(TriggerKind.LIGHTNING, zone = TriggerZone(bottom = 0.3f))
        sky.feed(frame())
        assertFalse(sky.feed(Luma(w, h, IntArray(w * h) { if (it / w > h / 2) 255 else scene[it] })), "flash hors zone")
        assertTrue(sky.feed(Luma(w, h, IntArray(w * h) { if (it / w < h / 4) 255 else scene[it] })), "flash dans la zone")
    }

    @Test
    fun `eclair de nuit, vue nettement plus claire`() {
        assertFalse(NightFlash.isFlash(80.0, emptyList()), "première vue : pas de référence")
        val calm = listOf(20.0, 22.0, 21.0, 60.0, 19.0, 21.0)
        assertTrue(NightFlash.isFlash(40.0, calm))
        assertFalse(NightFlash.isFlash(25.0, calm), "bruit, voiture lointaine")
        assertFalse(NightFlash.isFlash(3.0 * 1.4, listOf(3.0)), "nuit noire : écart trop faible")
    }

    @Test
    fun `zone remise dans l'ordre et jauge bornee`() {
        val z = TriggerZone(0.9f, 0.8f, 0.1f, 0.81f).normalized()
        assertEquals(0.1f, z.left); assertEquals(0.9f, z.right)
        assertTrue(z.bottom - z.top >= TriggerZone.MIN - 1e-6f)
        assertTrue(TriggerZone().full && !z.full)
        assertEquals(0, AutoTrigger.motionLevel(0f))
        assertEquals(100, AutoTrigger.motionLevel(0.5f))
        assertEquals(50, AutoTrigger.stepLevel(18f))
    }
}
