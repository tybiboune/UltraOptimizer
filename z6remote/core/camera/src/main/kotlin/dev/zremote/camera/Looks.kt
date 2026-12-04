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
 * Couleur : température, teinte, mélangeur, noir et blanc, lift/gamma/gain, contraste, épaule, saturation, virage, noirs délavés.
 * Matière et optique : halo, fuite de lumière, grain, vignettage, cadre.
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
) {
    /** La chaîne ne change rien (look « Naturel »). */
    val neutral get() = this == LookParams()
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
    )

    fun builtIn(id: String) = BUILT_IN.firstOrNull { it.id == id }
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
    }.joinToString(";")

    /** Lecture tolérante : une clé inconnue ou illisible garde sa valeur par défaut. */
    fun decode(s: String): LookParams {
        val m = s.split(';').mapNotNull { e -> e.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0].trim() to it[1].trim() } }.toMap()
        val d = LookParams()
        fun f(k: String, def: Float) = m[k]?.toFloatOrNull() ?: def
        fun i(k: String, def: Int) = m[k]?.toIntOrNull() ?: def
        fun b(k: String, def: Boolean) = m[k]?.toBooleanStrictOrNull() ?: def
        fun c(k: String, def: Rgb) = m[k]?.split(',')?.mapNotNull { it.toFloatOrNull() }?.takeIf { it.size == 3 }?.let { Rgb(it[0], it[1], it[2]) } ?: def
        return LookParams(
            lift = c("lift", d.lift), gam = c("gam", d.gam), gain = c("gain", d.gain), con = f("con", d.con), sat = f("sat", d.sat),
            temp = f("temp", d.temp), tint = f("tint", d.tint), fade = f("fade", d.fade), shoulder = f("shoulder", d.shoulder),
            shT = c("shT", d.shT), shA = f("shA", d.shA), hiT = c("hiT", d.hiT), hiA = f("hiA", d.hiA), grain = f("grain", d.grain),
            gsize = f("gsize", d.gsize), vig = f("vig", d.vig), vigR = f("vigR", d.vigR), halo = f("halo", d.halo), leak = f("leak", d.leak),
            leakType = i("leakType", d.leakType).coerceIn(0, 9), leakFlipX = b("leakFlipX", d.leakFlipX), leakFlipY = b("leakFlipY", d.leakFlipY),
            leakSeed = i("leakSeed", d.leakSeed), frame = i("frame", d.frame).coerceIn(0, 2), mono = f("mono", d.mono), monoW = c("monoW", d.monoW),
            mix = m["mix"]?.split(',')?.mapNotNull { it.toFloatOrNull() }?.takeIf { it.size == 9 },
            ref = if (m.containsKey("refM") && m.containsKey("refSd")) LookStats(c("refM", Rgb(.5f, 0f, 0f)), c("refSd", Rgb(.2f, .05f, .05f))) else null,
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
    private val n = 33
    private val lut = FloatArray(n * n * n * 3).also { t ->
        val out = FloatArray(3)
        for (b in 0 until n) for (g in 0 until n) for (r in 0 until n) {
            color(r / (n - 1f), g / (n - 1f), b / (n - 1f), out)
            val i = ((b * n + g) * n + r) * 3
            t[i] = out[0]; t[i + 1] = out[1]; t[i + 2] = out[2]
        }
    }

    /** Partie couleur de la chaîne (fonction look() de la maquette). */
    fun color(r0: Float, g0: Float, b0: Float, out: FloatArray) {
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
        val l = c[0] * .299f + c[1] * .587f + c[2] * .114f
        val ws = 1f - smooth(0f, .55f, l); val wh = smooth(.45f, 1f, l)
        for (i in 0..2) {
            var v = mixf(l, c[i], p.sat)
            v += (p.shT[i] - .5f) * p.shA * ws * .7f + (p.hiT[i] - .5f) * p.hiA * wh * .7f
            out[i] = mixf(p.fade, 1f, clamp01(v))
        }
    }

    private fun lutAt(r: Float, g: Float, b: Float, out: FloatArray) {
        val m = n - 1
        val fr = r * m; val fg = g * m; val fb = b * m
        val ir = min(fr.toInt(), m - 1); val ig = min(fg.toInt(), m - 1); val ib = min(fb.toInt(), m - 1)
        val dr = fr - ir; val dg = fg - ig; val db = fb - ib
        val i000 = ((ib * n + ig) * n + ir) * 3
        val sR = 3; val sG = n * 3; val sB = n * n * 3
        for (c in 0..2) {
            val i = i000 + c
            val c00 = lut[i] + (lut[i + sR] - lut[i]) * dr
            val c10 = lut[i + sG] + (lut[i + sG + sR] - lut[i + sG]) * dr
            val c01 = lut[i + sB] + (lut[i + sB + sR] - lut[i + sB]) * dr
            val c11 = lut[i + sB + sG] + (lut[i + sB + sG + sR] - lut[i + sB + sG]) * dr
            val c0 = c00 + (c10 - c00) * dg
            val c1 = c01 + (c11 - c01) * dg
            out[c] = c0 + (c1 - c0) * db
        }
    }

    /** Effets dépendant de la position pour une image [w]×[h] : la fuite est calculée sur une grille réduite. */
    fun effects(w: Int, h: Int): Effects? {
        val p = params
        if (p.leak <= 0f) return null
        val mw = min(w, LEAK_MAP_WIDTH).coerceAtLeast(2)
        val mh = (mw.toLong() * h / w).toInt().coerceAtLeast(2)
        return Effects(LeakMaps.get(p.leakType, p.leakSeed, p.leakFlipX, p.leakFlipY, mw, mh), mw, mh)
    }

    class Effects internal constructor(internal val leak: FloatArray, internal val mw: Int, internal val mh: Int)

    /** Halo : hautes lumières floutées, sur une version réduite de l'image entière ([px] : [w]×[h], toute taille). */
    fun haloMap(px: IntArray, w: Int, h: Int): Halo? {
        if (params.halo <= 0f) return null
        val hw = min(w, 160); val hh = (hw.toLong() * h / w).toInt().coerceAtLeast(1)
        val m = FloatArray(hw * hh * 3)
        val cnt = IntArray(hw * hh)
        val sx = w.toFloat() / hw; val sy = h.toFloat() / hh
        // Échantillonnage clairsemé (un pixel sur [step]) : assez pour une carte aussi floue
        val step = max(1, (min(sx, sy) / 2).toInt())
        var y = 0
        while (y < h) {
            val my = min(hh - 1, (y / sy).toInt())
            var x = 0
            while (x < w) {
                val c = px[y * w + x]
                val mi = my * hw + min(hw - 1, (x / sx).toInt())
                m[mi * 3] += max(((c shr 16) and 0xFF) / 255f - .7f, 0f)
                m[mi * 3 + 1] += max(((c shr 8) and 0xFF) / 255f - .7f, 0f)
                m[mi * 3 + 2] += max((c and 0xFF) / 255f - .7f, 0f)
                cnt[mi]++
                x += step
            }
            y += step
        }
        for (i in cnt.indices) if (cnt[i] > 0) for (c in 0..2) m[i * 3 + c] /= cnt[i]
        // Flou : rayon 2,5 % de la hauteur (anneau de la maquette), deux passes de boîte
        val rad = max(1, (hh * .025f).toInt() + 1)
        repeat(2) { boxBlur(m, hw, hh, rad) }
        return Halo(m, hw, hh)
    }

    class Halo internal constructor(internal val map: FloatArray, internal val w: Int, internal val h: Int)

    /**
     * Applique la chaîne à toute l'image (sur place), bandes en parallèle.
     * [k] intensité (0 : original, 1 : look plein) ; [time] change le tirage du grain (une valeur par image de visée) ;
     * [grainScale] : taille du grain en pixels de l'image pour une taille de réglage 1 (1 en visée, plus en pleine définition).
     */
    fun apply(px: IntArray, w: Int, h: Int, k: Float = 1f, time: Int = 0, grainScale: Float = 1f) {
        val fx = effects(w, h)
        val halo = haloMap(px, w, h)
        val bands = max(1, min(8, h / 32))
        IntStream.range(0, bands).parallel().forEach { bnd ->
            val y0 = h * bnd / bands; val y1 = h * (bnd + 1) / bands
            applyRows(px, w, h, y0, y1 - y0, y0 * w, fx, halo, k, time, grainScale)
        }
    }

    /**
     * Applique la chaîne aux lignes [y0]..[y0]+[rows] d'une image [w]×[h], lues dans [px] à partir de l'indice [offset]
     * (bande d'une grande image traitée morceau par morceau).
     */
    fun applyRows(px: IntArray, w: Int, h: Int, y0: Int, rows: Int, offset: Int, fx: Effects?, halo: Halo?, k: Float, time: Int, grainScale: Float) {
        val p = params
        val out = FloatArray(3); val tmp = FloatArray(3)
        val cell = max(.5f, p.gsize * grainScale)
        val tseed = time * 7919
        val aspect = h.toFloat() / w * 1.2f
        val edge = 585f / w   // bord de film : largeur en pixels d'une visée de 585 px
        for (yy in 0 until rows) {
            val y = y0 + yy
            val v = (y + .5f) / h
            for (x in 0 until w) {
                val idx = offset + yy * w + x
                val o = px[idx]
                val sr = ((o shr 16) and 0xFF) / 255f; val sg = ((o shr 8) and 0xFF) / 255f; val sb = (o and 0xFF) / 255f
                lutAt(sr, sg, sb, out)
                var r = out[0]; var g = out[1]; var b = out[2]
                val u = (x + .5f) / w
                if (halo != null) {
                    sample(halo.map, halo.w, halo.h, u, v, tmp)
                    val s = p.halo
                    r += tmp[0] * s * 5.2f; g += tmp[1] * s * 2.2f; b += tmp[2] * s * 1.2f
                }
                if (fx != null) {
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
                    val a = n * p.grain * 2f * (.35f + l * (1f - l) * 2.6f)
                    r += a; g += a; b += a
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

    private companion object {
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
