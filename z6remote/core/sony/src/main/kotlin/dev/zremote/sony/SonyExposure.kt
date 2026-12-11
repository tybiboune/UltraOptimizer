package dev.zremote.sony

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Modes de prise de vue simulés sur un appareil laissé en M : la visée (où les réglages se voient) sert de cellule,
 * le téléphone choisit ouverture, vitesse et ISO selon le mode, comme le ferait l'automatisme du boîtier.
 *
 * Grandeurs en IL (APEX) : Av = 2·log2(N), Tv = −log2(t), Sv = log2(ISO/100) ; une exposition vaut Av + Tv − Sv (EV100).
 */
object SonyExposure {
    const val M = 1L; const val P = 2L; const val A = 3L; const val S = 4L
    const val AUTO = 0x8010L; const val PORTRAIT = 0x8011L; const val LANDSCAPE = 0x8012L; const val MACRO = 0x8013L
    const val SPORT = 0x8014L; const val NIGHT = 0x8015L
    /** Ordre présenté dans l'interface. */
    val MODES = listOf(M, P, A, S, AUTO, PORTRAIT, LANDSCAPE, MACRO, SPORT, NIGHT)

    /** Gris moyen (luminance linéaire) visé par la mesure. */
    const val MID = 0.18
    /** Écart toléré avant de corriger (évite le pompage entre deux crans). */
    const val DEADBAND = 0.34

    data class Exposure(val f: Double, val t: Double, val iso: Int) {
        val ev100: Double get() = av(f) + tv(t) - sv(iso)
    }

    /** Ce que l'appareil laisse choisir : valeurs permises (vides : réglage figé, par la bague par exemple). */
    data class Choices(val fs: List<Double>, val ts: List<Double>, val isos: List<Int>)

    fun av(f: Double) = 2 * log2(f)
    fun tv(t: Double) = -log2(t)
    fun sv(iso: Int) = log2(iso / 100.0)
    private fun log2(x: Double) = ln(x) / ln(2.0)

    /** Plafond de l'ISO automatique selon le mode. */
    fun isoCap(mode: Long) = when (mode) { LANDSCAPE -> 1600; PORTRAIT, MACRO, NIGHT -> 3200; else -> 6400 }

    /**
     * Vitesse la plus lente tenue à main levée : 1/focale équivalente avec la stabilisation (3 IL), jamais plus lente
     * que 1/60 (sujets qui bougent). [zoom] : position 0..100 du RX10 IV (24–600 mm), progression géométrique.
     */
    fun safeShutter(zoom: Int?): Double {
        val focal = 24.0 * 25.0.pow((zoom ?: 0).coerceIn(0, 100) / 100.0)
        return min(1 / 60.0, 8 / focal)
    }

    /** Vitesse minimale visée par le mode (Sport : figer ; Nuit : deux IL plus lent que la main levée, 1/8 au plus lent). */
    fun minShutter(mode: Long, safe: Double) = when (mode) {
        SPORT -> 1 / 1000.0
        NIGHT -> min(1 / 8.0, safe * 4)
        else -> safe
    }

    /**
     * Mesure pondérée au centre d'une grille n×n de luminances linéaires (0..1) : écart en IL au gris moyen
     * (positif : image trop claire). Image écrêtée : écart majoré pour converger vite.
     */
    fun offset(grid: FloatArray, mode: Long = P): Double? {
        val n = sqrt(grid.size.toDouble()).toInt()
        if (n == 0 || n * n != grid.size) return null
        val sigma = if (mode == PORTRAIT || mode == MACRO) 0.22 else 0.4
        var sum = 0.0; var w = 0.0; var clipped = 0.0
        for (y in 0 until n) for (x in 0 until n) {
            val dx = (x + 0.5) / n - 0.5; val dy = (y + 0.5) / n - 0.5
            val k = exp(-(dx * dx + dy * dy) / (2 * sigma * sigma))
            val l = grid[y * n + x].toDouble().coerceIn(0.0, 1.0)
            sum += k * l; w += k
            if (l > 0.95) clipped += k
        }
        val m = (sum / w).coerceAtLeast(0.0005)
        val d = log2(m / MID)
        return if (clipped / w > 0.5) max(d, 0.0) + 1.5 else d
    }

    /** Grille n×n de luminances linéaires depuis des pixels ARGB (sRGB) de taille w×h. */
    fun grid(px: IntArray, w: Int, h: Int, n: Int = 8): FloatArray {
        val sum = DoubleArray(n * n); val count = IntArray(n * n)
        for (y in 0 until h) {
            val gy = y * n / h
            for (x in 0 until w) {
                val c = px[y * w + x]
                val l = 0.2126 * LIN[(c shr 16) and 0xFF] + 0.7152 * LIN[(c shr 8) and 0xFF] + 0.0722 * LIN[c and 0xFF]
                val i = gy * n + x * n / w
                sum[i] += l; count[i]++
            }
        }
        return FloatArray(n * n) { if (count[it] == 0) 0f else (sum[it] / count[it]).toFloat() }
    }

