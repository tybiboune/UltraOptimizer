package dev.zremote.camera

import java.util.stream.IntStream
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Couleur ou poids par couche (r, g, b), de 0 à 1 en général. */
data class Rgb(val r: Float, val g: Float, val b: Float) {
    operator fun get(i: Int) = when (i) { 0 -> r; 1 -> g; else -> b }
}

/**
 * Recette d'un look : réglages d'une chaîne de rendu unique, la même pour la visée, les vignettes et la pleine
 * définition (portage de la maquette docs/maquettes/looks.html).
 * Couleur : température, teinte, mélangeur, noir et blanc, lift/gamma/gain, contraste, épaule, saturation, retenue des
 * couleurs vives, couleur par teinte, densité, virage, noirs délavés.
 * Matière et optique : halo, lueur, clarté, voile de pellicule périmée, fuite de lumière, grain, vignettage, miniature,
 * couleur partielle, cadre.
 */
data class LookParams(
    val lift: Rgb = Rgb(0f, 0f, 0f), val gam: Rgb = Rgb(1f, 1f, 1f), val gain: Rgb = Rgb(1f, 1f, 1f),
    val con: Float = 0f, val sat: Float = 1f, val temp: Float = 0f, val tint: Float = 0f, val fade: Float = 0f, val shoulder: Float = 0f,
    val shT: Rgb = Tones.NEUTRAL, val shA: Float = 0f, val hiT: Rgb = Tones.NEUTRAL, val hiA: Float = 0f,
    val grain: Float = 0f, val gsize: Float = 1.5f, val vig: Float = 0f, val vigR: Float = .45f, val halo: Float = 0f,
    val leak: Float = 0f, val leakType: Int = 0, val leakFlipX: Boolean = false, val leakFlipY: Boolean = false,
    /** Variante tirée au sort de la fuite ; 0 = composition d'origine. */
    val leakSeed: Int = 0,
    /** 0 aucun, 1 instantané (cadre blanc), 2 bord de film. */
    val frame: Int = 0,
    val mono: Float = 0f, val monoW: Rgb = Rgb(.299f, .587f, .114f),
    /** Mélangeur de couches, 9 coefficients par lignes (sortie r, g, b) ; null : identité. */
    val mix: List<Float>? = null,
    /** Ambiance d'une photo de référence : l'image est ramenée à ses moyennes et écarts (Y, Cb, Cr) ; null : sans. */
    val ref: LookStats? = null,
    /**
     * Couleur par teinte, 8 plages ([HueBands]) : décalage de teinte (−1..1 = ±29°), saturation et luminosité (−1..1),
     * comme les simulations qui ont une courbe propre à chaque couleur.
     */
    val hH: List<Float> = HueBands.ZERO, val hS: List<Float> = HueBands.ZERO, val hL: List<Float> = HueBands.ZERO,
    /** Densité : les couleurs très saturées s'assombrissent (toutes, puis les bleus seuls). */
    val dens: Float = 0f, val densB: Float = 0f,
    /** Retenue des couleurs vives : plus une couleur est saturée, plus elle est contenue. */
    val comp: Float = 0f,
    /** Clarté : contraste local des tons moyens (négatif : adoucit). */
    val clar: Float = 0f,
    /** Lueur : les hautes lumières au-dessus du seuil [glowT] diffusent largement, en blanc. */
    val glow: Float = 0f, val glowT: Float = .6f,
    /** Miniature : flou croissant au-dessus et au-dessous d'une bande nette centrée sur [tiltY] (fraction depuis le haut). */
    val tilt: Float = 0f, val tiltY: Float = .5f,
    /** Voile irrégulier de pellicule périmée, teinté [motT]. */
    val mottle: Float = 0f, val motT: Rgb = Tones.NEUTRAL,
    /** Couleur partielle : noir et blanc ([pcA]) sauf la teinte [pcH] (0..1), à ± [pcW] tour près. */
    val pcA: Float = 0f, val pcH: Float = 0f, val pcW: Float = .08f,
    /** Grain plus marqué dans les ombres (0 : surtout les tons moyens ; 1 : comme un film N&B). */
    val gsh: Float = 0f,
) {
    /** La chaîne ne change rien (look « Naturel »). */
    val neutral get() = this == LookParams()

    /** Couleur par teinte utilisée. */
    val hueOn get() = hH.any { it != 0f } || hS.any { it != 0f } || hL.any { it != 0f }

    /** Type du look : fixe l'ordre des réglages de la recette ([LookKinds]). */
    val kind get() = LookKinds.of(this)
}

/** Les 8 plages de teinte : centres (fraction de tour) rouge, orange, jaune, vert, cyan, bleu, violet, magenta. */
object HueBands {
    val CENTERS = floatArrayOf(0f, .0833f, .1667f, .3333f, .5f, .6111f, .75f, .8889f)
    val ZERO: List<Float> = List(8) { 0f }
    /** Couleur d'affichage de chaque plage (ARGB). */
    val SWATCH = intArrayOf(0xFFE0403A.toInt(), 0xFFEC8A2E.toInt(), 0xFFE8D23A.toInt(), 0xFF4FB04A.toInt(), 0xFF3AC0C8.toInt(), 0xFF3A6EE0.toInt(), 0xFF8A4AD8.toInt(), 0xFFD84AA8.toInt())
    const val RED = 0; const val ORANGE = 1; const val YELLOW = 2; const val GREEN = 3; const val CYAN = 4; const val BLUE = 5; const val PURPLE = 6; const val MAGENTA = 7

    /** Tableau de 8 valeurs à partir de paires (plage, valeur). */
    fun of(vararg v: Pair<Int, Float>): List<Float> = FloatArray(8).also { a -> v.forEach { (i, x) -> a[i] = x } }.toList()

    /** Plage la plus proche d'une teinte (0..1). */
    fun nearest(h: Float): Int {
        var best = 0; var bd = 2f
        CENTERS.forEachIndexed { i, c -> val d = hdist(h, c); if (d < bd) { bd = d; best = i } }
        return best
    }

    internal fun hdist(a: Float, b: Float): Float { val d = abs(a - b); return min(d, 1f - d) }
}

/** Types de look, déduits de la recette d'origine. */
enum class LookKind { PARTIAL, MINI, MONO, TONED, EXPIRED, LEAK, LIGHT, DETAIL, TONE, COLOR }

/**
 * Ordre de la recette selon le type de look : sections dans l'ordre (les réglages qui font le look en tête), réglages
 * mis en premier dans leur section, sections masquées (sans effet pour ce type). Sections : color, hue, tone, toning,
 * texture, optics, partial. Clés des réglages : noms des champs de [LookParams].
 */
object LookKinds {
    class Spec(val order: List<String>, val lead: List<String>, val hide: Set<String> = emptySet())

    val SPECS: Map<LookKind, Spec> = mapOf(
        LookKind.PARTIAL to Spec(listOf("partial", "tone", "color", "texture", "optics", "toning", "hue"), listOf("pcH", "pcW", "pcA")),
        LookKind.MINI to Spec(listOf("optics", "color", "tone", "texture", "toning", "hue", "partial"), listOf("tilt", "tiltY", "sat", "con")),
        LookKind.MONO to Spec(listOf("tone", "texture", "toning", "optics", "color", "partial"), listOf("con", "grain", "gsh", "gsize", "mono"), setOf("hue")),
        LookKind.TONED to Spec(listOf("toning", "tone", "texture", "optics", "color", "partial"), listOf("shA", "hiA", "con"), setOf("hue")),
        LookKind.EXPIRED to Spec(listOf("texture", "color", "tone", "toning", "optics", "hue", "partial"), listOf("mottle", "grain", "gsize", "tint", "temp", "fade")),
        LookKind.LEAK to Spec(listOf("optics", "texture", "color", "tone", "toning", "hue", "partial"), listOf("leak", "vig", "halo", "grain")),
        LookKind.LIGHT to Spec(listOf("texture", "tone", "color", "toning", "optics", "hue", "partial"), listOf("glow", "glowT", "clar", "halo")),
        LookKind.DETAIL to Spec(listOf("texture", "color", "tone", "toning", "optics", "hue", "partial"), listOf("clar", "grain")),
        LookKind.TONE to Spec(listOf("tone", "toning", "color", "texture", "optics", "hue", "partial"), listOf("con", "fade", "shoulder")),
        LookKind.COLOR to Spec(listOf("color", "hue", "tone", "toning", "texture", "optics", "partial"), listOf("sat", "temp", "tint", "comp", "dens")),
    )

    fun of(p: LookParams): LookKind {
        fun same(c: Rgb) = max(c.r, max(c.g, c.b)) - min(c.r, min(c.g, c.b)) < .05f
        return when {
            p.pcA > 0f -> LookKind.PARTIAL
            p.tilt > 0f -> LookKind.MINI
            p.mono >= .5f -> if (p.shA >= .5f) LookKind.TONED else LookKind.MONO
            p.mottle > 0f -> LookKind.EXPIRED
            p.leak > 0f -> LookKind.LEAK
            p.glow > 0f || p.halo >= .2f -> LookKind.LIGHT
            p.clar >= .5f -> LookKind.DETAIL
            // tonalité : courbe ou noirs relevés identiques sur les trois couches (sinon travail de couleur, ex. croisé)
            (same(p.gam) && abs(p.gam.r - 1f) > .15f) || (same(p.lift) && p.lift.r >= .06f) -> LookKind.TONE
            else -> LookKind.COLOR
        }
    }
}

