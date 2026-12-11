package dev.zremote.app

import kotlinx.coroutines.async
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.test.core.app.ApplicationProvider
import dev.zremote.camera.ControllerState
import dev.zremote.app.ui.versionKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import kotlinx.coroutines.launch
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

/** Versions au look : noms de l'album, et de bout en bout (démo) prise au look → album → galerie → ajout, suppression. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "fr-rFR")
class VersionsTest {
    @Test
    fun nomsDeLAlbum() {
        assertEquals("DSC_0042" to "nbd", LookAlbum.parse("DSC_0042_nbd.jpg"))
        assertEquals("DSC_0042" to "c3", LookAlbum.parse("dsc_0042_c3 (1).jpg"))
        assertNull(LookAlbum.parse("DSC_0042.JPG"))          // original gardé
        assertNull(LookAlbum.parse("DSC_0042_nbd.nef"))
        assertNull(LookAlbum.parse("_nbd.jpg"))
        assertEquals(LookAlbum.name("DSC_0042.JPG", "chrome").let(LookAlbum::parse), versionKey("DSC_0042.JPG") to "chrome")
        // Un look enregistré deux fois : la plus récente
        val v = LookAlbum.versions(listOf(3L to "DSC_0001_nbd.jpg", 9L to "DSC_0001_nbd (1).jpg", 5L to "DSC_0001_chrome.jpg", 6L to "DSC_0001.JPG"))
        assertEquals(listOf(AlbumVersion(9, "DSC_0001", "nbd"), AlbumVersion(5, "DSC_0001", "chrome")), v)
    }

    private class FakeAlbum : PhotoAlbum {
        val files = linkedMapOf<Long, Pair<String, ByteArray>>()
        private var next = 1L
        @Synchronized override fun save(name: String, bytes: ByteArray) { files.entries.removeIf { it.value.first == name }; files[next++] = name to bytes }
        @Synchronized override fun list() = files.map { it.key to it.value.first }
        @Synchronized override fun image(id: Long, max: Int): Bitmap? = files[id]?.second?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
        @Synchronized override fun delete(id: Long) = files.remove(id) != null
        @Synchronized fun names() = files.values.map { it.first }.sorted()
    }

    /** État joint à un délai dépassé : de quoi comprendre un échec en CI. */
    private var describe: () -> String = { "" }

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

    private fun until(what: String, ms: Long = 30_000, state: () -> String = describe, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (!ok()) {
            ShadowLooper.idleMainLooper(20, java.util.concurrent.TimeUnit.MILLISECONDS)
            check(System.currentTimeMillis() < end) { "délai dépassé : $what ${state()}" }
            Thread.sleep(20)
        }
    }

    @Test
    fun priseAuLookPuisGalerie() {
        val app = ApplicationProvider.getApplicationContext<ZRemoteApp>()
        val vm = AppViewModel(app)
        val album = FakeAlbum()
        vm.album = album
        val log = java.util.Collections.synchronizedList(mutableListOf<String>())
        val messages = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined).launch { vm.messages.collect { log += it } }
        describe = { "album=${album.names()} etat=${vm.cameraUi.value.status} prise=${vm.cameraUi.value.capturing} messages=${log.toList()}" }
        try {
            vm.startDemo()
            until("connexion à la démo") { vm.cameraUi.value.status is ControllerState.Connected }
            vm.setLook("chrome")
            assertTrue(vm.cameraUi.value.looks.active)
            vm.capture()
            // Le téléphone garde la version au look et l'original (JPEG, pas de transfert automatique)
            until("version au look enregistrée") { album.names().size == 2 }
            val names = album.names()
            val original = names.first { LookAlbum.parse(it) == null }
            assertEquals(listOf(original, LookAlbum.name(original, "chrome")), names)
            // Galerie : la prise y figure, avec sa version
            vm.openGallery()
            until("liste de la carte") { vm.galleryUi.value.handles != null }
            // Galerie ouverte : une nouvelle prise y paraît aussitôt, en tête
            val before = vm.galleryUi.value.handles!!
            // Une prise demandée pendant la précédente est ignorée : attendre qu'elle soit finie (CI lente)
            until("fin de la première prise") { !vm.cameraUi.value.capturing }
            vm.capture()
            until("nouvelle prise dans la galerie", state = { "${album.names()} ${vm.galleryUi.value.handles} ${vm.cameraUi.value.capturing} ${vm.cameraUi.value.status}" }) {
                vm.galleryUi.value.handles!!.size == before.size + 1
            }
            assertEquals(before, vm.galleryUi.value.handles!!.drop(1))
            until("seconde version") { album.names().size == 4 }
            until("galerie") { vm.galleryUi.value.versions[versionKey(original)] != null && vm.galleryUi.value.handles != null }
            val g = vm.galleryUi.value
            val handle = g.handles!![1]   // la première des deux prises
            assertEquals(original, onIo { vm.info(handle)!!.filename })
            assertEquals(listOf("chrome"), g.versions.getValue(versionKey(original)).map { it.look })
            assertTrue(onIo { vm.versionImage(g.versions.getValue(versionKey(original)).first(), 240) } != null)
            // Un look ajouté après coup
            vm.addLook(handle, "nbd")
            until("look ajouté") { vm.galleryUi.value.versions[versionKey(original)]?.size == 2 }
            assertEquals(setOf("chrome", "nbd"), vm.galleryUi.value.versions.getValue(versionKey(original)).map { it.look }.toSet())
            // Supprimer une version : le téléphone seulement, la photo reste sur la carte
            vm.deleteVersion(vm.galleryUi.value.versions.getValue(versionKey(original)).first { it.look == "chrome" })
            until("version supprimée") { vm.galleryUi.value.versions[versionKey(original)]?.map { it.look } == listOf("nbd") }
            assertTrue(handle in vm.galleryUi.value.handles!!)
            // Look retouché dans la galerie (recette et intensité) : nouvelle version, le look de la visée inchangé
            val looks = vm.cameraUi.value.looks
            val tuned = looks.base("chrome").copy(mono = 1f, grain = 0.05f)
            vm.addLookWith(handle, "chrome", tuned, 0.6f)
            until("version retouchée") { vm.galleryUi.value.versions[versionKey(original)]?.map { it.look }?.toSet() == setOf("nbd", "chrome") }
            assertEquals(looks.base("chrome"), vm.cameraUi.value.looks.base("chrome"))
        } finally {
            messages.cancel()
            vm.disconnect()
            ShadowLooper.idleMainLooper(20, java.util.concurrent.TimeUnit.MILLISECONDS)
        }
    }

    @Test
    fun empilementFusionneDansLaGalerie() {
        val app = ApplicationProvider.getApplicationContext<ZRemoteApp>()
        val vm = AppViewModel(app)
        val album = FakeAlbum()
        vm.album = album
        describe = { "album=${album.names()} séquence=${vm.cameraUi.value.sequence}" }
        try {
            vm.startDemo()
            until("connexion à la démo") { vm.cameraUi.value.status is ControllerState.Connected }
            vm.startFocusStack(dev.zremote.camera.FocusStackPlan(frames = 3, step = 500, settleMs = 0))
            until("fin de l'empilement") { vm.cameraUi.value.sequence is dev.zremote.camera.SequenceStatus.Finished }
            val done = vm.cameraUi.value.sequence as dev.zremote.camera.SequenceStatus.Finished
            assertTrue(done.summary, done.ok)
            // Boîtier libéré dès la dernière vue : la fusion se termine en fond, après la série (bloc 0.11b)
            assertTrue(done.summary, done.summary.contains(app.getString(R.string.fusion_background)))
            until("fusion en fond") { album.names().any { LookAlbum.parse(it)?.second == FUSION } }
            val fused = album.names().single { LookAlbum.parse(it)?.second == FUSION }
            vm.openGallery()
            until("version fusionnée dans la galerie") { vm.galleryUi.value.versions[LookAlbum.parse(fused)!!.first] != null }
            assertEquals(app.getString(R.string.stack_fusion_version), vm.galleryUi.value.versions.getValue(LookAlbum.parse(fused)!!.first).single().name)
            // Une seule photo dans la galerie pour l'empilement, avec ses trois vues
            until("liste de la carte") { vm.galleryUi.value.handles != null && vm.galleryUi.value.stacks.isNotEmpty() }
            val g = vm.galleryUi.value
            val (lead, members) = g.stacks.entries.single()
            assertEquals(3, members.size)
            assertEquals(lead, members.first())
            assertTrue(lead in g.handles!!)
            assertTrue(members.drop(1).none { it in g.handles!! })
            // Mémorisé : un nouveau modèle de vue (relance de l'appli) regroupe encore l'empilement
            assertEquals(listOf(lead), StackStore(java.io.File(app.filesDir, "stacks.json")).load().map { it.lead })
        } finally {
            vm.disconnect()
            ShadowLooper.idleMainLooper(20, java.util.concurrent.TimeUnit.MILLISECONDS)
        }
    }

    @Test
    fun hdrEtNdVirtuelDansLaGalerie() {
        val app = ApplicationProvider.getApplicationContext<ZRemoteApp>()
        val vm = AppViewModel(app)
        val album = FakeAlbum()
        vm.album = album
        describe = { "album=${album.names()} séquence=${vm.cameraUi.value.sequence}" }
        try {
            vm.startDemo()
            until("connexion à la démo") { vm.cameraUi.value.status is ControllerState.Connected }
            vm.startBracket(dev.zremote.camera.BracketPlan(3, 1.0), hdr = true)
            until("fin du bracketing") { vm.cameraUi.value.sequence is dev.zremote.camera.SequenceStatus.Finished }
            (vm.cameraUi.value.sequence as dev.zremote.camera.SequenceStatus.Finished).let { assertTrue(it.summary, it.ok && it.summary.contains(app.getString(R.string.fusion_background))) }
            until("HDR en fond") { album.names().any { LookAlbum.parse(it)?.second == HDR } }
            vm.dismissSequence()
            vm.startSimulatedLong(1, median = false)   // comme une pose de 1 s : 2 à 4 vues du plan, au plus le double une fois la série bornée
            until("fin de la pose longue simulée") { vm.cameraUi.value.sequence is dev.zremote.camera.SequenceStatus.Finished }
            (vm.cameraUi.value.sequence as dev.zremote.camera.SequenceStatus.Finished).let { assertTrue(it.summary, it.ok && it.summary.contains(app.getString(R.string.fusion_background))) }
            until("ND en fond") { album.names().any { LookAlbum.parse(it)?.second == ND } }
            assertEquals(listOf(HDR, ND), album.names().mapNotNull { LookAlbum.parse(it)?.second }.sorted())
            vm.openGallery()
            until("groupes dans la galerie") { vm.galleryUi.value.stacks.size == 2 }
            val g = vm.galleryUi.value
            assertEquals(setOf(HDR, ND), g.stackKinds.values.toSet())
            val sizes = g.stacks.entries.associate { (lead, m) -> g.stackKinds.getValue(lead) to m.size }
            assertEquals(3, sizes[HDR]); assertTrue("vues ${sizes[ND]}", sizes.getValue(ND) in 2..8)
            assertEquals(setOf(app.getString(R.string.hdr_version), app.getString(R.string.nd_version)), g.versions.values.flatten().map { it.name }.toSet())
        } finally {
            vm.disconnect()
            ShadowLooper.idleMainLooper(20, java.util.concurrent.TimeUnit.MILLISECONDS)
        }
    }

    @Test
    fun expositionMultipleTroisVuesPuisReprise() {
        val app = ApplicationProvider.getApplicationContext<ZRemoteApp>()
        val vm = AppViewModel(app)
        val album = FakeAlbum()
        vm.album = album
        describe = { "album=${album.names()} séquence=${vm.cameraUi.value.sequence} dexp=${vm.cameraUi.value.dexp}" }
        try {
            vm.startDemo()
            until("connexion à la démo") { vm.cameraUi.value.status is ControllerState.Connected }
            vm.startDoubleExposure(null, 3)
            until("visée ouverte") { vm.cameraUi.value.dexp?.waiting == true }
            vm.capture()
            until("première vue") { vm.cameraUi.value.dexp?.let { it.ready && it.taken == 1 && it.total == 3 } == true }
            // Deuxième vue : c'est la visée qui se place (calque échangé), mode propre à cette vue
            vm.dexpSwap()
            until("échange") { vm.cameraUi.value.dexp!!.moveNew }
            vm.dexpMove(.1f, 0f, 1f, 0f)
            vm.dexpSettings(dev.zremote.camera.DexpSettings(dev.zremote.camera.BlendMode.AVERAGE))
            until("réglée") { vm.cameraUi.value.dexp!!.settings.mode == dev.zremote.camera.BlendMode.AVERAGE }
            vm.capture()
            until("deuxième vue au montage") { vm.cameraUi.value.dexp?.let { it.ready && it.taken == 2 } == true }
            val d = vm.cameraUi.value.dexp!!
            assertTrue("place remise à zéro pour la vue suivante", !d.moveNew && d.layer == dev.zremote.camera.DexpLayer())
            assertTrue("pas de fenêtre avant la dernière vue", vm.cameraUi.value.sequence !is dev.zremote.camera.SequenceStatus.Finished)
            vm.capture()
            until("montage enregistré") { vm.cameraUi.value.sequence is dev.zremote.camera.SequenceStatus.Finished && vm.cameraUi.value.dexp == null }
            (vm.cameraUi.value.sequence as dev.zremote.camera.SequenceStatus.Finished).let { assertTrue(it.summary, it.ok && it.summary.contains("3")) }
            assertTrue(vm.dexpRetakable.value)
            // Reprendre la dernière vue : le montage revient à deux vues, puis une nouvelle troisième
            vm.retakeDexp()
            until("reprise") { vm.cameraUi.value.dexp?.let { it.ready && it.taken == 2 } == true }
            assertTrue(!vm.dexpRetakable.value)
            vm.capture()
            until("nouveau montage") { album.names().count { LookAlbum.parse(it)?.second == DEXP } == 2 }
            vm.openGallery()
            until("groupe dans la galerie") { vm.galleryUi.value.stacks.size == 2 }
            assertTrue(vm.galleryUi.value.stacks.values.all { it.size == 3 })
        } finally {
            vm.disconnect()
            ShadowLooper.idleMainLooper(20, java.util.concurrent.TimeUnit.MILLISECONDS)
        }
    }

    @Test
    fun doubleExpositionDansLaGalerie() {
        val app = ApplicationProvider.getApplicationContext<ZRemoteApp>()
        val vm = AppViewModel(app)
        val album = FakeAlbum()
        vm.album = album
        describe = { "album=${album.names()} séquence=${vm.cameraUi.value.sequence} dexp=${vm.cameraUi.value.dexp}" }
        try {
            vm.startDemo()
            until("connexion à la démo") { vm.cameraUi.value.status is ControllerState.Connected }
            vm.startDoubleExposure(null)
            until("visée ouverte pour la première vue") { vm.cameraUi.value.dexp?.waiting == true }
            vm.capture()   // l'utilisateur déclenche la première vue (bloc 6)
            until("première vue prête") { vm.cameraUi.value.dexp?.ready == true }
            val d = vm.cameraUi.value.dexp!!
            assertTrue(d.suggestion != null && d.settings == d.suggestion!!.settings)
            // Placement au doigt, réglage, puis réinitialisation
            vm.dexpMove(.1f, 0f, 1.5f, 10f)
            until("pose") { vm.cameraUi.value.dexp!!.layer == dev.zremote.camera.DexpLayer(.6f, .5f, 1.5f, 10f) }
            vm.dexpSettings(d.settings.copy(mode = dev.zremote.camera.BlendMode.AVERAGE))
            until("mode") { vm.cameraUi.value.dexp!!.settings.mode == dev.zremote.camera.BlendMode.AVERAGE }
            vm.dexpReset()
            until("réinitialisation") { vm.cameraUi.value.dexp!!.layer == dev.zremote.camera.DexpLayer() }
            vm.dexpMove(.05f, 0f, 1f, 0f)
            // Le déclencheur prend la seconde vue et fusionne
            vm.capture()
            until("fusion") { vm.cameraUi.value.sequence is dev.zremote.camera.SequenceStatus.Finished }
            (vm.cameraUi.value.sequence as dev.zremote.camera.SequenceStatus.Finished).let { assertTrue(it.summary, it.ok && it.summary.contains("Mpx")) }
            until("fin de la double exposition") { vm.cameraUi.value.dexp == null }
            assertEquals(listOf(DEXP), album.names().mapNotNull { LookAlbum.parse(it)?.second })
            vm.openGallery()
            until("groupe dans la galerie") { vm.galleryUi.value.stacks.isNotEmpty() }
            val g = vm.galleryUi.value
            val (lead, members) = g.stacks.entries.single()
            assertEquals(DEXP, g.stackKinds[lead]); assertEquals(2, members.size)
            // Première vue prise pour l'occasion : masquée de la grille, visible dans le groupe
            assertTrue(members[1] !in g.handles!!)
        } finally {
            vm.disconnect()
            ShadowLooper.idleMainLooper(20, java.util.concurrent.TimeUnit.MILLISECONDS)
        }
    }
}
