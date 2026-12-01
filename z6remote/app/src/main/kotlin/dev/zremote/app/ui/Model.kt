package dev.zremote.app.ui

import androidx.compose.ui.graphics.ImageBitmap
import dev.zremote.camera.ControllerState
import dev.zremote.camera.Scene
import dev.zremote.ptp.DevicePropDesc
import dev.zremote.ptp.PtpValue

/** Niveau d'interface : Simple (scènes) ou Avancé (réglages PASM). */
enum class UiLevel { SIMPLE, ADVANCED }

enum class FocusState { PENDING, OK, FAILED }

data class FocusMark(val nx: Float, val ny: Float, val state: FocusState, val id: Long)

data class CameraUi(
    val status: ControllerState = ControllerState.Idle,
    val properties: Map<Int, DevicePropDesc> = emptyMap(),
    val shutterCode: Int? = null,
    val frame: ImageBitmap? = null,
    val fps: Double = 0.0,
    val liveViewOn: Boolean = true,
    val level: UiLevel = UiLevel.SIMPLE,
    val focus: FocusMark? = null,
    val lastCaptureMs: Long? = null,
    val capturing: Boolean = false,
) {
    val connected get() = status is ControllerState.Connected
}

data class ConnectUi(val ssid: String, val host: String, val connecting: Boolean, val error: String?)

interface CameraActions {
    fun capture()
    fun focusAt(nx: Float, ny: Float)
    fun step(code: Int, delta: Int)
    fun set(code: Int, value: PtpValue)
    fun applyScene(scene: Scene)
    fun setLevel(level: UiLevel)
    fun toggleLiveView()
    fun disconnect()
}
