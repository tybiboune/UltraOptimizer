package dev.zremote.camera

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sqrt

/** Alignement d'une vue sur la première : point de la vue = centre + échelle × (point de la première − centre) + décalage. */
data class ShotAlign(val scale: Float, val dx: Float, val dy: Float) {
    val identity get() = scale == 1f && dx == 0f && dy == 0f
}

/**
 * Fusion de plusieurs vues d'une même scène, vue par vue (mémoire constante quel que soit le nombre de vues).
 * Pixels ARGB, [w] × [h] pour toutes les vues.
 */
interface ShotMerger {
    val w: Int
    val h: Int
    val count: Int
    /** Ajoute une vue ; renvoie son alignement sur la première. */
    fun add(px: IntArray): ShotAlign
    fun result(): IntArray
}

/**
 * Alignement de vues sur la première : échelle (« respiration » de l'objectif quand la mise au point change) et décalage,
 * cherchés sur des versions réduites, adoucies et normalisées (moyenne et contraste), donc peu sensibles au flou comme à
 * l'exposition. Recherche grossière (échelle seule, puis décalage), puis affinage au demi-pixel sur une version 2× plus grande.
 */
class Aligner(val w: Int, val h: Int, private val scaleSteps: Int = 20, private val exposures: Boolean = false) {
    init { require(w >= 16 && h >= 16) }
    private val n = w * h
    private var ref: Small? = null
    private var ref2: Small? = null

    /** La première vue sert de référence ; les suivantes y sont alignées. */
    fun align(px: IntArray): ShotAlign {
        val r = ref
        if (r == null) { ref = small(px, SMALL); ref2 = small(px, SMALL * 2); return ShotAlign(1f, 0f, 0f) }
        val s = small(px, SMALL)
        var scale = 1f; var dx = 0f; var dy = 0f
        var best = Float.MAX_VALUE
        for (k in -scaleSteps..scaleSteps) {
            val sc = 1f + k * SCALE_STEP
            val c = cost(r, s, sc, 0f, 0f); if (c < best) { best = c; scale = sc }
        }
        for (ty in -SHIFT..SHIFT) for (tx in -SHIFT..SHIFT) {
            val c = cost(r, s, scale, tx.toFloat(), ty.toFloat()); if (c < best) { best = c; dx = tx.toFloat(); dy = ty.toFloat() }
        }
        val r2 = ref2!!
        val s2 = small(px, SMALL * 2)
        var sc2 = scale; var x2 = dx * r.f / r2.f; var y2 = dy * r.f / r2.f
        var c2 = cost(r2, s2, sc2, x2, y2)
        val ks = if (scaleSteps > 0) -2..2 else 0..0
        repeat(3) { pass ->
            val st = SCALE_STEP / (2 shl pass); val sh = 1f / (1 shl pass)
            val c0 = sc2; val cx0 = x2; val cy0 = y2 // centre fixe pendant la passe
            for (k in ks) for (ky in -1..1) for (kx in -1..1) {
                val sc = c0 + k * st; val tx = cx0 + kx * sh; val ty = cy0 + ky * sh
                val c = cost(r2, s2, sc, tx, ty); if (c < c2) { c2 = c; sc2 = sc; x2 = tx; y2 = ty }
            }
        }
        return ShotAlign(sc2, x2 * r2.f, y2 * r2.f)
    }

    private fun small(px: IntArray, target: Int) = Small.of(px, w, h, target, exposures)

    /** Vue alignée sur la première (bilinéaire), dans [out] ; renvoie les pixels venus de hors champ (null : aucun). */
    fun warp(px: IntArray, al: ShotAlign, out: IntArray): BooleanArray? {
        if (al.identity) { px.copyInto(out, 0, 0, n); return null }
        val cx = w / 2f; val cy = h / 2f
        val outside = BooleanArray(n)
        for (y in 0 until h) {
            val sy = cy + al.scale * (y - cy) + al.dy
            for (x in 0 until w) {
                val sx = cx + al.scale * (x - cx) + al.dx
                val i = y * w + x
                if (sx < 0f || sy < 0f || sx > w - 1f || sy > h - 1f) { out[i] = 0; outside[i] = true; continue }
                out[i] = bilinear(px, w, h, sx, sy)
            }
        }
        return outside
    }

