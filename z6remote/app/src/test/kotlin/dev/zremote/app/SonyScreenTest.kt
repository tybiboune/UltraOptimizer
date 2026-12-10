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
import dev.zremote.sony.SonyParam
import dev.zremote.sony.SonyState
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
        override fun set(key: String, value: String) { calls += "set $key $value" }
        override fun setEv(index: Int) { calls += "ev $index" }
        override fun shutter() { calls += "shutter" }
        override fun zoom(direction: String, start: Boolean) { calls += "zoom $direction" }
        override fun back() { calls += "back" }
        override fun disconnect() { calls += "disconnect" }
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

    @Test
    fun reglagesDeclencheurEtZoom() {
        val rec = Rec()
        val state = SonyState(status = "IDLE", batteryPercent = 75, apis = setOf("actTakePicture", "actZoom"), params = mapOf(
            "fNumber" to SonyParam("4.0", listOf("2.4", "4.0", "8.0")), "shutter" to SonyParam("1/100", listOf("1/50", "1/100")),
            "exposureCompensation" to SonyParam("0", listOf("-1", "0", "1"))))
        compose.setContent { ZRemoteTheme { SonyScreen(SonyUi(step = SonyStep.READY, state = state, shots = 2), rec) } }
        compose.onNodeWithTag("sony-status").assertTextContains("batterie 75 %", substring = true)
        compose.onNodeWithTag("sony-val-fNumber").performScrollTo().assertTextContains("4.0")
        compose.onNodeWithTag("sony-next-fNumber").performScrollTo().performClick()
        compose.onNodeWithTag("sony-prev-shutter").performScrollTo().performClick()
        compose.onNodeWithTag("sony-next-exposureCompensation").performScrollTo().performClick()
        compose.onNodeWithTag("sony-next-shutter").performScrollTo().assertIsNotEnabled()       // dernière valeur
        compose.onNodeWithTag("sony-zoom-in").performScrollTo().performClick()
        compose.onNodeWithTag("sony-shutter").performScrollTo().performClick()
        assertEquals(listOf("set fNumber 8.0", "set shutter 1/50", "ev 1", "zoom in", "shutter"), rec.calls)
    }
}