/**
 * Ambiance d'une image : moyenne [m] et écart type [sd] de la luminance et des deux différences de couleur
 * (Y, (b−Y)·.564, (r−Y)·.713), mesurés sur une version réduite à 64 px de large.
 */
data class LookStats(val m: Rgb, val sd: Rgb) {
    /** Valeurs arrondies au centième : une visée qui bouge peu garde le même rendu (LUT non recalculée). */
    fun rounded() = LookStats(Rgb(r2(m.r), r2(m.g), r2(m.b)), Rgb(r2(sd.r), r2(sd.g), r2(sd.b)))

    companion object {
        private fun r2(x: Float) = kotlin.math.round(x * 100f) / 100f

        /** Mesure sur des pixels ARGB [w]×[h], un point pris tous les w/64 pixels. */
        fun of(px: IntArray, w: Int, h: Int): LookStats {
            val step = max(1, w / 64)
            val s = DoubleArray(3); val q = DoubleArray(3); var n = 0
            var y = step / 2
            while (y < h) {
                var x = step / 2
                while (x < w) {
                    val c = px[y * w + x]
                    val r = ((c shr 16) and 0xFF) / 255.0; val g = ((c shr 8) and 0xFF) / 255.0; val b = (c and 0xFF) / 255.0
                    val l = .299 * r + .587 * g + .114 * b
                    val v0 = l; val v1 = (b - l) * .564; val v2 = (r - l) * .713
                    s[0] += v0; s[1] += v1; s[2] += v2; q[0] += v0 * v0; q[1] += v1 * v1; q[2] += v2 * v2
                    n++
                    x += step
                }
                y += step
            }
            if (n == 0) return LookStats(Rgb(.5f, 0f, 0f), Rgb(.2f, .05f, .05f))
            val m = DoubleArray(3) { s[it] / n }
            val sd = DoubleArray(3) { sqrt(max(1e-6, q[it] / n - m[it] * m[it])) }
            return LookStats(Rgb(m[0].toFloat(), m[1].toFloat(), m[2].toFloat()), Rgb(sd[0].toFloat(), sd[1].toFloat(), sd[2].toFloat()))
        }
    }
}

/** Teintes de virage proposées dans la recette. */
object Tones {
    val NEUTRAL = Rgb(.5f, .5f, .5f)
    val COLD = Rgb(.32f, .45f, .62f)
    val TEAL = Rgb(.2f, .52f, .55f)
    val GREEN = Rgb(.38f, .58f, .4f)
    val WARM = Rgb(.7f, .55f, .38f)
    val ORANGE = Rgb(.78f, .52f, .3f)
    val MAGENTA = Rgb(.62f, .4f, .6f)
    val ALL = listOf(COLD, TEAL, GREEN, WARM, ORANGE, MAGENTA)
}

/** Un look : recette nommée ; [custom] pour ceux créés par l'utilisateur. */
data class Look(val id: String, val name: Txt, val description: Txt, val params: LookParams, val custom: Boolean = false)

object Looks {
    private const val RED = HueBands.RED; private const val ORANGE = HueBands.ORANGE; private const val YELLOW = HueBands.YELLOW
    private const val GREEN = HueBands.GREEN; private const val CYAN = HueBands.CYAN; private const val BLUE = HueBands.BLUE
    private const val PURPLE = HueBands.PURPLE; private const val MAGENTA = HueBands.MAGENTA
    const val NATURAL = "nat"

    /** Les dix fuites de lumière, dans l'ordre de [LookParams.leakType]. */
    val LEAKS = listOf(
        Txt("Coin chaud", "Warm corner"), Txt("Bord de pellicule", "Film edge"), Txt("Rayures", "Streaks"),
        Txt("Prisme", "Prism"), Txt("Fin de rouleau", "End of roll"), Txt("Halo double", "Double glow"),
        Txt("Rayon", "Beam"), Txt("Reflet bleu", "Blue flare"), Txt("Taches", "Spots"), Txt("Voile magenta", "Magenta veil"),
    )