    /** Écart moyen entre la première vue et la vue alignée, sur la partie centrale (80 %). */
    private fun cost(r: Small, s: Small, scale: Float, dx: Float, dy: Float): Float {
        val cx = r.w / 2f; val cy = r.h / 2f
        val x0 = r.w / 10; val x1 = r.w - r.w / 10; val y0 = r.h / 10; val y1 = r.h - r.h / 10
        var sum = 0f; var cnt = 0
        for (y in y0 until y1) {
            val sy = cy + scale * (y - cy) + dy
            for (x in x0 until x1) {
                val v = s.sample(cx + scale * (x - cx) + dx, sy)
                val d = abs(r.px[y * r.w + x] - v)
                if (!d.isNaN()) { sum += d; cnt++ }
            }
        }
        return if (cnt < (x1 - x0) * (y1 - y0) / (if (exposures) 8 else 2)) Float.MAX_VALUE else sum / cnt
    }

    /** Luminance réduite (moyenne par blocs), adoucie, ramenée à moyenne 0 et écart type 1. */
    private class Small(val w: Int, val h: Int, val px: FloatArray, val f: Float) {
        fun sample(x: Float, y: Float): Float {
            if (x < 0f || y < 0f || x > w - 1f || y > h - 1f) return Float.NaN
            val x0 = x.toInt().coerceAtMost(w - 2); val y0 = y.toInt().coerceAtMost(h - 2)
            val fx = x - x0; val fy = y - y0; val i = y0 * w + x0
            val top = px[i] + (px[i + 1] - px[i]) * fx; val bot = px[i + w] + (px[i + w + 1] - px[i + w]) * fx
            return top + (bot - top) * fy
        }

        companion object {
            fun of(px: IntArray, w: Int, h: Int, target: Int, exposures: Boolean): Small {
                val k = maxOf(1, maxOf(w, h) / target)
                val sw = w / k; val sh = h / k
                val out = FloatArray(sw * sh)
                for (y in 0 until sh) for (x in 0 until sw) {
                    var s = 0f
                    for (j in 0 until k) { val o = (y * k + j) * w + x * k; for (i in 0 until k) s += luma(px[o + i]) }
                    out[y * sw + x] = s / (k * k)
                }
                // Adoucissement (moyenne 5 × 5) : les vues diffèrent par leur flou, l'alignement doit l'ignorer
                boxBlur(out, FloatArray(out.size), sw, sh, 2)
                if (!exposures) return Small(sw, sh, out, k.toFloat())
                // Pixels écrêtés (noirs ou blancs) : sans information, ignorés
                val clip = BooleanArray(out.size) { out[it] <= 4f || out[it] >= 251f }
                // Égalisation (rang de chaque valeur) : les vues d'un bracketing diffèrent par leur exposition, pas par
                // l'ordre de leurs tons
                val order = out.indices.sortedBy { out[it] }
                var i = 0
                while (i < order.size) {
                    var j = i; val v = out[order[i]]
                    while (j + 1 < order.size && out[order[j + 1]] == v) j++
                    val rank = (i + j) * 50f / order.size // 0 à 100, ex æquo au même rang
                    for (q in i..j) out[order[q]] = rank
                    i = j + 1
                }
                for (q in out.indices) if (clip[q]) out[q] = Float.NaN
                return Small(sw, sh, out, k.toFloat())
            }
        }
    }

    companion object {
        /** Grand côté des images d'alignement grossier. */
        private const val SMALL = 200
        private const val SCALE_STEP = .002f
        private const val SHIFT = 4 // ±4 px à l'échelle réduite (±2 % de la largeur)
    }
}

internal fun luma(c: Int) = ((c shr 16) and 0xFF) * .299f + ((c shr 8) and 0xFF) * .587f + (c and 0xFF) * .114f

