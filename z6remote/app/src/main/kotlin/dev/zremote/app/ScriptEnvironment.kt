package dev.zremote.app

import android.graphics.BitmapFactory
import dev.zremote.camera.BracketPlan
import dev.zremote.camera.CameraController
import dev.zremote.camera.FocusStackPlan
import dev.zremote.camera.ScriptEnv
import dev.zremote.camera.bracket
import dev.zremote.camera.focusStack
import dev.zremote.camera.lumaGrid
import dev.zremote.ptp.PtpValue
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.mapNotNull
import java.time.Instant
import java.time.ZoneId

/**
 * Environnement du séquenceur sur Android : commandes du contrôleur et grilles de luminance
 * tirées d'un flux de visée propre (indépendant de l'écran, qui peut être éteint).
 */
class ScriptEnvironment(private val controller: CameraController) : ScriptEnv {
    override suspend fun capture() { controller.capture() }
    override suspend fun setProperty(code: Int, value: Long) { controller.setProperty(code, PtpValue.Num(value)) }
    override suspend fun bracket(plan: BracketPlan) { controller.bracket(plan) }
    override suspend fun focusStack(plan: FocusStackPlan) { controller.focusStack(plan) }
    override fun now(): Instant = Instant.now()
    override val zone: ZoneId = ZoneId.systemDefault()

    override fun frames(): Flow<IntArray> = controller.liveView().mapNotNull { f ->
        val opts = BitmapFactory.Options().apply { inSampleSize = 4 } // 160 × 106 : assez pour les détecteurs
        val bmp = BitmapFactory.decodeByteArray(f.jpeg, 0, f.jpeg.size, opts) ?: return@mapNotNull null
        val px = IntArray(bmp.width * bmp.height).also { bmp.getPixels(it, 0, bmp.width, 0, 0, bmp.width, bmp.height) }
        lumaGrid(px, bmp.width, bmp.height)
    }
}
