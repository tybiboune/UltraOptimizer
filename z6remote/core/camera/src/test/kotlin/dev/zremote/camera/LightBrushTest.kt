package dev.zremote.camera

import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LightBrushTest {
    private val aspect = 1.5f

    /** Normale de l'écran : cap [yawDeg] (0 : nord, positif vers l'est), site [pitchDeg]. */
    private fun normal(yawDeg: Double, pitchDeg: Double = 0.0): FloatArray {
        val y = Math.toRadians(yawDeg); val p = Math.toRadians(pitchDeg)
        return floatArrayOf((sin(y) * cos(p)).toFloat(), (cos(y) * cos(p)).toFloat(), sin(p).toFloat())
    }

    @Test fun `visee - le bras vers la gauche du peintre amene la lumiere a droite de la photo`() {
        val aim = BrushAim(60f, aspect)
        aim.calibrate(normal(20.0, 5.0))
        val (cx, cy) = aim.point(normal(20.0, 5.0))
        assertEquals(0.5f, cx, 1e-4f); assertEquals(0.5f, cy, 1e-4f)
        // Face à l'appareil (au nord), la gauche du peintre est l'ouest : cap qui diminue
        val (x, _) = aim.point(normal(20.0 - 30.0, 5.0))
        assertEquals(1f, x, 1e-3f)
        // Lever le bras : la lumière monte dans la photo ; même échelle en hauteur qu'en largeur
        val (_, y) = aim.point(normal(20.0, 15.0))
        assertEquals(0.5f - 10f / 60f * aspect, y, 1e-3f)
        // Passage du nord : pas de saut
        aim.calibrate(normal(179.0))
        assertEquals(0.5f - 2f / 60f, aim.point(normal(-179.0)).first, 1e-3f)
    }

    private val circle = LightDrawing.preset(LpPreset.CIRCLE, aspect)
    private val plan = requireNotNull(circle.plan(LpPace.EVEN, 10_000))

    /** Points du trait, serrés (le geste réel, échantillonné à la fréquence des capteurs). */
    private fun walk(stroke: List<LpPoint>, step: Int = 6): List<Pair<Float, Float>> = buildList {
        for (i in 1 until stroke.size) for (k in 0 until step) {
            val f = k.toFloat() / step
            add((stroke[i - 1].x + (stroke[i].x - stroke[i - 1].x) * f) to (stroke[i - 1].y + (stroke[i].y - stroke[i - 1].y) * f))
        }
        add(stroke.last().x to stroke.last().y)
    }

    @Test fun `rythme libre - rejoindre le debut, tracer allume, fin du dessin`() {
        val t = BrushTracker(plan, timed = false)
        val s0 = circle.strokes[0][0]
        // Loin du début : éteint, on rejoint
        val far = t.update(s0.x + 0.3f, s0.y + 0.3f, 0)
        assertEquals(BrushPhase.REACH, far.phase); assertTrue(!far.light)
        val events = ArrayList<BrushEvent>()
        var last: BrushState = far
        for ((x, y) in walk(circle.strokes[0])) { last = t.update(x, y, 0); last.event?.let { events += it } }
        assertEquals(BrushPhase.DONE, last.phase)
        assertEquals(listOf(BrushEvent.STROKE_START, BrushEvent.DONE), events)
        val score = t.score()
        assertTrue(score.coverage > 0.95f, "couverture ${score.coverage}")
        assertTrue(score.meanCross < 0.01f)
    }

    @Test fun `rythme libre - un ecart eteint l'ecran et n'avance pas le trace`() {
        val t = BrushTracker(plan, timed = false)
        val pts = walk(circle.strokes[0])
        for ((x, y) in pts.take(60)) t.update(x, y, 0)
        val (mx, my) = pts[60]
        val off = t.update(mx + 0.15f, my, 0)
        assertTrue(!off.light); assertEquals(BrushEvent.LEFT_PATH, off.event)
        assertTrue(off.cross > 0.1f)
        // Cible : le point du tracé où l'on s'est arrêté
        assertTrue(kotlin.math.hypot((off.tx - mx) * aspect, off.ty - my) < 0.03f)
        val back = t.update(mx, my, 0)
        assertTrue(back.light); assertEquals(BrushEvent.BACK_ON_PATH, back.event)
        assertTrue(back.progress < 0.6f)
    }

    @Test fun `rythme minute - retard et avance sur le tempo`() {
        val t = BrushTracker(plan, timed = true)
        val behind = plan.at(4_500); val ahead = plan.at(5_500)
        val late = t.update(behind.x, behind.y, 5_000)
        assertTrue(late.light, "sur le tracé, même en retard")
        assertTrue(late.lateMs in 350..650, "retard ${late.lateMs}")
        val early = t.update(ahead.x, ahead.y, 5_000)
        assertTrue(early.lateMs in -650..-350, "avance ${early.lateMs}")
        assertEquals(BrushPhase.DONE, t.update(0.5f, 0.5f, plan.totalMs + 100).phase)
    }

    @Test fun `son - continu sur le trace, hache en s'ecartant, plus aigu en retard`() {
        val on = BrushState(BrushPhase.DRAW, 0, .3f, .3f, 0.01f, 0, true, .5f, .5f, 0f)
        assertEquals(0, BrushVoice.of(on, timed = false, tolerance = .05f).beepMs)
        val near = BrushVoice.of(on.copy(light = false, cross = .08f), false, .05f)
        val far = BrushVoice.of(on.copy(light = false, cross = .25f), false, .05f)
        assertTrue(near.beepMs in 1 until far.beepMs)
        val late = BrushVoice.of(on.copy(lateMs = 400), true, .05f)
        val early = BrushVoice.of(on.copy(lateMs = -400), true, .05f)
        assertTrue(late.freq > BrushVoice.BASE && early.freq < BrushVoice.BASE)
        // Rythme libre : la note monte le long du trait
        assertTrue(BrushVoice.of(on.copy(strokeProgress = .9f), false, .05f).freq > BrushVoice.of(on.copy(strokeProgress = .1f), false, .05f).freq)
        // Rejoindre : timbre creux, bips de plus en plus serrés en approchant
        val reach = on.copy(phase = BrushPhase.REACH, light = false)
        assertTrue(BrushVoice.of(reach.copy(toTarget = .1f), false, .05f).beepMs < BrushVoice.of(reach.copy(toTarget = .4f), false, .05f).beepMs)
        assertTrue(BrushVoice.of(reach, false, .05f).hollow)
    }
}
