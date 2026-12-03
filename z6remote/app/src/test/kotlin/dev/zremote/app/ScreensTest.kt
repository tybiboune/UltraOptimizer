package dev.zremote.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performCustomAccessibilityActionWithLabel
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.geometry.Offset
import com.github.takahirom.roborazzi.captureRoboImage
import dev.zremote.app.ui.CameraActions
import dev.zremote.app.ui.CameraScreen
import dev.zremote.app.ui.CameraUi
import dev.zremote.app.ui.ConnectScreen
import dev.zremote.app.ui.ConnectUi
import dev.zremote.app.ui.NearbyNetwork
import dev.zremote.app.ui.UsbOfferDialog
import dev.zremote.app.ui.WifiRequest
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import dev.zremote.app.ui.FocusMark
import dev.zremote.app.ui.FocusState
import dev.zremote.app.ui.UiLevel
import dev.zremote.app.ui.ZRemoteTheme
import dev.zremote.camera.ControllerState
import dev.zremote.camera.Scene
import dev.zremote.ptp.DataType
import dev.zremote.ptp.DevicePropDesc
import dev.zremote.ptp.NikonProp
import dev.zremote.ptp.Prop
import dev.zremote.ptp.PropForm
import dev.zremote.ptp.PtpValue
import dev.zremote.sim.FakeCamera
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import dev.zremote.app.ui.Assists
import dev.zremote.app.ui.GalleryActions
import dev.zremote.app.ui.GalleryScreen
import dev.zremote.app.ui.GalleryUi
import dev.zremote.app.ui.ToolsContent
import dev.zremote.camera.AutoTransfer
import dev.zremote.camera.BracketPlan
import dev.zremote.camera.ImageAnalysis
import dev.zremote.camera.IntervalPlan
import dev.zremote.camera.PeakingLevel
import dev.zremote.camera.Preset
import dev.zremote.camera.PresetValue
import dev.zremote.camera.SequenceStatus
import dev.zremote.camera.TransferItem
import dev.zremote.camera.TransferState
import dev.zremote.ptp.ObjectFormat
import dev.zremote.ptp.ObjectInfo
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.longClick
import dev.zremote.app.ui.ExtraCameraUi
import dev.zremote.app.ui.FocusPanel
import dev.zremote.app.ui.StudioForm
import dev.zremote.app.ui.StudioUi
import dev.zremote.camera.AfArea
import dev.zremote.camera.AfFrame
import dev.zremote.camera.AfServo
import dev.zremote.camera.AfSubject
import dev.zremote.camera.FalseColor
import dev.zremote.camera.FocusStackPlan
import dev.zremote.camera.Script
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Rendu et interactions des écrans, sans appareil ni émulateur. Captures dans build/outputs/roborazzi. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "fr-rFR-w411dp-h891dp-xxhdpi")
class ScreensTest {
    @get:Rule val compose = createComposeRule()

    private class Recorder : CameraActions {
        val calls = mutableListOf<String>()
        override fun capture() { calls += "capture" }
        override fun capture(autofocus: Boolean) { calls += if (autofocus) "capture" else "capture sans af" }
        override fun startBurst() { calls += "burst" }
        override fun startSelfTimer(seconds: Int) { calls += "timer $seconds" }
        var preview: ImageBitmap? = null
        override suspend fun lastShotPreview(): ImageBitmap? = preview
        override fun focusAt(nx: Float, ny: Float) { calls += "focus %.2f %.2f".format(java.util.Locale.ROOT, nx, ny) }
        override fun step(code: Int, delta: Int) { calls += "step 0x%04X $delta".format(code) }
        override fun set(code: Int, value: PtpValue) { calls += "set 0x%04X $value".format(code) }
        override fun applyScene(scene: Scene) { calls += "scene ${scene.id}" }
        override fun setLevel(level: UiLevel) { calls += "level $level" }
        override fun setImmersive(on: Boolean) { calls += "immersive $on" }
        override fun toggleLiveView() { calls += "liveview" }
        override fun disconnect() { calls += "disconnect" }
        override fun setAssists(assists: Assists) { calls += "assists $assists" }
        override fun openGallery() { calls += "gallery" }
        override fun startInterval(plan: IntervalPlan) { calls += "interval $plan" }
        override fun startBracket(plan: BracketPlan) { calls += "bracket $plan" }
        override fun cancelSequence() { calls += "cancel" }
        override fun toggleRecording() { calls += "rec" }
        override fun startFocusStack(plan: FocusStackPlan) { calls += "stack $plan" }
        override fun startScript(script: Script) { calls += "script ${script.name}" }
        override fun startStudio(form: StudioForm) { calls += "studio ${form.session} ${form.upload} ${form.host} ${form.password}" }
        override fun stopStudio() { calls += "studio stop" }
        override fun addCamera(host: String) { calls += "add $host" }
        override fun captureAll() { calls += "all" }
        override fun setServo(servo: AfServo) { calls += "servo $servo" }
        override fun setAfArea(area: AfArea) { calls += "area $area" }
        override fun setSubject(subject: AfSubject) { calls += "subject $subject" }
        override fun autofocusNow() { calls += "af-on" }
        override fun manualFocus(steps: Int) { calls += "mf $steps" }
    }

