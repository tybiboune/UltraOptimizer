package dev.zremote.camera

import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LightTrailTest {
    private val w = 300
    private val h = 200
    private val bgLevel = 30
    private fun background() = IntArray(w * h) { (bgLevel shl 16) or (bgLevel shl 8) or bgLevel }

    /** Vue : le fond, plus le tracé du dessin de [t0] à [t1] (ms), en orange, 3 px d'épaisseur. */
    private fun frame(plan: LightPlan, t0: Long, t1: Long): IntArray {
        val px = background()
        var t = t0
        while (t <= t1) {
            val c = plan.at(t)
            if (c.on) for (dy in -1..1) for (dx in -1..1) {
                val x = (c.x * w).toInt() + dx; val y = (c.y * h).toInt() + dy
                if (x in 0 until w && y in 0 until h) px[y * w + x] = 0xFFB040
            }
            t += 5
        }
        return px
    }

    private val drawing = LightDrawing.preset(LpPreset.CIRCLE, w.toFloat() / h)
    private val plan = requireNotNull(drawing.plan(LpPace.EVEN, 10_000))

    @Test fun `trainee isolee du fond, orientee, couleur et epaisseur`() {
        val bg = background()
        val px = frame(plan, 1_000, 1_500)
        val m = LightTrail.mask(px, bg)
        val a = plan.at(1_000); val b = plan.at(1_500)
        val s = assertNotNull(LightTrail.streak(px, m, w, h, a.x * w, a.y * h))
        assertTrue(hypot(s.sx - a.x * w, s.sy - a.y * h) < 4, "début ${s.sx},${s.sy} vs ${a.x * w},${a.y * h}")
        assertTrue(hypot(s.ex - b.x * w, s.ey - b.y * h) < 4, "fin")
        assertEquals(0xFFB040, s.color)
        assertTrue(s.width in 2f..5f, "épaisseur ${s.width}")
        // Sans lumière : rien ; la scène seule n'est pas une traînée
        assertNull(LightTrail.streak(bg, LightTrail.mask(bg, bg), w, h))
    }

    @Test fun `pont - suit la courbe du dessin, de bout reel a debut reel`() {
        val bg = background()
        // Vues de 500 ms, 200 ms de temps mort ; la seconde vue un peu décalée (geste réel imparfait)
        val f1 = frame(plan, 1_000, 1_500)
        val f2 = frame(plan, 1_700, 2_200).let { p -> IntArray(p.size) { i -> val x = i % w; val y = i / w; if (x >= 3 && y >= 2) p[(y - 2) * w + x - 3] else bg[i] } }
        val s1 = assertNotNull(LightTrail.streak(f1, LightTrail.mask(f1, bg), w, h, plan.at(1_000).x * w, plan.at(1_000).y * h))
        val s2 = assertNotNull(LightTrail.streak(f2, LightTrail.mask(f2, bg), w, h, s1.ex, s1.ey))
        val br = assertNotNull(LightTrail.bridge(s1, s2, 1_500, 1_700, plan, w, h))
        assertEquals(s1.ex to s1.ey, br.first())
        assertEquals(s2.sx to s2.sy, br.last())
        // Au milieu, le pont reste sur le cercle (à quelques pixels du dessin au même instant)
        val mid = br[br.size / 2]; val c = plan.at(1_600)
        assertTrue(hypot(mid.first - c.x * w, mid.second - c.y * h) < 5, "milieu $mid vs ${c.x * w},${c.y * h}")
    }

    @Test fun `pas de pont - lumiere eteinte ou bouts trop loin`() {
        val star = requireNotNull(LightDrawing.preset(LpPreset.SMILEY, w.toFloat() / h).plan(LpPace.EVEN, 10_000))
        // Temps mort pendant un passage lumière éteinte (entre deux traits du sourire)
        val off = (0L..10_000L step 20).first { !star.at(it).on && star.at(it - 300).on }
        val a = Streak(10f, 10f, 20f, 20f, 0xFFFFFF, 3f, 30); val b = Streak(30f, 30f, 40f, 40f, 0xFFFFFF, 3f, 30)
        assertNull(LightTrail.bridge(a, b, off - 100, off + 100, star, w, h))
        // Même trait, mais l'autre bout du cadre : pas le même geste
        val far = Streak(w - 5f, h - 5f, w - 1f, h - 1f, 0xFFFFFF, 3f, 30)
        val c0 = plan.at(1_500); val a2 = Streak(c0.x * w - 5, c0.y * h, c0.x * w, c0.y * h, 0xFFFFFF, 3f, 30)
        assertNull(LightTrail.bridge(a2, far, 1_500, 1_600, plan, w, h))
    }

    @Test fun `sans dessin - courbe d'Hermite dans le prolongement`() {
        val a = Streak(10f, 100f, 50f, 100f, 0xFFFFFF, 3f, 40)
        val b = Streak(60f, 100f, 100f, 100f, 0xFFFFFF, 3f, 40)
        val br = assertNotNull(LightTrail.bridge(a, b, 0, 100, null, w, h))
        assertTrue(br.all { kotlin.math.abs(it.second - 100f) < 0.5f } && br.first().first == 50f && br.last().first == 60f)
    }

    @Test fun `trainee courbe - bouts reels le long du dessin, pas le diametre`() {
        // Plus d'un demi-cercle dans une seule vue : les deux points les plus éloignés ne sont pas les bouts
        val bg = background()
        val px = frame(plan, 1_000, 7_000)
        val m = LightTrail.mask(px, bg)
        val a = plan.at(1_000); val b = plan.at(7_000)
        val s = assertNotNull(LightTrail.streakAlong(px, m, w, h, plan, 1_000, 7_000))
        assertTrue(hypot(s.sx - a.x * w, s.sy - a.y * h) < 8, "début ${s.sx},${s.sy} vs ${a.x * w},${a.y * h}")
        assertTrue(hypot(s.ex - b.x * w, s.ey - b.y * h) < 8, "fin ${s.ex},${s.ey} vs ${b.x * w},${b.y * h}")
        // Un reflet loin du tracé ne déplace pas les bouts
        val glare = px.copyOf().also { p -> for (y in 5..9) for (x in 5..9) p[y * w + x] = 0xFFFFFF }
        val g = assertNotNull(LightTrail.streakAlong(glare, LightTrail.mask(glare, bg), w, h, plan, 1_000, 7_000))
        assertTrue(hypot(g.sx - s.sx, g.sy - s.sy) < 2 && hypot(g.ex - s.ex, g.ey - s.ey) < 2)
    }

    @Test fun `pas de pont - bouts loin du dessin a ces instants`() {
        val c0 = plan.at(1_500); val c1 = plan.at(1_700)
        val a = Streak(c0.x * w - 4, c0.y * h, c0.x * w + 60, c0.y * h, 0xFFFFFF, 3f, 30)       // fin à 60 px du dessin
        val b = Streak(c1.x * w, c1.y * h, c1.x * w + 3, c1.y * h, 0xFFFFFF, 3f, 30)
        assertNull(LightTrail.bridge(a, b, 1_500, 1_700, plan, w, h))
    }

    @Test fun `ecart au dessin`() {
        val bg = background()
        val px = frame(plan, 3_000, 3_500)
        val s = assertNotNull(LightTrail.streak(px, LightTrail.mask(px, bg), w, h))
        assertTrue(assertNotNull(LightTrail.deviation(s, 3_000, 3_500, plan, w, h)) < 0.03f)
        val moved = s.copy(sx = s.sx + 60, ex = s.ex + 60)
        assertTrue(assertNotNull(LightTrail.deviation(moved, 3_000, 3_500, plan, w, h)) > 0.2f)
    }
}

