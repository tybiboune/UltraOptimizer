package dev.zremote.app.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import dev.zremote.app.R
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

/*
 * Monde visuel « instrument expressif » (Material 3 Expressive) : graphite chaud, une seule couleur d'accent (ambre) réservée à l'état actif
 * et à l'action principale, chiffres à chasse fixe pour les valeurs d'exposition. Thème sombre fixe :
 * lisible en extérieur comme de nuit, sans éblouir le photographe ni fausser la lecture de l'image.
 */

val Amber = Color(0xFFF2C230)
val OkGreen = Color(0xFF5BD46B)
val ErrorRed = Color(0xFFFF5A4F)

/** Teintes de fond, de la plus profonde à la plus haute (élévation tonale). */
object Graphite {
    val base = Color(0xFF0A0B0D)
    val low = Color(0xFF121418)
    val mid = Color(0xFF181B20)
    val high = Color(0xFF1F2329)
    val highest = Color(0xFF282D34)
    val line = Color(0xFF353B44)
    val lineSoft = Color(0xFF262B32)
}

private val scheme = darkColorScheme(
    primary = Amber,
    onPrimary = Color(0xFF1A1406),
    primaryContainer = Color(0xFF3B300B),
    onPrimaryContainer = Color(0xFFFFE08A),
    secondary = Color(0xFFC9CED6),
    onSecondary = Color(0xFF1A1D22),
    secondaryContainer = Graphite.highest,
    onSecondaryContainer = Color(0xFFE9EBEE),
    tertiary = OkGreen,
    onTertiary = Color(0xFF07210C),
    background = Graphite.base,
    onBackground = Color(0xFFE9EBEE),
    surface = Graphite.base,
    onSurface = Color(0xFFE9EBEE),
    surfaceVariant = Graphite.high,
    onSurfaceVariant = Color(0xFFA9AFB8),
    surfaceContainerLowest = Color.Black,
    surfaceContainerLow = Graphite.low,
    surfaceContainer = Graphite.mid,
    surfaceContainerHigh = Graphite.high,
    surfaceContainerHighest = Graphite.highest,
    surfaceBright = Color(0xFF30363E),
    surfaceDim = Graphite.base,
    outline = Graphite.line,
    outlineVariant = Graphite.lineSoft,
    inverseSurface = Color(0xFFE9EBEE),
    inverseOnSurface = Graphite.low,
    error = ErrorRed,
    onError = Color(0xFF2A0603),
    errorContainer = Color(0xFF3A1210),
    onErrorContainer = Color(0xFFFFC9C4),
    scrim = Color.Black,
)

/** Chiffres à chasse fixe : une valeur qui change ne fait pas sauter ses voisines. */
private const val TNUM = "tnum"

/** Roboto Flex, police variable embarquée (axes graisse et largeur), sous licence OFL. */
@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
private fun flex(width: Float) = FontFamily(
    listOf(300, 400, 500, 600, 700, 800).map { w ->
        Font(R.font.roboto_flex, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w), FontVariation.width(width)))
    },
)

/** Interface : largeur normale. */
val UiFont = flex(100f)
/** Titres expressifs : légèrement resserrés. */
val DisplayFont = flex(88f)
/** Valeurs d'exposition : étroites, comme l'écran de contrôle du boîtier. */
val ValueFont = flex(56f)

private val base = Typography()
private fun TextStyle.ui(weight: FontWeight? = null, tnum: Boolean = false) =
    copy(fontFamily = UiFont, fontWeight = weight ?: fontWeight, fontFeatureSettings = if (tnum) TNUM else fontFeatureSettings)
private val typography = Typography(
    displayLarge = base.displayLarge.copy(fontFamily = DisplayFont, fontWeight = FontWeight.ExtraBold),
    displayMedium = base.displayMedium.copy(fontFamily = DisplayFont, fontWeight = FontWeight.ExtraBold),
    displaySmall = base.displaySmall.copy(fontFamily = DisplayFont, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.01).em),
    headlineLarge = base.headlineLarge.copy(fontFamily = DisplayFont, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.01).em),
    headlineMedium = base.headlineMedium.copy(fontFamily = DisplayFont, fontWeight = FontWeight.Bold, letterSpacing = (-0.01).em),
    headlineSmall = base.headlineSmall.copy(fontFamily = DisplayFont, fontWeight = FontWeight.Bold),
    titleLarge = base.titleLarge.ui(FontWeight.Bold),
    titleMedium = base.titleMedium.ui(FontWeight.SemiBold, tnum = true),
    titleSmall = base.titleSmall.ui(FontWeight.SemiBold, tnum = true),
    bodyLarge = base.bodyLarge.ui(),
    bodyMedium = base.bodyMedium.ui(),
    bodySmall = base.bodySmall.ui().copy(lineHeight = 17.sp),
    labelLarge = base.labelLarge.ui(FontWeight.SemiBold, tnum = true),
    labelMedium = base.labelMedium.ui(FontWeight.Medium, tnum = true),
    labelSmall = base.labelSmall.ui(FontWeight.Medium, tnum = true).copy(letterSpacing = 0.3.sp),
)

/** Valeur d'exposition affichée en grand (lecture d'un coup d'œil, comme l'écran de contrôle du boîtier). */
val ReadoutStyle = TextStyle(fontFamily = ValueFont, fontSize = 28.sp, lineHeight = 30.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = TNUM)
/** Petite étiquette en capitales au-dessus d'une valeur (OUVERTURE, VITESSE…). */
val CapsLabel = TextStyle(fontFamily = UiFont, fontSize = 10.sp, lineHeight = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.08.em)

private val shapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp),
)

@Composable
fun ZRemoteTheme(content: @Composable () -> Unit) =
    MaterialTheme(colorScheme = scheme, typography = typography, shapes = shapes, content = content)