    val BUILT_IN = listOf(
        Look(NATURAL, Txt("Naturel", "Natural"), Txt("Aucun look : l'image telle que le boîtier la livre.", "No look: the picture as the camera delivers it."), LookParams()),
        Look("chrome", Txt("Chrome doux", "Soft chrome"), Txt("Couleurs retenues, ombres froides, contraste ferme : reportage, rue.", "Restrained colours, cool shadows, firm contrast: documentary, street."),
            LookParams(sat = .72f, con = .3f, shT = Tones.COLD, shA = .4f, hiT = Tones.WARM, hiA = .15f, fade = .03f, grain = .025f)),
        Look("diapo", Txt("Diapo vive", "Vivid slide"), Txt("Saturée et contrastée comme une diapositive : paysage, ciels.", "Saturated and punchy like slide film: landscapes, skies."),
            LookParams(sat = 1.45f, con = .5f, gam = Rgb(1.04f, 1f, .96f), temp = .05f, vig = .2f, shoulder = .15f)),
        Look("arg", Txt("Argentique 400", "Film 400"), Txt("Peaux chaudes, hautes lumières douces, noirs relevés, grain fin : portrait.", "Warm skin, soft highlights, lifted blacks, fine grain: portraits."),
            LookParams(temp = .12f, sat = .9f, con = -.1f, fade = .06f, shoulder = .5f, hiT = Tones.WARM, hiA = .25f, shT = Rgb(.46f, .5f, .5f), shA = .2f, grain = .04f, gsize = 1.4f, halo = .12f)),
        Look("toy", Txt("Toy cam", "Toy cam"), Txt("Appareil jouet : vignettage profond, couleurs poussées, fuite de lumière.", "Toy camera: deep vignette, pushed colours, light leak."),
            LookParams(sat = 1.35f, con = .6f, lift = Rgb(0f, 0f, .07f), gain = Rgb(1.05f, 1.02f, .86f), vig = .9f, vigR = .22f, leak = .55f, grain = .06f, halo = .2f)),
        Look("cross", Txt("Croisé", "Cross process"), Txt("Traitement croisé : ombres bleues, hautes lumières jaune-vert.", "Cross processing: blue shadows, yellow-green highlights."),
            LookParams(lift = Rgb(0f, .02f, .12f), gam = Rgb(.85f, .9f, 1.25f), gain = Rgb(1f, 1.05f, .8f), con = .5f, sat = 1.25f)),
        Look("cine", Txt("Ciné sarcelle", "Teal cinema"), Txt("Ombres sarcelle, peaux orangées : ambiance cinéma.", "Teal shadows, orange skin: cinema mood."),
            LookParams(shT = Tones.TEAL, shA = .6f, hiT = Tones.ORANGE, hiA = .4f, con = .3f, sat = .95f, vig = .25f)),
        Look("inst", Txt("Instantané", "Instant"), Txt("Photo instantanée : délavée, virage froid, cadre blanc.", "Instant photo: faded, cool cast, white frame."),
            LookParams(fade = .12f, sat = .85f, con = -.15f, shT = Tones.TEAL, shA = .3f, hiT = Tones.WARM, hiA = .2f, frame = 1, grain = .02f, vig = .2f)),
        Look("nbg", Txt("N&B grain", "B&W grain"), Txt("Noir et blanc dur, filtre rouge (ciels sombres), grain marqué.", "Hard black and white, red filter (dark skies), strong grain."),
            LookParams(mono = 1f, monoW = Rgb(.6f, .32f, .08f), con = .65f, grain = .09f, gsize = 2f, vig = .3f, frame = 2)),
        Look("nbd", Txt("N&B doux", "Soft B&W"), Txt("Noir et blanc doux, filtre jaune : peaux lisses, gris riches.", "Soft black and white, yellow filter: smooth skin, rich greys."),
            LookParams(mono = 1f, monoW = Rgb(.42f, .46f, .12f), con = .05f, fade = .05f, shoulder = .4f, grain = .03f)),
        Look("sepia", Txt("Sépia", "Sepia"), Txt("Tirage ancien viré : bruns chauds, vignettage.", "Old toned print: warm browns, vignette."),
            LookParams(mono = 1f, shT = Rgb(.62f, .42f, .25f), shA = .7f, hiT = Rgb(.75f, .65f, .48f), hiA = .45f, fade = .04f, vig = .35f, grain = .03f)),
        Look("ir", Txt("Infrarouge", "Infrared"), Txt("Fausses couleurs infrarouges : végétation rouge, ciel profond.", "False-colour infrared: red foliage, deep sky."),
            LookParams(mix = listOf(0f, 1f, 0f, 1f, 0f, 0f, 0f, 0f, 1f), sat = 1.2f, con = .3f)),
        Look("bleach", Txt("Sans blanchiment", "Bleach bypass"), Txt("Désaturé et très contrasté, argent conservé : drame, métal.", "Desaturated and very contrasty, silver retained: drama, metal."),
            LookParams(sat = .45f, con = .75f, grain = .03f)),
        Look("retro", Txt("Rétro 70", "Retro 70s"), Txt("Tirage jauni des années 70 : délavé, chaud, doux.", "Yellowed 1970s print: faded, warm, soft."),
            LookParams(fade = .1f, gain = Rgb(1f, .95f, .75f), lift = Rgb(.05f, .03f, 0f), sat = .8f, temp = .2f, con = .1f, grain = .04f, vig = .3f)),
        // Inspirés des simulations et filtres décrits dans docs/recherche/fujifilm-looks.md (noms et réglages propres)
        Look("negn", Txt("Négatif neutre", "Neutral negative"), Txt("Négatif de studio : contraste très bas, dégradés doux, couleurs justes et sourdes.", "Studio negative: very low contrast, soft gradations, accurate muted colours."),
            LookParams(con = -.25f, sat = .82f, shoulder = .45f, fade = .02f, hH = hb(CYAN to .4f, ORANGE to .3f), hS = hb(YELLOW to -.15f, GREEN to -.1f))),
        Look("negp", Txt("Négatif portrait", "Portrait negative"), Txt("Négatif plus tenu : ombres présentes même en lumière plate, hautes lumières détaillées.", "Firmer negative: shadows hold even in flat light, detailed highlights."),
            LookParams(con = .1f, sat = .9f, shoulder = .35f, hH = hb(CYAN to .4f, ORANGE to .3f), hS = hb(YELLOW to -.1f))),
        Look("negc", Txt("Négatif grand public", "Consumer negative"), Txt("Pellicule couleur courante : ombres cyan-vert, hautes lumières magenta, rouges francs, contraste couleur par couleur.", "Everyday colour film: cyan-green shadows, magenta highlights, clean reds, contrast colour by colour."),
            LookParams(con = .35f, sat = .92f, fade = .04f, shT = Tones.GREEN, shA = .45f, hiT = Tones.MAGENTA, hiA = .22f, hS = hb(RED to .25f, YELLOW to -.25f, GREEN to -.2f, BLUE to -.25f, PURPLE to -.2f), hL = hb(YELLOW to -.25f, GREEN to -.35f, BLUE to -.2f, PURPLE to -.25f), hH = hb(RED to .15f, GREEN to .25f), dens = .3f, grain = .03f)),
        Look("nost", Txt("Nostalgie couleur", "Colour nostalgia"), Txt("Photo couleur des années 70 : hautes lumières ambrées, ombres chaudes, verts et ciels adoucis.", "1970s colour photo: amber highlights, warm shadows, softened greens and skies."),
            LookParams(con = -.05f, sat = 1.12f, temp = .06f, hiT = Tones.WARM, hiA = .5f, shT = Rgb(.6f, .5f, .4f), shA = .25f, shoulder = .3f, hS = hb(GREEN to -.3f, CYAN to -.3f, BLUE to -.15f), hL = hb(ORANGE to .1f), grain = .03f)),
        Look("reala", Txt("Réaliste", "Realistic"), Txt("Couleurs fidèles mais retenues : plus un sujet est vif, plus sa couleur est contenue ; ombres profondes, bleus nets.", "True but restrained colours: the more vivid a subject, the more its colour is held back; deep shadows, crisp blues."),
            LookParams(comp = .7f, sat = 1.12f, con = .25f, lift = Rgb(-.01f, -.01f, -.01f), hS = hb(BLUE to .15f), hL = hb(BLUE to -.1f), hH = hb(PURPLE to .2f, YELLOW to -.15f))),
        Look("dpdouce", Txt("Diapo douce", "Soft slide"), Txt("Diapositive tendre : couleurs pleines, peaux douces, passage des ombres aux lumières en souplesse.", "Gentle slide film: full colours, soft skin, smooth roll-off from shadows to highlights."),
            LookParams(sat = 1.12f, con = .12f, shoulder = .45f, hS = hb(YELLOW to -.15f, ORANGE to -.15f, GREEN to .12f, BLUE to .12f), hH = hb(CYAN to .3f))),
        Look("forte", Txt("Diapo intense", "Intense slide"), Txt("Plus saturée que la diapo vive mais douce : couchers de soleil, fleurs, automne.", "More saturated than vivid slide yet soft: sunsets, flowers, autumn."),
            LookParams(sat = 1.6f, con = .3f, shoulder = .55f, dens = .55f, densB = .35f, hS = hb(RED to .1f, MAGENTA to .1f), vig = .12f)),
        Look("cinen", Txt("Ciné neutre", "Neutral cinema"), Txt("Pellicule cinéma : tonalité très plate, couleurs sourdes, beaucoup de détail dans les ombres.", "Motion picture film: very flat tones, muted colours, lots of shadow detail."),
            LookParams(con = -.3f, sat = .72f, shoulder = .6f, fade = .02f, hS = hb(GREEN to -.3f, MAGENTA to -.3f, PURPLE to -.3f), shT = Tones.TEAL, shA = .12f)),
        Look("nbp", Txt("N&B portrait", "Portrait B&W"), Txt("Noir et blanc fin, filtre vert : peaux claires et lisses, grain plus présent dans les ombres.", "Fine black and white, green filter: light smooth skin, grain stronger in the shadows."),
            LookParams(mono = 1f, monoW = Rgb(.22f, .68f, .1f), con = .25f, shoulder = .2f, grain = .045f, gsize = 1.6f, gsh = 1f)),
        Look("perv", Txt("Périmé vert", "Expired green"), Txt("Pellicule périmée : voile vert irrégulier, couleurs fanées, noirs bouchés de vert, grain.", "Expired film: patchy green fog, faded colours, green-filled blacks, grain."),
            LookParams(fade = .08f, lift = Rgb(0f, .1f, .05f), gain = Rgb(.9f, 1f, .9f), sat = .66f, con = -.08f, temp = -.08f, tint = -.6f, mottle = .45f, motT = Tones.GREEN, grain = .07f, gsize = 1.8f, vig = .25f)),
        Look("perr", Txt("Périmé rouge", "Expired red"), Txt("Pellicule périmée : dominante magenta-rouge, contraste écrasé, taches de voile.", "Expired film: magenta-red cast, crushed contrast, fog patches."),
            LookParams(fade = .09f, lift = Rgb(.1f, .02f, .05f), gain = Rgb(1f, .84f, .86f), sat = .75f, con = -.12f, temp = .18f, tint = .3f, mottle = .45f, motT = Tones.MAGENTA, grain = .07f, gsize = 1.8f, vig = .3f)),
        Look("pern", Txt("Périmé neutre", "Expired neutral"), Txt("Pellicule périmée sans dominante : délavée, voile irrégulier, grain marqué.", "Expired film without a cast: washed out, patchy fog, strong grain."),
            LookParams(fade = .12f, sat = .6f, con = -.15f, shoulder = .3f, mottle = .4f, grain = .08f, gsize = 1.8f, vig = .25f)),
        Look("glow", Txt("Lueur douce", "Soft glow"), Txt("Les hautes lumières diffusent en douceur, comme un filtre de diffusion devant l'objectif.", "Highlights bloom gently, like a diffusion filter in front of the lens."),
            LookParams(glow = .6f, glowT = .6f, con = -.05f, shoulder = .25f, sat = .95f)),
        Look("flou", Txt("Flou artistique", "Soft focus"), Txt("Image adoucie dans son ensemble, avec un halo lumineux : portrait rêveur.", "Whole picture softened, with a luminous glow: dreamy portrait."),
            LookParams(glow = .55f, glowT = .25f, clar = -.6f, con = -.1f, sat = .9f, fade = .03f)),
        Look("pcol", Txt("Couleur partielle", "Colour accent"), Txt("Tout passe en noir et blanc sauf une couleur : touchez l'image sur la couleur à garder (rouge par défaut).", "Everything turns black and white except one colour: tap the picture on the colour to keep (red by default)."),
            LookParams(pcA = 1f, pcH = 0f, con = .15f)),
        Look("mini", Txt("Miniature", "Miniature"), Txt("Effet maquette : haut et bas flous, couleurs vives, comme un décentrement extrême.", "Scale-model effect: blurred top and bottom, vivid colours, like an extreme tilt lens."),
            LookParams(tilt = .85f, tiltY = .55f, sat = 1.35f, con = .25f)),
        Look("pop", Txt("Pop", "Pop"), Txt("Couleurs saturées et contraste fort : graphique, publicité, street coloré.", "Saturated colours and strong contrast: graphic, advertising, colourful street."),
            LookParams(sat = 1.65f, con = .55f, dens = .2f)),
        Look("hikey", Txt("Clair lumineux", "High key"), Txt("Image claire et peu contrastée : mode, intérieur lumineux, peaux douces.", "Bright, low-contrast picture: fashion, airy interiors, soft skin."),
            LookParams(lift = Rgb(.08f, .08f, .08f), gam = Rgb(.78f, .78f, .8f), con = -.2f, sat = .85f, shoulder = .4f)),
        Look("lokey", Txt("Sombre dramatique", "Low key"), Txt("Image sombre et contrastée : clair-obscur, scène de nuit.", "Dark, contrasty picture: chiaroscuro, night scene."),
            LookParams(gain = Rgb(.82f, .82f, .84f), gam = Rgb(1.3f, 1.3f, 1.28f), con = .45f, sat = .9f, vig = .35f)),
        Look("dyn", Txt("Ton dynamique", "Dynamic tone"), Txt("Détail local poussé et couleurs riches, à la façon d'un HDR.", "Strong local detail and rich colours, HDR style."),
            LookParams(clar = 1f, sat = 1.25f, con = .15f, shoulder = .3f, vig = .2f)),
    )

    fun builtIn(id: String) = BUILT_IN.firstOrNull { it.id == id }

    private fun hb(vararg v: Pair<Int, Float>) = HueBands.of(*v)
}

