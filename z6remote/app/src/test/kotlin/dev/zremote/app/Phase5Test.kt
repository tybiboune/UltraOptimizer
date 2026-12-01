package dev.zremote.app

import android.graphics.BitmapFactory
import dev.zremote.camera.CameraController
import dev.zremote.camera.ControllerState
import dev.zremote.camera.JpegInfo
import dev.zremote.camera.ReconnectPolicy
import dev.zremote.ptp.Prop
import dev.zremote.ptpip.PtpIpClient
import dev.zremote.ptpip.PtpIpConfig
import dev.zremote.sim.FakeCamera
import dev.zremote.sim.PtpIpSimulator
import dev.zremote.sim.SceneFrame
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class Phase5Test {
    @Test
    fun renduAndroidDeLaScene() {
        val jpeg = BitmapRenderer().jpeg(SceneFrame(640, 426, 1.0, 0.5, afArea = 100 to 100))
        assertEquals(640 to 426, JpegInfo.size(jpeg))
        val bmp = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)
        assertEquals(640, bmp.width)
        // Ciel en haut (bleuté), sol en bas (vert sombre)
        val top = bmp.getPixel(320, 5); val bottom = bmp.getPixel(10, 420)
        assertTrue((top and 0xFF) > ((top shr 16) and 0xFF))
        assertTrue(((bottom shr 8) and 0xFF) > ((bottom shr 16) and 0xFF))
    }

    /** Le mode démo complet : simulateur rendu par Android, contrôleur, visée, réglage, déclenchement. */
    @Test
    fun modeDemoDeboutEnBout() = runBlocking {
        val sim = PtpIpSimulator(FakeCamera(model = "Z6III (demo)", initialImages = 6, renderer = BitmapRenderer()))
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val ctl = CameraController(scope, {
                PtpIpClient(PtpIpConfig("127.0.0.1", sim.port)).also { it.connect() }
            }, ReconnectPolicy(3, 20, 100))
            ctl.connect()
            val st = withTimeout(10_000) { ctl.state.filterIsInstance<ControllerState.Connected>().first() }
            assertEquals("Z6III (demo)", st.info.model)
            val frame = withTimeout(10_000) { ctl.liveView().first() }
            assertEquals(640 to 426, frame.size)
            assertNotNull(BitmapFactory.decodeByteArray(frame.jpeg, 0, frame.jpeg.size))
            ctl.step(Prop.F_NUMBER, 1)
            ctl.capture()
            assertEquals(1, sim.camera.captures)
            assertEquals(7, ctl.objectHandles().size) // 6 photos de démonstration + la nouvelle
            ctl.disconnect()
        } finally {
            scope.cancel(); sim.close()
        }
    }

    @Test
    fun lectureDesReleases() {
        val json = """[
          {"tag_name":"z6remote-v0.5.0","draft":false,"html_url":"https://github.com/o/r/releases/tag/z6remote-v0.5.0","body":"Notes",
           "assets":[{"name":"zremote-0.5.0-5.apk","browser_download_url":"https://github.com/o/r/releases/download/z6remote-v0.5.0/zremote-0.5.0-5.apk"}]},
          {"tag_name":"z6remote-v0.6.0","draft":true,"assets":[{"name":"zremote-0.6.0-6.apk","browser_download_url":"x"}]},
          {"tag_name":"autre-v9","draft":false,"assets":[{"name":"zremote-9.0-90.apk","browser_download_url":"y"}]},
          {"tag_name":"z6remote-v0.5.1","draft":false,"html_url":"h","body":"","assets":[{"name":"notes.txt"},{"name":"zremote-0.5.1-7.apk","browser_download_url":"z"}]}
        ]"""
        val u = UpdateCheck.latest(json)!!
        assertEquals("0.5.1", u.versionName)
        assertEquals(7, u.versionCode)                 // brouillons et autres projets ignorés
        assertEquals("z", u.apkUrl)
        assertNull(UpdateCheck.latest("[]"))
    }
}
