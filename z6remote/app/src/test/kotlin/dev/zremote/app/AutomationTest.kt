package dev.zremote.app

import kotlinx.coroutines.async
import androidx.test.core.app.ApplicationProvider
import dev.zremote.camera.ControllerState
import dev.zremote.camera.IntervalPlan
import dev.zremote.camera.SequenceStatus
import dev.zremote.camera.TriggerKind
import dev.zremote.ptp.Prop
import dev.zremote.ptp.PtpValue
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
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
    /**
     * Appel suspendu hors du fil principal, qui continue de tourner pendant l'attente. runBlocking sur le fil principal
     * peut bloquer pour toujours : une coroutine de l'interface qui tient le verrou des échanges PTP doit y revenir pour
     * le rendre (blocage vu en CI sur une machine lente).
     */
    private fun <T> onIo(block: suspend () -> T): T {
        val d = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).async { block() }
        until("appel au boîtier") { d.isCompleted }
        return kotlinx.coroutines.runBlocking { d.await() }
    }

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
            // Hors mode M : l'appli passe le boîtier en M le temps de la série (« suit la lumière »), puis rétablit son mode
            fun mode() = (vm.cameraUi.value.properties[Prop.EXPOSURE_PROGRAM_MODE]?.current as? PtpValue.Num)?.value
            val mode0 = mode()
            assertTrue(mode0 != 1L)
            vm.startInterval(IntervalPlan(1_000, 3), dayNight = true)
            until("visée coupée pendant la série") { vm.cameraUi.value.viewAsleep || vm.cameraUi.value.sequence is SequenceStatus.Finished }
            until("fin du timelapse") { vm.cameraUi.value.sequence is SequenceStatus.Finished }
            (vm.cameraUi.value.sequence as SequenceStatus.Finished).let { assertTrue(it.summary + " " + log, it.ok) }
            until("mode rétabli") { mode() == mode0 }
            assertTrue(!vm.cameraUi.value.viewAsleep)
            vm.dismissSequence()
            // Déclencheur : surveillance, puis arrêt demandé → fin normale
            vm.startAutoTrigger(TriggerKind.MOTION, 3, 0, 0)
            until("surveillance") { (vm.cameraUi.value.sequence as? SequenceStatus.Running)?.title == app.getString(R.string.seq_auto) }
            vm.cancelSequence()
            until("arrêt") { vm.cameraUi.value.sequence is SequenceStatus.Finished }
            (vm.cameraUi.value.sequence as SequenceStatus.Finished).let { assertTrue(it.summary, it.ok) }
            assertTrue(vm.cameraUi.value.auto == null)
            vm.dismissSequence()
            // Essai (bloc 7.3) : seuil et zone réglés en direct, gardés pour le lancement suivant ; puis pour de vrai
            vm.startAutoTrigger(TriggerKind.MOTION, 3, 0, 0, test = true)
            until("essai") { vm.cameraUi.value.auto?.test == true }
            vm.autoThreshold(70)
            vm.autoZone(dev.zremote.camera.TriggerZone(left = 0.5f))
            until("seuil et zone") { vm.cameraUi.value.auto?.let { it.threshold == 70 && it.zone.left == 0.5f } == true }
            vm.autoGoLive()
            until("pour de vrai") { vm.cameraUi.value.auto?.test == false }
            vm.cancelSequence()
            until("arrêt de l'essai") { vm.cameraUi.value.sequence is SequenceStatus.Finished }
            assertTrue(vm.cameraUi.value.auto == null)
            vm.dismissSequence()
            vm.startAutoTrigger(TriggerKind.MOTION, 3, 0, 0)
            until("réglages retrouvés") { vm.cameraUi.value.auto?.let { it.threshold == 70 && !it.zone.full } == true }
            vm.cancelSequence()
            until("arrêt final") { vm.cameraUi.value.sequence is SequenceStatus.Finished }
        } finally {
            messages.cancel()
            vm.disconnect()
            ShadowLooper.idleMainLooper(20, java.util.concurrent.TimeUnit.MILLISECONDS)
        }
    }

    /** Pinceau lumineux sur la démo : réglé pour la pose (M, ISO, ouverture, vitesse fixe), déclenché, tout rétabli. */
    @Test
    fun pinceauLumineuxPose() {
        val app = ApplicationProvider.getApplicationContext<ZRemoteApp>()
        val vm = AppViewModel(app)
        try {
            vm.startDemo()
            until("connexion à la démo") { vm.cameraUi.value.status is ControllerState.Connected }
            val before = vm.cameraUi.value.properties
            vm.openLightPainting()
            vm.lpDraw(dev.zremote.camera.LightDrawing.preset(dev.zremote.camera.LpPreset.CIRCLE, 1.5f))
            vm.lpSettings(dev.zremote.camera.LpPace.EVEN, 1, false)
            vm.lpExposure(400, 11.0)
            vm.lpBrush(dev.zremote.app.ui.LpBrush(on = false))
            vm.lpChain(false, 0.5f)
            vm.startLightPainting(rehearsal = false)
            until("pose ouverte") { vm.cameraUi.value.lightPaint?.run?.open == true }
            val during = vm.cameraUi.value.properties
            assertEquals(PtpValue.Num(1), during[Prop.EXPOSURE_PROGRAM_MODE]?.current)
            assertEquals(PtpValue.Num(400), during[Prop.EXPOSURE_INDEX]?.current)
            assertEquals(PtpValue.Num(1100), during[Prop.F_NUMBER]?.current)
            until("fin de la pose") { vm.cameraUi.value.sequence is SequenceStatus.Finished }
            (vm.cameraUi.value.sequence as SequenceStatus.Finished).let { assertTrue(it.summary, it.ok); assertTrue(it.summary, "1 s" in it.summary) }
            until("réglages rétablis") {
                listOf(Prop.EXPOSURE_PROGRAM_MODE, Prop.EXPOSURE_INDEX, Prop.F_NUMBER).all { vm.cameraUi.value.properties[it]?.current == before[it]?.current }
            }
        } finally {
            vm.disconnect()
            ShadowLooper.idleMainLooper(20, java.util.concurrent.TimeUnit.MILLISECONDS)
        }
    }

    /**
     * Pinceau-téléphone sur la démo : la pose attend la visée (calibrée), compte à rebours, pose B ouverte ; le dessin
     * fini la referme aussitôt, photo gardée ; réglages rétablis.
     */
    @Test
    fun pinceauTelephone() {
        val app = ApplicationProvider.getApplicationContext<ZRemoteApp>()
        val vm = AppViewModel(app)
        try {
            vm.startDemo()
            until("connexion à la démo") { vm.cameraUi.value.status is ControllerState.Connected }
            val before = vm.cameraUi.value.properties
            vm.openLightPainting()
            assertTrue("le téléphone est la lumière par défaut", vm.cameraUi.value.lightPaint?.brush?.on == true)
            vm.lpDraw(dev.zremote.camera.LightDrawing.preset(dev.zremote.camera.LpPreset.CIRCLE, 1.5f))
            vm.startLightPainting(rehearsal = false)
            until("visée attendue") { vm.cameraUi.value.lightPaint?.run?.let { it.brush && !it.armed } == true }
            vm.lpBrushReady()
            until("pose ouverte") { vm.cameraUi.value.lightPaint?.run?.open == true }
            vm.lpBrushDone()
            until("fin de la pose") { vm.cameraUi.value.sequence is SequenceStatus.Finished }
            (vm.cameraUi.value.sequence as SequenceStatus.Finished).let { assertTrue(it.summary, it.ok) }
            assertNull(vm.cameraUi.value.lightPaint?.run)
            until("réglages rétablis") {
                listOf(Prop.EXPOSURE_PROGRAM_MODE, Prop.EXPOSURE_INDEX, Prop.F_NUMBER).all { vm.cameraUi.value.properties[it]?.current == before[it]?.current }
            }
        } finally {
            vm.disconnect()
            ShadowLooper.idleMainLooper(20, java.util.concurrent.TimeUnit.MILLISECONDS)
        }
    }

    /**
     * Pinceau lumineux en poses enchaînées sur la démo : une vue de fond, puis des vues de 1/2 s jusqu'au bout du tracé,
     * chacune ajoutée à la pose en direct ; à la fin, la fusion est enregistrée (album du téléphone) et la série
     * regroupée sous la première vue ; réglages rétablis.
     */
    @Test
    fun pinceauLumineuxPosesEnchainees() {
        val app = ApplicationProvider.getApplicationContext<ZRemoteApp>()
        val vm = AppViewModel(app)
        val saved = java.util.Collections.synchronizedList(mutableListOf<String>())
        vm.album = object : PhotoAlbum {
            override fun save(name: String, bytes: ByteArray) { saved += name }
            override fun list(): List<Pair<Long, String>> = saved.mapIndexed { i, n -> i.toLong() to n }
            override fun image(id: Long, max: Int): android.graphics.Bitmap? = null
            override fun delete(id: Long) = false
        }
        try {
            vm.startDemo()
            until("connexion à la démo") { vm.cameraUi.value.status is ControllerState.Connected }
            val before = vm.cameraUi.value.properties
            vm.openLightPainting()
            vm.lpDraw(dev.zremote.camera.LightDrawing.preset(dev.zremote.camera.LpPreset.CIRCLE, 1.5f))
            vm.lpSettings(dev.zremote.camera.LpPace.EVEN, 2, false)
            vm.lpExposure(400, 11.0)
            vm.lpBrush(dev.zremote.app.ui.LpBrush(on = false))
            vm.lpChain(true, 0.5f)
            vm.startLightPainting(rehearsal = false)
            until("vues reçues") { (vm.cameraUi.value.lightPaint?.run?.frames ?: 0) >= 1 }
            assertNotNull(vm.cameraUi.value.lightPaint?.run?.liveImage)
            until("fin de la série") { vm.cameraUi.value.sequence is SequenceStatus.Finished }
            (vm.cameraUi.value.sequence as SequenceStatus.Finished).let { assertTrue(it.summary, it.ok); assertTrue(it.summary, "vues fusionnées" in it.summary) }
            assertTrue(saved.toString(), saved.any { it.endsWith("_lp.jpg") })
            val group = vm.stackGroups.value.first()
            assertEquals(LP, group.kind)
            assertTrue("vues de la série : ${group.members}", group.members.size >= 3)
            until("réglages rétablis") {
                listOf(Prop.EXPOSURE_PROGRAM_MODE, Prop.EXPOSURE_INDEX, Prop.F_NUMBER).all { vm.cameraUi.value.properties[it]?.current == before[it]?.current }
            }
        } finally {
            vm.disconnect()
            ShadowLooper.idleMainLooper(20, java.util.concurrent.TimeUnit.MILLISECONDS)
        }
    }

    /**
     * Galerie : la dernière prise est en tête, ouverte depuis la visée juste après la prise ; les dates des fichiers
     * sont lues, et la galerie est rangée par jour de prise.
     */
    @Test
    fun galerieDernierePriseEnTete() {
        val app = ApplicationProvider.getApplicationContext<ZRemoteApp>()
        val vm = AppViewModel(app)
        try {
            vm.startDemo()
            until("connexion à la démo") { vm.cameraUi.value.status is ControllerState.Connected }
            vm.capture()
            until("vue annoncée") { vm.cameraUi.value.lastShot != null }
            vm.openGallery()
            until("galerie lue") { vm.galleryUi.value.handles != null && vm.galleryUi.value.reading == null && vm.galleryUi.value.days.isNotEmpty() }
            val g = vm.galleryUi.value
            // En tête : le fichier de numéro le plus haut, celui de la prise qu'on vient de faire
            val names = g.handles!!.map { h -> onIo { vm.controller.objectInfo(h) }.filename.substringBefore('.') }
            assertEquals(names.max(), names.first())
            assertEquals(g.handles!!.size, g.days.sumOf { it.count })
        } finally {
            vm.disconnect()
            ShadowLooper.idleMainLooper(20, java.util.concurrent.TimeUnit.MILLISECONDS)
        }
    }

    /** Suivi de la lumière : une lampe fixe (hors du motif) annule la pose, la photo ratée est effacée, on recommence. */
    @Test
    fun pinceauLumineuxSuiviRecommence() {
        val app = ApplicationProvider.getApplicationContext<ZRemoteApp>()
        val vm = AppViewModel(app)
        try {
            vm.startDemo()
            until("connexion à la démo") { vm.cameraUi.value.status is ControllerState.Connected }
            vm.refresh()
            until("galerie") { vm.galleryUi.value.handles != null }
            val before = vm.galleryUi.value.handles.orEmpty().toSet()
            val props = vm.cameraUi.value.properties
            vm.openLightPainting()
            vm.lpDraw(dev.zremote.camera.LightDrawing.preset(dev.zremote.camera.LpPreset.CIRCLE, 1.5f))
            vm.lpSettings(dev.zremote.camera.LpPace.EVEN, 10, false)
            vm.lpFollow(true, 1)
            vm.lpBrush(dev.zremote.app.ui.LpBrush(on = false))
            vm.lpChain(false, 0.5f)
            vm.startLightPainting(rehearsal = false)
            until("pose ouverte") { vm.cameraUi.value.lightPaint?.run?.open == true }
            val end = System.currentTimeMillis() + 30_000
            while (vm.cameraUi.value.lightPaint?.run?.attempt != 2) {
                vm.lpSeen(0.5f, 0.5f, 4f / 3f)
                ShadowLooper.idleMainLooper(20, java.util.concurrent.TimeUnit.MILLISECONDS)
                check(System.currentTimeMillis() < end) { "délai dépassé : second essai" }
                Thread.sleep(50)
            }
            val run = requireNotNull(vm.cameraUi.value.lightPaint?.run)
            assertEquals(dev.zremote.camera.LpFollow.OFF_TRACK, run.restarted)
            assertTrue("pose B interrompue bien avant ses 10 s", (vm.cameraUi.value.sequence as SequenceStatus.Running).title.isNotEmpty())
            vm.stopLightPainting()
            until("arrêt") { vm.cameraUi.value.sequence is SequenceStatus.Finished }
            vm.refresh()
            until("photo ratée effacée") { vm.galleryUi.value.handles?.toSet() == before }
            until("réglages rétablis") {
                listOf(Prop.EXPOSURE_PROGRAM_MODE, Prop.EXPOSURE_INDEX, Prop.F_NUMBER).all { vm.cameraUi.value.properties[it]?.current == props[it]?.current }
            }
        } finally {
            vm.disconnect()
            ShadowLooper.idleMainLooper(20, java.util.concurrent.TimeUnit.MILLISECONDS)
        }
    }

    /**
     * Double exposition : première vue choisie dans la galerie de l'appli, seconde prise avec le déclencheur du boîtier ;
     * la fusion est enregistrée (album du téléphone) comme pour une seconde vue prise par l'appli.
     */
    @Test
    fun doubleExpositionDepuisLaGalerieEtLeBoitier() {
        val app = ApplicationProvider.getApplicationContext<ZRemoteApp>()
        val vm = AppViewModel(app)
        val saved = java.util.Collections.synchronizedList(mutableListOf<String>())
        vm.album = object : PhotoAlbum {
            override fun save(name: String, bytes: ByteArray) { saved += name }
            override fun list(): List<Pair<Long, String>> = saved.mapIndexed { i, n -> i.toLong() to n }
            override fun image(id: Long, max: Int): android.graphics.Bitmap? = null
            override fun delete(id: Long) = false
        }
        try {
            vm.startDemo()
            until("connexion à la démo") { vm.cameraUi.value.status is ControllerState.Connected }
            vm.pickDoubleExposure(phone = false)
            until("galerie en choix") { vm.screen.value == Screen.GALLERY && vm.galleryUi.value.pickingDexp && vm.galleryUi.value.handles != null }
            val first = vm.galleryUi.value.handles.orEmpty().first { h -> onIo { vm.controller.objectInfo(h) }.filename.endsWith(".JPG") }
            vm.doubleExposure(first)
            until("première vue prête") { vm.cameraUi.value.dexp?.ready == true }
            assertEquals(Screen.CAMERA, vm.screen.value)
            assertTrue(!vm.galleryUi.value.pickingDexp)
            app.session.demoShutter()
            until("fusion enregistrée") { saved.any { it.endsWith("_dexp.jpg") } && vm.cameraUi.value.dexp == null }
            until("séquence finie") { vm.cameraUi.value.sequence is SequenceStatus.Finished }
            (vm.cameraUi.value.sequence as SequenceStatus.Finished).let { assertTrue(it.summary, it.ok) }
        } finally {
            vm.disconnect()
            ShadowLooper.idleMainLooper(20, java.util.concurrent.TimeUnit.MILLISECONDS)
        }
    }

    /** Photo effacée de la galerie du téléphone : proposée à l'effacement sur le boîtier ; un empilement s'efface entier. */
    @Test
    fun effaceeDuTelephoneEtEmpilement() {
        val app = ApplicationProvider.getApplicationContext<ZRemoteApp>()
        var vm = AppViewModel(app)
        try {
            vm.startDemo()
            until("connexion à la démo") { vm.cameraUi.value.status is ControllerState.Connected }
            vm.refresh()
            until("galerie") { vm.galleryUi.value.handles.orEmpty().size >= 4 }
            val hs = vm.galleryUi.value.handles.orEmpty()
            val info = onIo { vm.controller.objectInfo(hs[0]) }
            val log = app.session.transferLog
            log.add(TransferLog.Entry(hs[0], info.filename, info.compressedSize, "content://media/external/images/media/9001"))
            log.add(TransferLog.Entry(hs[1], "AUTRE.JPG", 1, "content://media/external/images/media/9002"))   // carte changée : oubliée
            log.add(TransferLog.Entry(hs[2], "X.JPG", 1, "content://media/external/images/media/9003"))       // encore sur le téléphone
            vm.phoneCopyExists = { it.endsWith("9003") }
            vm.refresh()
            until("proposée") { vm.galleryUi.value.phoneDeleted == listOf(hs[0]) }
            assertEquals(listOf(hs[0], hs[2]).sorted(), log.all().map { it.handle }.sorted())
            vm.delete(vm.galleryUi.value.phoneDeleted)
            until("effacée du boîtier") { hs[0] !in vm.galleryUi.value.handles.orEmpty() && vm.galleryUi.value.phoneDeleted.isEmpty() }
            assertEquals(listOf(hs[2]), log.all().map { it.handle })
            // Série mémorisée dont la première vue a changé de nom (numéros repris) : oubliée, ses vues restent visibles
            val store = StackStore(java.io.File(app.filesDir, "stacks.json"))
            store.save(listOf(StackGroup(hs[1], "DSC_9999.JPG", listOf(hs[1], hs[2], hs[3]), listOf(hs[1], hs[2], hs[3]))))
            vm = AppViewModel(app)
            vm.refresh()
            until("série périmée oubliée") { vm.galleryUi.value.handles.orEmpty().containsAll(hs.subList(1, 4)) && store.load().isEmpty() }
            assertTrue(vm.galleryUi.value.stacks.isEmpty())
            // Empilement : la première vue emporte les autres
            val lead = onIo { vm.controller.objectInfo(hs[1]) }.filename
            store.save(listOf(StackGroup(hs[1], lead, listOf(hs[1], hs[2], hs[3]), listOf(hs[1], hs[2], hs[3]))))
            vm = AppViewModel(app)
            vm.refresh()
            until("empilement") { vm.galleryUi.value.stacks[hs[1]]?.size == 3 }
            vm.delete(listOf(hs[1]))
            until("empilement effacé") { vm.galleryUi.value.handles.orEmpty().none { it in hs.subList(1, 4) } }
            assertTrue(log.all().isEmpty())
        } finally {
            vm.disconnect()
            ShadowLooper.idleMainLooper(20, java.util.concurrent.TimeUnit.MILLISECONDS)
        }
    }
}