/** Enregistrement d'une recette en une ligne « clé=valeur;… » (looks personnels retenus d'une séance à l'autre). */
object LookCodec {
    fun encode(p: LookParams): String = buildList {
        fun f(k: String, v: Float) = add("$k=$v")
        fun c(k: String, v: Rgb) = add("$k=${v.r},${v.g},${v.b}")
        c("lift", p.lift); c("gam", p.gam); c("gain", p.gain); f("con", p.con); f("sat", p.sat); f("temp", p.temp); f("tint", p.tint)
        f("fade", p.fade); f("shoulder", p.shoulder); c("shT", p.shT); f("shA", p.shA); c("hiT", p.hiT); f("hiA", p.hiA)
        f("grain", p.grain); f("gsize", p.gsize); f("vig", p.vig); f("vigR", p.vigR); f("halo", p.halo); f("leak", p.leak)
        add("leakType=${p.leakType}"); add("leakFlipX=${p.leakFlipX}"); add("leakFlipY=${p.leakFlipY}"); add("leakSeed=${p.leakSeed}")
        add("frame=${p.frame}"); f("mono", p.mono); c("monoW", p.monoW); p.mix?.let { add("mix=" + it.joinToString(",")) }
        p.ref?.let { c("refM", it.m); c("refSd", it.sd) }
        // Réglages ajoutés ensuite : écrits seulement s'ils servent (lignes courtes, anciennes lignes inchangées)
        val d = LookParams()
        fun l(k: String, v: List<Float>) { if (v.any { it != 0f }) add("$k=" + v.joinToString(",")) }
        fun fo(k: String, v: Float, def: Float) { if (v != def) f(k, v) }
        l("hH", p.hH); l("hS", p.hS); l("hL", p.hL)
        fo("dens", p.dens, d.dens); fo("densB", p.densB, d.densB); fo("comp", p.comp, d.comp); fo("clar", p.clar, d.clar)
        fo("glow", p.glow, d.glow); fo("glowT", p.glowT, d.glowT); fo("tilt", p.tilt, d.tilt); fo("tiltY", p.tiltY, d.tiltY)
        fo("mottle", p.mottle, d.mottle); if (p.motT != d.motT) c("motT", p.motT)
        fo("pcA", p.pcA, d.pcA); fo("pcH", p.pcH, d.pcH); fo("pcW", p.pcW, d.pcW); fo("gsh", p.gsh, d.gsh)
    }.joinToString(";")

    /** Lecture tolérante : une clé inconnue ou illisible garde sa valeur par défaut. */
    fun decode(s: String): LookParams {
        val m = s.split(';').mapNotNull { e -> e.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0].trim() to it[1].trim() } }.toMap()
        val d = LookParams()
        fun f(k: String, def: Float) = m[k]?.toFloatOrNull() ?: def
        fun i(k: String, def: Int) = m[k]?.toIntOrNull() ?: def
        fun b(k: String, def: Boolean) = m[k]?.toBooleanStrictOrNull() ?: def
        fun c(k: String, def: Rgb) = m[k]?.split(',')?.mapNotNull { it.toFloatOrNull() }?.takeIf { it.size == 3 }?.let { Rgb(it[0], it[1], it[2]) } ?: def
        fun l(k: String) = m[k]?.split(',')?.mapNotNull { it.toFloatOrNull() }?.takeIf { it.size == 8 } ?: HueBands.ZERO
        return LookParams(
            lift = c("lift", d.lift), gam = c("gam", d.gam), gain = c("gain", d.gain), con = f("con", d.con), sat = f("sat", d.sat),
            temp = f("temp", d.temp), tint = f("tint", d.tint), fade = f("fade", d.fade), shoulder = f("shoulder", d.shoulder),
            shT = c("shT", d.shT), shA = f("shA", d.shA), hiT = c("hiT", d.hiT), hiA = f("hiA", d.hiA), grain = f("grain", d.grain),
            gsize = f("gsize", d.gsize), vig = f("vig", d.vig), vigR = f("vigR", d.vigR), halo = f("halo", d.halo), leak = f("leak", d.leak),
            leakType = i("leakType", d.leakType).coerceIn(0, 9), leakFlipX = b("leakFlipX", d.leakFlipX), leakFlipY = b("leakFlipY", d.leakFlipY),
            leakSeed = i("leakSeed", d.leakSeed), frame = i("frame", d.frame).coerceIn(0, 2), mono = f("mono", d.mono), monoW = c("monoW", d.monoW),
            mix = m["mix"]?.split(',')?.mapNotNull { it.toFloatOrNull() }?.takeIf { it.size == 9 },
            ref = if (m.containsKey("refM") && m.containsKey("refSd")) LookStats(c("refM", Rgb(.5f, 0f, 0f)), c("refSd", Rgb(.2f, .05f, .05f))) else null,
            hH = l("hH"), hS = l("hS"), hL = l("hL"),
            dens = f("dens", d.dens), densB = f("densB", d.densB), comp = f("comp", d.comp), clar = f("clar", d.clar),
            glow = f("glow", d.glow), glowT = f("glowT", d.glowT), tilt = f("tilt", d.tilt), tiltY = f("tiltY", d.tiltY),
            mottle = f("mottle", d.mottle), motT = c("motT", d.motT),
            pcA = f("pcA", d.pcA), pcH = f("pcH", d.pcH), pcW = f("pcW", d.pcW), gsh = f("gsh", d.gsh),
        )
    }
}

private fun clamp01(x: Float) = if (x < 0f) 0f else if (x > 1f) 1f else x
private fun smooth(e0: Float, e1: Float, x: Float): Float { val t = clamp01((x - e0) / (e1 - e0)); return t * t * (3f - 2f * t) }
private fun fract(x: Float) = x - floor(x)
private fun mixf(a: Float, b: Float, t: Float) = a + (b - a) * t

/**
 * Rendu d'une recette sur des pixels ARGB. Les couleurs passent par une LUT 3D calculée une fois (33³) ;
 * fuite, vignettage, grain et halo sont calculés par position. Le cadre instantané (géométrie) est composé par l'appelant.
 */
class LookRenderer(val params: LookParams, val current: LookStats? = null) {
    /** Transfert d'ambiance (échelle et décalage par composante Y, Cb, Cr) ; null si la recette n'a pas de référence. */
    private val xfer: FloatArray? = params.ref?.let { ref ->
        val cur = current ?: return@let null
        FloatArray(6).also { t ->
            for (i in 0..2) {
                t[i] = (ref.sd[i] / max(.01f, cur.sd[i])).coerceIn(.4f, 2f)
                t[3 + i] = ref.m[i] - cur.m[i] * t[i]
            }
        }
    }
    private val hueOn = params.hueOn

    /** Transfert d'ambiance (Y, Cb, Cr : trois échelles puis trois décalages), pour la cuisson de la LUT sur le GPU. */
    val transfer: FloatArray? get() = xfer?.copyOf()
    private val n = LUT_SIZE
    /**
     * LUT calculée au premier besoin sur le CPU (calcul CPU, ou GPU sans cible flottante) : quand le GPU cuit la LUT
     * lui-même, rien n'est calculé ici.
     */
    private val lut by lazy {
        FloatArray(n * n * n * 3).also { t ->
            val out = FloatArray(3); val hsv = FloatArray(3)
            for (b in 0 until n) for (g in 0 until n) for (r in 0 until n) {
                color(r / (n - 1f), g / (n - 1f), b / (n - 1f), out, hsv)
                val i = ((b * n + g) * n + r) * 3
                t[i] = out[0]; t[i + 1] = out[1]; t[i + 2] = out[2]
            }
        }
    }

    /** Partie couleur de la chaîne (fonction look() de la maquette) ; [hsv] : tampon de travail propre à l'appelant. */
    fun color(r0: Float, g0: Float, b0: Float, out: FloatArray, hsv: FloatArray = FloatArray(3)) {
        val p = params
        var r = r0; var g = g0; var b = b0
        xfer?.let { t ->
            val l = r * .299f + g * .587f + b * .114f
            val y = l * t[0] + t[3]; val cb = (b - l) * .564f * t[1] + t[4]; val cr = (r - l) * .713f * t[2] + t[5]
            r = y + 1.403f * cr; g = y - .344f * cb - .714f * cr; b = y + 1.773f * cb
        }
        r *= 1f + p.temp * .12f + p.tint * .03f
        g *= 1f - p.tint * .06f
        b *= 1f - p.temp * .12f + p.tint * .03f
        p.mix?.let { m -> val nr = m[0] * r + m[1] * g + m[2] * b; val ng = m[3] * r + m[4] * g + m[5] * b; val nb = m[6] * r + m[7] * g + m[8] * b; r = nr; g = ng; b = nb }
        if (p.mono > 0f) { val y = r * p.monoW.r + g * p.monoW.g + b * p.monoW.b; r = mixf(r, y, p.mono); g = mixf(g, y, p.mono); b = mixf(b, y, p.mono) }
        val c = floatArrayOf(clamp01(r), clamp01(g), clamp01(b))
        for (i in 0..2) {
            var v = p.lift[i] + (p.gain[i] - p.lift[i]) * c[i].pow(p.gam[i])
            v += p.con * (smooth(0f, 1f, v) - v)
            v = v * (1f + p.shoulder) / (1f + p.shoulder * v)
            c[i] = v
        }
        var l = c[0] * .299f + c[1] * .587f + c[2] * .114f
        for (i in 0..2) c[i] = mixf(l, c[i], p.sat)
        if (p.comp > 0f) {
            // Retenue des couleurs vives : plus une couleur est saturée, plus elle est contenue
            val s = sqrt((c[0] - l) * (c[0] - l) + (c[1] - l) * (c[1] - l) + (c[2] - l) * (c[2] - l))
            val f = 1f / (1f + p.comp * s * 2.5f)
            for (i in 0..2) c[i] = l + (c[i] - l) * f
        }
        if (hueOn || p.dens > 0f || p.densB > 0f) {
            rgbToHsv(clamp01(c[0]), clamp01(c[1]), clamp01(c[2]), hsv)
            var h = hsv[0]; var s = hsv[1]; var v = hsv[2]
            val amt = smooth(0f, .25f, s)
            if (hueOn) {
                var wt = 0f; var dh = 0f; var ds = 0f; var dl = 0f
                for (i in 0..7) {
                    val d = HueBands.hdist(h, HueBands.CENTERS[i]) / .06f
                    val w = exp(-d * d)
                    wt += w; dh += w * p.hH[i]; ds += w * p.hS[i]; dl += w * p.hL[i]
                }
                wt = max(wt, 1e-3f)
                h = fract(h + dh / wt * .08f * amt)
                s = clamp01(s * (1f + ds / wt * amt))
                v *= 1f + dl / wt * .35f * amt
            }
            // Densité : les couleurs très saturées s'assombrissent (plus de modelé, moins d'aplats) ; version bleus seuls
            val db = HueBands.hdist(h, .61f) / .07f
            v *= 1f - p.dens * .3f * smooth(.25f, .9f, s) - p.densB * .3f * exp(-db * db) * smooth(.1f, .6f, s)
            hsvToRgb(h, s, v, c)
            l = c[0] * .299f + c[1] * .587f + c[2] * .114f
        }
        val ws = 1f - smooth(0f, .55f, l); val wh = smooth(.45f, 1f, l)
        for (i in 0..2) {
            val v = c[i] + (p.shT[i] - .5f) * p.shA * ws * .7f + (p.hiT[i] - .5f) * p.hiA * wh * .7f
            out[i] = mixf(p.fade, 1f, clamp01(v))
        }
    }

