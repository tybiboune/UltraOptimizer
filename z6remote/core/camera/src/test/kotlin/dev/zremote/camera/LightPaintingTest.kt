package dev.zremote.camera

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LightPaintingTest {
    // Deux traits horizontaux : le premier dessiné en 1 s, le second (deux fois plus long) en 1 s aussi
    private val a = listOf(LpPoint(.1f, .2f, 0), LpPoint(.3f, .2f, 1_000))
    private val b = listOf(LpPoint(.1f, .6f, 3_000), LpPoint(.5f, .6f, 3_500), LpPoint(.5f, .8f, 4_000))
    private val d = LightDrawing(listOf(a, b), aspect = 1.5f)

    @Test
    fun `duree voulue respectee, pause eteinte entre les traits`() {
        val p = assertNotNull(d.plan(LpPace.EVEN, 10_000))
        assertEquals(10_000, p.totalMs, "durée demandée")
        assertEquals(3, p.segments.size)
        val move = p.segments[1]
        assertFalse(move.on)
        assertTrue(move.d in LightDrawing.MIN_GAP..LightDrawing.MAX_GAP)
        // Vitesse régulière : temps proportionnel à la longueur
        val ratio = p.segments[2].d.toDouble() / p.segments[0].d
        assertTrue(abs(ratio - d.length(b) / d.length(a)) < .01, "ratio $ratio")
        // Rythme du dessin : même durée au doigt → même durée de tracé
        val q = assertNotNull(d.plan(LpPace.DRAWN, 10_000))
        assertTrue(abs(q.segments[0].d - q.segments[2].d) <= 1)
    }

    @Test
    fun `guide suit le dessin`() {
        val p = assertNotNull(d.plan(LpPace.EVEN, 10_000))
        val before = p.at(-500)
        assertFalse(before.on); assertEquals(.1f, before.x); assertEquals(.2f, before.y)
        val mid = p.at(p.segments[0].d / 2)
        assertTrue(mid.on); assertEquals(.2f, mid.x, 1e-3f); assertEquals(0, mid.stroke)
        val moving = p.at(p.segments[1].t0 + p.segments[1].d / 2)
        assertFalse(moving.on); assertTrue(moving.moveLeftMs > 0)
        assertEquals(.4f, moving.y, 1e-2f)
        val late = p.at(p.segments[2].t0 + p.segments[2].d - 1)
        assertTrue(late.on); assertEquals(1, late.stroke); assertEquals(.8f, late.y, 1e-2f)
        assertTrue(p.at(p.totalMs).end)
        // Rythme du dessin : à mi-temps du second trait, le doigt était au coin (instant 3 500 sur 3 000 → 4 000)
        val q = assertNotNull(d.plan(LpPace.DRAWN, 10_000))
        val corner = q.at(q.segments[2].t0 + q.segments[2].d / 2)
        assertEquals(.5f, corner.x, 1e-2f); assertEquals(.6f, corner.y, 1e-2f)
    }

    @Test
    fun `duree automatique, minimum, vide`() {
        val auto = assertNotNull(d.plan(LpPace.EVEN))
        val drawn = d.length(a) + d.length(b)
        assertTrue(auto.totalMs > (drawn * LightDrawing.AUTO_PER_UNIT).toLong())
        // Durée trop courte : chaque trait garde son minimum
        val short = assertNotNull(d.plan(LpPace.EVEN, 500))
        assertTrue(short.segments.filter { it.on }.all { it.d >= LightDrawing.MIN_STROKE / 2 })
        assertNull(LightDrawing(listOf(listOf(LpPoint(.5f, .5f, 0)))).plan(LpPace.EVEN))
    }

    @Test
    fun `codec et modeles`() {
        val back = assertNotNull(LightDrawing.decode(d.encode()))
        assertEquals(2, back.strokes.size); assertEquals(1.5f, back.aspect)
        assertEquals(b[1], back.strokes[1][1])
        assertNull(LightDrawing.decode("n'importe quoi"))
        assertTrue(assertNotNull(LightDrawing.decode("1.500#")).isEmpty)
        for (p in LpPreset.entries) {
            val pre = LightDrawing.preset(p)
            assertEquals(if (p == LpPreset.SMILEY) 4 else 1, pre.strokes.size, "$p")
            assertTrue(pre.strokes.flatten().all { it.x in 0f..1f && it.y in 0f..1f }, "$p dans le cadre")
            assertTrue(pre.extent in .2f..0.9f, "$p taille ${pre.extent}")
            assertNotNull(pre.plan(LpPace.EVEN, 8_000))
        }
        // Infini : un seul trait qui revient à son départ (le croisement, au centre), deux boucles de part et d'autre
        val inf = LightDrawing.preset(LpPreset.INFINITY).strokes[0]
        assertEquals(.5f, inf.first().x, 1e-3f); assertEquals(.5f, inf.first().y, 1e-3f)
        assertEquals(inf.first().x, inf.last().x, 1e-3f); assertEquals(inf.first().y, inf.last().y, 1e-3f)
        assertTrue(inf.any { it.x < .3f } && inf.any { it.x > .7f })
    }

    @Test
    fun `taille et position de la figure`() {
        val star = LightDrawing.preset(LpPreset.STAR)
        val e = star.extent
        val bigger = star.transformed(1.5f)
        assertEquals(e * 1.5f, bigger.extent, 1e-3f)
        // Centre gardé, rythme gardé
        val (b0, b1) = star.bounds()!!.let { (it[0] + it[2]) / 2 to (it[1] + it[3]) / 2 }
        val (c0, c1) = bigger.bounds()!!.let { (it[0] + it[2]) / 2 to (it[1] + it[3]) / 2 }
        assertEquals(b0, c0, 1e-3f); assertEquals(b1, c1, 1e-3f)
        assertEquals(star.strokes[0].map { it.t }, bigger.strokes[0].map { it.t })
        // Jamais plus grand que le cadre, jamais minuscule
        assertEquals(1f, star.transformed(50f).extent, 1e-3f)
        assertEquals(LightDrawing.MIN_EXTENT, star.transformed(.001f).extent, 1e-3f)
        // Déplacée contre le bord : ramenée entière dans le cadre
        val moved = star.transformed(1f, .9f, -.9f).bounds()!!
        assertEquals(1f, moved[2], 1e-3f); assertEquals(0f, moved[1], 1e-3f)
        assertEquals(e, star.transformed(1f, .9f, -.9f).extent, 1e-3f)
        assertTrue(LightDrawing(emptyList()).transformed(2f).isEmpty)
    }
}