internal fun bilinear(px: IntArray, w: Int, h: Int, sx: Float, sy: Float): Int {
    val x0 = sx.toInt().coerceIn(0, w - 2); val y0 = sy.toInt().coerceIn(0, h - 2)
    val fx = (sx - x0).coerceIn(0f, 1f); val fy = (sy - y0).coerceIn(0f, 1f)
    val i = y0 * w + x0
    val p00 = px[i]; val p10 = px[i + 1]; val p01 = px[i + w]; val p11 = px[i + w + 1]
    fun ch(sh: Int): Int {
        val c00 = (p00 shr sh) and 0xFF; val c10 = (p10 shr sh) and 0xFF; val c01 = (p01 shr sh) and 0xFF; val c11 = (p11 shr sh) and 0xFF
        val top = c00 + (c10 - c00) * fx; val bot = c01 + (c11 - c01) * fx
        return (top + (bot - top) * fy + .5f).toInt().coerceIn(0, 255)
    }
    return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
}

/** Moyenne glissante séparable de rayon [r] sur [v] ([tmp] : tampon de même taille). */
internal fun boxBlur(v: FloatArray, tmp: FloatArray, w: Int, h: Int, r: Int) {
    if (r <= 0) return
    val d = 2 * r + 1
    for (y in 0 until h) {
        val o = y * w; var s = 0f
        for (x in -r..r) s += v[o + x.coerceIn(0, w - 1)]
        for (x in 0 until w) { tmp[o + x] = s / d; s += v[o + (x + r + 1).coerceAtMost(w - 1)] - v[o + (x - r).coerceAtLeast(0)] }
    }
    for (x in 0 until w) {
        var s = 0f
        for (y in -r..r) s += tmp[y.coerceIn(0, h - 1) * w + x]
        for (y in 0 until h) { v[y * w + x] = s / d; s += tmp[(y + r + 1).coerceAtMost(h - 1) * w + x] - tmp[(y - r).coerceAtLeast(0) * w + x] }
    }
}

/**
 * Fusion d'un empilement de mises au point : vues alignées (respiration compensée), netteté locale de chaque pixel
 * (laplacien de la luminance moyenné sur un petit voisinage), et chaque pixel du résultat pris dans la vue la plus nette.
 */
class FocusFusion(override val w: Int, override val h: Int) : ShotMerger {
    private val n = w * h
    private val aligner = Aligner(w, h)
    private val result = IntArray(n)
    private val best = ShortArray(n)
    private val warped = IntArray(n)
    private val a = FloatArray(n)
    private val b = FloatArray(n)
    private val radius = maxOf(2, maxOf(w, h) / 600)
    override var count = 0
        private set
    val aligns = mutableListOf<ShotAlign>()

    override fun add(px: IntArray): ShotAlign {
        require(px.size >= n)
        val al = aligner.align(px).also { aligns += it }
        val outside = aligner.warp(px, al, warped)
        for (i in 0 until n) a[i] = luma(warped[i])
        for (y in 0 until h) for (x in 0 until w) {
            val i = y * w + x
            b[i] = if (x == 0 || y == 0 || x == w - 1 || y == h - 1) 0f else abs(4 * a[i] - a[i - 1] - a[i + 1] - a[i - w] - a[i + w])
        }
        boxBlur(b, a, w, h, radius)
        val first = count == 0
        for (i in 0 until n) {
            if (outside?.get(i) == true) continue
            val q = minOf(32_767f, b[i] * 64f).toInt().toShort()
            if (first || q > best[i]) { best[i] = q; result[i] = warped[i] }
        }
        count++
        return al
    }

    override fun result(): IntArray = result
}

/**
 * HDR par fusion d'exposition (d'après Mertens, Kautz et Van Reeth) : chaque pixel est la moyenne des vues alignées,
 * pondérée par sa bonne exposition (proche du gris moyen), son contraste local et sa saturation ; les poids sont
 * adoucis pour éviter les transitions brutales. Pas de carte de radiance ni de tone mapping : un rendu naturel.
 * Anti-fantôme ([deghost], bloc 3.5) : la première vue ajoutée (la vue centrale) sert de référence ; là où une autre vue
 * s'écarte de ce que son exposition laisse attendre (feuillage, passants), elle ne compte pas : la zone vient de la
 * vue centrale.
 */
class ExposureFusion(override val w: Int, override val h: Int, private val deghost: Boolean = true) : ShotMerger {
    private val n = w * h
    private val ref = IntArray(n)
    private val dev = FloatArray(n)
    private val aligner = Aligner(w, h, scaleSteps = 0, exposures = true)
    private val r = FloatArray(n); private val g = FloatArray(n); private val b = FloatArray(n); private val ws = FloatArray(n)
    private val wt = FloatArray(n); private val tmp = FloatArray(n)
    private val warped = IntArray(n)
    private val radius = maxOf(2, maxOf(w, h) / 120)
    override var count = 0
        private set

