package dev.zremote.camera

import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class LightFollowerTest {
    private val drawing = LightDrawing.preset(LpPreset.HEART)
    private val plan = requireNotNull(drawing.plan(LpPace.EVEN, 10_000))
    private val tol = LightFollower.tolerance(drawing, 1)

    /** Vue du téléphone : autre angle (rotation, échelle, décalage, miroir), réaction en retard, bruit. */
    private fun seen(t: Long, mirror: Boolean, rnd: Random, lag: Long = 200): FloatArray {
        val c = plan.at(t - lag)
        val a = 0.35; val s = 0.55
        val x = c.x * drawing.aspect; val y = if (mirror) -c.y else c.y
        val px = s * (x * cos(a) - y * sin(a)) + 0.2 + rnd.nextDouble(-0.01, 0.01)
        val py = s * (x * sin(a) + y * cos(a)) + 0.3 + rnd.nextDouble(-0.01, 0.01)
        return floatArrayOf((px / (4f / 3f)).toFloat(), py.toFloat())
    }

    private fun run(f: LightFollower, until: Long = plan.totalMs, obs: (Long) -> FloatArray?): List<LpFollow> {
        val out = ArrayList<LpFollow>()
        var t = 0L
        while (t <= until) { val o = obs(t); out += f.add(t, o?.get(0), o?.get(1)); t += 66 }
        return out
    }

    @Test fun `trace suivi sous un autre angle - jamais hors du motif, recale`() {
        for (mirror in listOf(false, true)) {
            val f = LightFollower(plan, 4f / 3f, tol)
            val r = run(f) { t -> if (plan.at(t).on) seen(t, mirror, Random(t)) else null }
            assertTrue(LpFollow.OFF_TRACK !in r && LpFollow.LOST !in r, "miroir=$mirror : $r")
            assertTrue(LpFollow.ON_TRACK in r, "recalage obtenu")
            assertTrue(requireNotNull(f.deviation) < tol / 2, "écart ${f.deviation}")
            val p = assertNotNull(f.position); val c = plan.at(plan.totalMs - 200)
            assertTrue(kotlin.math.abs(p[0] - c.x) < 0.1 && kotlin.math.abs(p[1] - c.y) < 0.1, "position recalée ${p.toList()} vs ${c.x},${c.y}")
        }
    }

    @Test fun `recalage de l'image du telephone - le point vu tombe sur le trace`() {
        for (mirror in listOf(false, true)) {
            val f = LightFollower(plan, 4f / 3f, tol)
            assertEquals(null, f.warp())
            run(f) { t -> if (plan.at(t).on) seen(t, mirror, Random(t)) else null }
            val m = assertNotNull(f.warp())
            val t = plan.totalMs - 400
            val o = seen(t, mirror, Random(1), lag = 0)
            val x = m[0] * o[0] + m[1] * o[1] + m[2]; val y = m[3] * o[0] + m[4] * o[1] + m[5]
            val c = plan.at(t)
            assertTrue(kotlin.math.abs(x - c.x) < 0.05 && kotlin.math.abs(y - c.y) < 0.05, "miroir=$mirror : ($x, $y) vs (${c.x}, ${c.y})")
        }
    }

    @Test fun `lumiere qui s'eloigne du motif - hors du motif`() {
        val f = LightFollower(plan, 4f / 3f, tol)
        val drift = plan.totalMs / 2
        val r = run(f) { t -> seen(t, false, Random(t)).also { if (t > drift) { it[0] += 0.35f; it[1] += 0.2f } } }
        val first = r.indexOf(LpFollow.OFF_TRACK) * 66L
        assertTrue(first > drift, "pas avant l'écart : $first")
        assertTrue(first < drift + 1_500, "vite détecté : $first")
    }

    @Test fun `lumiere perdue pendant un trait`() {
        val f = LightFollower(plan, 4f / 3f, tol)
        val r = run(f, 6_000) { t -> if (t < 2_000) seen(t, false, Random(t)) else null }
        assertEquals(LpFollow.LOST, r.last())
        assertTrue(f.seen)
    }

    @Test fun `lampe fixe dans la scene - jamais sur le motif`() {
        val f = LightFollower(plan, 4f / 3f, tol)
        val r = run(f) { floatArrayOf(0.5f, 0.5f) }
        assertTrue(LpFollow.ON_TRACK !in r)
        assertEquals(LpFollow.OFF_TRACK, r.last())
    }

    @Test fun `tolerance selon la taille du dessin`() {
        assertTrue(LightFollower.tolerance(drawing, 0) > LightFollower.tolerance(drawing, 2))
        assertEquals(0.3f * 0.3f, LightFollower.tolerance(LightDrawing(emptyList()), 1), 1e-6f)
    }
}