    /** LUT 3D de la recette ([LUT_SIZE]³ couleurs r, g, b ; r varie le plus vite), calculée sur le CPU : secours du GPU. */
    val lutData: FloatArray get() = lut

    private fun lutAt(r: Float, g: Float, b: Float, out: FloatArray) {
        val t = lut
        val m = n - 1
        val fr = r * m; val fg = g * m; val fb = b * m
        val ir = min(fr.toInt(), m - 1); val ig = min(fg.toInt(), m - 1); val ib = min(fb.toInt(), m - 1)
        val dr = fr - ir; val dg = fg - ig; val db = fb - ib
        val i000 = ((ib * n + ig) * n + ir) * 3
        val sR = 3; val sG = n * 3; val sB = n * n * 3
        for (c in 0..2) {
            val i = i000 + c
            val c00 = t[i] + (t[i + sR] - t[i]) * dr
            val c10 = t[i + sG] + (t[i + sG + sR] - t[i + sG]) * dr
            val c01 = t[i + sB] + (t[i + sB + sR] - t[i + sB]) * dr
            val c11 = t[i + sB + sG] + (t[i + sB + sG + sR] - t[i + sB + sG]) * dr
            val c0 = c00 + (c10 - c00) * dg
            val c1 = c01 + (c11 - c01) * dg
            out[c] = c0 + (c1 - c0) * db
        }
    }

    /**
     * Effets qui ne dépendent que de la position, pour une image [w]×[h] : fuite de lumière et voile de pellicule
     * périmée, calculés sur des grilles réduites (gardées en cache) puis lissés par interpolation.
     */
    fun effects(w: Int, h: Int): Effects? {
        val p = params
        if (p.leak <= 0f && p.mottle <= 0f) return null
        val mw = min(w, LEAK_MAP_WIDTH).coerceAtLeast(2)
        val mh = (mw.toLong() * h / w).toInt().coerceAtLeast(2)
        val leak = if (p.leak > 0f) LeakMaps.get(p.leakType, p.leakSeed, p.leakFlipX, p.leakFlipY, mw, mh) else null
        val ow = min(w, MOTTLE_MAP_WIDTH).coerceAtLeast(2)
        val oh = (ow.toLong() * h / w).toInt().coerceAtLeast(2)
        val mottle = if (p.mottle > 0f) MottleMaps.get(ow, oh) else null
        return Effects(leak, mw, mh, mottle, ow, oh)
    }

    /** Cartes de position : fuite (r, g, b, [mw]×[mh]) et voile (une valeur −0,5..0,5 par point, [ow]×[oh]). */
    class Effects internal constructor(val leak: FloatArray?, val mw: Int, val mh: Int, val mottle: FloatArray?, val ow: Int, val oh: Int)

    /**
     * Cartes floues tirées de l'image entière ([px] : [w]×[h], toute taille, en pratique une version réduite) : halo,
     * lueur, clarté, miniature. Elles ne servent qu'au calcul CPU ; le GPU floute l'image lui-même (mipmaps).
     */
    fun maps(px: IntArray, w: Int, h: Int): Maps? {
        val p = params
        if (p.halo <= 0f && p.glow <= 0f && p.clar == 0f && p.tilt <= 0f) return null
        val halo = if (p.halo > 0f) shrink(px, w, h, 160, .7f).also { blur(it, .025f) } else null
        val glow = if (p.glow > 0f) shrink(px, w, h, 160, 0f).let { m ->
            // deux rayons (2,5 % et 6 % de la hauteur), seuillés après flou comme dans le shader
            val a = Map3(m.map.copyOf(), m.w, m.h).also { blur(it, .025f) }
            blur(m, .06f)
            val t = p.glowT
            for (i in m.map.indices) m.map[i] = max(a.map[i] - t, 0f) * .5f + max(m.map[i] - t, 0f) * .5f
            m
        } else null
        val sharp = if (p.clar != 0f || p.tilt > 0f) shrink(px, w, h, 320, 0f) else null
        // Clarté positive : contraste local (rayon 1,4 %) ; négative : diffusion de l'image entière (rayon 2 %)
        val clar = if (p.clar != 0f && sharp != null) Map3(sharp.map.copyOf(), sharp.w, sharp.h).also { blur(it, if (p.clar < 0f) .02f else .014f) } else null
        val tilt = if (p.tilt > 0f && sharp != null) sharp.also { blur(it, .045f * p.tilt) } else null
        return Maps(halo, glow, clar, tilt)
    }

    /** Carte r, g, b de [w]×[h] points. */
    class Map3 internal constructor(internal val map: FloatArray, internal val w: Int, internal val h: Int)

    class Maps internal constructor(internal val halo: Map3?, internal val glow: Map3?, internal val clar: Map3?, internal val tilt: Map3?)

    /**
     * Applique la chaîne à toute l'image (sur place), bandes en parallèle.
     * [k] intensité (0 : original, 1 : look plein) ; [time] change le tirage du grain (une valeur par image de visée) ;
     * [grainScale] : taille du grain en pixels de l'image pour une taille de réglage 1 (1 en visée, plus en pleine définition).
     */
    fun apply(px: IntArray, w: Int, h: Int, k: Float = 1f, time: Int = 0, grainScale: Float = 1f) {
        val fx = effects(w, h)
        val maps = maps(px, w, h)
        val bands = max(1, min(8, h / 32))
        IntStream.range(0, bands).parallel().forEach { bnd ->
            val y0 = h * bnd / bands; val y1 = h * (bnd + 1) / bands
            applyRows(px, w, h, y0, y1 - y0, y0 * w, fx, maps, k, time, grainScale)
        }
    }

