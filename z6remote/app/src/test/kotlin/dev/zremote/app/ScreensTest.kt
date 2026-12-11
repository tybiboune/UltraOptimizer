package dev.zremote.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performCustomAccessibilityActionWithLabel
import androidx.compose.ui.test.performTouchInput
import kotlin.math.roundToInt
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onParent
import androidx.compose.ui.test.click
import androidx.compose.ui.geometry.Offset
import com.github.takahirom.roborazzi.captureRoboImage
import dev.zremote.app.ui.DexpUi
import dev.zremote.app.ui.RestorePreviewUi
import dev.zremote.camera.RestoreDiff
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
import androidx.compose.ui.unit.sp
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.assertIsSelected
import dev.zremote.camera.Looks
import dev.zremote.app.ui.LookState
import dev.zremote.app.ui.LookVersion
import dev.zremote.app.ui.versionKey
import androidx.compose.ui.test.isHeading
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
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.longClick
import dev.zremote.app.ui.ExtraCameraUi
import dev.zremote.app.ui.GridKind
import dev.zremote.app.ui.Handling
import dev.zremote.app.ui.TouchMode
import dev.zremote.app.ui.VoiceMode
import dev.zremote.app.ui.StudioForm
import dev.zremote.app.ui.StudioUi
import dev.zremote.camera.AfArea
import dev.zremote.camera.AfFrame
import dev.zremote.camera.AfServo
import dev.zremote.camera.AfSubject
import dev.zremote.camera.FalseColor
import dev.zremote.camera.FocusStackPlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Rendu et interactions des écrans, sans appareil ni émulateur. Captures dans build/outputs/roborazzi. */
@OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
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
        override fun opticalZoom(tele: Boolean) { calls += "zoom $tele" }
        override fun restoreConfig() { calls += "restore pick" }
        override fun openFinder(on: Boolean) { calls += "finder open $on" }
        override fun finderPick(target: String) { calls += "finder pick $target" }
        override fun finderBefore() { calls += "finder before" }
        override fun finderAfter() { calls += "finder after" }
        override fun finderConfirm() { calls += "finder confirm" }
        override fun finderRestart() { calls += "finder restart" }
        override fun confirmRestore() { calls += "restore ok" }
        override fun startSelfTimer(seconds: Int, shots: Int) { calls += "timer $seconds" }
        var preview: ImageBitmap? = null
        override suspend fun lastShotPreview(): ImageBitmap? = preview
        override fun focusAndCapture(nx: Float, ny: Float) { calls += "focus+photo %.2f %.2f".format(java.util.Locale.ROOT, nx, ny) }
        override fun focusAt(nx: Float, ny: Float) { calls += "focus %.2f %.2f".format(java.util.Locale.ROOT, nx, ny) }
        override fun step(code: Int, delta: Int) { calls += "step 0x%04X $delta".format(code) }
        override fun set(code: Int, value: PtpValue) { calls += "set 0x%04X $value".format(code) }
        override fun applyScene(scene: Scene) { calls += "scene ${scene.id}" }
        override fun applyPreset(preset: dev.zremote.camera.Preset) { calls += "preset ${preset.name}" }
        override fun savePreset(name: String) { calls += "save $name" }
        override fun setLevel(level: UiLevel) { calls += "level $level" }
        override fun probeCamera(options: dev.zremote.camera.ProbeOptions) { calls += "probe ${options.writes} ${options.priority} ${options.photos}" }
        override fun stopProbe() { calls += "probe stop" }
        override fun chooseProbe(on: Boolean) { calls += "probe choose $on" }
        override fun probeLater() { calls += "probe later" }
        override fun probeNever() { calls += "probe never" }
        override fun shareDiagnostic() { calls += "share" }
        override fun openUrl(url: String) { calls += "url $url" }
        override fun setHandling(handling: Handling) { calls += "handling ${handling.grid} ${handling.touch} ${handling.favorites?.last()}" }
        override fun toggleLiveView() { calls += "liveview" }
        override fun disconnect() { calls += "disconnect" }
        override fun setAssists(assists: Assists) { calls += "assists $assists" }
        override fun openGallery() { calls += "gallery" }
        override fun startInterval(plan: IntervalPlan, dayNight: Boolean, fps: Int) { calls += "interval $plan" }
        override fun startBracket(plan: BracketPlan, hdr: Boolean, deghost: Boolean) { calls += "bracket $plan" }
        override fun cancelSequence() { calls += "cancel" }
        override fun toggleRecording() { calls += "rec" }
        override fun startFocusStack(plan: FocusStackPlan) { calls += "stack $plan" }
        override fun openStackRange(gap: Int, settleMs: Int) { calls += "stack range $gap $settleMs" }
        override fun stackRangeA() { calls += "stack A" }
        override fun stackRangeMove(steps: Int) { calls += "stack move $steps" }
        override fun stackRangeGo() { calls += "stack go" }
        override fun closeStackRange() { calls += "stack close" }
        override fun dexpSettings(settings: dev.zremote.camera.DexpSettings) { calls += "dexp ${settings.mode} ${settings.invert}" }
        override fun cancelDoubleExposure() { calls += "dexp off" }
        override fun startDoubleExposure(fromHandle: Int?, total: Int) { calls += "dexp start $fromHandle" }
        override fun startStudio(form: StudioForm) { calls += "studio ${form.session} ${form.upload} ${form.host} ${form.password}" }
        override fun stopStudio() { calls += "studio stop" }
        override fun addCamera(host: String) { calls += "add $host" }
        override fun captureAll() { calls += "all" }
        override fun discoverCameras() { calls += "discover" }
        override fun setServo(servo: AfServo) { calls += "servo $servo" }
        override fun setAfArea(area: AfArea) { calls += "area $area" }
        override fun setSubject(subject: AfSubject) { calls += "subject $subject" }
        override fun autofocusNow() { calls += "af-on" }
        override fun manualFocus(steps: Int) { calls += "mf $steps" }
        override fun loupeZoom(dir: Int) { calls += "loupe zoom $dir" }
        override fun loupeToggle(nx: Float, ny: Float) { calls += "loupe double %.2f %.2f".format(java.util.Locale.ROOT, nx, ny) }
        override fun loupePan(dx: Float, dy: Float) { calls += "loupe pan" }
        override fun loupeFocus(steps: Int) { calls += "loupe mf $steps" }
        override fun closeLoupe() { calls += "loupe close" }
        override fun setLook(id: String) { calls += "look $id" }
        override fun pickLookColor(nx: Float, ny: Float) { calls += "pick %.2f %.2f".format(java.util.Locale.ROOT, nx, ny) }
        override fun setLookIntensity(id: String, percent: Int) { calls += "k $id" }
        override fun editLook(params: dev.zremote.camera.LookParams?) { calls += "edit leak ${params?.leakType} ${params?.leakFlipX} ${(params?.leakSeed ?: 0) > 0}" }
        override fun saveLookAs(params: dev.zremote.camera.LookParams) { calls += "save look" }
        override fun pickAmbiance() { calls += "ambiance" }
        override fun setKeepOriginal(keep: Boolean) { calls += "keep $keep" }
        override fun saveShotWithLook(id: String) { calls += "shot look $id" }
        override fun startAutoTrigger(kind: dev.zremote.camera.TriggerKind, sensitivity: Int, cooldownMs: Long, maxShots: Int, people: dev.zremote.camera.PeopleRule,
                                      perHit: Int, test: Boolean, nightS: Int) {
            calls += if (kind.gauge) "auto $kind $perHit${if (test) " test" else ""}${if (nightS > 0) " night $nightS" else ""}"
                else "auto $kind $sensitivity ${people.smile} ${people.eyes} ${people.everyone} ${people.gesture} ${people.countdownMs}"
        }
        override fun autoThreshold(value: Int) { calls += "auto threshold $value" }
        override fun autoZone(zone: dev.zremote.camera.TriggerZone) { calls += "auto zone ${zone.full}" }
        override fun autoGoLive() { calls += "auto live" }
        override fun openLightPainting() { calls += "lp open" }
        var drawn: dev.zremote.camera.LightDrawing? = null
        override fun lpDraw(drawing: dev.zremote.camera.LightDrawing) { drawn = drawing; calls += "lp draw ${drawing.strokes.size}" }
        override fun startLightPainting(rehearsal: Boolean) { calls += if (rehearsal) "lp rehearse" else "lp shoot" }
        override fun lpExposure(iso: Int, fNumber: Double?) { calls += "lp exposure $iso $fNumber" }
        override fun lpScene(sceneM: Double) { calls += "lp scene $sceneM" }
        override fun lpPlacing(on: Boolean) { calls += "lp placing $on" }
        override fun lpTestShot() { calls += "lp test" }
        override fun lpFollow(on: Boolean, level: Int) { calls += "lp follow $on $level" }
        override fun lpFollowUnavailable() { calls += "lp follow unavailable" }
        override fun lpLiveBack(on: Boolean) { calls += "lp live $on" }
        override fun lpChain(chain: Boolean, frameS: Float) { calls += "lp chain $chain $frameS" }
        override fun lpBrush(brush: dev.zremote.app.ui.LpBrush) { calls += "lp brush ${brush.on} ${brush.timed} ${brush.spanDeg}" }
        override fun stopLightPainting() { calls += "lp stop" }
    }

    private class FakeGallery(val thumb: ImageBitmap) : GalleryActions {
        val calls = mutableListOf<String>()
        override fun back() { calls += "back" }
        override fun refresh() { calls += "refresh" }
        override fun download(handle: Int) { calls += "download $handle" }
        override fun setAutoTransfer(mode: AutoTransfer) { calls += "auto $mode" }
        override fun clearFinished() { calls += "clear" }
        override fun delete(handles: List<Int>) { calls += "delete $handles" }
        override fun keepOnCamera(handles: List<Int>) { calls += "keep $handles" }
        override fun seriesFavorite(lead: Int, handle: Int) { calls += "favorite $lead $handle" }
        override fun deleteKeepingFavorites(handles: List<Int>) { calls += "keep favorite $handles" }
        override fun doubleExposure(handle: Int) { calls += "dexp $handle" }
        override fun cancelPick() { calls += "cancel pick" }
        override suspend fun thumbnail(handle: Int) = thumb
        override suspend fun shot(handle: Int) = dev.zremote.camera.ShotMeta(exposureS = 1 / 250.0, fNumber = 4.0, iso = 400, biasEv = -1 / 3.0,
            focalMm = 50.0, focal35 = 75, program = 3, metering = 5, lens = "NIKKOR Z 24-70mm f/4 S", af = dev.zremote.camera.AfBox(0.62f, 0.45f, 0.1f, 0.15f))
        override suspend fun info(handle: Int) = ObjectInfo(0x00010001, if (handle % 2 == 0) ObjectFormat.JPEG else ObjectFormat.UNDEFINED,
            compressedSize = 9_876_543, imageWidth = 6048, imageHeight = 4032,
            filename = "DSC_%04d.%s".format(handle, if (handle % 2 == 0) "JPG" else "NEF"), captureDate = "20261201T101530")
        override suspend fun versionImage(version: LookVersion, max: Int): ImageBitmap =
            Bitmap.createBitmap(64, 43, Bitmap.Config.ARGB_8888).also { it.eraseColor(0xFF7A5C3A.toInt()) }.asImageBitmap()
        override fun addLook(handle: Int, look: String) { calls += "addLook $handle $look" }
        override fun deleteVersion(version: LookVersion) { calls += "deleteVersion ${version.id}" }
        override fun download(handles: List<Int>) { calls += "download $handles" }
        override fun deletePhone(files: List<dev.zremote.app.ui.PhoneFile>) { calls += "deletePhone ${files.map { it.id }}" }
        override suspend fun phoneImage(file: dev.zremote.app.ui.PhoneFile, max: Int): ImageBitmap =
            Bitmap.createBitmap(64, 43, Bitmap.Config.ARGB_8888).also { it.eraseColor(if (file.kind == dev.zremote.app.ui.FileKind.RAW) 0xFF3A4C6A.toInt() else 0xFF6A5A3A.toInt()) }.asImageBitmap()
    }

    /** Propriétés telles que les expose le simulateur (même source que les tests du cœur). */
    private val props: Map<Int, DevicePropDesc> = FakeCamera().let { cam ->
        listOf(Prop.BATTERY_LEVEL, Prop.EXPOSURE_PROGRAM_MODE, Prop.F_NUMBER, NikonProp.SHUTTER_SPEED, Prop.EXPOSURE_INDEX,
            Prop.EXPOSURE_BIAS_COMPENSATION, Prop.WHITE_BALANCE, Prop.FOCUS_MODE,
            NikonProp.STILL_FOCUS_MODE, NikonProp.AF_AREA_MODE, NikonProp.AF_SUBJECT_DETECTION,
            Prop.EXPOSURE_METERING_MODE, Prop.COMPRESSION_SETTING, NikonProp.ISO_AUTO, NikonProp.ACTIVE_D_LIGHTING, NikonProp.ACTIVE_PIC_CTRL,
            NikonProp.CAPTURE_AREA_CROP, NikonProp.VIBRATION_REDUCTION, NikonProp.SILENT_PHOTOGRAPHY, NikonProp.AFC_PRIORITY, NikonProp.AFS_PRIORITY,
            NikonProp.AF_ACTIVATION, NikonProp.AF_LOCK_ON, NikonProp.LOW_LIGHT_AF, NikonProp.LV_ZOOM_RATIO,
            NikonProp.ISO_AUTO_HI_LIMIT, NikonProp.ISO_AUTO_SHUTTER_TIME, NikonProp.WB_COLOR_TEMPERATURE)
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
        foundCameras = emptyList(), // recherche des autres boîtiers déjà faite : pas d'appel en plus dans les essais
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

    /** Dès le lancement : choix du boîtier en tête, Nikon par défaut, Sony RX10 IV d'un toucher. */
    @Test
    fun choixDuBoitierAuLancement() {
        var sony = 0
        compose.setContent { ZRemoteTheme { ConnectScreen(ConnectUi("", "192.168.1.1", false, null), { }, onSony = { sony++ }) } }
        compose.onNodeWithTag("camera-brand").assertExists()
        compose.onNodeWithTag("brand-nikon").assertIsSelected()
        compose.onNodeWithText("Sony RX10 IV").assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/connexion_choix_boitier.png")
        compose.onNodeWithTag("brand-nikon").performClick()                      // déjà choisi : rien
        compose.onNodeWithTag("brand-sony").performClick()
        assertEquals(1, sony)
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
        compose.onNodeWithContentDescription("Ouverture : f/4").assertExists()          // lecture de l'exposition, sous l'image
        compose.onNodeWithContentDescription("Zone AF", substring = true).assertDoesNotExist()   // réservé au niveau Avancé
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/camera_simple.png")
        compose.onNodeWithContentDescription("Déclencher").performClick()
        compose.onNodeWithContentDescription("Réglages prêts").performClick()       // tuile du menu rapide : ses choix se déplient
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Portrait").performClick()
        compose.onNodeWithContentDescription("Outils").performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Réglages de l'appli").performClick()   // le niveau d'interface y est (bloc 12)
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Avancé").performClick()   // niveaux en cellules, comme le menu
        assertEquals(listOf("capture", "scene portrait", "level ADVANCED"), rec.calls)
    }

    /** Appareil Sony par le pont : réglages qu'il offre (ouverture, vitesse, mode en lecture seule), zoom optique T/W. */
    @Test
    fun cameraSonyZoom() {
        val rec = Recorder()
        val sony = setOf(Prop.EXPOSURE_PROGRAM_MODE, Prop.F_NUMBER, NikonProp.SHUTTER_SPEED, Prop.EXPOSURE_INDEX, NikonProp.ISO_AUTO,
            Prop.EXPOSURE_BIAS_COMPENSATION, Prop.WHITE_BALANCE, Prop.FOCUS_MODE, Prop.FLASH_MODE, Prop.STILL_CAPTURE_MODE, Prop.BATTERY_LEVEL)
        val readOnly = setOf(Prop.EXPOSURE_PROGRAM_MODE, Prop.F_NUMBER, NikonProp.SHUTTER_SPEED, Prop.FOCUS_MODE)
        val ui = connected(UiLevel.ADVANCED).copy(properties = props.filterKeys { it in sony }.mapValues { (c, d) -> if (c in readOnly) d.copy(writable = false) else d },
            opticalZoom = true)
        compose.setContent { ZRemoteTheme { CameraScreen(ui, rec) } }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/camera_sony.png")
        compose.onNodeWithTag("zoom-tele").performClick()
        compose.onNodeWithTag("zoom-wide").performClick()
        compose.onNodeWithContentDescription("Déclencher").performClick()
        assertEquals(listOf("zoom true", "zoom false", "capture"), rec.calls)
    }

    /** Sony en M, mode Paysage simulé : forme courte dans la bande, nom entier pour l'accessibilité. */
    @Test
    fun cameraSonyPaysage() {
        val sony = setOf(Prop.EXPOSURE_PROGRAM_MODE, Prop.F_NUMBER, NikonProp.SHUTTER_SPEED, Prop.EXPOSURE_INDEX, NikonProp.ISO_AUTO,
            Prop.EXPOSURE_BIAS_COMPENSATION, Prop.WHITE_BALANCE, Prop.FOCUS_MODE, Prop.BATTERY_LEVEL)
        val modes = dev.zremote.sony.SonyExposure.MODES
        val mode = DevicePropDesc(Prop.EXPOSURE_PROGRAM_MODE, DataType.UINT16, true, PtpValue.Num(modes[6]), PtpValue.Num(modes[6]),
            PropForm.Enumeration(modes.map { PtpValue.Num(it) }))
        val ui = connected(UiLevel.ADVANCED).copy(properties = props.filterKeys { it in sony } + (Prop.EXPOSURE_PROGRAM_MODE to mode), opticalZoom = true)
        compose.setContent { ZRemoteTheme { CameraScreen(ui, Recorder()) } }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/camera_sony_paysage.png")
        compose.onNodeWithContentDescription("Mode : Paysage").assertExists()
        compose.onNodeWithText("Pays.").assertExists()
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
        compose.onNodeWithContentDescription("Ouverture : f/4").performClick()   // la lecture : ouvre la réglette
        compose.waitForIdle()
        compose.onNodeWithText("f/5.6").performClick()             // valeur voisine sur la réglette
        compose.onNodeWithTag("ruler").performCustomAccessibilityActionWithLabel("Cran suivant")
        compose.onNodeWithContentDescription("Vitesse : 1/125").performClick()   // autre valeur : la réglette change de réglage
        compose.waitForIdle()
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
        compose.onNodeWithContentDescription("Aides").performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Peaking : Moyen").performClick()   // tuile : ses niveaux se déplient
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Fort").performClick()
        assertEquals(listOf("cancel", "assists ${Assists(true, PeakingLevel.HIGH, true)}"), rec.calls)
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/camera_aides_timelapse.png")
    }

    @Test
    fun outilsAvance() {
        val rec = Recorder()
        compose.setContent { ZRemoteTheme { Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) { ToolsContent(connected(UiLevel.ADVANCED).copy(
            presets = listOf(Preset("Paysage perso", listOf(PresetValue(Prop.F_NUMBER, 800), PresetValue(Prop.EXPOSURE_INDEX, 100)))),
        ), rec) {} } } }
        // Séquences réglées par crans, comme les sous-réglages du menu rapide
        compose.onNodeWithContentDescription("Durée de l'événement : 1 h").performCustomAccessibilityActionWithLabel("Durée de l'événement : cran suivant")
        compose.onNodeWithText("Une vue toutes les 28.8 s · vues : 250 · vidéo de 10.0 s à 25 i/s", substring = true).assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/outils_avance.png")
        compose.onNodeWithText("Démarrer le timelapse").performScrollTo().performClick()
        compose.onNodeWithContentDescription("5").performScrollTo().performClick()  // bracketing : 5 vues
        compose.onNodeWithText("Lancer 5 vues").performScrollTo().performClick()
        compose.onNodeWithText("f/8 · ISO 100").performScrollTo().assertExists()
        assertEquals("interval ${IntervalPlan(28_800, 250)}", rec.calls[0])
        assertEquals("bracket ${BracketPlan(5, 1.0)}", rec.calls[1])
    }

    @Test
    fun outilsSimple() {
        compose.setContent { ZRemoteTheme { ToolsContent(connected(UiLevel.SIMPLE), Recorder()) {} } }
        compose.onNodeWithText("Démarrer le timelapse").assertExists()
        compose.onNodeWithText("Bracketing d'exposition (HDR)", substring = true).performScrollTo().assertExists()   // à tous les niveaux
        compose.onNodeWithText("Pose longue", substring = true).assertDoesNotExist()
        compose.onNodeWithContentDescription("Pose B", substring = true).assertDoesNotExist()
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
        // Visionneuse plein écran : informations de prise comme en visée, zone AF, puis complètes avec l'histogramme
        compose.onNodeWithContentDescription("Photo 19").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("viewer").assertIsDisplayed()
        compose.onNodeWithText("Photo 2 sur 12").assertExists()
        // La page voisine est préparée : chaque valeur peut y figurer aussi
        listOf("A", "1/250", "f/4", "ISO 400", "−0,3").forEach { compose.onAllNodesWithText(it).onFirst().assertExists() }
        compose.onNodeWithText("6048 × 4032", substring = true).assertDoesNotExist()
        compose.onNodeWithContentDescription("Infos : essentielles").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("DSC_0019.NEF  ·  6048 × 4032  ·  9.4 Mo  ·  01/12/2026 10:15:30").assertExists()
        compose.onAllNodesWithText("50 mm (75 mm éq. 24×36)  ·  NIKKOR Z 24-70mm f/4 S").onFirst().assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/visionneuse.png")
        compose.onNodeWithContentDescription("Zone AF : affichée").performClick()
        compose.onNodeWithContentDescription("Zone AF : masquée").assertExists()
        compose.onNodeWithContentDescription("Infos : complètes, avec histogramme").performClick()   // → image seule
        compose.onAllNodesWithText("1/250").assertCountEquals(0)
        compose.onNodeWithContentDescription("Télécharger").performClick()
        compose.onNodeWithContentDescription("Fermer").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("viewer").assertDoesNotExist()
        compose.onNodeWithContentDescription("Tout").performClick()
        compose.onNodeWithContentDescription("JPEG réduit").performClick()   // ~2 Mpx (bloc 12.2)
        assertEquals(listOf("download 19", "auto ALL", "auto JPEG_SMALL"), g.calls)
    }

    /** Photo et versions au look gardées sur le téléphone : pastille dans la grille, passage d'une version à l'autre, ajout, suppression. */
    @Test
    fun galerieVersions() {
        val g = FakeGallery(frame())
        val looks = LookState()
        val choices = looks.all.filter { it.id != Looks.NATURAL }
        val ui = GalleryUi(handles = (20 downTo 9).toList(), looks = looks,
            versions = mapOf("DSC_0018" to listOf(LookVersion(7, "chrome", "Chrome doux"), LookVersion(4, "nbd", "Noir et blanc"))))
        compose.setContent { ZRemoteTheme { GalleryScreen(ui, g) } }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Photo 19").assertExists()
        compose.onNodeWithContentDescription("Photo 18, 2 versions au look").performClick()
        compose.waitForIdle()
        // L'original d'abord ; un toucher montre une version (le titre la nomme, plus de téléchargement)
        compose.onNodeWithContentDescription("Original").assertIsSelected()
        compose.onNodeWithContentDescription("Télécharger").assertExists()
        compose.onNodeWithContentDescription("Chrome doux").performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Chrome doux").assertIsSelected()
        compose.onNodeWithText("Photo 3 sur 12 · Chrome doux").assertExists()
        compose.onNodeWithContentDescription("Télécharger").assertDoesNotExist()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/visionneuse_versions.png")
        // La corbeille vise la version montrée, effacée du téléphone seulement
        compose.onNodeWithContentDescription("Supprimer").performClick()
        compose.onNodeWithText("Supprimer la version « Chrome doux » ?").assertExists()
        compose.onNodeWithText("Elle est effacée du téléphone ; la photo d'origine reste sur la carte.").assertExists()
        compose.onAllNodesWithText("Supprimer").onLast().performClick()
        // Ajouter un look : vignettes rendues sur la photo, aperçu, enregistrement
        compose.onNodeWithContentDescription("Ajouter un look").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("look_picker").assertExists()
        compose.onNodeWithText("Maintenir le doigt sur l'image : l'original.").assertExists()
        compose.onNodeWithTag("versions").assertDoesNotExist()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/visionneuse_ajout_look.png")
        compose.onNodeWithContentDescription(choices[2].name.toString()).performScrollTo().performClick()
        compose.onNodeWithText("Enregistrer cette version").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("look_picker").assertDoesNotExist()
        // Retour à l'original
        compose.onNodeWithContentDescription("Original").performClick()
        compose.onNodeWithText("Photo 3 sur 12").assertExists()
        assertEquals(listOf("deleteVersion 7", "addLook 18 ${choices[2].id}"), g.calls)
    }

    @Test
    fun viseeAvecZoneAfDuBoitier() {
        val rec = Recorder()
        val c = props.getValue(NikonProp.STILL_FOCUS_MODE).copy(current = PtpValue.Num(1))
        val ui = connected(UiLevel.SIMPLE).copy(properties = props + (NikonProp.STILL_FOCUS_MODE to c), af = AfFrame(0.66f, 0.47f, 0.1f, 0.15f, false), demo = true)
        compose.setContent { ZRemoteTheme { CameraScreen(ui, rec) } }
        compose.onNodeWithText("Démo", substring = true).assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/camera_af.png")
        compose.onNodeWithContentDescription("Mode AF", substring = true).performClick()   // mise au point : tuile du menu rapide
        compose.waitForIdle()
        compose.onNodeWithContentDescription("AF-S").performClick()
        assertEquals(listOf("servo SINGLE"), rec.calls)
    }

    @Test
    fun doubleExpositionSurLaVisee() {
        val rec = Recorder()
        val sug = dev.zremote.camera.DexpSuggestion(dev.zremote.camera.DexpSettings(dev.zremote.camera.BlendMode.SILHOUETTE, 1f, 120),
            dev.zremote.camera.DexpSuggestion.Reason.SILHOUETTE_ON_LIGHT)
        val ui = connected(UiLevel.ADVANCED).copy(dexp = DexpUi(sug.settings, suggestion = sug, first = frame(), preview = frame()))
        compose.setContent { ZRemoteTheme { CameraScreen(ui, rec) } }
        compose.onNodeWithTag("dexp-controls").assertExists()
        compose.onNodeWithTag("dexp-threshold").assertExists()   // silhouette : réglage du bord
        compose.onNodeWithText("sujet sombre sur fond clair", substring = true).assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/double_exposition.png")
        compose.onNodeWithContentDescription("Écran").performClick()
        compose.onNodeWithContentDescription("Inverser").performClick()
        compose.onNodeWithContentDescription("Annuler la double exposition").performClick()
        assertEquals(listOf("dexp SCREEN false", "dexp SILHOUETTE true", "dexp off"), rec.calls)
    }

    @Test
    fun galerieSelectionEtSuppression() {
        val g = FakeGallery(frame())
        compose.setContent { ZRemoteTheme { GalleryScreen(GalleryUi(handles = (20 downTo 9).toList()), g) } }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Photo 19").performTouchInput { longClick() }
        compose.onNodeWithContentDescription("Photo 18").performClick() // en mode sélection, un simple toucher ajoute
        compose.onNodeWithText("2 sélectionnés").assertExists()
        compose.onNodeWithContentDescription("Supprimer").performClick()
        compose.onNodeWithText("Supprimer 2 fichiers ?").assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/galerie_suppression.png")
        compose.onAllNodesWithText("Supprimer").onLast().performClick()
        assertEquals(listOf("delete [19, 18]"), g.calls)
        compose.onNodeWithText("Galerie du boîtier").assertExists() // sélection vidée
        // Suppression depuis la visionneuse
        compose.onNodeWithContentDescription("Photo 12").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Supprimer").performClick()
        compose.onNodeWithText("Supprimer 1 fichier ?").assertExists()
        compose.onNodeWithText("Annuler").performClick()
        assertEquals(1, g.calls.size)
    }

    /** Séquences dans le menu rapide : réglées et lancées sur place, sans page à part. */
    @Test
    fun menuSequences() {
        val rec = Recorder()
        compose.setContent { ZRemoteTheme { CameraScreen(connected(UiLevel.ADVANCED), rec) } }
        compose.onNodeWithContentDescription("Exposition").performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Bracketing : Auto · 3 × 1").performClick()   // HDR auto (visée non mesurée)
        compose.waitForIdle()
        compose.onNodeWithContentDescription("5").performClick()                            // passe en manuel
        compose.onNodeWithContentDescription("Écart : 1").performCustomAccessibilityActionWithLabel("Écart : cran suivant")
        compose.waitForIdle()
        compose.onNodeWithContentDescription("7").assertIsNotEnabled()                     // 7 × 2 IL : plus de ±5 IL de correction
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/menu_bracketing.png")
        compose.onNodeWithText("Lancer 5 vues").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Timelapse : 14.4 s").performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Intervalle : 14.4 s").assertIsDisplayed()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/menu_timelapse.png")
        compose.onNodeWithText("Démarrer le timelapse").performScrollTo().performClick()
        assertEquals(listOf("bracket ${BracketPlan(5, 2.0)}", "interval ${IntervalPlan(14_400, 250)}"), rec.calls)
    }

    /** Pincer la grille : écarter agrandit les vignettes, rapprocher les réduit ; aussi par actions d'accessibilité. */
    @Test
    fun galeriePincer() {
        compose.setContent { ZRemoteTheme { GalleryScreen(GalleryUi(handles = (20 downTo 9).toList()), FakeGallery(frame())) } }
        compose.waitForIdle()
        fun width() = compose.onNodeWithContentDescription("Photo 20").fetchSemanticsNode().size.width
        val three = width()
        val grid = compose.onNodeWithTag("gallery_grid")
        grid.performTouchInput { pinch(center - Offset(40f, 0f), center - Offset(260f, 0f), center + Offset(40f, 0f), center + Offset(260f, 0f), 400) }
        compose.waitForIdle()
        val two = width()
        assertTrue("$three → $two", two > three * 2)   // grand écart : deux crans, une seule colonne
        grid.performCustomAccessibilityActionWithLabel("Vignettes plus petites")
        compose.waitForIdle()
        grid.performCustomAccessibilityActionWithLabel("Vignettes plus petites")
        compose.waitForIdle()
        assertEquals(three, width())
        grid.performTouchInput { pinch(center - Offset(300f, 0f), center - Offset(20f, 0f), center + Offset(300f, 0f), center + Offset(20f, 0f), 400) }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/galerie_petites.png")
        assertTrue(width() < three * 0.7f)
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
        compose.onNodeWithContentDescription("Déclencher").performClick()                // en vidéo : arrête l'enregistrement
        compose.onNodeWithContentDescription("Aides").performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Fausses coul. : Marche").performClick()    // tuile bascule
        assertEquals(listOf("rec", "assists ${Assists()}"), rec.calls)
    }

    /** Réglages de l'appli (bloc 12.5) : niveau, géolocalisation, diagnostic avec le Bluetooth (Pro), mise à jour, à propos. */
    @Test
    fun reglagesAppli() {
        val rec = Recorder()
        val ui = connected(UiLevel.PRO).copy(diagnostic = dev.zremote.app.ui.DiagnosticUi(version = "0.17.0"))
        compose.setContent { ZRemoteTheme { Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) { Box(Modifier.verticalScroll(rememberScrollState())) { dev.zremote.app.ui.AppSettingsContent(ui, rec) } } } }
        compose.onNodeWithText("Niveau d'interface").assertExists()
        compose.onNodeWithText("Géolocalisation des photos").assertExists()
        compose.onNodeWithText("Mise à jour").performScrollTo().assertExists()
        compose.onNodeWithTag("about").performScrollTo().assertTextContains("ZRemote 0.17.0", substring = true)
        compose.onNodeWithTag("diag-ble").performScrollTo().performClick()
        compose.onNodeWithText("Rechercher les boîtiers Nikon").performScrollTo().assertExists()
        compose.onNodeWithText("Transfert automatique", substring = true).assertDoesNotExist()   // dans la galerie seulement (12.3)
    }

    /** Guide des menus : le bouton ouvre la page embarquée (hors ligne), l'autre sa version en ligne. */
    @Test
    fun guideDesMenus() {
        val rec = Recorder()
        val ui = connected(UiLevel.PRO)
        compose.setContent { ZRemoteTheme { Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) { Box(Modifier.verticalScroll(rememberScrollState())) { dev.zremote.app.ui.AppSettingsContent(ui, rec) } } } }
        compose.onNodeWithTag("guide-open").performScrollTo().performClick()
        compose.onNodeWithTag("guide-online").performScrollTo().performClick()
        assertEquals(listOf("url ${dev.zremote.app.GuideActivity.LOCAL_URL}", "url ${dev.zremote.app.GuideActivity.ONLINE_URL}"), rec.calls)
        compose.onNodeWithText("Fonctionne hors ligne", substring = true).assertExists()
    }

    /** Firmware du boîtier : version installée comparée à la dernière connue, bouton vers la page Nikon. */
    @Test
    fun firmwareDuBoitier() {
        val rec = Recorder()
        val ui = connected(UiLevel.PRO).copy(diagnostic = dev.zremote.app.ui.DiagnosticUi(camModel = "Z6_3", camFirmware = "V2.00"))
        compose.setContent { ZRemoteTheme { Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) { Box(Modifier.verticalScroll(rememberScrollState())) { dev.zremote.app.ui.AppSettingsContent(ui, rec) } } } }
        compose.onNodeWithTag("firmware-status").performScrollTo().assertTextContains("version 2.01 disponible", substring = true)
        compose.onNodeWithTag("firmware-update").performScrollTo().assertIsEnabled()
        compose.onNodeWithText("Le boîtier ne reçoit aucun fichier", substring = true).assertExists()
    }

    /** Recherche d'un réglage par comparaison : consignes de chaque étape sur le boîtier, avancement, candidats, confirmation. */
    @Test
    fun rechercheDeReglage() {
        val rec = Recorder()
        var d by mutableStateOf(dev.zremote.app.ui.DiagnosticUi())
        compose.setContent { ZRemoteTheme { Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) { Box(Modifier.verticalScroll(rememberScrollState())) {
            dev.zremote.app.ui.ProbeContent(d, rec, connected = true)
        } } } }
        compose.onNodeWithTag("finder-open").performScrollTo().performClick()
        assertEquals("finder open true", rec.calls.last())
        fun finder(f: dev.zremote.app.ui.FinderUi) { d = dev.zremote.app.ui.DiagnosticUi(probe = dev.zremote.app.ui.ProbeUi(finder = f)); compose.waitForIdle() }
        val step = dev.zremote.app.ui.FinderStep.entries
        finder(dev.zremote.app.ui.FinderUi())
        compose.onNodeWithText("Quel réglage cherchez-vous ?").assertExists()
        compose.onNodeWithTag("finder-prerelease").performScrollTo().performClick()
        assertEquals("finder pick prerelease", rec.calls.last())
        // 1 : préparation du boîtier, puis premier relevé
        finder(dev.zremote.app.ui.FinderUi(step = step[1], target = "prerelease"))
        compose.onNodeWithText("Étape 1 sur 3", substring = true).assertExists()
        compose.onNodeWithText("le mode de déclenchement C30", substring = true).assertExists()
        compose.onNodeWithText("dure environ une minute", substring = true).assertExists()
        compose.onNodeWithTag("finder-before").performScrollTo().performClick()
        assertEquals("finder before", rec.calls.last())
        finder(dev.zremote.app.ui.FinderUi(step = step[1], target = "prerelease", done = 650, total = 1300))
        compose.onNodeWithTag("finder-progress").assertTextContains("50", substring = true)
        // 2 : le changement à faire sur le boîtier
        finder(dev.zremote.app.ui.FinderUi(step = step[2], target = "prerelease"))
        compose.onNodeWithText("Étape 2 sur 3", substring = true).assertExists()
        compose.onNodeWithText("Activez le pré-déclenchement", substring = true).assertExists()
        compose.onNodeWithText("Changez UN seul réglage", substring = true).assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/recherche_reglage_changer.png")
        compose.onNodeWithTag("finder-after").performScrollTo().performClick()
        assertEquals("finder after", rec.calls.last())
        // 3 : candidats (modifiables d'abord), confirmation
        val c = listOf(
            dev.zremote.camera.SettingChange(0xD1AA, "Réglage D1AA", dev.zremote.camera.ChangeKind.CHANGED, "0", "1", true, "[0,1]"),
            dev.zremote.camera.SettingChange(0xD1B1, "Réglage D1B1", dev.zremote.camera.ChangeKind.APPEARED, null, "6", false, ""),
        )
        finder(dev.zremote.app.ui.FinderUi(step = step[4], target = "prerelease", changes = c, noisy = 2))
        compose.onNodeWithTag("finder-found").assertTextContains("2 différence", substring = true)
        compose.onNodeWithTag("finder-row-D1AA").assertExists()
        compose.onNodeWithText("0 → 1").assertExists()
        compose.onNodeWithText("2 réglage(s) qui bougent seuls", substring = true).assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/recherche_reglage_resultat.png")
        compose.onNodeWithTag("finder-confirm").performScrollTo().performClick()
        assertEquals("finder confirm", rec.calls.last())
        finder(dev.zremote.app.ui.FinderUi(step = step[2], target = "prerelease", round = 2))
        compose.onNodeWithText("Remettez le réglage comme avant", substring = true).assertExists()
        finder(dev.zremote.app.ui.FinderUi(step = step[4], target = "prerelease", round = 2, changes = c, confirmed = c.take(1)))
        compose.onNodeWithTag("finder-confirmed").assertExists()
        compose.onNodeWithTag("finder-row-D1B1").assertDoesNotExist()
        finder(dev.zremote.app.ui.FinderUi(step = step[4], target = "prerelease"))
        compose.onNodeWithTag("finder-none").assertExists()
        compose.onNodeWithTag("finder-again").performScrollTo().performClick()
        assertEquals("finder restart", rec.calls.last())
    }

    /** Loupe de mise au point (maquette loupe-mise-au-point) : cran, mini-carte, bague ; loupe du téléphone si le boîtier refuse. */
    @Test
    fun loupeDeMiseAuPoint() {
        val rec = Recorder()
        var ui by mutableStateOf(connected(UiLevel.ADVANCED).copy(loupe = dev.zremote.app.ui.LoupeUi(6L),
            space = dev.zremote.camera.LvSpace(6000, 4000, 1500, 1000, 3000, 2000)))
        compose.setContent { ZRemoteTheme { CameraScreen(ui, rec) } }
        compose.onNodeWithTag("loupe-level", useUnmergedTree = true).assertTextContains("100", substring = true)
        compose.onNodeWithTag("loupe-ring").assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/loupe_boitier.png")
        // La bague glissée vers la droite avance vers le lointain
        compose.onNodeWithTag("loupe-ring").performTouchInput { swipeRight() }
        assertTrue("bague : pas vers le lointain ${rec.calls}", rec.calls.any { it.startsWith("loupe mf ") && it.removePrefix("loupe mf ").toInt() > 0 })
        compose.onNodeWithTag("loupe-level", useUnmergedTree = true).performClick()
        assertTrue(rec.calls.toString(), "loupe zoom 1" in rec.calls)
        compose.onNodeWithTag("loupe-map").performClick()
        assertEquals("loupe close", rec.calls.last())
        // Loupe du téléphone : signalée
        ui = ui.copy(loupe = dev.zremote.app.ui.LoupeUi(6L, phone = true, cx = 0.6f, cy = 0.4f))
        compose.waitForIdle()
        compose.onNodeWithTag("loupe-level", useUnmergedTree = true).assertTextContains("téléphone", substring = true)
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/loupe_telephone.png")
        // Fermée : ni bague ni mini-carte
        ui = ui.copy(loupe = null)
        compose.waitForIdle()
        compose.onNodeWithTag("loupe-ring").assertDoesNotExist()
        compose.onNodeWithTag("loupe-map").assertDoesNotExist()
    }

    /** Essai du boîtier (maquette sonde-boitier) : choix (photos confirmées d'abord), avancement avec arrêt, résultats par groupe. */
    @Test
    fun essaiDuBoitier() {
        val rec = Recorder()
        var d by mutableStateOf(dev.zremote.app.ui.DiagnosticUi())
        compose.setContent { ZRemoteTheme { Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) { Box(Modifier.verticalScroll(rememberScrollState())) {
            dev.zremote.app.ui.ProbeContent(d, rec, connected = true)
        } } } }
        compose.onNodeWithText("Lecture des réglages").assertExists()
        compose.onNodeWithTag("probe-photos").performScrollTo().performClick()
        compose.onNodeWithText("Posez le boîtier", substring = true).assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/essai_boitier_choix.png")
        compose.onNodeWithTag("probe-start").performScrollTo().performClick()
        compose.onNodeWithText("Prendre les vues").performClick()                     // vues de test : confirmées d'abord
        assertEquals(listOf("probe true true true"), rec.calls)
        // En cours : phase, barre, journal, réglages touchés, arrêt
        d = dev.zremote.app.ui.DiagnosticUi(probe = dev.zremote.app.ui.ProbeUi(
            phases = dev.zremote.camera.ProbePhase.entries, running = true,
            progress = dev.zremote.camera.ProbeProgress(dev.zremote.camera.ProbePhase.WRITES, 4, 6, touched = 4, restored = 4),
            log = listOf("Mode P/S/A/M : A → S relu, rétabli", "Déclenchement : S → CL relu, rétabli")))
        compose.waitForIdle()
        compose.onNodeWithText("Écritures réversibles · 4 / 6").assertExists()
        compose.onNodeWithText("Réglages touchés : 4 · rétablis : 4").assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/essai_boitier_en_cours.png")
        compose.onNodeWithTag("probe-stop").performScrollTo().performClick()
        assertEquals("probe stop", rec.calls.last())
        // Résultats : décompte, réglages rétablis, vues effacées, groupes
        val items = listOf(
            dev.zremote.camera.ProbeItem("mode", dev.zremote.camera.Verdict.NO, "écriture refusée : molette du boîtier", "L'appli demandera de tourner la molette."),
            dev.zremote.camera.ProbeItem("priority", dev.zremote.camera.Verdict.YES, "prise et rendue · réglages verrouillés quand le boîtier l'a"),
            dev.zremote.camera.ProbeItem("burst_l", dev.zremote.camera.Verdict.YES, "vues : 3 en 1000 ms (fichiers : 6)", count = 3),
            dev.zremote.camera.ProbeItem("focus_shift", dev.zremote.camera.Verdict.UNKNOWN, "aucune commande connue"),
            dev.zremote.camera.ProbeItem("storage", dev.zremote.camera.Verdict.YES, "SD : 32.0 Go libres sur 64.0"),
        )
        val wifi = dev.zremote.camera.ProbeRecord("Z6_3", "3001234", "1.10", "WIFI", 1_765_200_000_000, items,
            mapOf(0xD0C0 to "= 0 [0,1] rw"), 1313, restored = listOf("Mode", "Déclenchement"), shots = 12)
        d = dev.zremote.app.ui.DiagnosticUi(probe = dev.zremote.app.ui.ProbeUi(results = mapOf("WIFI" to wifi), link = "WIFI"))
        compose.waitForIdle()
        compose.onNodeWithText("Réglages rétablis : 2 sur 2.").assertExists()
        compose.onNodeWithText("Vues de test : 12, toutes effacées de la carte.").assertExists()
        compose.onNodeWithTag("probe-saved").assertTextContains("enregistré sur le téléphone", substring = true)
        compose.onNodeWithText("USB · pas encore essayé", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("Pilotage").assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/essai_boitier_resultats.png")
        compose.onNodeWithText("Partager le rapport").performScrollTo().performClick()
        compose.onNodeWithText("Refaire l’essai").performScrollTo().performClick()
        assertEquals(listOf("share", "probe choose true"), rec.calls.takeLast(2))
        // Wi-Fi et USB : onglet Différences d'abord, rafale H différente, réglage trouvé en USB seulement
        val usb = wifi.copy(link = "USB", items = items.map { if (it.key == "burst_l") it.copy(count = 5, detail = "vues : 5 en 900 ms") else it },
            found = wifi.found + (0x1D025 to "= 0 [0,1,2] rw"))
        d = dev.zremote.app.ui.DiagnosticUi(probe = dev.zremote.app.ui.ProbeUi(results = mapOf("WIFI" to wifi, "USB" to usb), link = "USB"))
        compose.waitForIdle()
        compose.onNodeWithText("Différences : 1 sur 5").assertExists()
        compose.onNodeWithText("Seulement en USB : 1D025").performScrollTo().assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/essai_boitier_wifi_usb.png")
    }

    /** Essai proposé à la connexion (sonde-memoire) : « Tester » confirmé lance l'essai complet ; plus tard ; ne plus proposer. */
    @Test
    fun essaiProposeALaConnexion() {
        val rec = Recorder()
        var tested = 0
        compose.setContent { ZRemoteTheme { Box(Modifier.fillMaxSize()) {
            dev.zremote.app.ui.ProbeOfferCard(dev.zremote.camera.ProbeOffer(dev.zremote.camera.ProbeOfferKind.OTHER_LINK, "Z6_3", "USB", "1.10", otherLink = "WIFI"),
                onTest = { tested++ }, onLater = rec::probeLater, onNever = rec::probeNever, modifier = Modifier.align(androidx.compose.ui.Alignment.BottomCenter))
        } } }
        compose.onNodeWithText("Z6_3 essayé en Wi-Fi, pas encore en USB").assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/essai_propose.png")
        compose.onNodeWithText("Tester en USB").performClick()
        compose.onNodeWithText("Lancer l’essai").performClick()                     // vues de test : une confirmation
        assertEquals(1, tested)
        compose.onNodeWithText("Plus tard").performClick()
        compose.onNodeWithText("Ne plus proposer pour ce boîtier").performClick()
        assertEquals(listOf("probe later", "probe never"), rec.calls)
    }

    /** Essais mis à jour depuis le dernier essai de ce boîtier : toute la batterie reproposée, nouveautés nommées. */
    @Test
    fun essaiReproposeApresMiseAJourDesEssais() {
        val rec = Recorder()
        var tested = 0
        compose.setContent { ZRemoteTheme { Box(Modifier.fillMaxSize()) {
            dev.zremote.app.ui.ProbeOfferCard(dev.zremote.camera.ProbeOffer(dev.zremote.camera.ProbeOfferKind.UPDATED, "Z6_3", "WIFI", "1.10", oldVersion = 1),
                onTest = { tested++ }, onLater = rec::probeLater, onNever = rec::probeNever, modifier = Modifier.align(androidx.compose.ui.Alignment.BottomCenter))
        } } }
        compose.onNodeWithText("Nouveaux essais du boîtier dans l’appli").assertExists()
        compose.onNodeWithText("Ajoutés :", substring = true).assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/essai_mis_a_jour.png")
        compose.onNodeWithText("Ne plus proposer pour ce boîtier").assertExists()          // jusqu'à la version suivante
        compose.onNodeWithText("Refaire l’essai").performClick()                    // le bouton, pas le texte de la carte
        compose.onNodeWithText("Lancer l’essai").performClick()
        assertEquals(1, tested)
    }

    /** Plusieurs boîtiers (bloc 11.4) : recherche lancée d'office, boîtier trouvé ajouté d'un toucher, écart mesuré affiché. */
    @Test
    fun plusieursBoitiers() {
        val rec = Recorder()
        val ui = connected(UiLevel.PRO).copy(extras = listOf(ExtraCameraUi("192.168.1.42", "Z8", true)),
            foundCameras = listOf(dev.zremote.app.ui.FoundCameraUi("Z7II_3012345", "192.168.1.50")), groupSkewMs = 3.2)
        compose.setContent { ZRemoteTheme { Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) { ToolsContent(ui, rec) {} } } }
        compose.onNodeWithText("Z7II_3012345").performScrollTo().assertExists()
        compose.onNodeWithTag("found-camera").performScrollTo()
        compose.onAllNodesWithText("Ajouter")[0].performScrollTo().performClick()
        compose.onNodeWithText("Dernier déclenchement : écart mesuré 3.2 ms", substring = true).performScrollTo().assertExists()
        assertEquals(listOf("add 192.168.1.50"), rec.calls)
    }

    /** Boîtiers pas encore cherchés : la recherche part d'elle-même à l'ouverture des outils Pro. */
    @Test
    fun rechercheBoitiersDOffice() {
        val rec = Recorder()
        compose.setContent { ZRemoteTheme { ToolsContent(connected(UiLevel.PRO).copy(foundCameras = null), rec) {} } }
        compose.waitForIdle()
        assertTrue(rec.calls.toString(), "discover" in rec.calls)
    }

    /** Restauration : aperçu des réglages qui diffèrent (actuel → sauvegardé), puis « Restaurer » (bloc 11.6). */
    @Test
    fun apercuRestauration() {
        val rec = Recorder()
        val diffs = listOf(RestoreDiff(0x5005, "Balance des blancs", "Soleil", "Nuageux"), RestoreDiff(0x5007, "Ouverture", "f/2.8", "f/8"))
        val ui = connected(UiLevel.PRO).copy(restorePreview = RestorePreviewUi("Z6_3", diffs))
        compose.setContent { ZRemoteTheme { Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) { ToolsContent(ui, rec) {} } } }
        compose.onNodeWithText("Restaurer la sauvegarde du Z6_3 ?").assertExists()
        compose.onNodeWithText("2 réglages diffèrent (actuel → sauvegardé) :").assertExists()
        compose.onNodeWithText("Balance des blancs : Soleil → Nuageux").assertExists()
        compose.onNodeWithText("Ouverture : f/2.8 → f/8").assertExists()
        compose.onAllNodesWithText("Restaurer")[1].performClick() // bouton de la fenêtre, après celui de la section
        assertEquals(listOf("restore ok"), rec.calls)
    }

    @Test
    fun outilsPro() {
        val rec = Recorder()
        val ui = connected(UiLevel.PRO).copy(extras = listOf(ExtraCameraUi("192.168.1.42", "Z8", true)))
        compose.setContent { ZRemoteTheme { Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) { ToolsContent(ui, rec) {} } } }
        compose.onNodeWithText("Définir A et B").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Vers l'infini").performScrollTo().performClick()
        compose.onNodeWithText("Lancer l'empilement").performScrollTo().performClick()
        compose.onNodeWithText("Séance").performScrollTo().performTextReplacement("Catalogue")
        compose.onNodeWithContentDescription("FTP").performScrollTo().performClick()
        compose.onNodeWithText("Serveur").performScrollTo().performTextReplacement("nas.local")
        compose.onNodeWithText("Mot de passe").performScrollTo().performTextReplacement("s3cret")
        compose.onNodeWithText("Ouvrir la séance").performScrollTo().performClick()
        compose.onNodeWithText("Déclencher les 2 boîtiers").performScrollTo().performClick()
        assertEquals("stack range 0 300", rec.calls[0])
        assertEquals("stack ${FocusStackPlan(20, 150, settleMs = 300)}", rec.calls[1])
        assertEquals("studio Catalogue FTP nas.local s3cret", rec.calls[2])
        assertEquals("all", rec.calls[3])
        // Plus de scénarios ; Bluetooth, diagnostic et niveau d'interface sont dans les réglages de l'appli (bloc 12.5)
        compose.onNodeWithText("Séquenceur").assertDoesNotExist()
        compose.onNodeWithText("Rechercher les boîtiers Nikon").assertDoesNotExist()
        compose.onNodeWithTag("diag-ble").assertDoesNotExist()
        compose.onNodeWithText("Niveau d'interface").assertDoesNotExist()
        compose.onNodeWithText("Priorité des commandes").assertDoesNotExist()   // automatique (bloc 12.1)
        compose.onNodeWithText("Empilement de mises au point", substring = true).performScrollTo()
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
        compose.onNodeWithContentDescription("Exposure").assertExists()             // pages du menu rapide
        compose.onNodeWithContentDescription("Display: standard").assertExists()
        compose.onNodeWithContentDescription("Ready settings").performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Landscape").assertExists()            // scène traduite par le cœur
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
     * Plein écran, téléphone en portrait : l'image en haut ; dessous, la lecture de l'exposition, sa réglette, et le menu
     * rapide installé à demeure dans la zone noire. DISP : image seule, standard, complet. Outils : page entière.
     */
    @Test
    fun pleinEcran() {
        val rec = Recorder()
        compose.setContent { ZRemoteTheme { CameraScreen(connected(UiLevel.ADVANCED), rec) } }
        compose.onNodeWithTag("ruler").assertDoesNotExist()                              // aucune réglette ouverte
        compose.onNodeWithContentDescription("Réglages rapides").assertDoesNotExist()    // menu à demeure : pas de bouton i
        compose.onNodeWithTag("menu").assertIsDisplayed()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/plein_ecran.png")
        compose.onNodeWithContentDescription("Ouverture : f/4").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("ruler").assertIsDisplayed().performCustomAccessibilityActionWithLabel("Cran suivant")
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/plein_ecran_reglette.png")
        compose.onNodeWithContentDescription("Mise au point").performClick()             // page du menu
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Zone AF : Point unique").performClick()
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/plein_ecran_zone_af.png")
        compose.onNodeWithContentDescription("Suivi 3D").performClick()
        // DISP : complet, puis image seule (tout s'efface sauf le déclencheur), puis retour au standard
        compose.onNodeWithContentDescription("Affichage : standard").performClick()
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/plein_ecran_complet.png")
        compose.onNodeWithContentDescription("Affichage : complet, grille et histogramme").performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Vitesse : 1/125").assertDoesNotExist()
        compose.onNodeWithTag("menu").assertDoesNotExist()
        compose.onNodeWithContentDescription("Déclencher").assertIsDisplayed()           // toujours au même endroit
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/plein_ecran_image_seule.png")
        compose.onNodeWithContentDescription("Affichage : image seule").performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Exposition").performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Outils").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("tools").assertIsDisplayed()
        compose.onNodeWithText("Retardateur · 10 s", substring = true).assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/plein_ecran_outils.png")
        // Réglages de l'appli : page à part (bloc 12.5), retour aux outils
        compose.onNodeWithContentDescription("Réglages de l'appli").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("app-settings").assertIsDisplayed()
        compose.onNodeWithText("Niveau d'interface").assertExists()
        compose.onNodeWithContentDescription("Retour").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("tools").assertIsDisplayed()
        compose.onNodeWithContentDescription("Fermer").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("tools").assertDoesNotExist()
        assertEquals(listOf("step 0x5007 1", "area TRACKING_3D"), rec.calls)
    }

    /** Réglette : glisser fait défiler les valeurs, l'envoi part au lâcher ; retoucher la valeur la referme. */
    @Test
    fun pleinEcranReglette() {
        val rec = Recorder()
        compose.setContent { ZRemoteTheme { CameraScreen(connected(UiLevel.ADVANCED), rec) } }
        compose.onNodeWithContentDescription("Ouverture : f/4").performClick()
        compose.waitForIdle()
        val ruler = compose.onNodeWithTag("ruler")
        ruler.performTouchInput { down(Offset(width - 20f, height / 2f)); repeat(8) { moveBy(Offset(-40f, 0f)) }; up() }
        compose.waitForIdle()
        assertEquals(1, rec.calls.size)
        assertTrue(rec.calls.single(), rec.calls.single().startsWith("set 0x5007 "))    // ouverture, plusieurs crans d'un coup
        compose.onAllNodesWithContentDescription("Ouverture : f/4").onFirst().performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("ruler").assertDoesNotExist()
    }

    /** Menu rapide : second toucher = valeur suivante ; choix illustrés ; bascules ; le déclenchement choisi arme le déclencheur. */
    @Test
    fun pleinEcranMenu() {
        val rec = Recorder()
        compose.setContent { ZRemoteTheme { CameraScreen(connected(UiLevel.ADVANCED), rec) } }
        compose.onNodeWithContentDescription("Mode AF : AF-S").performClick()            // premier toucher : les choix
        compose.waitForIdle()
        compose.onNodeWithContentDescription("AF-C").assertIsDisplayed()
        assertTrue(rec.calls.isEmpty())
        compose.onNodeWithContentDescription("Mode AF : AF-S").performClick()            // second toucher : valeur suivante
        compose.onNodeWithContentDescription("Réglages prêts").performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Portrait").performClick()
        compose.onNodeWithContentDescription("Aides").performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Zébras : Arrêt").performClick()
        compose.onNodeWithContentDescription("Exposition").performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Déclenchement : Vue par vue").performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Rafale").performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Déclencher").performClick()
        compose.onNodeWithContentDescription("Retardateur 10 s").performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Déclenchement : Retardateur 10 s").assertIsDisplayed()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/plein_ecran_menu.png")
        compose.onNodeWithContentDescription("Déclencher").performClick()
        assertEquals(listOf("servo CONTINUOUS", "scene portrait", "assists ${Assists(zebra = true)}", "burst", "timer 10"), rec.calls)
    }

    /**
     * Réglages du boîtier en tuiles : seuls ceux qu'il annonce ; un choix part en réglage de propriété ; la grille est un
     * réglage de l'application, retenu d'une séance à l'autre.
     */
    @Test
    fun menuReglagesDuBoitier() {
        val rec = Recorder()
        compose.setContent { ZRemoteTheme { CameraScreen(connected(UiLevel.ADVANCED), rec) } }
        compose.onNodeWithContentDescription("Flash", substring = true).assertDoesNotExist()     // le boîtier ne l'annonce pas
        compose.onNodeWithContentDescription("Exposition").performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Mesure : Matricielle").performClick()
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/menu_exposition.png")
        compose.onNodeWithContentDescription("Spot").performClick()
        compose.onNodeWithContentDescription("Image").performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Qualité : RAW").performClick()
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/menu_image.png")
        compose.onNodeWithContentDescription("RAW + JPEG fin").performClick()
        compose.onNodeWithContentDescription("Mise au point").performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Priorité AF-C", substring = true).assertDoesNotExist()   // réglage fin : niveau Pro
        compose.onNodeWithContentDescription("Aides").performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Grille : Arrêt").performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Diagonales").performClick()
        assertEquals(listOf("set 0x500B 4", "set 0x5004 12", "handling DIAGONALS FOCUS null"), rec.calls)
    }

    /**
     * Troisième niveau : ISO auto en marche, sa plage (de la sensibilité réglée au plafond, deux bornes sur une même
     * échelle) et sa vitesse minimale ; balance « K », sa température. Rien de tout cela tant que le réglage est à l'arrêt.
     */
    @Test
    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    fun menuTroisiemeNiveau() {
        val rec = Recorder()
        fun with(vararg pairs: Pair<Int, Long>) = props.toMutableMap().apply { pairs.forEach { (c, v) -> put(c, getValue(c).copy(current = PtpValue.Num(v))) } }
        var ui by mutableStateOf(connected(UiLevel.ADVANCED))
        compose.setContent { ZRemoteTheme { CameraScreen(ui, rec) } }
        compose.onNodeWithContentDescription("Exposition").performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("ISO auto : Arrêt").performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Plage ISO", substring = true).assertDoesNotExist()   // à l'arrêt : rien à préciser
        ui = connected(UiLevel.ADVANCED).copy(properties = with(NikonProp.ISO_AUTO to 1, Prop.WHITE_BALANCE to 0x8012))
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Plage ISO : 100 – 6400").assertIsDisplayed()
        val range = compose.onNodeWithContentDescription("Plage ISO : ", substring = true)
        compose.onNodeWithContentDescription("Vitesse minimale : 1/60").assertIsDisplayed()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/menu_iso_auto.png")
        range.performCustomAccessibilityActionWithLabel("Minimum : cran suivant")             // 100 → 200
        range.performCustomAccessibilityActionWithLabel("Maximum : cran précédent")           // 6400 → 5000
        compose.onNodeWithTag("scale_isoRange", useUnmergedTree = true).performTouchInput { down(centerRight - Offset(4f, 0f)); up() }  // borne la plus proche : le plafond
        range.assertContentDescriptionEquals("Plage ISO : 200 – 102400")                       // l'aperçu suit le doigt
        compose.onNodeWithContentDescription("Vitesse minimale : 1/60").performCustomAccessibilityActionWithLabel("Vitesse minimale : cran suivant")
        compose.onNodeWithContentDescription("Image").performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Balance des blancs", substring = true).performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Température : 5000 K").assertIsDisplayed()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/menu_wb_kelvin.png")
        assertEquals(listOf("set 0x500F 200", "set 0xD183 15", "set 0xD183 26", "set 0xD164 19"), rec.calls)
    }

    /** Niveau Pro : réglages fins de l'autofocus ; toucher « MAP + photo » : un toucher fait le point puis déclenche. */
    @Test
    fun menuProEtToucherPhoto() {
        val rec = Recorder()
        val ui = connected(UiLevel.PRO).copy(handling = Handling(grid = GridKind.FOUR, touch = TouchMode.FOCUS_SHOT, voice = VoiceMode.OFF))
        compose.setContent { ZRemoteTheme { CameraScreen(ui, rec) } }
        compose.onNodeWithContentDescription("Mise au point").performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Priorité AF-C : Déclenchement").assertExists()
        compose.onNodeWithContentDescription("Lock-on : 3 normal").performClick()
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/menu_pro_mise_au_point.png")
        compose.onNodeWithContentDescription("Visée", substring = true).performTouchInput { click(Offset(width * 0.5f, height * 0.5f)) }
        assertEquals(listOf("focus+photo 0.50 0.50"), rec.calls)
    }

    /** Visée : appui bref = mise au point ; appui long ou glissement = rien. */
    @Test
    fun pleinEcranToucherStrict() {
        val rec = Recorder()
        compose.setContent { ZRemoteTheme { CameraScreen(connected(UiLevel.ADVANCED), rec) } }
        val image = compose.onNodeWithContentDescription("Visée", substring = true)
        image.performTouchInput { swipeRight(startX = left + 20f, endX = right - 20f, durationMillis = 250) }
        image.performTouchInput { longClick() }
        compose.waitForIdle()
        assertTrue(rec.calls.isEmpty())
        image.performClick()
        assertEquals(1, rec.calls.size)
        assertTrue(rec.calls[0], rec.calls[0].startsWith("focus "))
    }

    /** Déclencheur : appui bref, mi-course puis relâcher ; un doigt qui quitte le bouton ne déclenche rien. */
    @Test
    fun pleinEcranDeclencheur() {
        val rec = Recorder()
        compose.setContent { ZRemoteTheme { CameraScreen(connected(UiLevel.ADVANCED), rec) } }
        val shutter = compose.onNodeWithContentDescription("Déclencher")
        shutter.performClick()
        shutter.performTouchInput { longClick(durationMillis = 900) }
        shutter.performTouchInput { swipeUp(startY = centerY, endY = centerY - 300f, durationMillis = 150) }
        shutter.performTouchInput { swipeLeft(startX = centerX, endX = centerX - 300f, durationMillis = 150) }
        compose.waitForIdle()
        assertEquals(listOf("capture", "af-on", "capture sans af"), rec.calls)
    }

    /** Rafale en cours : le déclencheur devient « Arrêter », la pastille de séquence s'affiche. */
    @Test
    fun pleinEcranRafale() {
        val rec = Recorder()
        val ui = connected(UiLevel.PRO).copy(sequence = SequenceStatus.Running("Rafale", "Vues : 12", 12))
        compose.setContent { ZRemoteTheme { CameraScreen(ui, rec) } }
        compose.onNodeWithText("Rafale · Vues : 12").assertIsDisplayed()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/plein_ecran_rafale.png")
        compose.onNodeWithContentDescription("Arrêter la séquence").performClick()
        assertEquals(listOf("cancel"), rec.calls)
    }

    /** Visée avec le look Toy cam : l'image rendue au look, l'original gardé pour l'avant · après. */
    private fun withToyCam(level: UiLevel = UiLevel.ADVANCED): dev.zremote.app.ui.CameraUi {
        val toy = dev.zremote.camera.Looks.builtIn("toy")!!.params
        return connected(level).copy(frame = LookImaging.render(frameBitmap(), toy, 1f).asImageBitmap(), original = frame(),
            looks = dev.zremote.app.ui.LookState(current = "toy"))
    }

    /** Looks : panneau (carrousel, intensité), avant · après sur la visée, recette avec les fuites, miroirs et tirage. */
    @Test
    fun looksPanneauRideauRecette() {
        val rec = Recorder()
        compose.setContent { ZRemoteTheme { CameraScreen(withToyCam(), rec) } }
        compose.onNodeWithContentDescription("Looks").performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Croisé").performClick()
        compose.onNodeWithText("Avant · après").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("curtain").assertExists()
        compose.onNodeWithText("ORIGINAL").assertExists()
        Thread.sleep(400); compose.waitForIdle()   // vignettes calculées hors du fil principal
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/looks_panneau.png")
        compose.onNodeWithText("Recette").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("recipe").assertExists()
        compose.onNodeWithContentDescription("Rayures").performScrollTo().performClick()
        compose.onNodeWithText("↔ Miroir horizontal").performScrollTo().performClick()
        compose.onNodeWithText("⚄ Aléatoire").performScrollTo().performClick()
        Thread.sleep(400); compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/looks_recette.png")
        assertEquals(listOf("look cross", "edit leak 2 false false", "edit leak 0 true false", "edit leak 0 false true"), rec.calls)
    }

    /** Déclencheur sur visages : attendre sourire et/ou yeux ouverts, de tous ou d'un seul ; geste et compte à rebours. */
    @Test
    fun declencheurVisageEtGeste() {
        val rec = Recorder()
        val click = androidx.compose.ui.semantics.SemanticsActions.OnClick
        // Les séquences (dont le déclencheur auto) se règlent dans la page Outils
        compose.setContent { ZRemoteTheme { Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) { ToolsContent(connected(UiLevel.ADVANCED), rec) {} } } }
        compose.onNodeWithContentDescription("Geste").performSemanticsAction(click)
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Geste : Main levée").assertExists()
        compose.onNodeWithContentDescription("Compte à rebours : 3 s").assertExists()
        compose.onNodeWithContentDescription("Visage").performSemanticsAction(click)
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Geste : Main levée").assertDoesNotExist()
        compose.onNodeWithContentDescription("Visages : Tous").assertExists()
        compose.onNodeWithContentDescription("Attendre : Les deux").performScrollTo()
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/declencheur_visage.png")
        compose.onNodeWithText("Surveiller").performScrollTo().performClick()
        assertEquals(listOf("auto FACE 3 true true true HAND_UP 3000"), rec.calls)
    }

    /** Déclencheur sur mouvement : vues par détection, aide d'office, « Essayer » à côté de « Surveiller » (bloc 7). */
    @Test
    fun declencheurMouvementEssai() {
        val rec = Recorder()
        compose.setContent { ZRemoteTheme { Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) { ToolsContent(connected(UiLevel.ADVANCED), rec) {} } } }
        compose.onNodeWithContentDescription("Vues par détection : 1").performScrollTo().assertExists()
        compose.onNodeWithContentDescription("Sensibilité : 3").assertDoesNotExist()
        compose.onNodeWithText("alimentez le boîtier", substring = true).assertExists()
        compose.onNodeWithText("Essayer").performScrollTo().performClick()
        compose.onNodeWithText("Surveiller").performScrollTo().performClick()
        assertEquals(listOf("auto MOTION 1 test", "auto MOTION 1"), rec.calls)
        // Éclair de nuit : poses de 2 s enchaînées, sans essai ni vues par détection
        compose.onNodeWithContentDescription("Éclair").performScrollTo().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Nuit : poses de : Non").performScrollTo().assertExists()
        // Deux crans : 1 s, puis 2 s (actions d'accessibilité de l'échelle)
        fun next(desc: String) {
            val node = compose.onNodeWithContentDescription(desc).fetchSemanticsNode()
            compose.runOnIdle { node.config[androidx.compose.ui.semantics.SemanticsActions.CustomActions].first { it.label.endsWith("cran suivant") }.action() }
            compose.waitForIdle()
        }
        next("Nuit : poses de : Non")
        next("Nuit : poses de : 1 s")
        compose.onNodeWithContentDescription("Nuit : poses de : 2 s").assertExists()
        compose.onNodeWithText("Essayer").assertDoesNotExist()
        compose.onNodeWithContentDescription("Vues par détection : 1").assertDoesNotExist()
        compose.onNodeWithText("marquées", substring = true).assertExists()
        compose.onNodeWithText("Surveiller").performScrollTo().performClick()
        assertEquals("auto LIGHTNING 1 night 2", rec.calls.last())
    }

    /** Essai du déclencheur sur la visée : zone dessinée au doigt, jauge et seuil, « Lancer » (bloc 7.1 à 7.3). */
    @Test
    fun declencheurZoneEtJauge() {
        val rec = Recorder()
        val ui = connected(UiLevel.ADVANCED).copy(frame = frame(),
            auto = dev.zremote.app.ui.AutoUi(dev.zremote.camera.TriggerKind.MOTION, level = 62, threshold = 50,
                zone = dev.zremote.camera.TriggerZone(0.1f, 0.2f, 0.6f, 0.8f), test = true, hits = 0))
        compose.setContent { ZRemoteTheme { CameraScreen(ui, rec) } }
        compose.onNodeWithText("Essai : détections montrées, sans photo").assertExists()
        compose.onNodeWithContentDescription("Niveau 62, seuil 50").assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/declencheur_zone.png")
        compose.onNodeWithTag("auto-zone").performTouchInput { swipe(Offset(width * 0.5f, height * 0.35f), Offset(width * 0.9f, height * 0.55f), 300) }
        compose.waitForIdle()
        compose.onNodeWithTag("auto-gauge").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.SetProgress) { it(70f) }
        compose.onNodeWithTag("auto-go-live").performClick()
        assertEquals(listOf("auto zone false", "auto threshold 70", "auto live"), rec.calls)
    }

    /** Pinceau lumineux, autre lampe : distance conseillée (focale, taille de la figure), fond trop clair et réglage proposé (bloc 8). */
    @Test
    fun pinceauLumineuxPlacementEtAmbiance() {
        val rec = Recorder()
        val heart = dev.zremote.camera.LightDrawing.preset(dev.zremote.camera.LpPreset.HEART, 640f / 426)
        val ui = connected(UiLevel.ADVANCED).copy(frame = frame(), lightPaint = dev.zremote.app.ui.LightPaintUi(brush = dev.zremote.app.ui.LpBrush(on = false),
            drawing = heart, frame = frame(), iso = 100, fNumber = 8.0, focal35 = 24.0, lv = dev.zremote.app.ui.LpLv(60.0, 1 / 60.0, 400.0, 4.0)))
        compose.setContent { ZRemoteTheme { CameraScreen(ui, rec) } }
        compose.onNodeWithTag("lp-place").performScrollTo().assertTextContains("Placez-vous à environ", substring = true)
        compose.onNodeWithContentDescription("3 m").performScrollTo().performClick()
        compose.onNodeWithTag("lp-ambient").performScrollTo().assertTextContains("Fond trop clair", substring = true)
        compose.onNodeWithText("Régler ISO 100, f/16").performScrollTo().performClick()
        assertEquals(listOf("lp scene 3.0", "lp exposure 100 16.0"), rec.calls)
    }

    /** Réglages prêts (bloc 10.5–10.6) : scènes puis préréglages dès le mode Simple, enregistrement ; pastille sur la visée. */
    @Test
    fun reglagesPrets() {
        val rec = Recorder()
        val preset = dev.zremote.camera.Preset("Concert", listOf(dev.zremote.camera.PresetValue(dev.zremote.ptp.Prop.F_NUMBER, 280)))
        val ui = connected(UiLevel.SIMPLE).copy(presets = listOf(preset))
        compose.setContent { ZRemoteTheme { Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) { ToolsContent(ui, rec) {} } } }
        compose.onNodeWithContentDescription("Portrait").performScrollTo().performClick()
        compose.onNodeWithText("Concert").performScrollTo().assertExists()
        compose.onAllNodesWithText("Appliquer")[0].performScrollTo().performClick()
        compose.onNodeWithText("Nom").performScrollTo().performTextReplacement("Soirée")
        compose.onNodeWithText("Enregistrer l'état actuel").performScrollTo().performClick()
        assertEquals(listOf("scene portrait", "preset Concert", "save Soirée"), rec.calls)
    }

    @Test
    fun pastilleReglagePret() {
        compose.setContent { ZRemoteTheme { CameraScreen(connected(UiLevel.SIMPLE).copy(frame = frame(), readyBadge = "Sport"), Recorder()) } }
        compose.onNodeWithTag("ready-badge").assertExists()
        compose.onNodeWithText("Sport").assertExists()
    }

    /** Empilement par points A et B : A posé, mise au point avancée par les boutons (pas comptés, butée), B lance. */
    @Test
    fun empilementPointsAEtB() {
        val rec = Recorder()
        var r by mutableStateOf(dev.zremote.app.ui.StackRangeUi())
        compose.setContent { ZRemoteTheme { CameraScreen(connected(UiLevel.ADVANCED).copy(frame = frame(), stackRange = r), rec) } }
        compose.onNodeWithTag("stack-range-hint").assertTextContains("touchez sur la visée", substring = true)
        compose.onNodeWithTag("stack-range-a").performClick()
        r = r.copy(atB = true)
        compose.onNodeWithTag("stack-range-go").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Vers l'infini 100").performClick()
        compose.onNodeWithContentDescription("Vers le proche 10").performClick()
        r = r.copy(steps = 230, limit = true)
        compose.onNodeWithTag("stack-range-steps").assertTextContains("230 pas depuis A · butée atteinte")
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/empilement_a_b.png")
        compose.onNodeWithTag("stack-range-go").assertIsEnabled().performClick()
        assertEquals(listOf("stack A", "stack move 100", "stack move -10", "stack go"), rec.calls)
    }

    /** Pinceau lumineux : calage par la visée (torche repérée loin du départ, puis dessus), vue test expliquée puis lancée. */
    @Test
    fun pinceauLumineuxCalageEtVueTest() {
        val rec = Recorder()
        val heart = dev.zremote.camera.LightDrawing.preset(dev.zremote.camera.LpPreset.HEART, 640f / 426)
        val base = dev.zremote.app.ui.LightPaintUi(brush = dev.zremote.app.ui.LpBrush(on = false), drawing = heart, frame = frame(), focal35 = 24.0)
        var lp by mutableStateOf(base)
        compose.setContent { ZRemoteTheme { CameraScreen(connected(UiLevel.ADVANCED).copy(frame = frame(), lightPaint = lp), rec) } }
        compose.onNodeWithTag("lp-calibrate").performScrollTo().performClick()
        compose.onNodeWithTag("lp-test").performScrollTo().performClick()
        compose.onNodeWithTag("lp-test-explain").assertTextContains("Une pose de 4 s", substring = true)
        compose.onNodeWithText("Lancer la vue test").performClick()
        assertEquals(listOf("lp placing true", "lp test"), rec.calls)
        // Calage : torche vue ailleurs, puis au départ de la figure
        val start = heart.strokes.first().first()
        lp = base.copy(placing = true, spot = 0.9f to 0.9f)
        compose.onNodeWithTag("lp-placing-note").assertTextContains("Suivez les pointillés", substring = true)
        lp = base.copy(placing = true, spot = start.x to start.y)
        compose.onNodeWithTag("lp-placing-note").assertTextContains("Vous êtes au départ", substring = true)
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/pinceau_calage.png")
        compose.onNodeWithTag("lp-placing-done").performClick()
        // Bilan de la vue test, sous le bouton
        lp = base.copy(testNote = "Trace trop sombre : réglé à ISO 400, f/8.")
        compose.onNodeWithTag("lp-test-note").performScrollTo().assertTextContains("ISO 400", substring = true)
        assertEquals(listOf("lp placing true", "lp test", "lp placing false"), rec.calls)
    }

    /** Pinceau lumineux : dessin sur la visée figée (trait ajouté au doigt), répétition, pose. */
    @Test
    fun pinceauLumineuxDessin() {
        val rec = Recorder()
        val heart = dev.zremote.camera.LightDrawing.preset(dev.zremote.camera.LpPreset.HEART, 640f / 426)
        val ui = connected(UiLevel.ADVANCED).copy(frame = frame(), lightPaint = dev.zremote.app.ui.LightPaintUi(brush = dev.zremote.app.ui.LpBrush(on = false), drawing = heart, frame = frame()))
        compose.setContent { ZRemoteTheme { CameraScreen(ui, rec) } }
        compose.onNodeWithText("Pose : ", substring = true).assertExists()
        compose.onNodeWithTag("lp-draw").performTouchInput { swipe(Offset(width * 0.2f, height * 0.2f), Offset(width * 0.8f, height * 0.3f), 300) }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/pinceau_dessin.png")
        // Caméra frontale autorisée : le guide part aussitôt (pose en direct)
        org.robolectric.Shadows.shadowOf(org.robolectric.RuntimeEnvironment.getApplication()).grantPermissions(android.Manifest.permission.CAMERA)
        compose.onNodeWithText("Répéter").performScrollTo().performClick()
        compose.onNodeWithText("Lancer la pose").performScrollTo().performClick()
        assertEquals(listOf("lp draw 2", "lp rehearse", "lp shoot"), rec.calls)
    }

    /**
     * Pose en direct : la lumière cumulée par la caméra frontale, recalée dans le cadre, sous le dessin (ici le premier
     * tiers du cœur, tracé un peu à côté), avec l'état du suivi.
     */
    @Test
    @Config(qualifiers = "+land")
    fun pinceauLumineuxPoseEnDirect() {
        val rec = Recorder()
        val heart = dev.zremote.camera.LightDrawing.preset(dev.zremote.camera.LpPreset.HEART, 1.5f)
        val plan = heart.plan(dev.zremote.camera.LpPace.EVEN, 10_000)!!
        // Image du téléphone (4:3, droite) : fond sombre, trait orangé le long du tracé déjà fait, légèrement décalé
        val w = 320; val h = 240
        val bmp = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bmp)
        canvas.drawColor(android.graphics.Color.rgb(14, 12, 18))
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.rgb(255, 170, 60); strokeWidth = 5f; style = android.graphics.Paint.Style.STROKE
        }
        var prev: Pair<Float, Float>? = null
        var t = 0L
        while (t <= 4_000) {
            val c = plan.at(t)
            if (c.on) {
                val x = (c.x + 0.012f * kotlin.math.sin(t / 300f)) * w; val y = (c.y + 0.01f) * h
                prev?.let { (px, py) -> canvas.drawLine(px, py, x, y, paint) }
                prev = x to y
            } else prev = null
            t += 40
        }
        val ui = connected(UiLevel.ADVANCED).copy(lightPaint = dev.zremote.app.ui.LightPaintUi(drawing = heart, durationS = 10, mirror = false,
            run = dev.zremote.app.ui.LpRun(plan, 0, rehearsal = false, open = true, frozenAtMs = 4_000,
                follow = dev.zremote.camera.LpFollow.ON_TRACK, seen = plan.at(3_950).let { it.x to it.y },
                warp = listOf(1f, 0f, 0f, 0f, 1f, 0f), liveImage = bmp.asImageBitmap())))
        compose.setContent { ZRemoteTheme { CameraScreen(ui, rec) } }
        compose.onNodeWithTag("lp-live").assertTextEquals("Pose en direct · caméra du téléphone, recalée sur le cadrage")
        compose.onNodeWithTag("lp-track").assertTextEquals("Lumière suivie")
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/pinceau_pose_directe.png")
    }

    /**
     * Poses enchaînées : réglage (durée des vues, nombre annoncé), suivi sur les vues du boîtier ; pendant la série, la
     * lumière cumulée des vues reçues sous le dessin, et leur nombre.
     */
    @Test
    @Config(qualifiers = "+land")
    fun pinceauLumineuxPosesEnchainees() {
        val rec = Recorder()
        val heart = dev.zremote.camera.LightDrawing.preset(dev.zremote.camera.LpPreset.HEART, 1.5f)
        val plan = heart.plan(dev.zremote.camera.LpPace.EVEN, 10_000)!!
        val base = connected(UiLevel.ADVANCED).copy(lightPaint = dev.zremote.app.ui.LightPaintUi(brush = dev.zremote.app.ui.LpBrush(on = false), chain = true, drawing = heart, durationS = 10, frame = frame()))
        var ui by mutableStateOf(base)
        compose.setContent { ZRemoteTheme { CameraScreen(ui, rec) } }
        compose.onNodeWithText("Environ 21 vues de 0,5 s", substring = true).performScrollTo().assertExists()
        compose.onNodeWithContentDescription("1/4 s").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Une seule pose (B)").performScrollTo().performClick()
        compose.onNodeWithText("La traînée vue dans chaque vue du boîtier", substring = true).performScrollTo().assertExists()
        assertEquals(listOf("lp chain true 0.25", "lp chain false 0.5"), rec.calls)
        // Série en cours : vues du boîtier cumulées (ici les 4 premières secondes du cœur, raccords compris)
        val w = 480; val h = 320
        val bmp = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bmp)
        canvas.drawColor(android.graphics.Color.rgb(22, 20, 28))
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.rgb(255, 176, 64); strokeWidth = 4f; style = android.graphics.Paint.Style.STROKE
        }
        var prev: Pair<Float, Float>? = null
        var t = 0L
        while (t <= 4_000) {
            val c = plan.at(t)
            if (c.on) { val p = c.x * w to c.y * h; prev?.let { (px, py) -> canvas.drawLine(px, py, p.first, p.second, paint) }; prev = p } else prev = null
            t += 40
        }
        ui = base.copy(lightPaint = base.lightPaint!!.copy(follow = true, run = dev.zremote.app.ui.LpRun(plan, 0, rehearsal = false, open = true,
            frozenAtMs = 4_000, follow = dev.zremote.camera.LpFollow.ON_TRACK, seen = plan.at(3_900).let { it.x to it.y },
            warp = listOf(1f, 0f, 0f, 0f, 1f, 0f), liveImage = bmp.asImageBitmap(), frames = 8)))
        compose.waitForIdle()
        compose.onNodeWithTag("lp-live").assertTextEquals("Pose en direct · vues du boîtier : 8")
        compose.onNodeWithTag("lp-track").assertTextEquals("Lumière suivie")
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/pinceau_poses_enchainees.png")
    }

    /**
     * Pinceau-téléphone : le téléphone est la lumière (par défaut) ; réglages du geste, de la lumière et du guidage ;
     * bilan de la dernière répétition sur le dessin ; puis la visée à prendre avant la pose.
     */
    @Test
    fun pinceauTelephone() {
        val rec = Recorder()
        val heart = dev.zremote.camera.LightDrawing.preset(dev.zremote.camera.LpPreset.HEART, 640f / 426)
        val plan = heart.plan(dev.zremote.camera.LpPace.EVEN, 10_000)!!
        // Répétition : le geste suivi un peu à côté du cœur, éteint au milieu (écart)
        val trace = (0..200).map { i -> val c = plan.at(i * 50L); Triple(c.x + 0.01f * kotlin.math.sin(i / 7f), c.y + 0.008f, i !in 80..95) }
        val result = dev.zremote.app.ui.LpBrushResult(trace, dev.zremote.camera.BrushScore(0.86f, 0.021f, null))
        val base = connected(UiLevel.ADVANCED).copy(frame = frame(), lightPaint = dev.zremote.app.ui.LightPaintUi(drawing = heart, frame = frame(), brushResult = result))
        var ui by mutableStateOf(base)
        compose.setContent { ZRemoteTheme { CameraScreen(ui, rec) } }
        compose.onNodeWithTag("lp-brush-result").assertTextEquals("Dernière répétition : 86 % du dessin couvert, écart moyen 2 % du cadre")
        compose.onNodeWithText("pivotez depuis l’épaule", substring = true).performScrollTo().assertExists()
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/pinceau_telephone.png")
        compose.onNodeWithContentDescription("Minuté").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Grand").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Une autre lampe (guide à l’écran)").performScrollTo().performClick()
        assertEquals(listOf("lp brush true true 70", "lp brush true false 100", "lp brush false false 70"), rec.calls)
        // Visée avant la pose (Robolectric : pas de capteur d'orientation, le message le dit)
        ui = base.copy(lightPaint = base.lightPaint!!.copy(run = dev.zremote.app.ui.LpRun(plan, Long.MAX_VALUE / 4, rehearsal = false, open = false, brush = true, armed = false)))
        compose.waitForIdle()
        compose.onNodeWithText("Visez le centre du cadre").assertExists()
        compose.onNodeWithTag("lp-brush-no-sensor").assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/pinceau_telephone_visee.png")
    }

    /** Pinceau lumineux : modèles (dont l'infini), taille aux boutons, plein cadre, pincement à deux doigts. */
    @Test
    fun pinceauLumineuxTaille() {
        val rec = Recorder()
        val inf = dev.zremote.camera.LightDrawing.preset(dev.zremote.camera.LpPreset.INFINITY, 1.5f)
        val ui = connected(UiLevel.ADVANCED).copy(frame = frame(), lightPaint = dev.zremote.app.ui.LightPaintUi(drawing = inf, frame = frame()))
        compose.setContent { ZRemoteTheme { CameraScreen(ui, rec) } }
        compose.onNodeWithTag("lp-size").performScrollTo().assertTextEquals("${(inf.extent * 100).roundToInt()} %")
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/pinceau_infini.png")
        compose.onNodeWithContentDescription("Plus grand").performClick()
        assertEquals(inf.extent * 1.25f, rec.drawn!!.extent, 1e-3f)
        compose.onNodeWithContentDescription("Plus petit").performClick()
        assertEquals(inf.extent / 1.25f, rec.drawn!!.extent, 1e-3f)
        compose.onNodeWithText("Plein cadre").performClick()
        assertEquals(1f, rec.drawn!!.extent, 1e-3f)
        // Deux doigts qui s'écartent : la figure grandit, sans trait ajouté
        rec.drawn = null
        compose.onNodeWithTag("lp-draw").performTouchInput {
            pinch(Offset(centerX - 40f, centerY), Offset(centerX - 120f, centerY), Offset(centerX + 40f, centerY), Offset(centerX + 120f, centerY), 400)
        }
        compose.waitForIdle()
        val pinched = requireNotNull(rec.drawn)
        assertEquals(1, pinched.strokes.size)
        assertTrue("${pinched.extent}", pinched.extent > inf.extent * 1.5f)
        compose.onNodeWithContentDescription("Infini").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Sourire").performScrollTo().performClick()
        assertEquals("lp draw 4", rec.calls.last())
    }

    /** Outils : un défilement vertical commencé sur un curseur ne le change pas ; glisser à l'horizontale ou toucher le règle. */
    @Test
    fun curseursEtDefilement() {
        val rec = Recorder()
        compose.setContent { ZRemoteTheme { Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) { ToolsContent(connected(UiLevel.ADVANCED), rec) {} } } }
        compose.onNodeWithContentDescription("Vers l'infini").performScrollTo().performClick()   // empilement réglé à la main
        val scale = compose.onNodeWithTag("scale_stack_frames", useUnmergedTree = true)
        fun value() = scale.onParent().fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.ContentDescription].first()
        scale.performScrollTo()
        assertEquals("Vues : 20", value())
        scale.performTouchInput { swipe(Offset(centerX, centerY), Offset(centerX + 40f, centerY - 260f), 300) }
        compose.waitForIdle()
        assertEquals("défilement vers le haut", "Vues : 20", value())
        scale.performScrollTo()
        scale.performTouchInput { swipe(Offset(width * 0.75f, centerY), Offset(width * 0.7f, centerY + 260f), 300) }
        compose.waitForIdle()
        assertEquals("défilement vers le bas", "Vues : 20", value())
        scale.performScrollTo()
        scale.performTouchInput { swipe(Offset(centerX, centerY), Offset(width - 1f, centerY + 6f), 300) }
        compose.waitForIdle()
        assertEquals("glissé à droite", "Vues : 200", value())
        scale.performTouchInput { click(Offset(2f, centerY)) }
        compose.waitForIdle()
        assertEquals("touché à gauche", "Vues : 5", value())
    }

    /** Planche des pictogrammes des modes de prise de vue (Outils) et de leurs choix. */
    @Test
    fun pictogrammesOutils() {
        val glyphs = listOf(
            "Retardateur" to dev.zremote.app.ui.driveGlyph(dev.zremote.app.ui.Drive.TIMER_5), "Timelapse" to dev.zremote.app.ui.TimelapseGlyph,
            "Jour → nuit" to dev.zremote.app.ui.DuskGlyph, "Bracketing" to dev.zremote.app.ui.BracketGlyph, "Pose longue" to dev.zremote.app.ui.LongGlyph,
            "ND virtuel" to dev.zremote.app.ui.NdGlyph, "Double expo" to dev.zremote.app.ui.DexpGlyph, "Déclench. auto" to dev.zremote.app.ui.AutoGlyph,
            "Pinceau" to dev.zremote.app.ui.LightPaintGlyph, "Empilement" to dev.zremote.app.ui.ShiftGlyph,
            "Mouvement" to dev.zremote.app.ui.MotionGlyph, "Éclair" to dev.zremote.app.ui.BoltGlyph, "Son" to dev.zremote.app.ui.SoundGlyph,
            "Visage" to dev.zremote.app.ui.FaceGlyph, "Geste" to dev.zremote.app.ui.GestureGlyph, "3 vues" to dev.zremote.app.ui.bracketCountGlyph(3),
            "9 vues" to dev.zremote.app.ui.bracketCountGlyph(9), "Infini" to dev.zremote.app.ui.FarGlyph, "Proche" to dev.zremote.app.ui.NearGlyph,
        )
        compose.setContent {
            ZRemoteTheme {
                Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
                    androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.padding(12.dp)) {
                        glyphs.chunked(4).forEach { row ->
                            androidx.compose.foundation.layout.Row {
                                row.forEach { (name, g) ->
                                    androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.width(96.dp).padding(6.dp),
                                        horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
                                        androidx.compose.foundation.Canvas(androidx.compose.ui.Modifier.size(56.dp)) { g(dev.zremote.app.ui.Amber) }
                                        Text(name, color = androidx.compose.ui.graphics.Color.White, fontSize = 11.sp)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/pictogrammes_outils.png")
    }

    /** Répétition : la visée du boîtier en direct sous le guide (en miroir), plus un écran noir. */
    @Test
    fun pinceauLumineuxRepetition() {
        val rec = Recorder()
        val star = dev.zremote.camera.LightDrawing.preset(dev.zremote.camera.LpPreset.STAR, 1.5f)
        val plan = star.plan(dev.zremote.camera.LpPace.EVEN, 10_000)!!
        val ui = connected(UiLevel.ADVANCED).copy(lightPaint = dev.zremote.app.ui.LightPaintUi(drawing = star,
            run = dev.zremote.app.ui.LpRun(plan, 0, rehearsal = true, open = true, frozenAtMs = 3_000)))
        compose.setContent { ZRemoteTheme { CameraScreen(ui, rec) } }
        compose.onNodeWithText("Répétition : visée du boîtier, comme dans un miroir").assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/pinceau_repetition.png")
    }

    /** Réglages de la pose (ISO, ouverture, vitesse annoncée) ; sélecteur hors M non modifiable : pose refusée d'avance. */
    @Test
    fun pinceauLumineuxReglagesPose() {
        val rec = Recorder()
        val heart = dev.zremote.camera.LightDrawing.preset(dev.zremote.camera.LpPreset.HEART, 1.5f)
        val base = connected(UiLevel.ADVANCED).copy(lightPaint = dev.zremote.app.ui.LightPaintUi(brush = dev.zremote.app.ui.LpBrush(on = false), drawing = heart, durationS = 10, frame = frame(), chain = false))
        var ui by mutableStateOf(base)
        compose.setContent { ZRemoteTheme { CameraScreen(ui, rec) } }
        compose.onNodeWithContentDescription("400").performScrollTo().performClick()
        compose.onNodeWithContentDescription("f/11").performScrollTo().performClick()
        assertEquals(listOf("lp exposure 400 8.0", "lp exposure 100 11.0"), rec.calls)
        compose.onNodeWithText("vitesse de 30 s (couvre le tracé de 10,0 s)", substring = true).performScrollTo().assertExists()
        compose.onNodeWithText("Lancer la pose").performScrollTo().assertIsEnabled()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/pinceau_reglages.png")
        // Boîtier en A : l'appli le passe en M elle-même, la pose reste possible
        val mode = props.getValue(Prop.EXPOSURE_PROGRAM_MODE)
        ui = base.copy(properties = props + (Prop.EXPOSURE_PROGRAM_MODE to mode.copy(current = PtpValue.Num(3))))
        compose.waitForIdle()
        compose.onNodeWithText("Lancer la pose").performScrollTo().assertIsEnabled()
    }

    /** Suivi de la lumière : tolérance au choix ; pendant la pose, lumière suivie (anneau recalé) ; reprise annoncée. */
    @Test
    fun pinceauLumineuxSuivi() {
        val rec = Recorder()
        val heart = dev.zremote.camera.LightDrawing.preset(dev.zremote.camera.LpPreset.HEART, 1.5f)
        val base = connected(UiLevel.ADVANCED).copy(lightPaint = dev.zremote.app.ui.LightPaintUi(brush = dev.zremote.app.ui.LpBrush(on = false), drawing = heart, durationS = 10, frame = frame(), follow = true, chain = false))
        var ui by mutableStateOf(base)
        compose.setContent { ZRemoteTheme { CameraScreen(ui, rec) } }
        compose.onNodeWithText("la caméra frontale du téléphone la reconstitue", substring = true).performScrollTo().assertExists()
        compose.onNodeWithContentDescription("Strict").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Recommencer si la lumière s’écarte du motif").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Pose en direct (lumière cumulée, basse définition)").performScrollTo().performClick()
        assertEquals(listOf("lp follow true 2", "lp follow false 1", "lp live false"), rec.calls)
        // Caméra frontale refusée : dit, tolérance masquée
        ui = base.copy(lightPaint = base.lightPaint!!.copy(followUnavailable = true))
        compose.waitForIdle()
        compose.onNodeWithText("Caméra frontale indisponible", substring = true).performScrollTo().assertExists()
        compose.onNodeWithContentDescription("Strict").assertDoesNotExist()
        // Pose en cours, lumière suivie
        val plan = heart.plan(dev.zremote.camera.LpPace.EVEN, 10_000)!!
        ui = base.copy(lightPaint = base.lightPaint!!.copy(run = dev.zremote.app.ui.LpRun(plan, 0, rehearsal = false, open = true, frozenAtMs = 4_000,
            follow = dev.zremote.camera.LpFollow.ON_TRACK, seen = plan.at(3_900).let { it.x to it.y })))
        compose.waitForIdle()
        compose.onNodeWithTag("lp-track").assertTextEquals("Lumière suivie")
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/pinceau_suivi.png")
        // Essai annulé : annoncé pendant le compte à rebours du suivant
        ui = base.copy(lightPaint = base.lightPaint!!.copy(run = dev.zremote.app.ui.LpRun(plan, 0, rehearsal = false, open = false, frozenAtMs = -2_000,
            attempt = 2, restarted = dev.zremote.camera.LpFollow.OFF_TRACK)))
        compose.waitForIdle()
        compose.onNodeWithTag("lp-restarted").assertTextEquals("Trop loin du motif : on recommence · essai n° 2")
    }

    /**
     * Double exposition, première vue choisie dans la galerie : bandeau, un toucher prend la photo ; une vue fusionnée
     * (ici la 14, double exposition) se montre par son image calculée.
     */
    @Test
    fun doubleExpositionChoixDansLaGalerie() {
        val g = FakeGallery(frame())
        val versions = mapOf(versionKey("DSC_0014.JPG") to listOf(LookVersion(7, DEXP, "Double expo")))
        compose.setContent { ZRemoteTheme { GalleryScreen(GalleryUi(handles = (20 downTo 9).toList(), pickingDexp = true, versions = versions), g) } }
        compose.onNodeWithText("Double exposition : touchez la première vue").assertExists()
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/galerie_choix_dexp.png")
        compose.onNodeWithContentDescription("Photo 16", substring = true).performClick()
        compose.onNodeWithText("Annuler").performClick()
        assertEquals(listOf("dexp 16", "cancel pick"), g.calls)
    }

    /**
     * Galerie rangée par jour de prise, la plus récente en tête ; lecture de la carte en cours ; créations du téléphone
     * en bandeau : celle dont la photo est montrée ouvre la visionneuse, l'autre s'affiche seule.
     */
    @Test
    fun galerieParJourEtCreations() {
        val g = FakeGallery(frame())
        val today = java.time.LocalDate.now().format(java.time.format.DateTimeFormatter.BASIC_ISO_DATE)
        val creations = listOf(
            dev.zremote.app.ui.GalleryCreation(LookVersion(11, LP, "Pinceau lumineux"), null),
            dev.zremote.app.ui.GalleryCreation(LookVersion(7, DEXP, "Double expo"), 18),
        )
        val ui = GalleryUi(handles = (20 downTo 9).toList(), reading = 40 to 120, creations = creations,
            days = listOf(dev.zremote.app.ui.GalleryDay(today, 5), dev.zremote.app.ui.GalleryDay("20261128", 6), dev.zremote.app.ui.GalleryDay("", 1)))
        compose.setContent { ZRemoteTheme { GalleryScreen(ui, g) } }
        compose.onNodeWithText("Aujourd’hui").assertExists()
        compose.onNodeWithText("Lecture de la carte : 40 / 120").assertExists()
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/galerie_jours.png")
        // Les créations sont sur le téléphone : onglet Téléphone
        compose.onNodeWithText("Créations du téléphone").assertDoesNotExist()
        compose.onNodeWithText("Téléphone").performClick()
        compose.onNodeWithText("Créations du téléphone").assertExists()
        compose.onNodeWithContentDescription("Pinceau lumineux").performClick()
        compose.onNodeWithTag("creation-view").assertExists()
        compose.onNodeWithText("Enregistrée sur le téléphone, dans Images › ZRemote").assertExists()
    }

    /** Séances Studio dans l'onglet Téléphone (bloc 11.2) : nom et nombre de vues, l'ouverte marquée ; elle prime sur le transfert. */
    @Test
    fun seancesStudioTelephone() {
        val g = FakeGallery(frame())
        val sessions = listOf(dev.zremote.app.ui.StudioFolderUi("Catalogue", 12, open = true), dev.zremote.app.ui.StudioFolderUi("Mariage", 1))
        compose.setContent { ZRemoteTheme { GalleryScreen(GalleryUi(handles = (20 downTo 9).toList(), studioSessions = sessions, studioOpen = "Catalogue"), g) } }
        compose.onNodeWithTag("studio-takes-over").assertExists()
        compose.onNodeWithText("Téléphone").performClick()
        compose.onNodeWithText("Séances Studio (Téléchargements/ZRemote)").assertExists()
        compose.onNodeWithText("Catalogue").assertExists()
        compose.onNodeWithText("12 vues").assertExists()
        compose.onNodeWithText("ouverte").assertExists()
        compose.onNodeWithText("1 vue").assertExists()
    }

    /**
     * Calcul en cours sur le téléphone : pastille animée en haut de la galerie, et la création à venir en tête du bandeau ;
     * fin annoncée par une fenêtre (l'image, « Voir » ou « OK ») ; échec annoncé avec sa raison.
     */
    @Test
    fun calculEnCoursPuisAnnonce() {
        val g = FakeGallery(frame())
        val running = dev.zremote.app.ui.ProcessingUi("Pinceau lumineux", done = 2, total = 12)
        val creations = listOf(dev.zremote.app.ui.GalleryCreation(LookVersion(7, DEXP, "Double expo"), 18))
        compose.setContent { ZRemoteTheme { GalleryScreen(GalleryUi(handles = (20 downTo 9).toList(), creations = creations, processing = running), g) } }
        // Onglet Carte : la pastille ; onglet Téléphone (anneau sur l'onglet) : la création à venir en tête du bandeau
        compose.onAllNodesWithText("Pinceau lumineux en cours · 3 / 12").assertCountEquals(1)
        compose.onNodeWithText("Téléphone").performClick()
        compose.onAllNodesWithText("Pinceau lumineux en cours · 3 / 12").assertCountEquals(2)
        compose.onNodeWithTag("creation-processing").assertExists()
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/galerie_calcul_en_cours.png")
    }

    /**
     * Deux onglets : la carte (filtres JPEG / RAW, pastille sur ce qui est déjà sur le téléphone, sélection puis
     * « Rapatrier ») et le téléphone (copies et versions, « SD » sur ce qui est aussi sur la carte, visionneuse, effacer).
     */
    @Test
    fun galerieCarteEtTelephone() {
        val g = FakeGallery(frame())
        val handles = (20 downTo 9).toList()
        val types = handles.associateWith { if (it % 2 == 0) dev.zremote.app.ui.FileKind.JPEG else dev.zremote.app.ui.FileKind.RAW }
        val day = java.time.LocalDate.of(2026, 12, 1).atTime(10, 15).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        val phone = listOf(
            dev.zremote.app.ui.PhoneFile(31, "DSC_0020.JPG", day, 9_000_000, onCard = true),
            dev.zremote.app.ui.PhoneFile(32, "DSC_0019.NEF", day - 60_000, 25_000_000, onCard = true),
            dev.zremote.app.ui.PhoneFile(33, "DSC_0007.JPG", day - 86_400_000L * 3, 8_000_000),
            dev.zremote.app.ui.PhoneFile(34, "DSC_0018_nbd.jpg", day - 120_000, 6_000_000, look = "nbd", label = "Noir et blanc doux"),
        )
        val ui = GalleryUi(handles = handles, types = types, onPhone = setOf(20, 19), phone = phone,
            days = listOf(dev.zremote.app.ui.GalleryDay("20261201", handles.size)))
        compose.setContent { ZRemoteTheme { GalleryScreen(ui, g) } }
        compose.onNodeWithText("Tout · 12").assertExists()
        compose.onAllNodesWithTag("on-phone", useUnmergedTree = true).assertCountEquals(2)
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/galerie_carte.png")
        // Filtre RAW : les seuls NEF
        compose.onNodeWithText("RAW (NEF) · 6").performClick()
        // Le total et le jour gardent les seuls NEF
        compose.onAllNodesWithText("6 fichiers").assertCountEquals(2)
        // Sélection (appui long) puis Rapatrier
        compose.onNodeWithContentDescription("Photo 19, copiée sur le téléphone", substring = true).performTouchInput { longClick() }
        compose.onNodeWithContentDescription("Photo 17", substring = true).performClick()
        compose.onNodeWithText("Rapatrier").performClick()
        assertTrue(g.calls.toString(), "download [19, 17]" in g.calls)
        // Onglet Téléphone
        compose.onNodeWithText("Téléphone").performClick()
        compose.onNodeWithText("2 uniquement ici", substring = true).assertExists()
        compose.onAllNodesWithTag("phone-file").assertCountEquals(4)
        compose.onAllNodesWithText("SD").assertCountEquals(2)
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/galerie_telephone.png")
        compose.onNodeWithContentDescription("DSC_0007.JPG", substring = true).performClick()
        compose.onNodeWithTag("phone-viewer").assertExists()
        compose.onNodeWithText("Uniquement sur le téléphone").assertExists()
        compose.onNodeWithContentDescription("Supprimer").performClick()
        compose.onNodeWithText("Effacer 1 fichier du téléphone ?").assertExists()
    }

    @Test
    fun calculTermineFenetre() {
        val calls = mutableListOf<String>()
        var d by mutableStateOf(dev.zremote.app.ui.ProcessDoneUi(true, "Pinceau lumineux", "Pinceau lumineux : 14 vues fusionnées, 12 raccords",
            dev.zremote.app.ui.GalleryCreation(LookVersion(11, LP, "Pinceau lumineux"), null)))
        val img = Bitmap.createBitmap(300, 200, Bitmap.Config.ARGB_8888).also { it.eraseColor(0xFF2A1A08.toInt()) }.asImageBitmap()
        compose.setContent { ZRemoteTheme { dev.zremote.app.ui.ProcessDoneDialog(d, { img }, { calls += "view" }, { calls += "ok" }) } }
        compose.onNodeWithText("Pinceau lumineux : terminé").assertExists()
        compose.onNodeWithText("Enregistrée sur le téléphone", substring = true).assertExists()
        runCatching { compose.onNode(androidx.compose.ui.test.isDialog()).captureRoboImage("build/outputs/roborazzi/calcul_termine.png") }
        compose.onNodeWithText("Voir").performClick()
        // Échec : la raison, un seul bouton
        d = dev.zremote.app.ui.ProcessDoneUi(false, "Fusion", "Mémoire insuffisante")
        compose.waitForIdle()
        compose.onNodeWithText("Fusion : échec").assertExists()
        compose.onNodeWithText("OK").performClick()
        assertEquals(listOf("view", "ok"), calls)
    }

    /** Photos effacées du téléphone, encore sur le boîtier : bandeau, effacement confirmé, ou garder. */
    @Test
    fun effaceesDuTelephone() {
        val g = FakeGallery(frame())
        compose.setContent { ZRemoteTheme { GalleryScreen(GalleryUi(handles = (20 downTo 9).toList(), phoneDeleted = listOf(12, 14), stacks = mapOf(14 to listOf(14, 15, 16))), g) } }
        compose.onNodeWithText("2 photos effacées du téléphone sont encore sur le boîtier").assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/galerie_effacees.png")
        compose.onNodeWithText("Effacer du boîtier").performClick()
        compose.onNodeWithText("Supprimer 4 fichiers ?").assertExists()
        compose.onAllNodesWithText("Supprimer").onLast().performClick()
        compose.onNodeWithText("Garder").performClick()
        assertEquals(listOf("delete [12, 14]", "keep [12, 14]"), g.calls)
    }

    /** Série à « meilleure photo » : la meilleure seule dans la galerie, la série dans la visionneuse, préférée, suppression. */
    @Test
    fun serieMeilleurePhoto() {
        val g = FakeGallery(frame())
        val ui = GalleryUi(handles = (20 downTo 9).toList(), stacks = mapOf(14 to listOf(12, 14, 16)), stackKinds = mapOf(14 to dev.zremote.app.BEST))
        compose.setContent { ZRemoteTheme { GalleryScreen(ui, g) } }
        compose.onNodeWithContentDescription("Photo 14", substring = true).performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Meilleure photo · série de 3").assertExists()
        // Une autre vue de la série devient la préférée
        compose.onNode(hasText("3") and hasAnyAncestor(hasTestTag("stack-shots"))).performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Série, meilleure photo · vue 3/3").assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/serie_meilleure.png")
        compose.onNodeWithContentDescription("En faire la préférée").performClick()
        compose.waitForIdle()
        // Suppression depuis la galerie : toute la série, ou la préférée seule
        compose.onNodeWithContentDescription("Photo 14", substring = true).performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Supprimer").performClick()
        compose.onNodeWithText("Supprimer 3 fichiers ?").assertExists()
        compose.onNodeWithText("Supprimer toute la série").assertExists()
        compose.onNodeWithText("Ne garder que la préférée").performClick()
        assertEquals(listOf("favorite 14 16", "keep favorite [14]"), g.calls)
    }

    /** Guide du pinceau lumineux, écran en paysage tourné vers le modèle : à 4 s, lumière allumée sur l'étoile. */
    @Test
    @Config(qualifiers = "+land")
    fun pinceauLumineuxGuide() {
        val rec = Recorder()
        val star = dev.zremote.camera.LightDrawing.preset(dev.zremote.camera.LpPreset.STAR, 1.5f)
        val plan = star.plan(dev.zremote.camera.LpPace.EVEN, 10_000)!!
        val ui = connected(UiLevel.ADVANCED).copy(lightPaint = dev.zremote.app.ui.LightPaintUi(drawing = star,
            run = dev.zremote.app.ui.LpRun(plan, 0, rehearsal = false, open = true, frozenAtMs = 4_000)))
        compose.setContent { ZRemoteTheme { CameraScreen(ui, rec) } }
        compose.onNodeWithTag("lp-guide").assertExists()
        compose.onNodeWithText("ALLUMÉ").assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/pinceau_guide.png")
        compose.onNodeWithText("Arrêter").performClick()
        assertEquals(listOf("lp stop"), rec.calls)
    }

    /** Couleur partielle : la recette commence par la couleur gardée ; toucher l'image la choisit (pas de mise au point). */
    @Test
    fun looksCouleurPartielle() {
        val rec = Recorder()
        val p = dev.zremote.camera.Looks.builtIn("pcol")!!.params
        val ui = connected(UiLevel.ADVANCED).copy(frame = LookImaging.render(frameBitmap(), p, 1f).asImageBitmap(), original = frame(),
            looks = dev.zremote.app.ui.LookState(current = "pcol"))
        compose.setContent { ZRemoteTheme { CameraScreen(ui, rec) } }
        compose.onNodeWithContentDescription("Visée : toucher pour faire la mise au point").performTouchInput {
            click(Offset(width * 0.25f, height * 0.5f))
        }
        assertEquals(listOf("pick 0.25 0.50"), rec.calls)
        compose.onNodeWithContentDescription("Looks").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Recette").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("pick-hint").assertExists()
        compose.onNodeWithText("Touchez l'image sur la couleur à garder.").assertExists()
        // La section « Couleur partielle » précède la couleur générale
        val partial = compose.onNode(hasText("Couleur partielle") and isHeading()).fetchSemanticsNode().positionInRoot.y
        val color = compose.onNode(hasText("Couleur") and isHeading()).fetchSemanticsNode().positionInRoot.y
        assertTrue("ordre des sections", partial < color)
        Thread.sleep(400); compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/looks_couleur_partielle.png")
    }

    /** Ambiance d'une photo : look tiré d'une référence chaude, rendu sur la visée ; la carte de fin en crée un autre. */
    @Test
    fun looksAmbiance() {
        val rec = Recorder()
        val warm = IntArray(64 * 16) { i -> val v = (i % 64) * 4; (0xFF shl 24) or (minOf(255, v + 50) shl 16) or (v shl 8) or (v * 5 / 10) }
        val ref = dev.zremote.camera.LookStats.of(warm, 64, 16)
        val p = dev.zremote.camera.LookParams(grain = .02f, ref = ref)
        val look = dev.zremote.camera.Look("a1", dev.zremote.camera.Txt("Ambiance 1", "Ambiance 1"), dev.zremote.camera.Txt("", ""), p, custom = true)
        val ui = connected(UiLevel.ADVANCED).copy(frame = LookImaging.render(frameBitmap(), p, 1f).asImageBitmap(), original = frame(),
            looks = dev.zremote.app.ui.LookState(current = "a1", custom = listOf(look)))
        compose.setContent { ZRemoteTheme { CameraScreen(ui, rec) } }
        compose.onNodeWithContentDescription("Looks").performClick()
        compose.waitForIdle()
        Thread.sleep(400); compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/looks_ambiance.png")
        compose.onNodeWithTag("look_ambiance").performClick()
        compose.onNodeWithText("Recette").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Couleurs et contraste copiés d'une photo de référence.").assertExists()
        assertEquals(listOf("ambiance"), rec.calls)
    }

    /** Looks en paysage : panneau en voile au bas de l'image, pastille du look dans la barre du haut. */
    @Test
    @Config(qualifiers = "fr-rFR-w891dp-h411dp-xxhdpi")
    fun looksPaysage() {
        val rec = Recorder()
        compose.setContent { ZRemoteTheme { CameraScreen(withToyCam(), rec) } }
        compose.onNodeWithContentDescription("Toy cam").performClick()   // la pastille ouvre les looks
        compose.waitForIdle()
        compose.onNodeWithTag("looks").assertExists()
        Thread.sleep(400); compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/looks_paysage.png")
        compose.onNodeWithText("Look + original").performClick()
        assertEquals(listOf("keep false"), rec.calls)
    }

    /** Relecture : changer de look après coup et enregistrer cette version. */
    @Test
    fun looksRelecture() {
        val rec = Recorder().apply { preview = frame() }
        compose.setContent { ZRemoteTheme { CameraScreen(withToyCam().copy(lastShot = frame()), rec) } }
        compose.onNodeWithContentDescription("Dernière photo").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("review_looks").assertExists()
        compose.onAllNodesWithContentDescription("Diapo vive").onLast().performClick()
        Thread.sleep(400); compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/looks_relecture.png")
        compose.onNodeWithText("Enregistrer cette version").performClick()
        assertEquals(listOf("shot look diapo"), rec.calls)
    }

    /** Dernière photo : vignette au pouce, relecture plein écran de l'aperçu grand format. */
    @Test
    fun pleinEcranRelecture() {
        val rec = Recorder().apply { preview = frame() }
        compose.setContent { ZRemoteTheme { CameraScreen(connected(UiLevel.ADVANCED).copy(lastShot = frame()), rec) } }
        compose.onNodeWithContentDescription("Dernière photo").performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Fermer").assertIsDisplayed()
        compose.onNodeWithText("Chargement de l'aperçu…").assertDoesNotExist()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/plein_ecran_relecture.png")
        compose.onAllNodesWithContentDescription("Galerie").onLast().performClick()     // celle de la relecture
        assertEquals(listOf("gallery"), rec.calls)
    }

    /**
     * Téléphone en paysage, image en paysage : l'image occupe tout ; le bouton i pose le menu rapide en voile au bas de
     * l'image (favoris d'abord, appui long pour épingler) ; toucher l'image le referme ; le déclencheur reste utilisable.
     */
    @Test
    @Config(qualifiers = "fr-rFR-w891dp-h411dp-xxhdpi")
    fun pleinEcranPaysage() {
        val rec = Recorder()
        compose.setContent { ZRemoteTheme { CameraScreen(connected(UiLevel.ADVANCED), rec) } }
        compose.onNodeWithTag("menu").assertDoesNotExist()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/plein_ecran_paysage.png")
        compose.onNodeWithContentDescription("Déclencher").performClick()
        compose.onNodeWithContentDescription("Réglages rapides").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("menu").assertIsDisplayed()
        compose.onNodeWithContentDescription("Zébras : Arrêt").assertDoesNotExist()      // favoris seuls
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/plein_ecran_paysage_menu.png")
        compose.onNodeWithContentDescription("Aides").performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Zébras : Arrêt").performTouchInput { longClick() }   // épingle
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Favoris").performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Zébras : Arrêt").assertIsDisplayed()
        compose.onNodeWithContentDescription("Déclencher").performClick()                // utilisable menu ouvert
        compose.onNodeWithTag("menu").assertIsDisplayed()
        compose.onNodeWithContentDescription("Visée", substring = true).performTouchInput { click(Offset(width * 0.5f, height * 0.2f)) }
        compose.waitForIdle()
        compose.onNodeWithTag("menu").assertDoesNotExist()
        compose.onNodeWithContentDescription("Ouverture : f/4").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("ruler").assertIsDisplayed()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/plein_ecran_paysage_reglette.png")
        assertEquals(listOf("capture", "handling OFF FOCUS zebra", "capture"), rec.calls)   // l'épingle est enregistrée
    }

    /** Image verticale (boîtier tourné), cadrage 2:3. */
    private fun verticalFrame() = Bitmap.createBitmap(426, 640, Bitmap.Config.ARGB_8888).also { b ->
        val c = Canvas(b)
        c.drawPaint(Paint().apply { shader = LinearGradient(0f, 0f, 0f, 640f, 0xFF46699A.toInt(), 0xFFC8AA78.toInt(), Shader.TileMode.CLAMP) })
        c.drawRect(0f, 470f, 426f, 640f, Paint().apply { color = 0xFF3C5A3C.toInt() })
        c.drawCircle(220f, 300f, 30f, Paint().apply { color = 0xFFE65A3C.toInt() })
    }.asImageBitmap()

    /** Téléphone en paysage, image verticale : l'image se range à gauche, le menu rapide occupe la zone noire à demeure. */
    @Test
    @Config(qualifiers = "fr-rFR-w891dp-h411dp-xxhdpi")
    fun paysageImageVerticale() {
        val rec = Recorder()
        compose.setContent { ZRemoteTheme { CameraScreen(connected(UiLevel.ADVANCED).copy(frame = verticalFrame()), rec) } }
        compose.onNodeWithContentDescription("Réglages rapides").assertDoesNotExist()
        compose.onNodeWithTag("menu").assertIsDisplayed()
        compose.onNodeWithContentDescription("Mode AF : AF-S").assertIsDisplayed()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/paysage_image_verticale.png")
        compose.onNodeWithContentDescription("Déclencher").performClick()
        assertEquals(listOf("capture"), rec.calls)
    }

    /** Téléphone en portrait, image verticale : l'image occupe presque tout ; menu rapide en voile, à la demande. */
    @Test
    fun portraitImageVerticale() {
        val rec = Recorder()
        compose.setContent { ZRemoteTheme { CameraScreen(connected(UiLevel.ADVANCED).copy(frame = verticalFrame()), rec) } }
        compose.onNodeWithTag("menu").assertDoesNotExist()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/portrait_image_verticale.png")
        compose.onNodeWithContentDescription("Réglages rapides").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("menu").assertIsDisplayed()
        compose.onNodeWithContentDescription("AF-ON").performClick()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/portrait_image_verticale_menu.png")
        assertEquals(listOf("af-on"), rec.calls)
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
