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
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.geometry.Offset
import com.github.takahirom.roborazzi.captureRoboImage
import dev.zremote.app.ui.CameraActions
import dev.zremote.app.ui.CameraScreen
import dev.zremote.app.ui.CameraUi
import dev.zremote.app.ui.ConnectScreen
import dev.zremote.app.ui.ConnectUi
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
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class ScreensTest {
    @get:Rule val compose = createComposeRule()

    private class Recorder : CameraActions {
        val calls = mutableListOf<String>()
        override fun capture() { calls += "capture" }
        override fun focusAt(nx: Float, ny: Float) { calls += "focus %.2f %.2f".format(java.util.Locale.ROOT, nx, ny) }
        override fun step(code: Int, delta: Int) { calls += "step 0x%04X $delta".format(code) }
        override fun set(code: Int, value: PtpValue) { calls += "set 0x%04X $value".format(code) }
        override fun applyScene(scene: Scene) { calls += "scene ${scene.id}" }
        override fun setLevel(level: UiLevel) { calls += "level $level" }
        override fun toggleLiveView() { calls += "liveview" }
        override fun disconnect() { calls += "disconnect" }
    }

    /** Propriétés telles que les expose le simulateur (même source que les tests du cœur). */
    private val props: Map<Int, DevicePropDesc> = FakeCamera().let { cam ->
        listOf(Prop.BATTERY_LEVEL, Prop.EXPOSURE_PROGRAM_MODE, Prop.F_NUMBER, NikonProp.SHUTTER_SPEED, Prop.EXPOSURE_INDEX,
            Prop.EXPOSURE_BIAS_COMPENSATION, Prop.WHITE_BALANCE, Prop.FOCUS_MODE)
            .associateWith { code -> DevicePropDesc.decode(cam.handle(0x1002, listOf(1), null).let { cam.handle(0x1014, listOf(code), null) }.data!!) }
    }

    private fun frame() = Bitmap.createBitmap(640, 426, Bitmap.Config.ARGB_8888).also { b ->
        val c = Canvas(b)
        c.drawPaint(Paint().apply { shader = LinearGradient(0f, 0f, 0f, 426f, 0xFF46699A.toInt(), 0xFFC8AA78.toInt(), Shader.TileMode.CLAMP) })
        c.drawRect(0f, 300f, 640f, 426f, Paint().apply { color = 0xFF3C5A3C.toInt() })
        c.drawCircle(420f, 200f, 30f, Paint().apply { color = 0xFFE65A3C.toInt() })
    }.asImageBitmap()

    private fun connected(level: UiLevel, focus: FocusMark? = null) = CameraUi(
        status = ControllerState.Connected(FakeCamera().deviceInfo(), 1), properties = props, shutterCode = NikonProp.SHUTTER_SPEED,
        frame = frame(), fps = 24.0, level = level, focus = focus, lastCaptureMs = 84,
    )

    @Test
    fun connexion() {
        compose.setContent { ZRemoteTheme { ConnectScreen(ConnectUi("Z6III_1234567", "192.168.1.1", false, "appareil injoignable (connect timed out)"), { _, _, _ -> }) } }
        compose.onNodeWithText("Connecter").assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/connexion.png")
    }

    @Test
    fun cameraSimple() {
        val rec = Recorder()
        compose.setContent { ZRemoteTheme { CameraScreen(connected(UiLevel.SIMPLE), rec) } }
        compose.onNodeWithText("P · f/4 · 1/125 · ISO 100 · ±0").assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/camera_simple.png")
        compose.onNodeWithText("Portrait").performClick()
        compose.onNodeWithContentDescription("Déclencher").performClick()
        compose.onNodeWithText("Avancé").performClick()
        assertEquals(listOf("scene portrait", "capture", "level ADVANCED"), rec.calls)
    }

    @Test
    fun cameraAvance() {
        val rec = Recorder()
        compose.setContent { ZRemoteTheme { CameraScreen(connected(UiLevel.ADVANCED, FocusMark(0.66f, 0.47f, FocusState.OK, 1)), rec) } }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/camera_avance.png")
        compose.onNodeWithText("ISO ISO 100").assertDoesNotExist()
        compose.onNodeWithText("f/5.6").performClick()             // valeur d'ouverture
        compose.onNodeWithText("+").performClick()                 // cran suivant
        compose.onNodeWithText("Vitesse").performClick()           // changement de réglage actif
        compose.onNodeWithText("1/250").performClick()
        compose.onNodeWithContentDescription("Visée : toucher pour faire la mise au point").performTouchInput {
            click(Offset(width * 0.25f, height * 0.5f))
        }
        assertEquals("set 0x5007 560", rec.calls[0])
        assertEquals("step 0x5007 1", rec.calls[1])
        assertEquals("set 0xD100 ${(1L shl 16) or 250}", rec.calls[2])
        assertTrue(rec.calls[3], rec.calls[3] == "focus 0.25 0.50")
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/camera_avance_vitesse.png")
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
}