    /**
     * Applique la chaîne aux lignes [y0]..[y0]+[rows] d'une image [w]×[h], lues dans [px] à partir de l'indice [offset]
     * (bande d'une grande image traitée morceau par morceau). Même ordre que le shader : couleur (LUT), clarté, lueur,
     * voile, halo, fuite, grain, couleur partielle, vignettage, intensité, cadre.
     */
    fun applyRows(px: IntArray, w: Int, h: Int, y0: Int, rows: Int, offset: Int, fx: Effects?, maps: Maps?, k: Float, time: Int, grainScale: Float) {
        val p = params
        val out = FloatArray(3); val tmp = FloatArray(3); val hs = FloatArray(3)
        val cell = max(.5f, p.gsize * grainScale)
        val tseed = time * 7919
        val aspect = h.toFloat() / w * 1.2f
        val edge = 585f / w   // bord de film : largeur en pixels d'une visée de 585 px
        val mot = FloatArray(3).also { m -> for (i in 0..2) m[i] = mixf(1f, p.motT[i] * 2f, .7f) * p.mottle * .5f }
        for (yy in 0 until rows) {
            val y = y0 + yy
            val v = (y + .5f) / h
            // Miniature : part du flou selon l'écart à la bande nette
            val tiltF = if (maps?.tilt != null) smooth(.05f, .38f, abs(v - p.tiltY)) else 0f
            for (x in 0 until w) {
                val idx = offset + yy * w + x
                val o = px[idx]
                val sr = ((o shr 16) and 0xFF) / 255f; val sg = ((o shr 8) and 0xFF) / 255f; val sb = (o and 0xFF) / 255f
                val u = (x + .5f) / w
                var ir = sr; var ig = sg; var ib = sb
                if (tiltF > 0f) {
                    val t = maps!!.tilt!!
                    sample(t.map, t.w, t.h, u, v, tmp)
                    ir = mixf(sr, tmp[0], tiltF); ig = mixf(sg, tmp[1], tiltF); ib = mixf(sb, tmp[2], tiltF)
                }
                if (p.clar < 0f) maps?.clar?.let { m ->
                    // Diffusion (flou artistique) : l'image se mêle à sa version floue, avant la couleur
                    sample(m.map, m.w, m.h, u, v, tmp)
                    val s = min(-p.clar * 1.1f, .9f)
                    ir = mixf(ir, tmp[0], s); ig = mixf(ig, tmp[1], s); ib = mixf(ib, tmp[2], s)
                }
                lutAt(ir, ig, ib, out)
                var r = out[0]; var g = out[1]; var b = out[2]
                if (maps != null) {
                    if (p.clar > 0f) maps.clar?.let { m ->
                        // Clarté : contraste local des tons moyens
                        sample(m.map, m.w, m.h, u, v, tmp)
                        val y0l = ir * .299f + ig * .587f + ib * .114f
                        val yb = tmp[0] * .299f + tmp[1] * .587f + tmp[2] * .114f
                        val a = (y0l - yb) * p.clar * 1.8f * (1f - abs(y0l * 2f - 1f) * .6f)
                        r += a; g += a; b += a
                    }
                    maps.glow?.let { m ->
                        // Lueur : les hautes lumières diffusent largement, en blanc (écran)
                        sample(m.map, m.w, m.h, u, v, tmp)
                        val s = p.glow * 1.4f / max(1f - p.glowT, .01f)
                        r = 1f - (1f - r) * (1f - clamp01(tmp[0] * s)); g = 1f - (1f - g) * (1f - clamp01(tmp[1] * s)); b = 1f - (1f - b) * (1f - clamp01(tmp[2] * s))
                    }
                }
                if (fx?.mottle != null) {
                    val n = sample1(fx.mottle, fx.ow, fx.oh, u, v)
                    r += n * mot[0]; g += n * mot[1]; b += n * mot[2]
                }
                maps?.halo?.let { m ->
                    sample(m.map, m.w, m.h, u, v, tmp)
                    val s = p.halo
                    r += tmp[0] * s * 5.2f; g += tmp[1] * s * 2.2f; b += tmp[2] * s * 1.2f
                }
                if (fx?.leak != null) {
                    sample(fx.leak, fx.mw, fx.mh, u, v, tmp)
                    val lr = clamp01(tmp[0] * p.leak); val lg = clamp01(tmp[1] * p.leak); val lb = clamp01(tmp[2] * p.leak)
                    val m = max(lr, max(lg, lb))
                    r = 1f - (1f - r) * (1f - lr); g = 1f - (1f - g) * (1f - lg); b = 1f - (1f - b) * (1f - lb)
                    if (m > 0f) {
                        // La lumière parasite voile aussi les autres couches : teinte vers sa couleur
                        val t = m * .5f; val im = 1f / max(m, .001f)
                        r = mixf(r, r * lr * im, t); g = mixf(g, g * lg * im, t); b = mixf(b, b * lb * im, t)
                    }
                }
                if (p.grain > 0f) {
                    val n = grainNoise(x / cell, y / cell, tseed) - .5f
                    val l = clamp01(r * .299f + g * .587f + b * .114f)
                    val a = n * p.grain * 2f * mixf(.35f + l * (1f - l) * 2.6f, .25f + 1.15f * (1f - l), p.gsh)
                    r += a; g += a; b += a
                }
                if (p.pcA > 0f) {
                    // Couleur partielle : seule la teinte choisie (dans l'original) garde sa couleur
                    rgbToHsv(sr, sg, sb, hs)
                    val keep = (1f - smooth(p.pcW * .55f, p.pcW, HueBands.hdist(hs[0], p.pcH))) * smooth(.1f, .25f, hs[1])
                    val l = r * .299f + g * .587f + b * .114f
                    val t = p.pcA * (1f - keep)
                    r = mixf(r, l, t); g = mixf(g, l, t); b = mixf(b, l, t)
                }
                if (p.vig > 0f) {
                    val dx = u - .5f; val dy = (v - .5f) * aspect
                    val d = sqrt(dx * dx + dy * dy) * 1.6f
                    val f = 1f - p.vig * smooth(p.vigR, p.vigR + .6f, d)
                    r *= f; g *= f; b *= f
                }
                r = mixf(sr, clamp01(r), k); g = mixf(sg, clamp01(g), k); b = mixf(sb, clamp01(b), k)
                if (p.frame == 2) {
                    val e = min(min(x + .5f, w - x - .5f), min(y + .5f, h - y - .5f)) * edge
                    val t = (1f - smooth(4f, 9f, e)) * k
                    r = mixf(r, .02f, t); g = mixf(g, .02f, t); b = mixf(b, .02f, t)
                }
                px[idx] = (o and 0xFF000000.toInt()) or (q(r) shl 16) or (q(g) shl 8) or q(b)
            }
        }
    }

    companion object {
        /** Largeur de la grille de calcul des fuites (lissée ensuite par interpolation). */
        const val LEAK_MAP_WIDTH = 480
        /** Côté de la LUT 3D. */
        const val LUT_SIZE = 33
        /** Largeur de la grille du voile de pellicule périmée. */
        const val MOTTLE_MAP_WIDTH = 160

        /**
         * Image réduite à [mw] points de large (moyenne d'un échantillonnage clairsemé : assez pour une carte floue) ;
         * [threshold] > 0 : seule la part au-dessus du seuil est gardée (hautes lumières du halo).
         */
        private fun shrink(px: IntArray, w: Int, h: Int, mw0: Int, threshold: Float): Map3 {
            val mw = min(w, mw0); val mh = (mw.toLong() * h / w).toInt().coerceAtLeast(1)
            val m = FloatArray(mw * mh * 3)
            val cnt = IntArray(mw * mh)
            val sx = w.toFloat() / mw; val sy = h.toFloat() / mh
            val step = max(1, (min(sx, sy) / 2).toInt())
            var y = 0
            while (y < h) {
                val my = min(mh - 1, (y / sy).toInt())
                var x = 0
                while (x < w) {
                    val c = px[y * w + x]
                    val mi = my * mw + min(mw - 1, (x / sx).toInt())
                    m[mi * 3] += max(((c shr 16) and 0xFF) / 255f - threshold, 0f)
                    m[mi * 3 + 1] += max(((c shr 8) and 0xFF) / 255f - threshold, 0f)
                    m[mi * 3 + 2] += max((c and 0xFF) / 255f - threshold, 0f)
                    cnt[mi]++
                    x += step
                }
                y += step
            }
            for (i in cnt.indices) if (cnt[i] > 0) for (c in 0..2) m[i * 3 + c] /= cnt[i]
            return Map3(m, mw, mh)
        }

        /** Flou de rayon [frac] (fraction de la hauteur), deux passes de boîte. */
        private fun blur(m: Map3, frac: Float) {
            val rad = max(1, (m.h * frac).toInt() + 1)
            repeat(2) { boxBlur(m.map, m.w, m.h, rad) }
        }

        private fun sample1(m: FloatArray, w: Int, h: Int, u: Float, v: Float): Float {
            val fx = (u * w - .5f).coerceIn(0f, w - 1f); val fy = (v * h - .5f).coerceIn(0f, h - 1f)
            val x0 = min(fx.toInt(), w - 2).coerceAtLeast(0); val y0 = min(fy.toInt(), h - 2).coerceAtLeast(0)
            val dx = fx - x0; val dy = fy - y0
            val x1 = min(x0 + 1, w - 1); val y1 = min(y0 + 1, h - 1)
            val a = m[y0 * w + x0]; val b = m[y0 * w + x1]; val c = m[y1 * w + x0]; val d = m[y1 * w + x1]
            return (a + (b - a) * dx) + ((c + (d - c) * dx) - (a + (b - a) * dx)) * dy
        }

        fun rgbToHsv(r: Float, g: Float, b: Float, out: FloatArray) {
            val mx = max(r, max(g, b)); val mn = min(r, min(g, b)); val d = mx - mn
            val h = when {
                d <= 1e-6f -> 0f
                mx == r -> ((g - b) / d).let { if (it < 0f) it + 6f else it }
                mx == g -> (b - r) / d + 2f
                else -> (r - g) / d + 4f
            } / 6f
            out[0] = h; out[1] = if (mx <= 1e-6f) 0f else d / mx; out[2] = mx
        }

        fun hsvToRgb(h: Float, s: Float, v: Float, out: FloatArray) {
            for (i in 0..2) {
                val o = when (i) { 0 -> 1f; 1 -> 2f / 3f; else -> 1f / 3f }
                val k = clamp01(abs(fract(h + o) * 6f - 3f) - 1f)
                out[i] = v * mixf(1f, k, s)
            }
        }

        /** Rectangle de l'image dans le cadre instantané (gauche, haut, droite, bas, en fractions) : bord bas plus large. */
        val INSTANT_INSET = floatArrayOf(.045f, .045f, .955f, .85f)
        /** Papier du cadre instantané. */
        val PAPER = Rgb(.95f, .94f, .9f)

        private fun q(x: Float) = (x * 255f + .5f).toInt().coerceIn(0, 255)

        private fun sample(m: FloatArray, w: Int, h: Int, u: Float, v: Float, out: FloatArray) {
            val fx = (u * w - .5f).coerceIn(0f, w - 1f); val fy = (v * h - .5f).coerceIn(0f, h - 1f)
            val x0 = min(fx.toInt(), w - 2).coerceAtLeast(0); val y0 = min(fy.toInt(), h - 2).coerceAtLeast(0)
            val dx = fx - x0; val dy = fy - y0
            val x1 = min(x0 + 1, w - 1); val y1 = min(y0 + 1, h - 1)
            for (c in 0..2) {
                val a = m[(y0 * w + x0) * 3 + c]; val b = m[(y0 * w + x1) * 3 + c]
                val cc = m[(y1 * w + x0) * 3 + c]; val d = m[(y1 * w + x1) * 3 + c]
                out[c] = (a + (b - a) * dx) + ((cc + (d - cc) * dx) - (a + (b - a) * dx)) * dy
            }
        }

        private fun boxBlur(m: FloatArray, w: Int, h: Int, r: Int) {
            val t = FloatArray(m.size)
            for (y in 0 until h) for (x in 0 until w) for (c in 0..2) {
                var s = 0f; var n = 0
                for (k in -r..r) { val xx = x + k; if (xx in 0 until w) { s += m[(y * w + xx) * 3 + c]; n++ } }
                t[(y * w + x) * 3 + c] = s / n
            }
            for (y in 0 until h) for (x in 0 until w) for (c in 0..2) {
                var s = 0f; var n = 0
                for (k in -r..r) { val yy = y + k; if (yy in 0 until h) { s += t[(yy * w + x) * 3 + c]; n++ } }
                m[(y * w + x) * 3 + c] = s / n
            }
        }

        private fun ihash(x: Int, y: Int, s: Int): Float {
            var h = x * 374761393 + y * 668265263 + s * 1274126177
            h = (h xor (h ushr 13)) * 1274126177
            h = h xor (h ushr 16)
            return (h and 0xFFFFFF) / 16777216f
        }

        /** Grain : bruit de valeur (cellules de la taille du grain, lissées), retiré à chaque image. */
        private fun grainNoise(x: Float, y: Float, s: Int): Float {
            val ix = floor(x).toInt(); val iy = floor(y).toInt()
            val fx = x - ix; val fy = y - iy
            val a = ihash(ix, iy, s); val b = ihash(ix + 1, iy, s); val c = ihash(ix, iy + 1, s); val d = ihash(ix + 1, iy + 1, s)
            val sx = fx * fx * (3 - 2 * fx); val sy = fy * fy * (3 - 2 * fy)
            return mixf(mixf(a, b, sx), mixf(c, d, sx), sy)
        }
    }
}

