package dev.zremote.camera

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class IntervalometerTest {
    /** Cible simulée en temps virtuel : chaque vue prend [shotMs], échec programmable. */
    private class FakeTarget(private val scope: TestScope, val shotMs: Long = 300, val failEvery: Int = 0) : ShotTarget {
        override val ready = MutableStateFlow(true)
        val shotTimes = mutableListOf<Long>()
        val ramps = mutableListOf<Double>()
        override suspend fun shoot(exposureMs: Long?) {
            shotTimes += scope.currentTime
            delay(exposureMs ?: shotMs)
            if (failEvery > 0 && shotTimes.size % failEvery == 0) error("boîtier occupé")
        }
        override suspend fun applyRamp(ramp: ExposureRamp, fraction: Double) { ramps += fraction }
    }

    @Test
    fun `horaire fixe sans derive`() = runTest {
        val t = FakeTarget(this, shotMs = 700)
        val r = Intervalometer(IntervalPlan(intervalMs = 1_000, count = 10, startDelayMs = 2_000), t) { currentTime }.run()
        assertEquals(10, r.done); assertEquals(0, r.missed)
        assertEquals((0 until 10).map { 2_000L + it * 1_000 }, t.shotTimes)
    }

    @Test
    fun `timelapse de 4 h avec coupures et erreurs`() = runTest {
        val t = FakeTarget(this, shotMs = 400, failEvery = 700)
        // Trois coupures Wi-Fi : 30 s, 2 min, 4 s
        val outages = listOf(1_000_000L..1_030_000L, 7_200_000L..7_320_000L, 12_000_000L..12_004_000L)
        val cutter = launch {
            for (o in outages) {
                delay(o.first - currentTime); t.ready.value = false
                delay(o.last - currentTime); t.ready.value = true
            }
        }
        val progress = mutableListOf<IntervalProgress>()
        val plan = IntervalPlan(intervalMs = 5_000, count = 2_880)
        val r = Intervalometer(plan, t) { currentTime }.run { progress += it }
        cutter.join()
        // Vues dues pendant une coupure dont la demi-période de grâce (2,5 s) n'atteint pas la fin
        val expectedMissedOutage = (0 until 2_880).count { k ->
            val due = k * 5_000L
            outages.any { o -> due in o && o.last > due + 2_500 }
        }
        val failures = t.shotTimes.size / 700
        assertEquals(2_880, r.done + r.missed)
        assertEquals(expectedMissedOutage + failures, r.missed, r.errors.joinToString())
        assertEquals(2_879 * 5_000L, t.shotTimes.last()) // dernière vue à l'heure, 4 h moins un intervalle
        assertTrue(currentTime >= 4 * 3_600_000L - 5_000)
        assertEquals(r.done, progress.last().done)
        assertTrue(r.errors.any { "manquée" in it } && r.errors.any { "occupé" in it })
    }

    @Test
    fun `pause - l'horaire repart de la reprise`() = runTest {
        val t = FakeTarget(this)
        val paused = MutableStateFlow(false)
        val progress = mutableListOf<IntervalProgress>()
        launch { delay(2_500); paused.value = true; delay(10_000); paused.value = false }   // pause de 2,5 s à 12,5 s
        Intervalometer(IntervalPlan(1_000, 6), t, paused) { currentTime }.run { progress += it }
        assertEquals(listOf(0L, 1_000, 2_000, 12_500, 13_500, 14_500), t.shotTimes)
        assertTrue(progress.any { it.paused })
        assertTrue(!progress.last().paused)
    }

    @Test
    fun `nuit - l'intervalle s'allonge pour laisser poser`() = runTest {
        var minMs = 0L
        val t = object : ShotTarget {
            override val ready = MutableStateFlow(true)
            val times = mutableListOf<Long>()
            override suspend fun shoot(exposureMs: Long?) { times += currentTime; minMs = if (times.size >= 2) 4_000 else 0 }
            override fun minIntervalMs() = minMs
        }
        val progress = mutableListOf<IntervalProgress>()
        Intervalometer(IntervalPlan(2_000, 4), t) { currentTime }.run { progress += it }
        assertEquals(listOf(0L, 2_000, 6_000, 10_000), t.times)
        assertEquals(4_000L, progress.last().intervalMs)
    }

    @Test
    fun `rampe d'exposition de 0 a 1`() = runTest {
        val t = FakeTarget(this)
        val ramp = ExposureRamp(dev.zremote.ptp.Prop.EXPOSURE_INDEX, dev.zremote.ptp.PtpValue.Num(100), dev.zremote.ptp.PtpValue.Num(1600))
        Intervalometer(IntervalPlan(1_000, 5, ramp = ramp), t) { currentTime }.run()
        assertEquals(listOf(0.0, 0.25, 0.5, 0.75, 1.0), t.ramps)
    }

    @Test
    fun `sequence illimitee arretee par annulation`() = runTest {
        val t = FakeTarget(this)
        val job = launch { Intervalometer(IntervalPlan(1_000, 0), t) { currentTime }.run() }
        delay(10_500)
        job.cancelAndJoin()
        assertEquals(11, t.shotTimes.size)
    }

    @Test
    fun `plans invalides`() = runTest {
        val t = FakeTarget(this)
        for (p in listOf(IntervalPlan(100, 5), IntervalPlan(2_000, 5, exposureMs = 1_500), IntervalPlan(2_000, 0, ramp = ExposureRamp(1, dev.zremote.ptp.PtpValue.Num(1), dev.zremote.ptp.PtpValue.Num(2))))) {
            assertFailsWith<IllegalArgumentException> { Intervalometer(p, t) { currentTime }.run() }
        }
        assertEquals(3_600_000L + 30_000 + 4 * 600_000, IntervalPlan(600_000, 5, startDelayMs = 3_600_000, exposureMs = 30_000).durationMs)
    }
}
