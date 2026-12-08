package dev.zremote.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Jeu d'icônes de l'application : tracé unique de 1,8 sur une grille de 24, extrémités arrondies.
 * Dessinées ici plutôt que tirées d'une bibliothèque : une seule famille, cohérente, sans dépendance.
 */
object ZIcons {
    private fun icon(name: String, block: PathBuilder.() -> Unit) =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).path(
            stroke = SolidColor(Color.Black), strokeLineWidth = 1.8f,
            strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round, pathBuilder = block,
        ).build()

    private fun PathBuilder.circle(cx: Float, cy: Float, r: Float) {
        moveTo(cx - r, cy)
        arcTo(r, r, 0f, false, true, cx + r, cy)
        arcTo(r, r, 0f, false, true, cx - r, cy)
        close()
    }

    private fun PathBuilder.roundRect(l: Float, t: Float, r: Float, b: Float, rad: Float) {
        moveTo(l + rad, t); lineTo(r - rad, t); arcTo(rad, rad, 0f, false, true, r, t + rad)
        lineTo(r, b - rad); arcTo(rad, rad, 0f, false, true, r - rad, b)
        lineTo(l + rad, b); arcTo(rad, rad, 0f, false, true, l, b - rad)
        lineTo(l, t + rad); arcTo(rad, rad, 0f, false, true, l + rad, t); close()
    }

    /** Quitter : symbole marche/arrêt. */
    val Power = icon("power") {
        moveTo(12f, 3.5f); lineTo(12f, 11.5f)
        moveTo(7.2f, 6.6f); arcTo(7.5f, 7.5f, 0f, true, false, 16.8f, 6.6f)
    }

    val Gallery = icon("gallery") {
        roundRect(3.5f, 4.5f, 20.5f, 19.5f, 2.5f)
        moveTo(3.8f, 16.5f); lineTo(9f, 11.5f); lineTo(13f, 15.2f); lineTo(15.5f, 13f); lineTo(20.2f, 17f)
        circle(15.5f, 8.8f, 1.4f)
    }

    /** Outils : trois curseurs. */
    val Tools = icon("tools") {
        moveTo(4f, 7f); lineTo(20f, 7f); moveTo(4f, 12f); lineTo(20f, 12f); moveTo(4f, 17f); lineTo(20f, 17f)
        circle(9f, 7f, 2f); circle(15f, 12f, 2f); circle(8f, 17f, 2f)
    }

    /** Réglages de l'appli : roue dentée (bloc 12.5). */
    val Settings = icon("settings") {
        circle(12f, 12f, 3f)
        for (k in 0 until 8) {
            val a = k * Math.PI / 4
            val c = kotlin.math.cos(a).toFloat(); val s = kotlin.math.sin(a).toFloat()
            moveTo(12f + 6f * c, 12f + 6f * s); lineTo(12f + 9f * c, 12f + 9f * s)
        }
        circle(12f, 12f, 6f)
    }

    /** Télécharger : flèche vers un plateau. */
    val Download = icon("download") {
        moveTo(12f, 4f); lineTo(12f, 15f); moveTo(7.5f, 10.5f); lineTo(12f, 15f); lineTo(16.5f, 10.5f); moveTo(5f, 19.5f); lineTo(19f, 19.5f)
    }

    val Back = icon("back") { moveTo(14.5f, 5.5f); lineTo(8f, 12f); lineTo(14.5f, 18.5f) }

    val Refresh = icon("refresh") {
        moveTo(19.5f, 12f); arcTo(7.5f, 7.5f, 0f, true, true, 17.3f, 6.7f)
        moveTo(18f, 3.5f); lineTo(18f, 7.5f); lineTo(14f, 7.5f)
    }

    val Delete = icon("delete") {
        moveTo(4.5f, 6.5f); lineTo(19.5f, 6.5f)
        moveTo(9.5f, 6.5f); lineTo(9.5f, 4.5f); lineTo(14.5f, 4.5f); lineTo(14.5f, 6.5f)
        moveTo(6.5f, 6.5f); lineTo(7.4f, 19f); arcTo(1.5f, 1.5f, 0f, false, false, 8.9f, 20.4f)
        lineTo(15.1f, 20.4f); arcTo(1.5f, 1.5f, 0f, false, false, 16.6f, 19f); lineTo(17.5f, 6.5f)
        moveTo(10.3f, 10f); lineTo(10.3f, 16.8f); moveTo(13.7f, 10f); lineTo(13.7f, 16.8f)
    }

    val Close = icon("close") { moveTo(6.5f, 6.5f); lineTo(17.5f, 17.5f); moveTo(17.5f, 6.5f); lineTo(6.5f, 17.5f) }

    /** Deux disques superposés : double exposition. */
    val Dexp = icon("dexp") {
        moveTo(15f, 12f); arcToRelative(6f, 6f, 0f, true, true, -12f, 0f); arcToRelative(6f, 6f, 0f, true, true, 12f, 0f)
        moveTo(21f, 12f); arcToRelative(6f, 6f, 0f, true, true, -12f, 0f); arcToRelative(6f, 6f, 0f, true, true, 12f, 0f)
    }

    val Check = icon("check") { moveTo(5f, 12.5f); lineTo(9.8f, 17.2f); lineTo(19f, 7.5f) }

    val ChevronDown = icon("chevron_down") { moveTo(7f, 10f); lineTo(12f, 15f); lineTo(17f, 10f) }

    /** Sortie du plein écran : quatre coins vers l'intérieur. */
    /** Rotation du téléphone. */
    val Rotate = icon("rotate") {
        moveTo(8f, 3.5f); lineTo(16f, 3.5f); quadTo(18f, 3.5f, 18f, 5.5f); lineTo(18f, 18.5f); quadTo(18f, 20.5f, 16f, 20.5f)
        lineTo(8f, 20.5f); quadTo(6f, 20.5f, 6f, 18.5f); lineTo(6f, 5.5f); quadTo(6f, 3.5f, 8f, 3.5f); close()
        moveTo(21f, 9f); quadTo(23f, 12f, 21f, 15f); moveTo(3f, 9f); quadTo(1f, 12f, 3f, 15f)
    }

    val ChevronRight = icon("chevron_right") { moveTo(9.5f, 6f); lineTo(15.5f, 12f); lineTo(9.5f, 18f) }

    /** Étincelle : suggestion de l'assistant. */
    val Spark = icon("spark") {
        moveTo(12f, 3f); quadTo(13f, 10f, 20f, 12f); quadTo(13f, 14f, 12f, 21f); quadTo(11f, 14f, 4f, 12f); quadTo(11f, 10f, 12f, 3f); close()
    }

    /** Looks : deux cercles qui se chevauchent (deux rendus d'une même image). */
    val Look = icon("look") {
        moveTo(15f, 12f); arcTo(6f, 6f, 0f, true, true, 3f, 12f); arcTo(6f, 6f, 0f, true, true, 15f, 12f)
        moveTo(21f, 12f); arcTo(6f, 6f, 0f, true, true, 9f, 12f); arcTo(6f, 6f, 0f, true, true, 21f, 12f)
    }

    val Pause = icon("pause") { moveTo(9f, 6f); lineTo(9f, 18f); moveTo(15f, 6f); lineTo(15f, 18f) }

    val Play = icon("play") { moveTo(8f, 5.5f); lineTo(18.5f, 12f); lineTo(8f, 18.5f); close() }

    val Wifi = icon("wifi") {
        moveTo(3.5f, 9.5f); arcTo(12f, 12f, 0f, false, true, 20.5f, 9.5f)
        moveTo(6.5f, 12.8f); arcTo(7.8f, 7.8f, 0f, false, true, 17.5f, 12.8f)
        moveTo(9.4f, 16f); arcTo(3.8f, 3.8f, 0f, false, true, 14.6f, 16f)
        circle(12f, 19f, 0.6f)
    }

    val Alert = icon("alert") {
        circle(12f, 12f, 8.5f)
        moveTo(12f, 7.8f); lineTo(12f, 12.8f)
        circle(12f, 16.2f, 0.4f)
    }

    /** Liaison USB : trident. */
    val Usb = icon("usb") {
        moveTo(12f, 18f); lineTo(12f, 4f)
        moveTo(9.8f, 6.4f); lineTo(12f, 4f); lineTo(14.2f, 6.4f)
        moveTo(12f, 14.5f); lineTo(7.5f, 11.8f); lineTo(7.5f, 9.6f)
        moveTo(12f, 12.5f); lineTo(16.5f, 10f); lineTo(16.5f, 8.4f)
        circle(7.5f, 8.4f, 1.2f)
        moveTo(15.4f, 6.2f); lineTo(17.6f, 6.2f); lineTo(17.6f, 8.4f); lineTo(15.4f, 8.4f); close()
        circle(12f, 19.6f, 1.6f)
    }

    /** Mise au point : coins de collimateur et point central. */
    val Focus = icon("focus") {
        moveTo(4f, 9f); lineTo(4f, 4f); lineTo(9f, 4f)
        moveTo(15f, 4f); lineTo(20f, 4f); lineTo(20f, 9f)
        moveTo(20f, 15f); lineTo(20f, 20f); lineTo(15f, 20f)
        moveTo(9f, 20f); lineTo(4f, 20f); lineTo(4f, 15f)
        circle(12f, 12f, 1.6f)
    }

    // --- Scènes du mode Simple ---

    /** Automatique : éclat. */
    val SceneAuto = icon("scene_auto") {
        moveTo(12f, 3.5f); lineTo(13.8f, 10.2f); lineTo(20.5f, 12f); lineTo(13.8f, 13.8f)
        lineTo(12f, 20.5f); lineTo(10.2f, 13.8f); lineTo(3.5f, 12f); lineTo(10.2f, 10.2f); close()
    }

    val ScenePortrait = icon("scene_portrait") {
        circle(12f, 8.5f, 3.6f)
        moveTo(4.8f, 20f); arcTo(7.2f, 7f, 0f, false, true, 19.2f, 20f)
    }

    val SceneLandscape = icon("scene_landscape") {
        moveTo(2.8f, 18.5f); lineTo(9f, 9f); lineTo(13f, 14.5f); lineTo(15.5f, 11.5f); lineTo(21.2f, 18.5f); close()
        circle(17f, 6.2f, 1.8f)
    }

    /** Sport : sujet rapide et traînée. */
    val SceneSport = icon("scene_sport") {
        circle(15.5f, 12f, 4.5f)
        moveTo(3f, 8.5f); lineTo(8.5f, 8.5f); moveTo(2f, 12f); lineTo(8f, 12f); moveTo(3f, 15.5f); lineTo(8.5f, 15.5f)
    }

    val SceneAnimals = icon("scene_animals") {
        moveTo(12f, 12.5f)
        arcTo(3.6f, 3.4f, 0f, false, true, 15.8f, 16.6f)
        arcTo(2.2f, 2.2f, 0f, false, true, 12f, 18.6f)
        arcTo(2.2f, 2.2f, 0f, false, true, 8.2f, 16.6f)
        arcTo(3.6f, 3.4f, 0f, false, true, 12f, 12.5f); close()
        circle(7f, 10.5f, 1.6f); circle(10.2f, 6.8f, 1.6f); circle(13.8f, 6.8f, 1.6f); circle(17f, 10.5f, 1.6f)
    }

    val SceneLowLight = icon("scene_lowlight") {
        moveTo(19.5f, 14.2f)
        arcTo(8f, 8f, 0f, true, true, 9.8f, 4.5f)
        arcTo(6.3f, 6.3f, 0f, false, false, 19.5f, 14.2f); close()
    }

    fun scene(id: String): ImageVector = when (id) {
        "portrait" -> ScenePortrait
        "landscape" -> SceneLandscape
        "sport" -> SceneSport
        "animals" -> SceneAnimals
        "lowlight" -> SceneLowLight
        else -> SceneAuto
    }
}