    private class FakeGallery(val thumb: ImageBitmap) : GalleryActions {
        val calls = mutableListOf<String>()
        override fun back() { calls += "back" }
        override fun refresh() { calls += "refresh" }
        override fun download(handle: Int) { calls += "download $handle" }
        override fun setAutoTransfer(mode: AutoTransfer) { calls += "auto $mode" }
        override fun clearFinished() { calls += "clear" }
        override fun delete(handles: List<Int>) { calls += "delete $handles" }
        override suspend fun thumbnail(handle: Int) = thumb
        override suspend fun info(handle: Int) = ObjectInfo(0x00010001, if (handle % 2 == 0) ObjectFormat.JPEG else ObjectFormat.UNDEFINED,
            compressedSize = 9_876_543, imageWidth = 6048, imageHeight = 4032,
            filename = "DSC_%04d.%s".format(handle, if (handle % 2 == 0) "JPG" else "NEF"), captureDate = "20261201T101530")
    }

    /** Propriétés telles que les expose le simulateur (même source que les tests du cœur). */
    private val props: Map<Int, DevicePropDesc> = FakeCamera().let { cam ->
        listOf(Prop.BATTERY_LEVEL, Prop.EXPOSURE_PROGRAM_MODE, Prop.F_NUMBER, NikonProp.SHUTTER_SPEED, Prop.EXPOSURE_INDEX,
            Prop.EXPOSURE_BIAS_COMPENSATION, Prop.WHITE_BALANCE, Prop.FOCUS_MODE,
            NikonProp.STILL_FOCUS_MODE, NikonProp.AF_AREA_MODE, NikonProp.AF_SUBJECT_DETECTION)
            .associateWith { code -> DevicePropDesc.decode(cam.handle(0x1002, listOf(1), null).let { cam.handle(0x1014, listOf(code), null) }.data!!) }
    }

    private fun frame() = frameBitmap().asImageBitmap()

    private fun frameBitmap() = Bitmap.createBitmap(640, 426, Bitmap.Config.ARGB_8888).also { b ->
        val c = Canvas(b)
        c.drawPaint(Paint().apply { shader = LinearGradient(0f, 0f, 0f, 426f, 0xFF46699A.toInt(), 0xFFC8AA78.toInt(), Shader.TileMode.CLAMP) })
        c.drawRect(0f, 300f, 640f, 426f, Paint().apply { color = 0xFF3C5A3C.toInt() })
        c.drawCircle(420f, 200f, 30f, Paint().apply { color = 0xFFE65A3C.toInt() })
        c.drawRect(60f, 40f, 160f, 90f, Paint().apply { color = 0xFFFFFFFF.toInt() }) // zone écrêtée (zébras)
    }

    private fun connected(level: UiLevel, focus: FocusMark? = null) = CameraUi(
        status = ControllerState.Connected(FakeCamera().deviceInfo(), 1), properties = props, shutterCode = NikonProp.SHUTTER_SPEED,
        frame = frame(), fps = 24.0, level = level, focus = focus, lastCaptureMs = 84,
    )

    /** Boîtier connu, échec : carte de reconnexion, cause, aide dépliable, clé à corriger. */
    @Test
    fun connexion() {
        val sent = mutableListOf<WifiRequest>()
        compose.setContent { ZRemoteTheme { ConnectScreen(ConnectUi("Z6III_1234567", "192.168.1.1", false, "appareil injoignable (connect timed out)",
            savedKey = true), { sent += it }) } }
        compose.onNodeWithText("Votre boîtier").assertExists()
        compose.onNodeWithText("Clé retenue").assertExists()
        compose.onNodeWithText("Un Z6 III simulé", substring = true).assertExists() // présentation de la démo intacte
        compose.onNodeWithText("Ça ne se connecte pas ?").performScrollTo().performClick()
        compose.onNodeWithText("La clé est saisie à l'identique", substring = true).assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/connexion.png")
        compose.onNodeWithText("Se reconnecter").performScrollTo().performClick()
        assertEquals(listOf(WifiRequest("Z6III_1234567", "192.168.1.1", "", false)), sent) // clé vide : la clé retenue
    }

    /** Boîtier connu, clé retenue : reconnexion d'un appui ; « Autre boîtier » relance l'assistant. */
    @Test
    fun connexionConnue() {
        var forgot = 0
        compose.setContent { ZRemoteTheme { ConnectScreen(ConnectUi("Z6III_1234567", "192.168.1.1", false, null, savedKey = true), { },
            onForget = { forgot++ }) } }
        compose.onNodeWithText("Clé de chiffrement").assertDoesNotExist()            // rien à saisir
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/connexion_connue.png")
        compose.onNodeWithText("Oublier").performScrollTo().performClick()
        assertEquals(1, forgot)
        compose.onNodeWithText("Autre boîtier").performScrollTo().performClick()
        compose.onNodeWithText("Étape 1 sur 3", ignoreCase = true).assertExists()
    }

