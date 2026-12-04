package dev.zremote.app

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import dev.zremote.camera.ControllerState
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Tuile des réglages rapides : déclencher sans ouvrir l'application (appareil déjà relié). */
class ShutterTile : TileService() {
    private val session get() = (application as ZRemoteApp).session
    private var watch: Job? = null

    override fun onStartListening() {
        watch = session.scope.launch { session.controller.state.collect { refresh(it) } }
    }

    override fun onStopListening() { watch?.cancel(); watch = null }

    private fun refresh(st: ControllerState) {
        val tile = qsTile ?: return
        tile.state = if (st is ControllerState.Connected) Tile.STATE_ACTIVE else Tile.STATE_UNAVAILABLE
        tile.label = getString(R.string.tile_label)
        tile.subtitle = (st as? ControllerState.Connected)?.info?.model ?: getString(R.string.tile_disconnected)
        tile.updateTile()
    }

    override fun onClick() {
        if (session.controller.state.value !is ControllerState.Connected) return
        session.scope.launch {
            val tile = qsTile
            runCatching { session.controller.capture() }
                .onSuccess { t -> tile?.subtitle = getString(R.string.tile_shot, t.commandMs) }
                .onFailure { tile?.subtitle = getString(R.string.tile_failed) }
            tile?.updateTile()
        }
    }
}
