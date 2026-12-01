package dev.zremote.camera

import dev.zremote.ptp.Prop
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class SequencerTest {
    /** Environnement en temps virtuel : journal horodaté des actions, images injectables. */
    private class FakeEnv(val scope: TestScope, val start: Instant, override val zone: ZoneId = ZoneId.of("Europe/Paris")) : ScriptEnv {
        val log = mutableListOf<String>()
        val frames = MutableSharedFlow<IntArray>(extraBufferCapacity = 16)
        var failCapture = false
        override suspend fun capture() { if (failCapture) error("carte pleine"); log += "capture@${scope.currentTime}" }
        override suspend fun setProperty(code: Int, value: Long) { log += "set ${PropFormat.label(code)}=$value@${scope.currentTime}" }
        override suspend fun bracket(plan: BracketPlan) { log += "bracket ${plan.frames}@${scope.currentTime}" }
        override suspend fun focusStack(plan: FocusStackPlan) { log += "stack ${plan.frames}@${scope.currentTime}" }
        override fun frames(): Flow<IntArray> = frames
        override fun now(): Instant = start.plusMillis(scope.currentTime)
    }

    @Test
    fun `scenario complet en temps virtuel`() = runTest {
        val env = FakeEnv(this, Instant.parse("2026-06-21T19:00:00Z")) // 21:00 à Paris
        val script = Script("Soirée", listOf(
            Step.SetProperty(Prop.EXPOSURE_INDEX, 400),
            Step.Capture(count = 3, intervalMs = 1_000),
            Step.WaitUntil("21:30"),
            Step.Repeat(2, listOf(Step.Capture(), Step.Wait(5_000))),
            Step.Bracket(3, 1.0),
            Step.FocusStack(10, 200),
        ))
        val shots = ScriptRunner(env).run(ScriptCodec.decode(ScriptCodec.encode(script)))
        assertEquals(3 + 2 + 3 + 10, shots)
        assertEquals(listOf(
            "set ISO=400@0", "capture@0", "capture@1000", "capture@2000",
            "capture@1800000", "capture@1805000", "bracket 3@1810000", "stack 10@1810000",
        ), env.log)
    }

    @Test
    fun `attente du coucher du soleil`() = runTest {
        val env = FakeEnv(this, Instant.parse("2026-06-21T12:00:00Z"))
        ScriptRunner(env).run(Script("Coucher", listOf(Step.WaitSun(SunEvent.SUNSET, -30, 48.8566, 2.3522), Step.Capture())))
        val at = env.start.plusMillis(env.log.single().substringAfter('@').toLong())
        // Coucher à Paris le 21 juin ≈ 19:58 UTC, donc déclenchement ≈ 19:28 UTC
        val expected = Instant.parse("2026-06-21T19:28:00Z")
        assertTrue(kotlin.math.abs(at.epochSecond - expected.epochSecond) < 180, "$at")
    }

    @Test
    fun `declencheurs mouvement et eclair`() = runTest {
        val env = FakeEnv(this, Instant.EPOCH)
        val job = launch {
            ScriptRunner(env).run(Script("Piège", listOf(Step.WaitMotion(0.5f), Step.Capture(), Step.WaitFlash(), Step.Capture())))
        }
        runCurrent()
        val still = IntArray(32 * 24) { 60 }
        repeat(5) { env.frames.emit(still); runCurrent() }
        assertTrue(env.log.isEmpty()) // aucune image ne change : pas de déclenchement
        env.frames.emit(still.copyOf().also { g -> for (i in 0 until 120) g[i] = 200 }); runCurrent()
        assertEquals(1, env.log.size) // mouvement sur ~16 % de l'image
        repeat(5) { env.frames.emit(still); runCurrent() }
        env.frames.emit(IntArray(32 * 24) { 160 }); runCurrent() // éclair : +100 de luminance
        job.join()
        assertEquals(2, env.log.size)
    }

    @Test
    fun `delai depasse sur un declencheur, scenario poursuivi`() = runTest {
        val env = FakeEnv(this, Instant.EPOCH)
        ScriptRunner(env).run(Script("Timeout", listOf(Step.WaitMotion(timeoutMs = 10_000), Step.Capture())))
        assertEquals(listOf("capture@10000"), env.log)
    }

    @Test
    fun `erreur situee dans le scenario`() = runTest {
        val env = FakeEnv(this, Instant.EPOCH).apply { failCapture = true }
        val e = assertFailsWith<ScriptException> {
            ScriptRunner(env).run(Script("x", listOf(Step.Wait(1), Step.Repeat(2, listOf(Step.Capture())))))
        }
        assertTrue("Étape 2.1/1" in e.message!! && "carte pleine" in e.message!!, e.message)
        assertFailsWith<IllegalArgumentException> { ScriptCodec.decode("""{"name":"x","steps":[{"type":"inconnu"}]}""") }
    }

    @Test
    fun `boucle sans fin arretee par annulation`() = runTest {
        val env = FakeEnv(this, Instant.EPOCH)
        val job = launch { ScriptRunner(env).run(Script("∞", listOf(Step.Repeat(0, listOf(Step.Capture(), Step.Wait(1_000)))))) }
        advanceTimeBy(9_500)
        job.cancel()
        assertEquals(10, env.log.size)
    }

    @Test
    fun `soleil - Paris au solstice, jour polaire`() {
        val d = LocalDate.of(2026, 6, 21)
        val rise = Sun.eventUtc(d, 48.8566, 2.3522, SunEvent.SUNRISE)!!
        val set = Sun.eventUtc(d, 48.8566, 2.3522, SunEvent.SUNSET)!!
        // Valeurs de référence : 05:47 et 21:58 heure de Paris (UTC+2)
        assertTrue(kotlin.math.abs(rise.toEpochSecond() - Instant.parse("2026-06-21T03:47:00Z").epochSecond) < 180, "$rise")
        assertTrue(kotlin.math.abs(set.toEpochSecond() - Instant.parse("2026-06-21T19:58:00Z").epochSecond) < 180, "$set")
        assertNull(Sun.eventUtc(d, 69.65, 18.96, SunEvent.SUNSET)) // Tromsø : soleil de minuit
        assertTrue(Sun.elevation(set.minusHours(6), 48.8566, 2.3522) > 30)
    }
}