    /** Première connexion : une étape par écran — boîtier, réseau (trouvé et choisi d'office), clé. */
    @Test
    fun connexionGuidee() {
        val sent = mutableListOf<WifiRequest>()
        var scans = 0
        val nearby = NearbyNetwork.sorted(listOf("Livebox-12", "Z6III_4021337", "", "Livebox-12"))
        compose.setContent { ZRemoteTheme { ConnectScreen(ConnectUi("", "192.168.1.1", false, null, nearby = nearby), { sent += it }, onScan = { scans++ }) } }
        compose.onNodeWithText("Créer un profil").assertExists()
        compose.onNodeWithText("Choisissez « Connexion directe à l'ordinateur »").assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/connexion_guidee.png")
        assertEquals(0, scans)
        compose.onNodeWithText("Le boîtier affiche son réseau").performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(1, scans)                                         // recherche lancée d'office
        compose.onNodeWithText("Étape 2 sur 3", ignoreCase = true).assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/connexion_reseau.png")
        compose.onNodeWithText("Continuer").performScrollTo().assertIsEnabled().performClick() // seul boîtier : choisi d'office
        val key = compose.onNode(hasSetTextAction() and hasText("Clé de chiffrement"))
        key.performTextReplacement("cle12345")
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/connexion_cle.png")
        compose.onNodeWithText("Connecter").performScrollTo().performClick()
        assertEquals(listOf(WifiRequest("Z6III_4021337", "192.168.1.1", "cle12345", false)), sent)
        // Le boîtier probable passe en tête, doublons et noms vides écartés
        assertEquals(listOf("Z6III_4021337", "Livebox-12"), nearby.map { it.ssid })
        assertEquals(listOf(true, false), nearby.map { it.likelyCamera })
    }

    /** Mode routeur : ni SSID ni clé, seulement l'adresse du boîtier. */
    @Test
    fun connexionRouteur() {
        val sent = mutableListOf<WifiRequest>()
        compose.setContent { ZRemoteTheme { ConnectScreen(ConnectUi("", "192.168.0.42", false, null, routerMode = true), { sent += it }) } }
        compose.onNodeWithText("Clé de chiffrement").assertDoesNotExist()
        compose.onNodeWithText("Connecter").performScrollTo().performClick()
        assertEquals(listOf(WifiRequest("", "192.168.0.42", "", true)), sent)
    }

    /** Câble branché : la carte USB passe en tête de l'écran de connexion. */
    @Test
    fun connexionUsb() {
        var usb = 0
        compose.setContent { ZRemoteTheme { ConnectScreen(ConnectUi("", "192.168.1.1", false, null, usbCamera = "Z6III"), { }, onUsb = { usb++ }) } }
        compose.onNodeWithText("Z6III détecté sur le câble USB").assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/connexion_usb.png")
        compose.onNodeWithText("Piloter par câble").performClick()
        assertEquals(1, usb)
    }

    @Test
    fun propositionUsb() {
        val calls = mutableListOf<String>()
        compose.setContent { ZRemoteTheme { UsbOfferDialog("Z6III", { calls += "ok" }, { calls += "later" }) } }
        compose.onNodeWithText("Z6III", substring = true).assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/proposition_usb.png")
        compose.onNodeWithText("Piloter par câble").performClick()
        assertEquals(listOf("ok"), calls)
    }

    @Test
    fun cameraSimple() {
        val rec = Recorder()
        compose.setContent { ZRemoteTheme { CameraScreen(connected(UiLevel.SIMPLE), rec) } }
        compose.onNodeWithContentDescription("P · f/4 · 1/125 · ISO 100 · ±0").assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/camera_simple.png")
        compose.onNodeWithContentDescription("Déclencher").performClick()
        compose.onNodeWithContentDescription("Réglages", substring = true).performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Portrait").performClick()          // scènes : dans le panneau, palier Essentiel
        compose.onNodeWithText("Expert").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Simple").performScrollTo().performClick()   // bouton de niveau, au bas du palier Expert
        compose.onNodeWithText("Avancé").performClick()
        assertEquals(listOf("capture", "scene portrait", "level ADVANCED"), rec.calls)
    }

    @Test
    fun cameraAvance() {
        val rec = Recorder()
        compose.setContent { ZRemoteTheme { CameraScreen(connected(UiLevel.ADVANCED, FocusMark(0.66f, 0.47f, FocusState.OK, 1)), rec) } }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/camera_avance.png")
        compose.onNodeWithText("ISO ISO 100").assertDoesNotExist()
        compose.onNodeWithContentDescription("Visée : toucher pour faire la mise au point").performTouchInput {
            click(Offset(width * 0.25f, height * 0.5f))
        }
        compose.onNodeWithContentDescription("Réglages", substring = true).performClick()
        compose.waitForIdle()
        compose.onNodeWithText("f/5.6").performClick()             // valeur voisine sur la molette
        compose.onNodeWithContentDescription("Cran suivant").performClick()
        compose.onNodeWithText("VITESSE").performClick()           // case du groupe : réglage confié à la molette
        compose.onNodeWithText("1/250").performClick()
        assertTrue(rec.calls[0], rec.calls[0] == "focus 0.25 0.50")
        assertEquals("set 0x5007 560", rec.calls[1])
        assertEquals("step 0x5007 1", rec.calls[2])
        assertEquals("set 0xD100 ${(1L shl 16) or 250}", rec.calls[3])
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/camera_avance_vitesse.png")
    }