    override fun add(px: IntArray): ShotAlign {
        require(px.size >= n)
        val al = aligner.align(px)
        val outside = aligner.warp(px, al, warped)
        for (i in 0 until n) tmp[i] = luma(warped[i]) / 255f
        for (y in 0 until h) for (x in 0 until w) {
            val i = y * w + x
            val contrast = if (x == 0 || y == 0 || x == w - 1 || y == h - 1) 0f
                else abs(4 * tmp[i] - tmp[i - 1] - tmp[i + 1] - tmp[i - w] - tmp[i + w])
            val c = warped[i]
            val cr = ((c shr 16) and 0xFF) / 255f; val cg = ((c shr 8) and 0xFF) / 255f; val cb = (c and 0xFF) / 255f
            val m = (cr + cg + cb) / 3f
            val sat = sqrt(((cr - m) * (cr - m) + (cg - m) * (cg - m) + (cb - m) * (cb - m)) / 3f)
            val expo = well(cr) * well(cg) * well(cb)
            wt[i] = if (outside?.get(i) == true) 0f else (contrast + .02f) * (sat + .05f) * (expo + 1e-4f)
        }
        val masking = count > 0 && deghost
        if (count == 0) for (i in 0 until n) ref[i] = (tmp[i] * 255f + .5f).toInt()
        else if (masking) ghosts(outside)
        boxBlur(wt, tmp, w, h, radius)
        boxBlur(wt, tmp, w, h, radius)
        if (masking) for (i in 0 until n) wt[i] *= 1f - minOf(1f, dev[i] * 2f)
        for (i in 0 until n) {
            val k = wt[i]; if (k <= 0f) continue
            val c = warped[i]
            r[i] += k * ((c shr 16) and 0xFF); g[i] += k * ((c shr 8) and 0xFF); b[i] += k * (c and 0xFF); ws[i] += k
        }
        count++
        return al
    }

    private fun well(v: Float): Float { val d = v - .5f; return exp(-d * d / (2 * .2f * .2f)) }

    /**
     * Masque des zones mobiles dans [dev] (0 à 1, adouci) : courbe moyenne de passage de la vue centrale à cette vue
     * (luminance [tmp], par niveau de la référence), écart à cette courbe moyenné sur 5 × 5 pixels (un léger défaut
     * d'alignement sur un contour ne compte pas), seuil, puis élargi. Hors référence brûlée ou bouchée : rien à comparer.
     */
    private fun ghosts(outside: BooleanArray?) {
        val sum = FloatArray(256); val cnt = IntArray(256)
        for (i in 0 until n) {
            if (outside?.get(i) == true) continue
            val r = ref[i]; if (r in 6..249) { sum[r] += tmp[i]; cnt[r]++ }
        }
        for (i in 0 until n) {
            val r = ref[i]
            dev[i] = if (outside?.get(i) == true || r !in 6..249 || cnt[r] < 8) 0f else abs(tmp[i] - sum[r] / cnt[r])
        }
        boxBlur(dev, tmp, w, h, 2)
        for (i in 0 until n) dev[i] = if (dev[i] > GHOST) 1f else 0f
        boxBlur(dev, tmp, w, h, radius)
    }

    override fun result(): IntArray = IntArray(n) { i ->
        val k = ws[i].coerceAtLeast(1e-12f)
        (0xFF shl 24) or ((r[i] / k + .5f).toInt().coerceIn(0, 255) shl 16) or
            ((g[i] / k + .5f).toInt().coerceIn(0, 255) shl 8) or (b[i] / k + .5f).toInt().coerceIn(0, 255)
    }

    private companion object {
        /** Écart de luminance (0 à 1) au-delà duquel une zone est jugée mobile. */
        const val GHOST = .16f
    }
}

/**
 * Pose cumulée (bloc 4.6) : chaque pixel garde le plus clair des vues, sans alignement (les étoiles doivent tracer
 * leurs traînées, les phares leurs filés).
 */
class Lighten(override val w: Int, override val h: Int) : ShotMerger {
    private val n = w * h
    private val img = IntArray(n)
    override var count = 0
        private set