/** Cartes de fuite calculées (coûteuses) : les dernières sont gardées. */
internal object LeakMaps {
    private data class Key(val type: Int, val seed: Int, val fx: Boolean, val fy: Boolean, val w: Int, val h: Int)
    private val cache = object : LinkedHashMap<Key, FloatArray>(16, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Key, FloatArray>?) = size > 24
    }

    fun get(type: Int, seed: Int, fx: Boolean, fy: Boolean, w: Int, h: Int): FloatArray {
        val key = Key(type, seed, fx, fy, w, h)
        synchronized(cache) { cache[key]?.let { return it } }
        val field = LeakField(type, seed)
        val m = FloatArray(w * h * 3)
        val r = w.toFloat() / h
        IntStream.range(0, h).parallel().forEach { y ->
            val out = FloatArray(3)
            for (x in 0 until w) {
                var px = (x + .5f) / w; var py = 1f - (y + .5f) / h   // y vers le haut, comme dans le shader
                if (fx) px = 1f - px
                if (fy) py = 1f - py
                field.eval(px, py, r, out)
                val i = (y * w + x) * 3
                m[i] = out[0]; m[i + 1] = out[1]; m[i + 2] = out[2]
            }
        }
        synchronized(cache) { cache[key] = m }
        return m
    }
}

/** Voile de pellicule périmée : bruit fractal fixe sur l'image (−0,5..0,5), une carte par taille, gardée. */
internal object MottleMaps {
    private val cache = object : LinkedHashMap<Long, FloatArray>(8, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, FloatArray>?) = size > 8
    }

    fun get(w: Int, h: Int): FloatArray {
        val key = w.toLong() shl 32 or h.toLong()
        synchronized(cache) { cache[key]?.let { return it } }
        val r = w.toFloat() / h
        val m = FloatArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val u = (x + .5f) / w; val v = (y + .5f) / h
            m[y * w + x] = LeakField.fbm(u * r * 2.2f + 13f, v * 2.2f + 7f) - .5f
        }
        synchronized(cache) { cache[key] = m }
        return m
    }
}

/**
 * Fuites de lumière (fonction leakL de la maquette) : p de 0 à 1, y vers le haut ; r = largeur / hauteur.
 * [seed] 0 : composition d'origine (tous les tirages à 0,5) ; sinon composition, forme, couleurs et orientation tirées au sort.
 */
internal class LeakField(private val type: Int, seed: Int) {
    private val rnd = FloatArray(256) { k ->
        if (seed <= 0) .5f else shaderHash(fract(seed * .0137f) * 91f + k * 1.731f, k * .917f + fract(seed * .071f) * 53f)
    }
    private fun R(k: Int) = rnd[k]
    private val flipX = R(200) > .5f
    private val flipY = R(201) > .5f
    private val swap = R(202) > .65f && (type == 0 || type >= 2) && type != 7   // pas de bascule : perforations, reflet anamorphique
    private val ox = R(1) * 40f
    private val oy = R(2) * 40f
    private val lo = mix3(Rgb(.95f, .12f, .02f), Rgb(.75f, .06f, .32f), smooth(.6f, 1f, R(5)))
    private val mi = mix3(Rgb(1f, .48f, .08f), Rgb(1f, .72f, .22f), R(6))

