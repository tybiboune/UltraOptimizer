package dev.zremote.camera

import dev.zremote.ptp.Prop
import dev.zremote.ptp.PtpValue
import dev.zremote.ptpip.PtpIpClient
import dev.zremote.ptpip.PtpIpConfig
import dev.zremote.sim.Chaos
import dev.zremote.sim.PtpIpSimulator
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Critère de la phase 4 : ≥ 99,5 % de sessions sans plantage. Sessions courtes enchaînées contre
 * un simulateur perturbé (coupures, trames corrompues, « occupé », latence). Échecs admis :
 * erreurs de liaison, refus du boîtier, absence de connexion. Plantage : toute autre exception,
 * exception non rattrapée dans le contrôleur, ou opération bloquée.
 */
class RobustnessTest {
    private val sessions = 500

    @Test
    fun `sessions sans plantage sous perturbations`() {
        val uncaught = AtomicInteger()
        val crashes = mutableListOf<String>()
        val crashedSessions = java.util.Collections.synchronizedSet(mutableSetOf<Int>())
        fun crash(s: Int, what: String) { crashedSessions += s; synchronized(crashes) { crashes += "session $s : $what" } }
        var failedCleanly = 0
        val sim = PtpIpSimulator()
        sim.use {
            runBlocking {
                for (s in 0 until sessions) {
                    sim.chaos = Chaos(seed = s.toLong(), drop = 0.02, garbage = 0.01, busy = 0.05, maxDelayMs = 3)
                    val rnd = Random(s)
                    val handler = CoroutineExceptionHandler { _, t -> uncaught.incrementAndGet(); crash(s, "non rattrapée : $t") }
                    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + handler)
                    val ctl = CameraController(scope, {
                        PtpIpClient(PtpIpConfig("127.0.0.1", sim.port, connectTimeoutMs = 1_000, readTimeoutMs = 2_000)).also { c ->
                            try { c.connect() } catch (t: Throwable) { c.close(); throw t }
                        }
                    }, ReconnectPolicy(3, 5, 20), heartbeatMs = 50)
                    try {
                        ctl.connect()
                        val up = withTimeoutOrNull(3_000) { ctl.state.first { it is ControllerState.Connected || it is ControllerState.Failed } }
                        if (up !is ControllerState.Connected) { failedCleanly++; continue }
                        repeat(6) { k ->
                            val op = rnd.nextInt(8)
                            try {
                                withTimeout(8_000) {
                                    when (op) {
                                        0 -> ctl.capture()
                                        1 -> ctl.step(Prop.F_NUMBER, if (rnd.nextBoolean()) 1 else -1)
                                        2 -> ctl.setProperty(Prop.EXPOSURE_INDEX, PtpValue.Num(listOf(100L, 400, 1600).random(rnd)))
                                        3 -> ctl.liveView().take(3).toList()
                                        4 -> ctl.focusAt(rnd.nextFloat(), rnd.nextFloat())
                                        5 -> ctl.objectHandles().firstOrNull()?.let { ctl.thumbnail(it) }
                                        6 -> ctl.objectHandles().firstOrNull()?.let { ctl.download(it, ByteArrayOutputStream()) }
                                        else -> ctl.applyScene(Scenes.all.random(rnd))
                                    }
                                }
                            } catch (e: TimeoutCancellationException) {
                                crash(s, "op $k ($op) bloquée")
                            } catch (e: IOException) {          // liaison perdue, trame corrompue, refus du boîtier
                            } catch (e: NotConnectedException) { // commande pendant une reconnexion
                            } catch (t: Throwable) {
                                crash(s, "op $k ($op) : $t")
                            }
                        }
                    } finally {
                        withTimeoutOrNull(5_000) { ctl.disconnect() } ?: crash(s, "déconnexion bloquée")
                        scope.cancel()
                    }
                }
            }
        }
        val crashed = crashedSessions.size
        val rate = 100.0 * (sessions - crashed) / sessions
        println("Sessions : $sessions, sans plantage : ${"%.2f".format(java.util.Locale.ROOT, rate)} %, connexions refusées proprement : $failedCleanly")
        crashes.take(20).forEach(::println)
        assertEquals(0, uncaught.get(), "exceptions non rattrapées dans le contrôleur")
        assertTrue(rate >= 99.5, "taux sans plantage $rate % < 99,5 %")
        assertTrue(failedCleanly < sessions / 10, "trop de connexions refusées : $failedCleanly")
    }
}
