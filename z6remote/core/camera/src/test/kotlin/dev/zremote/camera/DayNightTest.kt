package dev.zremote.camera

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.pow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DayNightTest {
    private fun ev(a: Double, b: Double) = ln(b / a) / ln(2.0)

    @Test
    fun `rampe suit un coucher de soleil sans saut`() {
        val r = DayNightRamp()
        var exposure = 0.0 // IL réglés (cumul)
        val brightness = { scene: Double -> 255.0 * (0.18 * 2.0.pow(scene + exposure)).pow(1 / 2.2) } // luminance médiane
        assertEquals(0.0, r.correction(brightness(0.0)))
        var scene = 0.0
        repeat(200) {
            scene -= 0.05 // la scène perd 10 IL en 200 vues
            val c = r.correction(brightness(scene))
            assertTrue(abs(c) <= 1.0 / 3 + 1e-9)
            exposure += c; r.applied(c)
        }
        // Les trois quarts environ de l'assombrissement compensés : la nuit reste plus sombre que le jour
        assertTrue(exposure in 6.5..8.5, "compensé $exposure IL")
    }

    @Test
    fun `vitesse puis iso pour eclaircir, iso d'abord pour assombrir`() {
        // 1/2 s, ISO 100, pose au plus 4 s : +4 IL → 4 s (+3) puis ISO 200 (+1)
        val (s, i) = DayNightRamp.split(4.0, .5, 100.0, 4.0, 100.0, 6400.0)
        assertEquals(4.0, s, 1e-9); assertEquals(200.0, i, 1e-6)
        // Assombrir depuis 4 s ISO 800 : l'ISO redescend à 100 (−3), puis la vitesse (−1)
        val (s2, i2) = DayNightRamp.split(-4.0, 4.0, 800.0, 4.0, 100.0, 6400.0)
        assertEquals(100.0, i2, 1e-6); assertEquals(2.0, s2, 1e-9)
        assertEquals(-4.0, ev(4.0 * 800, s2 * i2), 1e-9)
        // Butées : rien au-delà de ISO max
        val (s3, i3) = DayNightRamp.split(3.0, 4.0, 6400.0, 4.0, 100.0, 6400.0)
        assertEquals(4.0, s3); assertEquals(6400.0, i3)
        assertEquals(64.0, Luma(4, 4, IntArray(16) { if (it < 9) 64 else 200 }).median())
    }

    @Test
    fun `calendrier du soleil et lune`() {
        val paris = ZoneId.of("Europe/Paris")
        val d = Sun.day(LocalDate.of(2026, 6, 21), 48.8566, 2.3522, paris)
        fun hm(t: java.time.ZonedDateTime?) = t!!.hour * 60 + t.minute
        assertEquals(5 * 60 + 47.0, hm(d.sunrise).toDouble(), 3.0)
        assertEquals(21 * 60 + 58.0, hm(d.sunset).toDouble(), 3.0)
        // Ordre du soir : heure dorée, coucher, heure bleue
        assertTrue(d.goldenEveningStart!! < d.sunset && d.sunset!! < d.blueEveningStart && d.blueEveningStart!! < d.blueEveningEnd)
        assertTrue(d.blueMorningStart!! < d.blueMorningEnd && d.blueMorningEnd!! < d.sunrise && d.sunrise!! < d.goldenMorningEnd)
        // Hauteur du soleil au début de l'heure dorée : 6°
        assertEquals(6.0, Sun.elevation(d.goldenEveningStart, 48.8566, 2.3522), .3)
        // Tromsø en juin : ni coucher ni heure bleue
        val t = Sun.day(LocalDate.of(2026, 6, 21), 69.65, 18.96, ZoneId.of("Europe/Oslo"))
        assertNull(t.sunset); assertNull(t.blueEveningEnd)
        // Pleine lune du 3 janvier 2026 (10 h 03 UTC), nouvelle lune du 18 janvier 2026 (19 h 52 UTC)
        Sun.moon(Instant.parse("2026-01-03T10:03:00Z")).let { assertEquals(.5, it.age, .02); assertTrue(it.lit > .99) }
        Sun.moon(Instant.parse("2026-01-18T19:52:00Z")).let { assertTrue(it.age < .02 || it.age > .98, "${it.age}"); assertTrue(it.lit < .01) }
    }
}