    fun eval(px0: Float, py0: Float, r0: Float, out: FloatArray) {
        var px = px0; var py = py0; var r = r0
        if (flipX) px = 1f - px
        if (flipY) py = 1f - py
        if (swap) { val t = px; px = py; py = t; r = 1f / r }
        val qx = px * r; val qy = py
        out[0] = 0f; out[1] = 0f; out[2] = 0f
        when (type) {
            0 -> {   // coin chaud : fente au coin du dos
                val cx = r * (.92f + .25f * (R(3) - .5f)); val cy = .92f + .3f * (R(4) - .5f)
                val d = dist(qx, qy, cx, cy) * (.75f + .6f * fbm(qx * 2.2f + ox, qy * 2.2f + oy))
                burn((1.4f + 1.4f * R(7)) * exp(-d * (2.6f + 1.6f * R(8))), lo, mi, out)
            }
            1 -> {   // bord de pellicule : lumière passée par les perforations
                val p = r / (7f + 3f * R(3)); val x = mod(qx + R(4) * p, p) - p * .5f
                val ax = max(abs(x) - p * .2f, 0f); val ay = max(abs(qy - .045f) - .022f, 0f)
                val dh = sqrt(ax * ax + ay * ay)
                val amp = .35f + 1.1f * fbm(qx * 1.3f + ox, R(9) * 9f + oy)
                val e = (exp(-dh * 26f) * 1.1f + exp(-qy * 16f) * .9f + exp(-qy * (5f + 4f * R(7))) * .35f * fbm(qx * 4f + ox, qy * 1.5f + oy)) * amp
                burn(e * (.9f + .6f * R(8)), lo, mi, out)
            }
            2 -> {   // rayures : joint de porte qui fuit
                val b = .06f + .3f * R(3); val n = 1f + floor(R(4) * 2.99f)
                var e = 0f
                for (i in 0..3) {
                    val fi = i.toFloat(); if (fi > n) break
                    val xc = b + fi * (.04f + .1f * fract(R(10 + i) + fi * .618f)); val w = .006f + .05f * sq(fract(R(20 + i) + fi * .37f))
                    val xw = px + .025f * (fbm(py * 2.5f + ox, fi * 3f + oy) - .5f)
                    e += exp(-sq((xw - xc) / w)) * (.5f + fract(R(30 + i) + fi * .29f)) * (.4f + .9f * fbm(fi * 5f + ox, py * 3f + oy))
                }
                e += exp(-sq((px - b - .08f) / (.12f + .1f * R(7)))) * .35f
                burn(e * 1.3f * mixf(1f, smooth(-.3f, 1f, py), .6f + .4f * R(8)), lo, mi, out)
            }
            3 -> {   // prisme : bande arc-en-ciel courbe
                val th = .785f + (R(3) - .5f) * 1.6f; val dx = cos(th); val dy = sin(th); val nx = -dy; val ny = dx
                val cx = qx - r * .5f; val cy = qy - .5f
                val s = cx * dx + cy * dy + (R(4) - .5f) * 1.5f * sq(cx * nx + cy * ny)
                val u = (s - .2f - .35f * R(7)) / (.07f + .12f * R(8))
                val a = exp(-u * u) * (.55f + .6f * fbm(qx * 2.5f + ox, qy * 2.5f + oy)) * .95f
                hue(fract(.62f - u * .22f + R(9) * .3f), out)
                for (c in 0..2) out[c] = mixf(1f, out[c], .8f) * a
            }
            4 -> {   // fin de rouleau : grand voile brûlé, rouleau entier voilé
                val x = 1f - px; val bb = .3f + .3f * R(3) + .22f * (fbm(py * 1.4f + ox, oy) - .5f)
                val e = 4.5f * exp(-x / (bb * .55f)) * (.75f + .5f * fbm(px * 2f + ox, py * 7f + oy)) + .2f + .15f * R(4)
                burn(e + .6f * smooth(bb * 1.6f, bb * .5f, x) * fbm(qx * 3f + ox, qy * 3f + oy), lo, mi, out)
            }
            5 -> {   // halo double
                val c1x = r * .35f * R(3); val c1y = 1f + .12f * (R(4) - .5f)
                val c2x = r * (.6f + .45f * R(7)); val c2y = 1.05f + .15f * (R(8) - .5f)
                val w = .7f + .6f * fbm(qx * 2f + ox, qy * 2f + oy)
                val pk = mix3(Rgb(.95f, .18f, .55f), Rgb(.7f, .2f, .95f), R(9))
                val t = FloatArray(3)
                burn(1.8f * exp(-dist(qx, qy, c1x, c1y) * (2.4f + 1.5f * R(11)) * w), Rgb(pk.r * .85f, pk.g * .85f, pk.b * .85f), mix3(pk, Rgb(1f, .7f, .85f), .5f), t)
                burn(1.6f * exp(-dist(qx, qy, c2x, c2y) * (2.2f + 1.5f * R(12)) * w), lo, mi, out)
                for (c in 0..2) out[c] += t[c]
            }
            6 -> {   // rayon : faisceau qui s'élargit, avec un second plus fin
                val sx = r * (.05f + .45f * R(3)); val sy = 1.05f; val a = -.6f - .7f * R(4)
                val dx = cos(a); val dy = sin(a); val ddx = qx - sx; val ddy = qy - sy
                val al = ddx * dx + ddy * dy
                if (al > 0f) {
                    val pe = ddx * dy - ddy * dx; val w = .03f + .05f * R(7) + al * (.08f + .12f * R(8))
                    var bm = exp(-pe * pe / (w * w)) * smooth(0f, .2f, al) * exp(-al * (.4f + .6f * R(9)))
                    val p2 = pe - (.08f + .1f * R(11)) * (if (R(12) < .5f) -1f else 1f)
                    bm += .45f * exp(-p2 * p2 / (w * w * .25f)) * smooth(0f, .3f, al) * exp(-al * .9f)
                    burn(bm * 2f * (.7f + .5f * fbm(al * 3f + ox, pe * 12f + oy)), mix3(lo, mi, .6f), Rgb(1f, .85f, .5f), out)
                }
            }
            7 -> {   // reflet bleu : traînée anamorphique et son fantôme
                val y = .25f + .6f * R(3); val xc = .2f + .6f * R(4); val l = .25f + .4f * R(7); val h = .004f + .006f * R(8)
                val dx = (px - xc) / l
                val bl = mix3(Rgb(.2f, .5f, 1f), Rgb(.5f, .3f, 1f), R(9))
                val core = exp(-sq((py - y) / h)) * exp(-dx * dx)
                val glow = exp(-sq((py - y) / (h * 6f))) * exp(-dx * dx * .5f) * .5f
                val ghost = exp(-dist(qx, qy, (1f - xc) * r, 1f - y) * 9f) * .35f
                val hot = mix3(bl, Rgb(.85f, .95f, 1f), .6f)
                for (c in 0..2) out[c] = bl[c] * (glow + ghost) + hot[c] * core * 1.2f
            }
            8 -> {   // taches : trous d'épingle dans le soufflet
                val yb = .05f + .15f * R(3); val n = 3f + floor(R(4) * 3.99f)
                for (i in 0..6) {
                    val fi = i.toFloat(); if (fi > n) break
                    val cx = (.06f + fi * (.12f + .04f * R(7)) + .06f * (fract(R(10 + i) + fi * .618f) - .5f)) * r
                    val cy = yb + .18f * (fract(R(20 + i) + fi * .41f) - .5f)
                    val rad = .04f + .09f * sq(fract(R(30 + i) + fi * .37f))
                    val d = dist(qx, qy, cx, cy) / rad * (.85f + .3f * fbm(qx * 6f + ox + fi, qy * 6f + oy + fi))
                    val col = mix3(mi, mix3(lo, Rgb(1f, .35f, .55f), fract(R(40 + i) + fi * .53f)), .5f)
                    val a = (.35f + .6f * fract(R(50 + i) + fi * .29f)) * (smooth(1f, .55f, d) * .6f + exp(-d * d * 1.2f) * .5f)
                    for (c in 0..2) out[c] += col[c] * a
                }
            }
            else -> {   // voile magenta
                val m1 = mix3(Rgb(.9f, .2f, .6f), Rgb(.95f, .25f, .3f), R(3)); val m2 = mix3(Rgb(.45f, .2f, .9f), Rgb(.9f, .4f, .7f), R(4))
                val x = px + .18f * (fbm(py * 1.2f + ox, 1f + oy) - .5f)
                val a = smooth(.45f + .35f * R(7), 0f, x) * (.6f + .5f * fbm(qx * 1.5f + ox, qy * 1.5f + oy)) * .85f * (1f + .4f * R(8))
                for (c in 0..2) out[c] = mixf(m1[c], m2[c], py) * a
            }
        }
    }

    internal companion object {
        fun sq(x: Float) = x * x
        fun mod(x: Float, y: Float) = x - y * floor(x / y)
        fun dist(ax: Float, ay: Float, bx: Float, by: Float) = sqrt(sq(ax - bx) + sq(ay - by))
        fun mix3(a: Rgb, b: Rgb, t: Float) = Rgb(mixf(a.r, b.r, t), mixf(a.g, b.g, t), mixf(a.b, b.b, t))

        /** Hachage du shader (sinus) : sert aux tirages de la variante. */
        fun shaderHash(x: Float, y: Float): Float { val s = sin(x * 12.9898 + y * 78.233) * 43758.5453; return (s - floor(s)).toFloat() }

        fun ihash(x: Int, y: Int): Float {
            var h = x * 374761393 + y * 668265263
            h = (h xor (h ushr 13)) * 1274126177
            h = h xor (h ushr 16)
            return (h and 0xFFFFFF) / 16777216f
        }

        fun vnoise(x: Float, y: Float): Float {
            val ix = floor(x); val iy = floor(y)
            var fx = x - ix; var fy = y - iy
            fx = fx * fx * (3f - 2f * fx); fy = fy * fy * (3f - 2f * fy)
            val i = ix.toInt(); val j = iy.toInt()
            return mixf(mixf(ihash(i, j), ihash(i + 1, j), fx), mixf(ihash(i, j + 1), ihash(i + 1, j + 1), fx), fy)
        }

        fun fbm(x0: Float, y0: Float): Float {
            var x = x0; var y = y0; var s = 0f; var a = .5f
            repeat(4) { s += a * vnoise(x, y); x = x * 2.07f + 17.3f; y = y * 2.07f + 9.1f; a *= .5f }
            return s
        }

        fun hue(h: Float, out: FloatArray) {
            for (c in 0..2) {
                val o = when (c) { 0 -> 0f; 1 -> 4f; else -> 2f }
                out[c] = clamp01(abs(mod(h * 6f + o, 6f) - 3f) - 1f)
            }
        }

        /** Réponse du film à la lumière parasite : rouge sombre aux faibles doses, orange, puis brûlé presque blanc. */
        fun burn(e: Float, lo: Rgb, mid: Rgb, out: FloatArray) {
            val x = 1f - exp(-e)
            val t = smooth(.3f, .8f, x); val w = smooth(.86f, 1f, x); val a = min(1f, x * 1.4f)
            out[0] = mixf(mixf(lo.r, mid.r, t), 1f, w) * a
            out[1] = mixf(mixf(lo.g, mid.g, t), .95f, w) * a
            out[2] = mixf(mixf(lo.b, mid.b, t), .8f, w) * a
        }
    }
}

/** Segment EXIF (APP1) d'un JPEG, recopié dans une version retouchée pour garder date, réglages et orientation. */
object JpegExif {
    /** Le segment APP1 « Exif » complet (marqueur compris), ou null. */
    fun segment(b: ByteArray): ByteArray? {
        if (b.size < 4 || b[0] != 0xFF.toByte() || b[1] != 0xD8.toByte()) return null
        var i = 2
        while (i + 4 <= b.size) {
            if (b[i] != 0xFF.toByte()) return null
            val m = b[i + 1].toInt() and 0xFF
            if (m == 0xDA || m == 0xD9) return null
            val len = ((b[i + 2].toInt() and 0xFF) shl 8) or (b[i + 3].toInt() and 0xFF)
            if (m == 0xE1 && i + 10 <= b.size && String(b, i + 4, 4, Charsets.ISO_8859_1) == "Exif") {
                return if (i + 2 + len <= b.size) b.copyOfRange(i, i + 2 + len) else null
            }
            i += 2 + len
        }
        return null
    }

    /** [jpeg] avec [app1] placé juste après le marqueur de début (un éventuel APP1 existant est retiré). */
    fun insert(jpeg: ByteArray, app1: ByteArray): ByteArray {
        val clean = segment(jpeg)?.let { old ->
            val at = indexOf(jpeg, old)
            if (at < 0) jpeg else jpeg.copyOfRange(0, at) + jpeg.copyOfRange(at + old.size, jpeg.size)
        } ?: jpeg
        return clean.copyOfRange(0, 2) + app1 + clean.copyOfRange(2, clean.size)
    }

    private fun indexOf(h: ByteArray, n: ByteArray): Int {
        outer@ for (i in 0..h.size - n.size) { for (j in n.indices) if (h[i + j] != n[j]) continue@outer; return i }
        return -1
    }
}