    @Test
    fun aidesVisuellesEtSequence() {
        val rec = Recorder()
        val bmp = frameBitmap()
        val px = IntArray(640 * 426).also { bmp.getPixels(it, 0, 640, 0, 0, 640, 426) }
        val overlay = ImageAnalysis.overlay(px, 640, 426, peaking = PeakingLevel.MEDIUM, zebraThreshold = 245)!!
        val ui = connected(UiLevel.ADVANCED).copy(
            histogram = ImageAnalysis.histogram(px),
            overlay = Bitmap.createBitmap(overlay, 640, 426, Bitmap.Config.ARGB_8888).asImageBitmap(),
            assists = Assists(histogram = true, peaking = PeakingLevel.MEDIUM, zebra = true),
            sequence = SequenceStatus.Running("Timelapse", "Vue 120/2881 · suivante à 22:14:05", 120, 2881),
        )
        compose.setContent { ZRemoteTheme { CameraScreen(ui, rec) } }
        compose.onNodeWithContentDescription("Histogramme").assertExists()
        compose.onNodeWithText("Arrêter").performClick()     // pastille de séquence, sur la visée
        compose.onNodeWithContentDescription("Réglages", substring = true).performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Plus").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Peaking =").performClick()   // cycle vers « fort »
        assertEquals(listOf("cancel", "assists ${Assists(true, PeakingLevel.HIGH, true)}"), rec.calls)
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/camera_aides_timelapse.png")
    }

    @Test
    fun outilsAvance() {
        val rec = Recorder()
        compose.setContent { ZRemoteTheme { Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) { ToolsContent(connected(UiLevel.ADVANCED).copy(
            presets = listOf(Preset("Paysage perso", listOf(PresetValue(Prop.F_NUMBER, 800), PresetValue(Prop.EXPOSURE_INDEX, 100)))),
        ), rec) {} } } }
        compose.onNodeWithText("Intervalle (s)").performTextReplacement("5")
        compose.onNodeWithText("Vues (0 = ∞)").performTextReplacement("2881")
        compose.onNodeWithText("Durée : 4 h 00 min · vidéo de 115.2 s à 25 i/s").assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/outils_avance.png")
        compose.onNodeWithText("Démarrer le timelapse").performClick()
        compose.onNode(hasText("5") and !hasSetTextAction()).performScrollTo().performClick()  // puce « 5 vues »
        compose.onNodeWithText("Lancer 5 vues").performScrollTo().performClick()
        compose.onNodeWithText("f/8 · ISO 100").performScrollTo().assertExists()
        assertEquals("interval ${IntervalPlan(5_000, 2881)}", rec.calls[0])
        assertEquals("bracket ${BracketPlan(5, 1.0)}", rec.calls[1])
    }

    @Test
    fun outilsSimple() {
        compose.setContent { ZRemoteTheme { ToolsContent(connected(UiLevel.SIMPLE), Recorder()) {} } }
        compose.onNodeWithText("Démarrer le timelapse").assertExists()
        compose.onNodeWithText("Bracketing d'exposition (HDR)").assertDoesNotExist()
        compose.onNodeWithText("Pose B (s, option)").assertDoesNotExist()
    }

    @Test
    fun galerie() {
        val g = FakeGallery(frame())
        val ui = GalleryUi(
            handles = (20 downTo 9).toList(),
            transfers = listOf(
                TransferItem(20, "DSC_0020.JPG", 2_000_000, 1_200_000, TransferState.RUNNING),
                TransferItem(18, "DSC_0018.JPG", 3_100_000, 3_100_000, TransferState.DONE),
                TransferItem(17, "DSC_0017.NEF", 25_000_000, 0, TransferState.FAILED, "délai dépassé"),
            ),
            autoTransfer = AutoTransfer.JPEG,
        )
        compose.setContent { ZRemoteTheme { GalleryScreen(ui, g) } }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/galerie.png")
        compose.onNodeWithContentDescription("Photo 19").performClick()
        compose.onNodeWithText("6048 × 4032 · 9.4 Mo").assertExists()
        compose.onNodeWithText("01/12/2026 10:15:30").assertExists()
        compose.onNodeWithText("Télécharger").performClick()
        compose.onNodeWithText("Tout").performClick()
        assertEquals(listOf("download 19", "auto ALL"), g.calls)
    }

    @Test
    fun miseAuPoint() {
        val rec = Recorder()
        compose.setContent { ZRemoteTheme { Surface { FocusPanel(connected(UiLevel.SIMPLE), rec) } } }
        compose.onNodeWithText("Votre sujet est…").assertExists()
        compose.onNodeWithText("Un point que vous placez en touchant l'image").assertExists() // zone actuelle : point unique
        compose.onNodeWithText("Point sélectif").assertDoesNotExist() // mode expert replié en Simple
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/mise_au_point.png")
        compose.onNodeWithText("En mouvement").performClick()
        compose.onNodeWithText("Suivi 3D").performClick()
        compose.onNodeWithText("Animaux").performScrollTo().performClick()
        compose.onNodeWithText("Tous les modes (12)").performScrollTo().performClick()
        compose.onNodeWithText("Point sélectif").performScrollTo().performClick()
        compose.onNodeWithText("Faire le point maintenant").performScrollTo().performClick()
        assertEquals(listOf("servo CONTINUOUS", "area TRACKING_3D", "subject ANIMALS", "area PINPOINT", "af-on"), rec.calls)
    }

    @Test
    fun miseAuPointManuelle() {
        val rec = Recorder()
        val mf = props + (NikonProp.STILL_FOCUS_MODE to props.getValue(NikonProp.STILL_FOCUS_MODE).copy(current = PtpValue.Num(3)))
        compose.setContent { ZRemoteTheme { Surface { FocusPanel(connected(UiLevel.ADVANCED).copy(properties = mf), rec) } } }
        compose.onNodeWithText("Faire le point maintenant").assertDoesNotExist()
        compose.onNodeWithText("Où faire le point").assertDoesNotExist()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/mise_au_point_manuelle.png")
        compose.onNodeWithText("›››").performClick()
        compose.onNodeWithText("‹").performClick()
        compose.onNodeWithText("Le peaking souligne ce qui est net").assertExists()
        assertEquals(listOf("mf 1000", "mf -40"), rec.calls)
    }

    @Test
    fun viseeAvecZoneAfDuBoitier() {
        val rec = Recorder()
        val c = props.getValue(NikonProp.STILL_FOCUS_MODE).copy(current = PtpValue.Num(1))
        val ui = connected(UiLevel.SIMPLE).copy(properties = props + (NikonProp.STILL_FOCUS_MODE to c), af = AfFrame(0.66f, 0.47f, 0.1f, 0.15f, false), demo = true)
        compose.setContent { ZRemoteTheme { CameraScreen(ui, rec) } }
        compose.onNodeWithText("Démo", substring = true).assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/camera_af.png")
        compose.onNodeWithContentDescription("Réglages", substring = true).performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Plus").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Votre sujet est…").assertIsDisplayed()   // mise au point : palier Plus du panneau
    }

    @Test
    fun galerieSelectionEtSuppression() {
        val g = FakeGallery(frame())
        compose.setContent { ZRemoteTheme { GalleryScreen(GalleryUi(handles = (20 downTo 9).toList()), g) } }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Photo 19").performTouchInput { longClick() }
        compose.onNodeWithContentDescription("Photo 18").performClick() // en mode sélection, un simple toucher ajoute
        compose.onNodeWithText("2 sélectionnés").assertExists()
        compose.onNodeWithText("Supprimer").performClick()
        compose.onNodeWithText("Supprimer 2 fichiers ?").assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/galerie_suppression.png")
        compose.onAllNodesWithText("Supprimer").onLast().performClick()
        assertEquals(listOf("delete [19, 18]"), g.calls)
        compose.onNodeWithText("Galerie du boîtier").assertExists() // sélection vidée
        // Suppression depuis la fiche d'une photo
        compose.onNodeWithContentDescription("Photo 12").performClick()
        compose.onNodeWithText("Supprimer").performClick()
        compose.onNodeWithText("Supprimer 1 fichier ?").assertExists()
        compose.onNodeWithText("Annuler").performClick()
        assertEquals(1, g.calls.size)
    }

    @Test
    fun cameraPro() {
        val rec = Recorder()
        val ui = connected(UiLevel.PRO).copy(
            recordingSince = System.currentTimeMillis() - 83_000,
            assists = Assists(falseColor = true),
            frame = Bitmap.createBitmap(FalseColor.apply(IntArray(640 * 426).also { frameBitmap().getPixels(it, 0, 640, 0, 0, 640, 426) }), 640, 426, Bitmap.Config.ARGB_8888).asImageBitmap(),
            studio = StudioUi("Catalogue", 137, "Catalogue_0137.jpg", "ftp://nas:21/clients", 130, 7, 0),
        )
        compose.setContent { ZRemoteTheme { CameraScreen(ui, rec) } }
        compose.onNodeWithText("REC 01:23").assertExists()
        compose.onNodeWithText("Studio « Catalogue » : 137 fichiers · envoi 130/137").assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/camera_pro.png")
        compose.onNodeWithContentDescription("Réglages", substring = true).performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Plus").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Stop").performClick()
        compose.onNodeWithText("Fausses coul.").performClick()
        assertEquals(listOf("rec", "assists ${Assists()}"), rec.calls)
    }

    @Test
    fun outilsPro() {
        val rec = Recorder()
        val ui = connected(UiLevel.PRO).copy(extras = listOf(ExtraCameraUi("192.168.1.42", "Z8", true)))
        compose.setContent { ZRemoteTheme { Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) { ToolsContent(ui, rec) {} } } }
        compose.onNodeWithText("Lancer l'empilement").performScrollTo().performClick()
        compose.onAllNodesWithText("Lancer")[1].performScrollTo().performClick() // modèle « Orage »
        compose.onNodeWithText("Séance").performScrollTo().performTextReplacement("Catalogue")
        compose.onNodeWithText("FTP").performScrollTo().performClick()
        compose.onNodeWithText("Serveur").performScrollTo().performTextReplacement("nas.local")
        compose.onNodeWithText("Mot de passe").performScrollTo().performTextReplacement("s3cret")
        compose.onNodeWithText("Ouvrir la séance").performScrollTo().performClick()
        compose.onNodeWithText("Déclencher les 2 boîtiers").performScrollTo().performClick()
        assertEquals("stack ${FocusStackPlan(20, 150, settleMs = 300)}", rec.calls[0])
        assertEquals("script Orage", rec.calls[1])
        assertEquals("studio Catalogue FTP nas.local s3cret", rec.calls[2])
        assertEquals("all", rec.calls[3])
        compose.onNodeWithText("Empilement de mises au point").performScrollTo()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/outils_pro.png")
    }

    @Test
    fun studioOuvert() {
        val rec = Recorder()
        val ui = connected(UiLevel.PRO).copy(studio = StudioUi("Catalogue", 12, "Catalogue_0012.jpg", "smb://nas:445/Photos/", 10, 0, 2))
        compose.setContent { ZRemoteTheme { Surface { ToolsContent(ui, rec) {} } } }
        compose.onNodeWithText("Envoi vers smb://nas:445/Photos/ — faits : 10, en cours : 0, en échec : 2").performScrollTo().assertExists()
        compose.onNodeWithText("Renvoyer").assertExists()
        compose.onNodeWithText("Clore").performScrollTo().performClick()
        assertEquals(listOf("studio stop"), rec.calls)
    }

    @Test
    @Config(qualifiers = "fr-rFR-w1280dp-h800dp-xhdpi")
    fun tablette() {
        compose.setContent { ZRemoteTheme { CameraScreen(connected(UiLevel.ADVANCED), Recorder()) } }
        compose.onNodeWithContentDescription("Déclencher").assertExists()
        compose.onNodeWithContentDescription("Visée : toucher pour faire la mise au point").assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/tablette.png")
    }

    @Test
    @Config(qualifiers = "en-rUS-w411dp-h891dp-xxhdpi")
    fun interfaceEnAnglais() {
        val rec = Recorder()
        compose.setContent { ZRemoteTheme { CameraScreen(connected(UiLevel.SIMPLE), rec) } }
        compose.onNodeWithText("Landscape").assertExists()          // scène traduite par le cœur
        compose.onNodeWithText("Maximum sharpness").assertExists()
        compose.onNodeWithText("Simple").assertExists()
        compose.onNodeWithContentDescription("Shutter").performClick()
        assertEquals(listOf("capture"), rec.calls)
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/camera_en.png")
    }

    @Test
    fun reconnexion() {
        val rec = Recorder()
        val ui = connected(UiLevel.SIMPLE).copy(status = ControllerState.Reconnecting(2, 8, null), frame = null)
        compose.setContent { ZRemoteTheme { CameraScreen(ui, rec) } }
        compose.onNodeWithText("Reconnexion 2/8…").assertExists()
        compose.onNodeWithText("24 i/s").assertDoesNotExist() // pas de cadence sans image
        compose.onNodeWithText("Démarrage de la visée…").assertDoesNotExist() // pas de texte sous le bandeau
        compose.onNodeWithContentDescription("Déclencher").performClick()
        assertTrue(rec.calls.isEmpty()) // déclencheur inactif pendant la reconnexion
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/reconnexion.png")
    }

    /** Quitter demande confirmation : un appui malheureux ne coupe pas la séance. */
    @Test
    fun deconnexionConfirmee() {
        val rec = Recorder()
        compose.setContent { ZRemoteTheme { CameraScreen(connected(UiLevel.ADVANCED), rec) } }
        compose.onNodeWithContentDescription("Quitter").performClick()
        compose.onNodeWithText("Se déconnecter du boîtier ?").assertIsDisplayed()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/deconnexion.png")
        compose.onNodeWithText("Annuler").performClick()
        assertTrue(rec.calls.isEmpty())
        compose.onNodeWithContentDescription("Quitter").performClick()
        compose.onNodeWithText("Déconnecter").performClick()
        assertEquals(listOf("disconnect"), rec.calls)
    }

    /**
     * Plein écran : image et lecture de l'exposition seules ; le panneau monte par paliers
     * (Essentiel : molette ; Expert : outils et session), le déclencheur reste au pouce.
     */
    @Test
    fun pleinEcran() {
        val rec = Recorder()
        compose.setContent { ZRemoteTheme { CameraScreen(connected(UiLevel.ADVANCED).copy(immersive = true), rec) } }
        compose.onNodeWithContentDescription("Cran suivant").assertIsNotDisplayed()      // réglages repliés
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/plein_ecran.png")
        compose.onNodeWithContentDescription("Réglages", substring = true).performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Cran suivant").assertIsDisplayed().performClick()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/plein_ecran_essentiel.png")
        compose.onNodeWithText("Plus").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Aides visuelles").assertIsDisplayed()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/plein_ecran_plus.png")
        compose.onNodeWithText("Expert").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Retardateur").assertIsDisplayed()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/plein_ecran_expert.png")
        compose.onNodeWithContentDescription("Déclencher").assertIsDisplayed()           // toujours au même endroit
        assertEquals(listOf("step 0x5007 1"), rec.calls)
    }

    /** Molette fantôme : glisser l'image de côté règle le paramètre choisi, sans panneau ; valeur au lâcher. */
    @Test
    fun pleinEcranMoletteFantome() {
        val rec = Recorder()
        compose.setContent { ZRemoteTheme { CameraScreen(connected(UiLevel.ADVANCED).copy(immersive = true), rec) } }
        compose.onAllNodesWithText("OUVERTURE").assertCountEquals(1)                     // le panneau replié seul
        val image = compose.onNodeWithContentDescription("Visée", substring = true)
        image.performTouchInput { down(centerRight - Offset(10f, 0f)); repeat(10) { moveBy(Offset(-40f, 0f)) } }
        compose.onAllNodesWithText("OUVERTURE").assertCountEquals(2)                     // + lecture centrale du geste
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/plein_ecran_molette.png")
        assertTrue(rec.calls.isEmpty())                                                   // rien d'envoyé avant le lâcher
        image.performTouchInput { up() }
        compose.waitForIdle()
        assertEquals(1, rec.calls.size)
        assertTrue(rec.calls.single(), rec.calls.single().startsWith("set 0x5007 "))    // ouverture, plusieurs crans d'un coup
        compose.onNodeWithContentDescription("Cran suivant").assertIsNotDisplayed()      // aucun panneau ouvert
    }

    /** Roue de bord : un arc sous la visée, tourné au doigt ; bague d'un réglage, envoi à l'arrêt ; retour, fermeture. */
    @Test
    fun pleinEcranRoue() {
        val rec = Recorder()
        compose.setContent { ZRemoteTheme { CameraScreen(connected(UiLevel.ADVANCED).copy(immersive = true), rec) } }
        compose.onNodeWithContentDescription("Roue de réglages").performClick()
        compose.waitForIdle()
        // Éléments de la roue (la lecture et le panneau replié portent les mêmes noms)
        fun inWheel(d: String) = compose.onNode(hasContentDescription(d) and hasAnyAncestor(hasTestTag("wheel")))
        val wheel = compose.onNodeWithTag("wheel")
        // Glisser le long de l'arc, lentement (pas d'élan) : vers la gauche, les éléments suivants arrivent sous le repère
        fun turn() = wheel.performTouchInput {
            val y = top + 40.dp.toPx()
            swipe(Offset(centerX + 100.dp.toPx(), y), Offset(centerX - 100.dp.toPx(), y), durationMillis = 1200)
        }
        compose.onNodeWithContentDescription("Sélection · Ouverture : f/4").assertIsDisplayed()   // le réglage choisi, sous le repère
        listOf("Scènes", "Ouverture : f/4", "Vitesse : 1/125", "ISO : 100").forEach { inWheel(it).assertIsDisplayed() }
        compose.onNodeWithContentDescription("Visée", substring = true).assertIsDisplayed()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/plein_ecran_roue.png")
        turn()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Sélection · Ouverture : f/4").assertDoesNotExist()
        inWheel("AF : AF-S").assertIsDisplayed()
        assertTrue(rec.calls.isEmpty())                                                   // tourner la couronne ne règle rien
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/plein_ecran_roue_tournee.png")
        // Toucher un élément : la roue y tourne, puis l'ouvre
        inWheel("Vitesse : 1/125").performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Retour · Vitesse").assertIsDisplayed()
        compose.onNodeWithContentDescription("Sélection · Vitesse : 1/125").assertIsDisplayed()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/plein_ecran_roue_vitesse.png")
        turn()
        compose.waitForIdle()
        assertEquals(1, rec.calls.size)
        assertTrue(rec.calls.single(), rec.calls.single().startsWith("set 0x%04X ".format(NikonProp.SHUTTER_SPEED)))
        compose.onNodeWithContentDescription("Retour · Vitesse").performClick()          // retour : la couronne, à sa place
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Sélection · Vitesse : 1/125").assertIsDisplayed()
        compose.onNodeWithContentDescription("Fermer · Roue de réglages").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("wheel").assertDoesNotExist()
    }

    /** Roue : scènes (fermeture après choix), moyeu (lecteurs d'écran), mode AF (bascule, la roue reste ouverte), aides. */
    @Test
    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    fun pleinEcranRoueChoix() {
        val rec = Recorder()
        compose.setContent { ZRemoteTheme { CameraScreen(connected(UiLevel.ADVANCED).copy(immersive = true), rec) } }
        fun inWheel(d: String) = compose.onNode(hasContentDescription(d) and hasAnyAncestor(hasTestTag("wheel")))
        compose.onNodeWithContentDescription("Roue de réglages").performClick()
        compose.waitForIdle()
        inWheel("Scènes").performClick()
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/plein_ecran_roue_scenes.png")
        inWheel("Portrait").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("wheel").assertDoesNotExist()
        compose.onNodeWithContentDescription("Roue de réglages").performClick()
        compose.waitForIdle()
        val hub = compose.onNodeWithContentDescription("Sélection · ", substring = true)
        repeat(5) { hub.performCustomAccessibilityActionWithLabel("Élément suivant"); compose.waitForIdle() }
        compose.onNodeWithContentDescription("Sélection · AF : AF-S").assertIsDisplayed().performClick()
        compose.waitForIdle()
        inWheel("AF-C").performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Retour · AF").assertIsDisplayed().performClick()
        compose.waitForIdle()
        inWheel("Aides").performClick()
        compose.waitForIdle()
        inWheel("Zébras").performClick()
        compose.waitForIdle()
        assertEquals(listOf("scene portrait", "servo CONTINUOUS", "assists ${Assists(zebra = true)}"), rec.calls)
    }

    /** Visée : appui bref = mise au point ; appui long = roue, sans mise au point ; glisser = jamais de mise au point. */
    @Test
    fun pleinEcranToucherStrict() {
        val rec = Recorder()
        compose.setContent { ZRemoteTheme { CameraScreen(connected(UiLevel.ADVANCED).copy(immersive = true), rec) } }
        val image = compose.onNodeWithContentDescription("Visée", substring = true)
        image.performTouchInput { swipeRight(startX = left + 20f, endX = right - 20f, durationMillis = 250) }
        image.performTouchInput { longClick() }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Fermer · Roue de réglages").assertIsDisplayed().performClick()
        compose.waitForIdle()
        image.performClick()
        assertEquals(2, rec.calls.size)
        assertTrue(rec.calls[0], rec.calls[0].startsWith("set 0x5007 "))               // molette fantôme, sans mise au point
        assertTrue(rec.calls[1], rec.calls[1].startsWith("focus "))
    }

    /** Lecture : toucher une valeur ouvre directement sa bague dans la roue. */
    @Test
    fun pleinEcranLectureVersRoue() {
        compose.setContent { ZRemoteTheme { CameraScreen(connected(UiLevel.ADVANCED).copy(immersive = true), Recorder()) } }
        compose.onAllNodesWithContentDescription("Ouverture : f/4").onFirst().performClick()  // la lecture, sous l'image
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Retour · Ouverture").assertIsDisplayed()
    }

    /** Déclencheur : appui bref, mi-course puis relâcher, glisser vers le haut (rafale), vers la gauche (retardateur). */
    @Test
    fun pleinEcranDeclencheur() {
        val rec = Recorder()
        compose.setContent { ZRemoteTheme { CameraScreen(connected(UiLevel.ADVANCED).copy(immersive = true), rec) } }
        val shutter = compose.onNodeWithContentDescription("Déclencher")
        shutter.performClick()
        shutter.performTouchInput { longClick(durationMillis = 900) }
        shutter.performTouchInput { swipeUp(startY = centerY, endY = centerY - 300f, durationMillis = 150) }
        shutter.performTouchInput { swipeLeft(startX = centerX, endX = centerX - 300f, durationMillis = 150) }
        compose.waitForIdle()
        assertEquals(listOf("capture", "af-on", "capture sans af", "burst", "timer 10"), rec.calls)
    }

    /** Rafale en cours : le déclencheur devient « Arrêter », la pastille de séquence s'affiche. */
    @Test
    fun pleinEcranRafale() {
        val rec = Recorder()
        val ui = connected(UiLevel.PRO).copy(immersive = true, sequence = SequenceStatus.Running("Rafale", "Vues : 12", 12))
        compose.setContent { ZRemoteTheme { CameraScreen(ui, rec) } }
        compose.onNodeWithText("Rafale · Vues : 12").assertIsDisplayed()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/plein_ecran_rafale.png")
        compose.onNodeWithContentDescription("Arrêter la séquence").performClick()
        assertEquals(listOf("cancel"), rec.calls)
    }

    /** Dernière photo : vignette au pouce, relecture plein écran de l'aperçu grand format. */
    @Test
    fun pleinEcranRelecture() {
        val rec = Recorder().apply { preview = frame() }
        compose.setContent { ZRemoteTheme { CameraScreen(connected(UiLevel.ADVANCED).copy(immersive = true, lastShot = frame()), rec) } }
        compose.onNodeWithContentDescription("Dernière photo").performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Fermer").assertIsDisplayed()
        compose.onNodeWithText("Chargement de l'aperçu…").assertDoesNotExist()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/plein_ecran_relecture.png")
        compose.onAllNodesWithContentDescription("Galerie").onLast().performClick()     // celle de la relecture
        assertEquals(listOf("gallery"), rec.calls)
    }

    /** Fermeture d'un geste vif : le ressort ne doit jamais rendre la hauteur du panneau négative (plantage 0.11.0). */
    @Test
    fun pleinEcranFermetureVive() {
        compose.setContent { ZRemoteTheme { CameraScreen(connected(UiLevel.ADVANCED).copy(immersive = true), Recorder()) } }
        repeat(3) {
            compose.onNodeWithContentDescription("Réglages", substring = true).performClick()
            compose.waitForIdle()
            compose.onNodeWithText("Essentiel").performTouchInput { swipeDown(startY = top, endY = top + 900f, durationMillis = 40) }
            compose.waitForIdle()
        }
        compose.onNodeWithContentDescription("Réglages", substring = true).assertExists()
    }

    @Test
    @Config(qualifiers = "fr-rFR-w891dp-h411dp-xxhdpi")
    fun pleinEcranPaysage() {
        val rec = Recorder()
        compose.setContent { ZRemoteTheme { CameraScreen(connected(UiLevel.ADVANCED).copy(immersive = true), rec) } }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/plein_ecran_paysage.png")
        compose.onNodeWithContentDescription("Déclencher").performClick()
        compose.onNodeWithContentDescription("Réglages", substring = true).performClick()
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/plein_ecran_paysage_essentiel.png")
        compose.onNodeWithText("Essentiel").performTouchInput { swipeDown(startY = top, endY = top + 900f, durationMillis = 300) }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Roue de réglages").performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Fermer · Roue de réglages").assertIsDisplayed()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/plein_ecran_paysage_roue.png")
        compose.onNodeWithContentDescription("Déclencher").performClick()                // utilisable roue ouverte
        compose.onNodeWithContentDescription("Fermer · Roue de réglages").assertIsDisplayed()
        assertEquals(listOf("capture", "capture"), rec.calls)
    }

    @Test
    fun veille() {
        val ui = connected(UiLevel.SIMPLE).copy(status = ControllerState.Reconnecting(9, 8, null, standby = true), frame = null)
        compose.setContent { ZRemoteTheme { CameraScreen(ui, Recorder()) } }
        compose.onNodeWithText("Boîtier en veille").assertExists()
        compose.onNodeWithText("Boîtier en veille ? Appuyez à mi-course sur son déclencheur : la liaison reprendra d'elle-même.").assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/veille.png")
    }
}
