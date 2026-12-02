package dev.zremote.app.ui

import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/*
 * Verre dépoli : les commandes posées sur la visée laissent deviner l'image, floutée, sous un voile sombre.
 * Le fond est connu (image de visée) : chaque panneau redessine la portion d'image qu'il recouvre, floutée
 * par le GPU (RenderEffect, Android 12+). Avant Android 12, voile plus opaque, sans flou.
 */

/** Ce qui se trouve sous les panneaux de verre : image de visée, zone qu'elle occupe et fond d'ambiance. */
@Stable
class GlassBackdrop {
    var image by mutableStateOf<ImageBitmap?>(null)
    /** Repère de la zone de visée (ambiance comprise). */
    var origin by mutableStateOf<LayoutCoordinates?>(null)
    /** Rectangle de l'image nette dans ce repère. */
    var imageRect by mutableStateOf(Rect.Zero)

    /** Dessine le fond tel qu'il est à l'écran (ambiance agrandie et assombrie, puis image nette), dans le repère d'origine. */
    fun DrawScope.paintScene(area: Size) {
        val img = image ?: return
        drawAmbient(img, area)
        if (imageRect.width > 0f) {
            drawImage(img, dstOffset = IntOffset(imageRect.left.roundToInt(), imageRect.top.roundToInt()),
                dstSize = IntSize(imageRect.width.roundToInt(), imageRect.height.roundToInt()))
        }
    }
}

val LocalGlass = staticCompositionLocalOf<GlassBackdrop?> { null }

val GlassBlurSupported = Build.VERSION.SDK_INT >= 31
private val GlassTint = Color(0xFF0E1013)
val GlassEdge = Color.White.copy(alpha = 0.10f)

/** Image recadrée pour remplir [area], assombrie : fond d'ambiance autour de la visée. */
private fun DrawScope.drawAmbient(img: ImageBitmap, area: Size) {
    val scale = maxOf(area.width / img.width, area.height / img.height)
    val w = img.width * scale; val h = img.height * scale
    drawImage(img, dstOffset = IntOffset(((area.width - w) / 2).roundToInt(), ((area.height - h) / 2).roundToInt()),
        dstSize = IntSize(w.roundToInt(), h.roundToInt()))
    drawRect(Color.Black.copy(alpha = 0.55f))
}

/**
 * Fond d'ambiance de la zone de visée : l'image, agrandie et très floutée, déborde autour du cadre
 * (sans recadrer l'image elle-même). Sans flou disponible : graphite uni.
 */
@Composable
fun AmbientBackdrop(image: ImageBitmap?, modifier: Modifier = Modifier) {
    Box(modifier.background(Graphite.base)) {
        if (image != null && GlassBlurSupported) {
            Canvas(Modifier.fillMaxSize().graphicsLayer {
                renderEffect = BlurEffect(48.dp.toPx(), 48.dp.toPx(), TileMode.Clamp); clip = true
            }) { drawAmbient(image, size) }
        }
    }
}

/**
 * Panneau de verre dépoli. Hors d'une zone de visée (pas de [LocalGlass]) : surface translucide simple.
 * @param selected teinte ambre pleine (élément actif d'un groupe)
 */
@Composable
fun Glass(
    modifier: Modifier = Modifier,
    shape: Shape,
    onClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    contentAlignment: Alignment = Alignment.TopStart,
    content: @Composable BoxScope.() -> Unit,
) {
    val glass = LocalGlass.current
    var coords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    Box(
        modifier
            .onGloballyPositioned { coords = it }
            .clip(shape)
            .then(if (onClick != null) Modifier.clickable(enabled = enabled, onClick = onClick) else Modifier),
        contentAlignment = contentAlignment,
    ) {
        val blur = glass != null && GlassBlurSupported && glass.image != null
        if (blur) {
            Canvas(Modifier.matchParentSize().graphicsLayer {
                renderEffect = BlurEffect(36.dp.toPx(), 36.dp.toPx(), TileMode.Clamp); clip = true
            }) {
                val o = glass!!.origin; val c = coords
                if (o != null && c != null && o.isAttached && c.isAttached) {
                    val at = o.localPositionOf(c, Offset.Zero)
                    translate(-at.x, -at.y) { with(glass) { paintScene(Size(o.size.width.toFloat(), o.size.height.toFloat())) } }
                }
            }
        }
        Box(Modifier.matchParentSize().background(GlassTint.copy(alpha = if (blur) 0.40f else 0.78f)).border(1.dp, GlassEdge, shape))
        content()
    }
}

/**
 * Forme festonnée de Material 3 Expressive (« cookie ») : [lobes] ondulations de profondeur [depth]
 * (part du rayon). Profondeur 0 : cercle — le déclencheur s'arrondit à l'appui.
 */
class ScallopShape(private val lobes: Int = 9, private val depth: Float = 0.07f) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val c = Offset(size.width / 2, size.height / 2)
        val r = minOf(size.width, size.height) / 2 / (1 + depth)
        val path = Path()
        val steps = lobes * 12
        for (i in 0..steps) {
            val t = 2 * PI * i / steps
            val rr = r * (1 + depth * cos(lobes * t)).toFloat()
            val p = Offset(c.x + rr * cos(t).toFloat(), c.y + rr * sin(t).toFloat())
            if (i == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
        }
        path.close()
        return Outline.Generic(path)
    }
    override fun equals(other: Any?) = other is ScallopShape && other.lobes == lobes && other.depth == depth
    override fun hashCode() = lobes * 31 + depth.hashCode()
}