    private val LIN = DoubleArray(256) { v -> val c = v / 255.0; if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4) }

    /**
     * Réglages pour atteindre [need] (EV100 voulu : lumière de la scène moins la correction) dans [mode].
     * [now] : réglages en place (ouverture en A, vitesse en S, ISO quand l'ISO auto est coupé) ; [c] : valeurs
     * permises (ouverture vide : bague, l'ouverture reste celle de l'appareil). [safe] : vitesse main levée.
     */
    fun plan(mode: Long, need: Double, now: Exposure, c: Choices, autoIso: Boolean, safe: Double): Exposure {
        if (mode == M) return now
        val fs = c.fs.sorted(); val ts = c.ts.sorted()
        val canF = fs.isNotEmpty() && mode != S && mode != A
        val canT = ts.isNotEmpty() && mode != S
        val avMin = if (canF) av(fs.first()) else av(now.f)
        val avMax = if (canF) av(fs.last()) else av(now.f)
        val tvMin = if (canT) tv(ts.last()) else tv(now.t)     // pose la plus longue
        val tvMax = if (canT) tv(ts.first()) else tv(now.t)    // vitesse la plus rapide
        val tvSafe = tv(minShutter(mode, safe))
        val cap = isoCap(mode)
        val isos = if (autoIso) c.isos.filter { it in 100..cap }.sorted().ifEmpty { listOf(now.iso) } else listOf(now.iso)

        fun prefAv(es: Double): Double = when (mode) {
            PORTRAIT, SPORT, NIGHT -> avMin
            LANDSCAPE -> av(8.0)
            MACRO -> av(5.6)
            // Programme : grande ouverture tant que la vitesse de sécurité l'exige, puis ouverture et vitesse montent ensemble jusqu'à f/8
            else -> avMin + max(0.0, es - (avMin + tvSafe)) / 2
        }.coerceIn(avMin, max(avMin, min(avMax, if (mode == LANDSCAPE || mode == MACRO) avMax else av(8.0))))

        var av = av(now.f); var tv = tv(now.t); var iso = isos.last()
        if (mode == S) {
            // Vitesse imposée : l'ouverture suit, l'ISO monte quand l'ouverture est au plus grand
            val avFloor = if (fs.isNotEmpty()) av(fs.first()) else av(now.f)
            val avTop = if (fs.isNotEmpty()) av(fs.last()) else av(now.f)
            for (i in isos) {
                val es = need + sv(i)
                iso = i; av = (es - tv).coerceIn(avFloor, avTop)
                if (es - tv >= avFloor - 0.17) break
            }
            val f = if (fs.isNotEmpty()) nearest(fs) { abs(av(it) - av) } else now.f
            return Exposure(f, now.t, fineIso(need, av(f) + tv, iso, isos, autoIso))
        }
        for (i in isos) {
            val es = need + sv(i)
            iso = i
            av = if (mode == A || !canF) av(now.f) else prefAv(es)
            tv = es - av
            if (tv >= tvSafe - 0.34) break
        }
        // Trop de lumière : on ferme (sauf en A), puis la vitesse plafonne
        if (tv > tvMax && canF) { av = min(avMax, need + sv(iso) - tvMax); tv = need + sv(iso) - av }
        tv = tv.coerceIn(tvMin, tvMax)
        val f = if (canF) nearest(fs) { abs(av(it) - av) } else now.f
        val want = need + sv(iso) - av(f)
        var t = if (canT) nearest(ts) { abs(tv(it) - want) } else now.t
        // Arrondi sous la vitesse minimale du mode alors qu'elle était presque tenue : cran supérieur, l'ISO rattrape
        if (canT && tv(t) < tvSafe - 0.05 && want >= tvSafe - 0.34 && autoIso) ts.filter { tv(it) >= tvSafe - 0.05 }.maxOrNull()?.let { t = it }
        return Exposure(f, t, fineIso(need, av(f) + tv(t), iso, isos, autoIso))
    }

    /** Dernier ajustement par l'ISO (auto) pour rattraper l'écart laissé par les crans d'ouverture et de vitesse. */
    private fun fineIso(need: Double, avTv: Double, iso: Int, isos: List<Int>, autoIso: Boolean): Int {
        if (!autoIso) return iso
        val wanted = avTv - need     // Sv voulu
        return nearest(isos) { abs(sv(it) - wanted) }
    }

    private fun <T> nearest(xs: List<T>, d: (T) -> Double): T = xs.minBy(d)

    /** Vitesse Sony (« 1/250 », « 2.5" ») → secondes ; null pour BULB ou un texte inconnu. */
    fun seconds(s: String): Double? {
        val t = s.trim()
        if (t.startsWith("1/")) return t.removePrefix("1/").toDoubleOrNull()?.takeIf { it > 0 }?.let { 1 / it }
        return t.removeSuffix("\"").toDoubleOrNull()?.takeIf { it > 0 }
    }
}
