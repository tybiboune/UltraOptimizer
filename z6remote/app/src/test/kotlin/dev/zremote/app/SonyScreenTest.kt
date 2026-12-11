package dev.zremote.app

import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import dev.zremote.app.ui.SonyActions
import dev.zremote.app.ui.SonyScreen
import dev.zremote.app.ui.SonyStep
import dev.zremote.app.ui.SonyUi
import dev.zremote.app.ui.ZRemoteTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.junit.Assert.assertEquals

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "fr-rFR-w411dp-h891dp-xxhdpi")
class SonyScreenTest {
    @get:Rule val compose = createComposeRule()

    private class Rec : SonyActions {
        val calls = mutableListOf<String>()
        override fun connect(ssid: String, passphrase: String) { calls += "connect $ssid" }
        override fun back() { calls += "back" }
        override fun reconnect() { calls += "reconnect" }
        override fun forget() { calls += "forget" }
    }

    @Test
    fun connexionPuisPilotage() {
        val rec = Rec()
        compose.setContent { ZRemoteTheme { SonyScreen(SonyUi(), rec) } }
        compose.onNodeWithTag("sony-qr").performScrollTo().assertIsEnabled()
        compose.onNodeWithTag("sony-connect").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithTag("sony-ssid").performScrollTo().performTextInput("DIRECT-AB:DSC-RX10M4")
        compose.onNodeWithTag("sony-connect").performScrollTo().assertIsEnabled().performClick()
        compose.onNodeWithTag("sony-back").performScrollTo().performClick()
        assertEquals(listOf("connect DIRECT-AB:DSC-RX10M4", "back"), rec.calls)
    }

    @Test
    fun retourAuNikonDepuisLeChoixDuBoitier() {
        val rec = Rec()
        compose.setContent { ZRemoteTheme { SonyScreen(SonyUi(), rec) } }
        compose.onNodeWithTag("brand-sony").assertIsSelected()
        compose.onNodeWithText("Nikon").assertExists()
        compose.onNodeWithTag("brand-nikon").performClick()
        assertEquals(listOf("back"), rec.calls)
    }

    /** Dernier appareil relié : reconnexion d'un appui, ou oubli ; le QR code reste possible. */
    @Test
    fun reconnexionAuDernierAppareil() {
        val rec = Rec()
        compose.setContent { ZRemoteTheme { SonyScreen(SonyUi(saved = "DIRECT-phC3:DSC-RX10M4"), rec) } }
        compose.onNodeWithTag("sony-saved").assertTextContains("DIRECT-phC3:DSC-RX10M4", substring = true)
        compose.onNodeWithTag("sony-reconnect").performScrollTo().assertIsEnabled().performClick()
        compose.onNodeWithTag("sony-qr").performScrollTo().assertIsEnabled()
        compose.onNodeWithTag("sony-forget").performScrollTo().performClick()
        assertEquals(listOf("reconnect", "forget"), rec.calls)
    }

    @Test
    fun sansAppareilRetenu() {
        compose.setContent { ZRemoteTheme { SonyScreen(SonyUi(), Rec()) } }
        compose.onNodeWithTag("sony-reconnect").assertDoesNotExist()
    }

    @Test
    fun connexionEnCoursEtErreur() {
        val rec = Rec()
        compose.setContent { ZRemoteTheme { SonyScreen(SonyUi(step = SonyStep.CONNECTING, ssid = "DIRECT-phC3:DSC-RX10M4", error = "Wi-Fi refusé"), rec) } }
        compose.onNodeWithTag("sony-qr").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithTag("sony-connect").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithTag("sony-error").performScrollTo().assertTextContains("Wi-Fi refusé")
        compose.onNodeWithTag("brand-nikon").assertIsNotEnabled()
        assertEquals(emptyList<String>(), rec.calls)
    }

    @Test
    fun qrCodeLuOuRefuse() {
        val vm = SonyViewModel(androidx.test.core.app.ApplicationProvider.getApplicationContext())
        vm.qr("https://example.com")
        assertEquals("Ce QR code n’est pas celui du Wi-Fi d’un appareil Sony.", vm.ui.value.error)
        vm.qrUnavailable(null)
        assertEquals(true, vm.ui.value.error!!.startsWith("Accès à la caméra refusé"))
        vm.qrUnavailable("pas de caméra")
        assertEquals(true, vm.ui.value.error!!.contains("(pas de caméra)"))
        assertEquals(SonyStep.IDLE, vm.ui.value.step)
    }

    @Test
    fun appareilRetenuPuisOublie() {
        val app = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()
        app.getSharedPreferences("zremote", 0).edit().putString("sony_ssid", "DIRECT-phC3:DSC-RX10M4").commit()
        val vm = SonyViewModel(app)
        assertEquals("DIRECT-phC3:DSC-RX10M4", vm.ui.value.saved)
        vm.forget()
        assertEquals(null, vm.ui.value.saved)
        assertEquals(null, SonyViewModel(app).ui.value.saved)
    }
}
