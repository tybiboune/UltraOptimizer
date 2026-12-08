package dev.zremote.camera

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SmartTriggerTest {
    private fun face(smile: Float, eyes: Float, w: Float = .2f) = FaceObs(smile, eyes, eyes, w = w, h = w)

    @Test
    fun `sourire et yeux ouverts de tous, tenus un instant`() {
        val t = SmartTrigger(TriggerKind.FACE, PeopleRule(), 3)
        // Un visage cligne : on attend
        assertFalse(t.feedFaces(listOf(face(.9f, .95f), face(.9f, .1f)), 0))
        assertEquals(1, t.ready); assertEquals(2, t.faces)
        // Tous prêts : la condition doit tenir holdMs
        assertFalse(t.feedFaces(listOf(face(.9f, .95f), face(.9f, .9f)), 100))
        assertFalse(t.feedFaces(listOf(face(.9f, .95f), face(.9f, .9f)), 100 + t.holdMs - 1))
        assertTrue(t.feedFaces(listOf(face(.9f, .95f), face(.9f, .9f)), 100 + t.holdMs))
        assertTrue(t.level >= 100)
        // Un clignement remet l'attente à zéro
        assertFalse(t.feedFaces(listOf(face(.9f, .95f), face(.9f, .1f)), 1_000))
        assertFalse(t.feedFaces(listOf(face(.9f, .95f), face(.9f, .9f)), 1_050))
    }

    @Test
    fun `au moins un, sourire seul, passant ignore`() {
        val one = SmartTrigger(TriggerKind.FACE, PeopleRule(smile = true, eyes = false, everyone = false), 5)
        one.feedFaces(listOf(face(.6f, 0f), face(.1f, 0f)), 0)
        assertTrue(one.feedFaces(listOf(face(.6f, 0f), face(.1f, 0f)), 200), "un sourire suffit, yeux non demandés")
        // Tous : le passant au loin (petit visage) ne compte pas
        val all = SmartTrigger(TriggerKind.FACE, PeopleRule(smile = true, eyes = false), 3)
        val group = listOf(face(.9f, 0f), face(.8f, 0f), face(0f, 0f, w = .03f))
        all.feedFaces(group, 0)
        assertTrue(all.feedFaces(group, 1_000))
        assertEquals(2, all.faces)
        // Personne : rien
        assertFalse(all.feedFaces(emptyList(), 2_000)); assertEquals(0, all.level)
        // Exigeant : un demi-sourire ne suffit pas
        val strict = SmartTrigger(TriggerKind.FACE, PeopleRule(eyes = false), 1)
        strict.feedFaces(listOf(face(.6f, 1f)), 0); assertFalse(strict.feedFaces(listOf(face(.6f, 1f)), 1_000))
    }

    @Test
    fun `tous, meilleur moment apres 10 s`() {
        val t = SmartTrigger(TriggerKind.FACE, PeopleRule(), 3)
        // Quelqu'un garde les yeux mi-clos : pas de vue avant 10 s, même au meilleur niveau
        assertFalse(t.feedFaces(listOf(face(.9f, .95f), face(.9f, .4f)), 0))
        assertFalse(t.feedFaces(listOf(face(.9f, .95f), face(.9f, .55f)), 2_000))
        for (ms in 2_500L..9_500L step 500) assertFalse(t.feedFaces(listOf(face(.9f, .95f), face(.9f, .3f)), ms), "attente $ms")
        // Après 10 s : un niveau bas ne suffit pas, le retour près du meilleur niveau déclenche
        assertFalse(t.feedFaces(listOf(face(.9f, .95f), face(.9f, .3f)), 10_500))
        assertFalse(t.bestMoment)
        assertTrue(t.feedFaces(listOf(face(.9f, .95f), face(.9f, .58f)), 11_000))
        assertTrue(t.bestMoment)
        // Après la vue : nouvelle attente de 10 s
        t.reset()
        assertFalse(t.feedFaces(listOf(face(.9f, .95f), face(.9f, .55f)), 12_000))
        assertFalse(t.feedFaces(listOf(face(.9f, .95f), face(.9f, .55f)), 15_000))
        // Au moins un : jamais de meilleur moment
        val one = SmartTrigger(TriggerKind.FACE, PeopleRule(everyone = false), 3)
        assertFalse(one.feedFaces(listOf(face(.5f, .5f)), 0))
        assertFalse(one.feedFaces(listOf(face(.5f, .5f)), 20_000))
    }

    private fun pose(lw: Pair<Float, Float>, rw: Pair<Float, Float>) = PoseObs(
        nose = Joint(.5f, .3f), leftShoulder = Joint(.4f, .45f), rightShoulder = Joint(.6f, .45f),
        leftWrist = Joint(lw.first, lw.second), rightWrist = Joint(rw.first, rw.second),
    )
    private val down = .35f to .75f
    private val down2 = .65f to .75f
    private val up = .3f to .15f
    private val up2 = .7f to .15f

    @Test
    fun `gestes reconnus`() {
        fun fires(g: Gesture, p: PoseObs?): Boolean {
            val t = SmartTrigger(TriggerKind.GESTURE, PeopleRule(gesture = g), 3)
            t.feedPose(p, 0); return t.feedPose(p, 1_000)
        }
        assertFalse(fires(Gesture.HAND_UP, pose(down, down2)))
        assertTrue(fires(Gesture.HAND_UP, pose(up, down2)))
        assertFalse(fires(Gesture.BOTH_HANDS_UP, pose(up, down2)))
        assertTrue(fires(Gesture.BOTH_HANDS_UP, pose(up, up2)))
        assertTrue(fires(Gesture.HANDS_JOINED, pose(.49f to .55f, .52f to .56f)), "mains jointes devant la poitrine")
        assertFalse(fires(Gesture.HANDS_JOINED, pose(.49f to .95f, .52f to .95f)), "bras ballants")
        assertFalse(fires(Gesture.HANDS_JOINED, pose(down, down2)))
        assertFalse(fires(Gesture.HAND_UP, null))
        // Poignet mal vu : ignoré
        val blurred = pose(up, down2).copy(leftWrist = Joint(.3f, .15f, p = .2f))
        assertFalse(fires(Gesture.HAND_UP, blurred))
    }

    @Test
    fun `lunettes noires comptent comme yeux ouverts`() {
        val t = SmartTrigger(TriggerKind.FACE, PeopleRule(), 3)
        val shades = FaceObs(.9f, .05f, .1f, w = .2f, sunglasses = true)
        t.feedFaces(listOf(shades, face(.9f, .95f)), 0)
        assertTrue(t.feedFaces(listOf(shades, face(.9f, .95f)), 1_000))
        // Sans sourire, les lunettes ne suffisent pas
        val u = SmartTrigger(TriggerKind.FACE, PeopleRule(), 3)
        u.feedFaces(listOf(shades.copy(smile = .1f)), 0); assertFalse(u.feedFaces(listOf(shades.copy(smile = .1f)), 1_000))
    }

    @Test
    fun `lunettes noires reperees, yeux ouverts ou fermes non`() {
        val n = 32
        fun face(eye: (dx: Int, dy: Int) -> Int) = IntArray(n * n) { i ->
            val x = i % n; val y = i / n
            listOf(10 to 13, 22 to 13).firstNotNullOfOrNull { (ex, ey) -> if (kotlin.math.abs(x - ex) <= 3 && kotlin.math.abs(y - ey) <= 2) eye(x - ex, y - ey) else null } ?: 180
        }
        val eyes = (10.5f / n to 13.5f / n) to (22.5f / n to 13.5f / n)
        assertTrue(Sunglasses.detect(face { _, _ -> 30 }, n, eyes.first, eyes.second), "verres sombres")
        assertTrue(Sunglasses.detect(face { dx, _ -> if (dx == 0) 230 else 30 }, n, eyes.first, eyes.second), "un reflet ne trompe pas")
        assertFalse(Sunglasses.detect(face { dx, _ -> if (kotlin.math.abs(dx) <= 1) 40 else 230 }, n, eyes.first, eyes.second), "œil ouvert")
        assertFalse(Sunglasses.detect(face { _, _ -> 150 }, n, eyes.first, eyes.second), "œil fermé")
        assertFalse(Sunglasses.detect(IntArray(n * n) { 5 }, n, eyes.first, eyes.second), "visage dans le noir")
    }

    /** Main paume face à l'appareil, doigts vers le haut ; [fingers] : bouts (index, majeur, annulaire, auriculaire) tendus ou repliés. */
    private fun hand(cx: Float, cy: Float, ext: List<Boolean>, thumbTip: Pair<Float, Float> = -.8f to -.9f, indexTip: Pair<Float, Float>? = null, spread: Float = .2f): HandObs {
        val sc = .05f
        fun j(x: Float, y: Float) = Joint(cx + x * sc, cy + y * sc)
        val pts = MutableList(21) { j(0f, 0f) }
        pts[1] = j(-.3f, -.3f); pts[2] = j(-.5f, -.5f); pts[3] = j(-.65f, -.7f); pts[4] = j(thumbTip.first, thumbTip.second)
        for (f in 0..3) {
            val x = (f - 1.5f) * spread
            val b = 5 + f * 4
            pts[b] = j(x, -1f); pts[b + 1] = j(x, -1.4f)
            if (ext[f]) { pts[b + 2] = j(x * 1.5f, -1.7f); pts[b + 3] = j(x * 2f, -2f) } else { pts[b + 2] = j(x, -1.2f); pts[b + 3] = j(x, -.9f) }
        }
        indexTip?.let { pts[8] = j(it.first, it.second) }
        return HandObs(pts)
    }

    @Test
    fun `gestes des doigts`() {
        fun fires(g: Gesture, hands: List<HandObs>): Boolean {
            val t = SmartTrigger(TriggerKind.GESTURE, PeopleRule(gesture = g), 3)
            t.feedPose(null, 0, hands); return t.feedPose(null, 1_000, hands)
        }
        val open = hand(.5f, .5f, listOf(true, true, true, true))
        val v = hand(.5f, .5f, listOf(true, true, false, false), spread = .3f)
        val ok = hand(.5f, .5f, listOf(false, true, true, true), thumbTip = -.75f to -.95f, indexTip = -.7f to -1f)
        assertTrue(fires(Gesture.V_SIGN, listOf(v)), "V")
        assertFalse(fires(Gesture.V_SIGN, listOf(open)), "main ouverte")
        assertTrue(fires(Gesture.OK_SIGN, listOf(ok)), "OK")
        assertFalse(fires(Gesture.OK_SIGN, listOf(open)))
        assertFalse(fires(Gesture.OK_SIGN, listOf(v)))
        assertFalse(fires(Gesture.V_SIGN, emptyList()))
        // Cœur : index qui se touchent en haut, pouces en bas, deux mains distinctes
        fun heartHand(wx: Float, side: Float): HandObs {
            val pts = MutableList(21) { Joint(wx, .6f) }
            pts[9] = Joint(wx, .54f)
            pts[4] = Joint(.5f + side * .003f, .58f); pts[8] = Joint(.5f + side * .003f, .5f)
            return HandObs(pts)
        }
        assertTrue(fires(Gesture.HEART, listOf(heartHand(.42f, -1f), heartHand(.58f, 1f))), "cœur")
        assertFalse(fires(Gesture.HEART, listOf(heartHand(.42f, -1f))), "une seule main")
        assertFalse(fires(Gesture.HEART, listOf(v, hand(.7f, .5f, listOf(true, true, false, false)))), "deux V")
        // Geste de pose : les mains ne comptent pas
        assertFalse(fires(Gesture.HAND_UP, listOf(v)))
    }
}
