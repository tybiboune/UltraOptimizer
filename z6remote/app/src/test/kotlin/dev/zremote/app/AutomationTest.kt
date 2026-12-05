package dev.zremote.app

import androidx.test.core.app.ApplicationProvider
import dev.zremote.camera.ControllerState
import dev.zremote.camera.IntervalPlan
import dev.zremote.camera.SequenceStatus
import dev.zremote.camera.TriggerKind
import dev.zremote.ptp.Prop
import dev.zremote.ptp.PtpValue
import kotlinx.coroutines.launch
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

/** Démo de bout en bout : timelapse jour → nuit (mode M exigé), déclencheur automatique arrêté proprement. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "fr-rFR")
class AutomationTest {
    private fun until(what: String, ms: Long = 30_000, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (!ok()) {
            ShadowLooper.idleMainLooper(20, java.util.concurrent.TimeUnit.MILLISECONDS)
            check(System.currentTimeMillis() < end) { "délai dépassé : $what" }
            Thread.sleep(20)
        }
    }

    @Test
    fun jourNuitEtDeclencheur() {
        val app = ApplicationProvider.getApplicationContext<ZRemoteApp>()
        val vm = AppViewModel(app)
        val log = java.util.Collections.synchronizedList(mutableListOf<String>())
        val messages = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined).launch { vm.messages.collect { log += it } }
        try {
            vm.startDemo()
            until("connexion à la démo") { vm.cameraUi.value.status is ControllerState.Connected }
            // Hors mode M : refusé avec une explication, rien ne démarre
            vm.startInterval(IntervalPlan(1_000, 3), dayNight = true)
            until("refus hors mode M") { log.any { "mode M" in it } }
            assertTrue(vm.cameraUi.value.sequence !is SequenceStatus.Running)
            vm.set(Prop.EXPOSURE_PROGRAM_MODE, PtpValue.Num(1))
            until("mode M") { (vm.cameraUi.value.properties[Prop.EXPOSURE_PROGRAM_MODE]?.current as? PtpValue.Num)?.value == 1L }
            vm.startInterval(IntervalPlan(1_000, 3), dayNight = true)
            until("fin du timelapse") { vm.cameraUi.value.sequence is SequenceStatus.Finished }
            (vm.cameraUi.value.sequence as SequenceStatus.Finished).let { assertTrue(it.summary, it.ok) }
            vm.dismissSequence()
            // Déclencheur : surveillance, puis arrêt demandé → fin normale
            vm.startAutoTrigger(TriggerKind.MOTION, 3, 0, 0)
            until("surveillance") { (vm.cameraUi.value.sequence as? SequenceStatus.Running)?.title == app.getString(R.string.seq_auto) }
            vm.cancelSequence()
            until("arrêt") { vm.cameraUi.value.sequence is SequenceStatus.Finished }
            (vm.cameraUi.value.sequence as SequenceStatus.Finished).let { assertTrue(it.summary, it.ok) }
        } finally {
            messages.cancel()
            vm.disconnect()
            ShadowLooper.idleMainLooper(20, java.util.concurrent.TimeUnit.MILLISECONDS)
        }
    }
}