/** Marque de l'application : diaphragme à six lames, ouverture au centre. */
@Composable
fun ApertureMark(size: Dp, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) {
        val c = Offset(this.size.width / 2, this.size.height / 2)
        val r = this.size.minDimension / 2 * 0.92f
        val sw = this.size.minDimension * 0.07f
        drawCircle(color, r, c, style = Stroke(sw))
        val inner = r * 0.42f
        // Chaque lame : du bord de l'ouverture hexagonale vers le cercle, en tournant
        for (k in 0 until 6) {
            val a = (k * 60.0 - 90.0) * PI / 180
            val b = ((k + 1) * 60.0 - 90.0) * PI / 180
            val p = Offset(c.x + inner * cos(a).toFloat(), c.y + inner * sin(a).toFloat())
            val q = Offset(c.x + inner * cos(b).toFloat(), c.y + inner * sin(b).toFloat())
            val t = Offset(p.x + (q.x - p.x) * 3.1f, p.y + (q.y - p.y) * 3.1f)
            val dx = t.x - c.x; val dy = t.y - c.y
            val len = kotlin.math.sqrt(dx * dx + dy * dy)
            drawLine(color, p, Offset(c.x + dx / len * r, c.y + dy / len * r), sw * 0.8f, StrokeCap.Round)
        }
        val hex = Path().apply {
            for (k in 0 until 6) {
                val a = (k * 60.0 - 90.0) * PI / 180
                val pt = Offset(c.x + inner * cos(a).toFloat(), c.y + inner * sin(a).toFloat())
                if (k == 0) moveTo(pt.x, pt.y) else lineTo(pt.x, pt.y)
            }
            close()
        }
        drawPath(hex, color, style = Stroke(sw * 0.8f, join = StrokeJoin.Round))
    }
}

/** Jauge de batterie : contour, borne, remplissage proportionnel (rouge sous 15 %). */
@Composable
fun BatteryGauge(level: Int?, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.size(22.dp, 12.dp)) {
        val sw = 1.4.dp.toPx()
        val body = Size(size.width - 3.dp.toPx(), size.height)
        drawRoundRect(color, Offset.Zero + Offset(sw / 2, sw / 2), Size(body.width - sw, body.height - sw), CornerRadius(2.5.dp.toPx()), style = Stroke(sw))
        drawRoundRect(color, Offset(body.width + 0.6.dp.toPx(), size.height * 0.3f), Size(1.8.dp.toPx(), size.height * 0.4f), CornerRadius(1.dp.toPx()))
        if (level != null) {
            val pad = sw + 1.2.dp.toPx()
            val w = (body.width - 2 * pad) * (level.coerceIn(0, 100) / 100f)
            drawRoundRect(if (level < 15) ErrorRed else color, Offset(pad, pad), Size(w, size.height - 2 * pad), CornerRadius(1.dp.toPx()))
        }
    }
}
