package dev.zremote.camera

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BestShotTest {
    private fun face(smile: Float, eyes: Float, w: Float = .2f) = FaceObs(smile, eyes, eyes, w = w, h = w)

    /** Damier net, ou le même adouci (moyenne 3 × 3) : un flou de bougé. */
    private fun board(blur: Boolean): Luma {
        val w = 40; val h = 30
        val sharp = IntArray(w * h) { i -> if ((i % w / 4 + i / w / 4) % 2 == 0) 40 else 210 }
        if (!blur) return Luma(w, h, sharp)
        return Luma(w, h, IntArray(w * h) { i ->
            val x = i % w; val y = i / w
            var s = 0; var n = 0
            for (dy in -1..1) for (dx in -1..1) { val xx = x + dx; val yy = y + dy; if (xx in 0 until w && yy in 0 until h) { s += sharp[yy * w + xx]; n++ } }
            s / n
        })
    }

    @Test
    fun `netteté, le flou perd`() {
        assertTrue(BestShot.sharpness(board(false)) > 2 * BestShot.sharpness(board(true)))
        assertEquals(0.0, BestShot.sharpness(Luma(2, 2, IntArray(4))))
    }

    @Test
    fun `meilleure vue, yeux ouverts et sourires de tous`() {
        val sharp = BestShot.sharpness(board(false)); val soft = BestShot.sharpness(board(true))
        val shots = listOf(
            BestShot.Shot(listOf(face(.9f, .9f), face(.8f, .1f)), sharp),   // un clignement
            BestShot.Shot(listOf(face(.9f, .9f), face(.8f, .9f)), sharp),   // tous bien : la meilleure
            BestShot.Shot(listOf(face(.9f, .95f), face(.85f, .95f)), soft), // un peu mieux, mais floue
            BestShot.Shot(emptyList(), sharp),
        )
        assertEquals(1, BestShot.pick(shots))
        // Sans visage (geste de dos) : la plus nette
        assertEquals(1, BestShot.pick(listOf(BestShot.Shot(emptyList(), soft), BestShot.Shot(emptyList(), sharp))))
        // Lunettes noires : comptent comme des yeux ouverts
        assertEquals(0.85, BestShot.faceScore(listOf(FaceObs(.7f, 0f, 0f, w = .2f, h = .2f, sunglasses = true))), 1e-6)
    }
}