    override fun add(px: IntArray): ShotAlign {
        require(px.size >= n)
        for (i in 0 until n) {
            val a = img[i]; val c = px[i]
            img[i] = (0xFF shl 24) or (maxOf((a shr 16) and 0xFF, (c shr 16) and 0xFF) shl 16) or
                (maxOf((a shr 8) and 0xFF, (c shr 8) and 0xFF) shl 8) or maxOf(a and 0xFF, c and 0xFF)
        }
        count++
        return ShotAlign(1f, 0f, 0f)
    }

    override fun result(): IntArray = img.copyOf()
}

/**
 * Filtre ND virtuel : moyenne des vues alignées (léger bougé compensé). Ce qui bouge (eau, nuages, passants) se lisse
 * ou s'efface, comme avec une pose longue derrière un filtre gris neutre.
 */
class Averager(override val w: Int, override val h: Int) : ShotMerger {
    private val n = w * h
    private val aligner = Aligner(w, h, scaleSteps = 0)
    private val r = IntArray(n); private val g = IntArray(n); private val b = IntArray(n); private val cnt = ShortArray(n)
    private val warped = IntArray(n)
    override var count = 0
        private set

    override fun add(px: IntArray): ShotAlign {
        require(px.size >= n)
        val al = aligner.align(px)
        val outside = aligner.warp(px, al, warped)
        for (i in 0 until n) {
            if (outside?.get(i) == true) continue
            val c = warped[i]
            r[i] += (c shr 16) and 0xFF; g[i] += (c shr 8) and 0xFF; b[i] += c and 0xFF; cnt[i]++
        }
        count++
        return al
    }

    override fun result(): IntArray = IntArray(n) { i ->
        val k = cnt[i].toInt().coerceAtLeast(1)
        (0xFF shl 24) or ((r[i] + k / 2) / k shl 16) or ((g[i] + k / 2) / k shl 8) or ((b[i] + k / 2) / k)
    }
}

/**
 * Pose longue simulée, « Effacer les passants » (bloc 5.3) : médiane par canal des vues alignées. Ce qui ne reste pas
 * à la même place dans la moitié des vues disparaît entièrement (la moyenne n'en laisse qu'un fantôme). Chaque vue est
 * gardée (3 octets par pixel) : peu de vues ([SimulatedLong.MEDIAN_FRAMES]), plus lent que la moyenne.
 */
class MedianStack(override val w: Int, override val h: Int) : ShotMerger {
    private val n = w * h
    private val aligner = Aligner(w, h, scaleSteps = 0)
    private val frames = ArrayList<ByteArray>()
    private val warped = IntArray(n)
    override val count: Int get() = frames.size

    override fun add(px: IntArray): ShotAlign {
        require(px.size >= n)
        val al = aligner.align(px)
        val outside = aligner.warp(px, al, warped)
        val first = frames.firstOrNull()
        val rgb = ByteArray(n * 3)
        for (i in 0 until n) {
            val j = i * 3
            if (outside?.get(i) == true && first != null) {   // hors champ après alignement : la première vue
                rgb[j] = first[j]; rgb[j + 1] = first[j + 1]; rgb[j + 2] = first[j + 2]; continue
            }
            val c = warped[i]
            rgb[j] = (c shr 16).toByte(); rgb[j + 1] = (c shr 8).toByte(); rgb[j + 2] = c.toByte()
        }
        frames += rgb
        return al
    }

    override fun result(): IntArray {
        val k = frames.size
        require(k > 0)
        val v = IntArray(k)
        val out = IntArray(n)
        for (i in 0 until n) {
            var c = 0xFF shl 24
            for (ch in 0 until 3) {
                val j = i * 3 + ch
                for (f in 0 until k) {   // tri par insertion : peu de vues
                    val x = frames[f][j].toInt() and 0xFF
                    var p = f
                    while (p > 0 && v[p - 1] > x) { v[p] = v[p - 1]; p-- }
                    v[p] = x
                }
                val m = if (k % 2 == 1) v[k / 2] else (v[k / 2 - 1] + v[k / 2] + 1) / 2
                c = c or (m shl (16 - 8 * ch))
            }
            out[i] = c
        }
        return out
    }
}