class LightStackTest {
    private val w = 300
    private val h = 200

    @Test fun `vues enchainees - trait continu malgre les temps morts`() {
        val drawing = LightDrawing.preset(LpPreset.CIRCLE, w.toFloat() / h)
        val plan = requireNotNull(drawing.plan(LpPace.EVEN, 6_000))
        val bg = IntArray(w * h) { 0x1E1E1E }
        fun frame(t0: Long, t1: Long) = bg.copyOf().also { px ->
            var t = t0
            while (t <= t1) {
                val c = plan.at(t)
                if (c.on) for (dy in -1..1) for (dx in -1..1) {
                    val x = (c.x * w).toInt() + dx; val y = (c.y * h).toInt() + dy
                    if (x in 0 until w && y in 0 until h) px[y * w + x] = 0xFFB040
                }
                t += 5
            }
        }
        val stack = LightStack(plan, w, h)
        stack.add(bg.copyOf(), -1_000, -500)                     // fond, lumière éteinte
        var t = 0L
        while (t < 5_000) { stack.add(frame(t, t + 500), t, t + 500); t += 700 }   // 500 ms de pose, 200 ms de temps mort
        assertTrue(stack.bridges >= 6, "ponts ${stack.bridges}")
        // Au milieu de chaque temps mort, le cercle est éclairé
        t = 500
        while (t < 4_800) {
            val c = plan.at(t + 100)
            val i = (c.y * h).toInt() * w + (c.x * w).toInt()
            assertTrue((stack.image[i] shr 16 and 0xFF) > 100, "trou à ${t + 100} ms")
            t += 700
        }
    }
}
