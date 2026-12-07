package dev.zremote.camera

import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Fusion des deux vues : ÉCRAN (les clairs s'additionnent, les noirs disparaissent), ÉCLAIRCIR (le plus clair des deux),
 * MOYENNE (fondu égal), PRODUIT (les sombres s'additionnent, les blancs disparaissent), SILHOUETTE (la seconde vue
 * remplit la silhouette sombre de la première, posée sur un fond clair : le portrait-paysage classique).
 */
enum class BlendMode { SCREEN, LIGHTEN, AVERAGE, MULTIPLY, SILHOUETTE }

/**
 * Place de la première vue (A) dans le cadre de la seconde (B) : centre ([cx], [cy], fractions du cadre de B), échelle
 * (1 : A couvre exactement B), rotation en degrés.
 */
data class DexpLayer(val cx: Float = .5f, val cy: Float = .5f, val scale: Float = 1f, val rotation: Float = 0f) {
    /** Déplacement (fractions du cadre), facteur de zoom et rotation (degrés) d'un geste. */
    fun moved(dx: Float, dy: Float, zoom: Float = 1f, turn: Float = 0f) =
        DexpLayer((cx + dx).coerceIn(-.5f, 1.5f), (cy + dy).coerceIn(-.5f, 1.5f), (scale * zoom).coerceIn(.2f, 5f), ((rotation + turn + 540f) % 360f) - 180f)
}

/**
 * Réglages : [opacity] poids de la première vue (0–1) ; [threshold] (0–255) seuil de la silhouette, [invert] silhouette
 * claire sur fond sombre.
 */
data class DexpSettings(val mode: BlendMode = BlendMode.SCREEN, val opacity: Float = 1f, val threshold: Int = 128, val invert: Boolean = false,
                        /** Silhouette découpée par le détourage de la personne (bloc 6.2) plutôt que par le seuil. */
                        val useMask: Boolean = false)

/**
 * Détourage d'une image (bloc 6.2) : [w] × [h] valeurs de 0 (fond) à 1 (personne), dans le cadre de l'image détourée
 * (n'importe quelle définition : il est lu en fractions).
 */
class DexpMask(val w: Int, val h: Int, val v: FloatArray) {
    init { require(v.size >= w * h && w > 0 && h > 0) }

    /** Valeur au point ([u], [t]) en fractions de l'image (bilinéaire, bords prolongés). */
    fun at(u: Float, t: Float): Float {
        val x = (u * w - .5f).coerceIn(0f, w - 1f); val y = (t * h - .5f).coerceIn(0f, h - 1f)
        val x0 = x.toInt(); val y0 = y.toInt(); val x1 = min(x0 + 1, w - 1); val y1 = min(y0 + 1, h - 1)
        val fx = x - x0; val fy = y - y0
        val top = v[y0 * w + x0] * (1 - fx) + v[y0 * w + x1] * fx
        val bot = v[y1 * w + x0] * (1 - fx) + v[y1 * w + x1] * fx
        return top * (1 - fy) + bot * fy
    }

    /** Une personne détourée : entre 3 % et 90 % de l'image sûrement sur elle. */
    fun hasPerson(): Boolean {
        val n = w * h
        var on = 0
        for (i in 0 until n) if (v[i] > .5f) on++
        return on > n * .03 && on < n * .9
    }
}

/**
 * Une vue ajoutée à l'exposition multiple (bloc 6.6) : sa place, sa fusion ; [moveNew] (bloc 6.5) : c'est la nouvelle
 * vue qui se place dans le cadre du montage déjà fait (sinon le montage se place dans le cadre de la nouvelle vue).
 */
data class DexpStep(val layer: DexpLayer = DexpLayer(), val settings: DexpSettings = DexpSettings(), val moveNew: Boolean = false,
                    /** Détourage du montage au moment de la vue (silhouette « personne »), null : aucun. */
                    val mask: DexpMask? = null)

/** Image ARGB [w] × [h]. */
class DexpImage(val w: Int, val h: Int, val px: IntArray) { init { require(px.size >= w * h) } }

/** Mode conseillé d'après la première vue, et pourquoi. */
data class DexpSuggestion(val settings: DexpSettings, val reason: Reason) {
    enum class Reason { PERSON, SILHOUETTE_ON_LIGHT, SILHOUETTE_ON_DARK, DARK, BRIGHT, BALANCED }
}

/** Double exposition calculée sur le téléphone, en direct sur la visée comme en pleine définition. */
object DoubleExposure {
    /**
     * Conseil d'après la luminance de la première vue (réduite) : un sujet sombre détaché d'un fond clair (bords clairs,
     * centre plus sombre) appelle la silhouette, au seuil d'Otsu ; et inversement (sujet clair sur fond noir) ; une
     * image sombre, l'écran ; une image claire, le produit ; sinon éclaircir.
     */
    fun suggest(a: Luma): DexpSuggestion {
        val n = a.w * a.h
        val hist = IntArray(256)
        var sum = 0L
        for (i in 0 until n) { val v = a.px[i].coerceIn(0, 255); hist[v]++; sum += v }
        val mean = sum.toDouble() / n
        val t = otsu(hist, n)
        // Bords (10 %) et centre (moitié centrale)
        var edge = 0L; var en = 0; var center = 0L; var cn = 0
        val bx = max(1, a.w / 10); val by = max(1, a.h / 10)
        for (y in 0 until a.h) for (x in 0 until a.w) {
            val v = a.px[y * a.w + x]
            if (x < bx || y < by || x >= a.w - bx || y >= a.h - by) { edge += v; en++ }
            else if (x in a.w / 4 until a.w * 3 / 4 && y in a.h / 4 until a.h * 3 / 4) { center += v; cn++ }
        }
        val e = edge.toDouble() / en; val c = center.toDouble() / max(1, cn)
        var dark = 0; for (v in 0 until t) dark += hist[v]
        val darkPart = dark.toDouble() / n
        return when {
            e > 150 && e - c > 40 && darkPart in .08..0.75 -> DexpSuggestion(DexpSettings(BlendMode.SILHOUETTE, 1f, t, false), DexpSuggestion.Reason.SILHOUETTE_ON_LIGHT)
            e < 70 && c - e > 40 && darkPart in .25..0.92 -> DexpSuggestion(DexpSettings(BlendMode.SILHOUETTE, 1f, t, true), DexpSuggestion.Reason.SILHOUETTE_ON_DARK)
            mean < 100 -> DexpSuggestion(DexpSettings(BlendMode.SCREEN, 1f, t), DexpSuggestion.Reason.DARK)
            mean > 170 -> DexpSuggestion(DexpSettings(BlendMode.MULTIPLY, 1f, t), DexpSuggestion.Reason.BRIGHT)
            else -> DexpSuggestion(DexpSettings(BlendMode.LIGHTEN, .85f, t), DexpSuggestion.Reason.BALANCED)
        }
    }

    /** Conseil quand une personne est détourée (bloc 6.2) : la vue suivante la remplit. */
    fun suggestPerson(base: DexpSuggestion): DexpSuggestion =
        DexpSuggestion(base.settings.copy(mode = BlendMode.SILHOUETTE, opacity = 1f, invert = false, useMask = true), DexpSuggestion.Reason.PERSON)

    /** Seuil d'Otsu (séparation optimale des sombres et des clairs), placé à mi-chemin des deux classes. */
    fun otsu(hist: IntArray, n: Int): Int {
        var total = 0.0; for (v in 0..255) total += v.toDouble() * hist[v]
        var wb = 0.0; var sb = 0.0; var best = 0.0; var t = 128
        for (v in 0..255) {
            wb += hist[v]; if (wb == 0.0) continue
            val wf = n - wb; if (wf <= 0.0) break
            sb += v.toDouble() * hist[v]
            val mb = sb / wb; val mf = (total - sb) / wf
            val between = wb * wf * (mb - mf) * (mb - mf)
            if (between > best) { best = between; t = ((mb + mf) / 2).toInt() } // milieu des deux classes
        }
        return t.coerceIn(1, 254)
    }

    /**
     * Ajoute [shot] au montage [acc] selon [step] (bloc 6.3, 6.6) : le cadre est celui de l'image qui ne bouge pas.
     * [accSpare], [shotSpare] : l'image peut servir de sortie (inutile ensuite), sinon une nouvelle est allouée.
     */
    fun step(acc: DexpImage, shot: DexpImage, step: DexpStep, accSpare: Boolean = false, shotSpare: Boolean = false): DexpImage =
        if (!step.moveNew) DexpImage(shot.w, shot.h, blend(shot.px, shot.w, shot.h, acc.px, acc.w, acc.h, step.layer, step.settings,
            mask = step.mask, out = if (shotSpare) shot.px else IntArray(shot.w * shot.h)))
        else DexpImage(acc.w, acc.h, blend(acc.px, acc.w, acc.h, shot.px, shot.w, shot.h, step.layer, step.settings, placedIsNew = true,
            mask = step.mask, out = if (accSpare) acc.px else IntArray(acc.w * acc.h)))

    /** Montage complet : [first], puis chaque vue suivante avec sa place et sa fusion (images consommées). */
    fun compose(first: DexpImage, shots: List<Pair<DexpImage, DexpStep>>): DexpImage =
        shots.fold(first) { acc, (shot, st) -> step(acc, shot, st, accSpare = true, shotSpare = true) }

    /**
     * Fusion : chaque pixel de [b] ([bw] × [bh], fixe) avec le pixel de [a] ([aw] × [ah]) qui s'y pose selon [layer]
     * (bilinéaire). Résultat dans [out] (peut être [b] lui-même). Rôles : [a] est l'image déjà prise et [b] la nouvelle,
     * ou l'inverse si [placedIsNew] (bloc 6.5) ; la silhouette est toujours découpée dans l'image déjà prise. Hors de
     * l'image placée : l'image fixe seule ; en silhouette (image déjà prise placée), ses bords prolongés (son fond).
     * [mask] : détourage de l'image déjà prise, qui découpe la silhouette si [DexpSettings.useMask].
     */
    fun blend(b: IntArray, bw: Int, bh: Int, a: IntArray, aw: Int, ah: Int, layer: DexpLayer, s: DexpSettings,
              placedIsNew: Boolean = false, mask: DexpMask? = null, out: IntArray = IntArray(bw * bh)): IntArray {
        // Pixel de B (x, y) → pixel de A : centre de A sur (cx, cy), A agrandie pour couvrir B, puis échelle et rotation
        val cover = max(bw.toFloat() / aw, bh.toFloat() / ah) * layer.scale
        val r = Math.toRadians(-layer.rotation.toDouble())
        val cs = (cos(r) / cover).toFloat(); val sn = (sin(r) / cover).toFloat()
        val ox = layer.cx * bw; val oy = layer.cy * bh
        val op = s.opacity.coerceIn(0f, 1f)
        val t = s.threshold.toFloat(); val feather = 22f
        val silhouette = s.mode == BlendMode.SILHOUETTE
        val extend = silhouette && !placedIsNew
        val cut = mask?.takeIf { silhouette && s.useMask }
        for (y in 0 until bh) {
            val py = y + .5f - oy
            for (x in 0 until bw) {
                val i = y * bw + x
                val px = x + .5f - ox
                var sx = aw / 2f + px * cs - py * sn - .5f
                var sy = ah / 2f + px * sn + py * cs - .5f
                val fixed = b[i]
                val inside = sx >= 0f && sy >= 0f && sx <= aw - 1f && sy <= ah - 1f
                if (!inside && !extend) { out[i] = fixed; continue }
                if (!inside) { sx = sx.coerceIn(0f, aw - 1f); sy = sy.coerceIn(0f, ah - 1f) }
                val placed = bilinear(a, aw, ah, sx, sy)
                // ca : image déjà prise, cb : nouvelle
                val ca = if (placedIsNew) fixed else placed
                val cb = if (placedIsNew) placed else fixed
                val br = (cb shr 16) and 0xFF; val bg = (cb shr 8) and 0xFF; val bb = cb and 0xFF
                val ar = (ca shr 16) and 0xFF; val ag = (ca shr 8) and 0xFF; val ab = ca and 0xFF
                var rr: Int; var gg: Int; var bl: Int
                if (silhouette) {
                    // Masque : 1 dans la silhouette (la personne détourée ; sinon le sombre, ou le clair si inversée,
                    // fondu sur ±feather autour du seuil)
                    var m = if (cut != null) {
                        if (placedIsNew) cut.at((x + .5f) / bw, (y + .5f) / bh) else cut.at((sx + .5f) / aw, (sy + .5f) / ah)
                    } else {
                        val l = luma(ca)
                        val k = ((t + feather - l) / (2 * feather)).coerceIn(0f, 1f)
                        k * k * (3 - 2 * k)
                    }
                    if (s.invert) m = 1 - m
                    rr = (br * m + ar * (1 - m)).toInt(); gg = (bg * m + ag * (1 - m)).toInt(); bl = (bb * m + ab * (1 - m)).toInt()
                } else {
                    rr = mix(br, ar, s.mode); gg = mix(bg, ag, s.mode); bl = mix(bb, ab, s.mode)
                }
                if (op < 1f) { rr = (br + (rr - br) * op).toInt(); gg = (bg + (gg - bg) * op).toInt(); bl = (bb + (bl - bb) * op).toInt() }
                out[i] = (0xFF shl 24) or (rr.coerceIn(0, 255) shl 16) or (gg.coerceIn(0, 255) shl 8) or bl.coerceIn(0, 255)
            }
        }
        return out
    }

    private fun mix(b: Int, a: Int, mode: BlendMode): Int = when (mode) {
        BlendMode.SCREEN -> 255 - (255 - a) * (255 - b) / 255
        BlendMode.LIGHTEN -> max(a, b)
        BlendMode.AVERAGE -> (a + b + 1) / 2
        BlendMode.MULTIPLY -> a * b / 255
        BlendMode.SILHOUETTE -> b
    }

    /** Inverse de la pose : point de A (fractions) sous un point de B (fractions), pour placer un repère. */
    fun toA(layer: DexpLayer, bw: Int, bh: Int, aw: Int, ah: Int, u: Float, v: Float): Pair<Float, Float> {
        val cover = max(bw.toFloat() / aw, bh.toFloat() / ah) * layer.scale
        val r = Math.toRadians(-layer.rotation.toDouble())
        val px = u * bw - layer.cx * bw; val py = v * bh - layer.cy * bh
        val sx = aw / 2f + ((px * cos(r) - py * sin(r)) / cover).toFloat()
        val sy = ah / 2f + ((px * sin(r) + py * cos(r)) / cover).toFloat()
        return sx / aw to sy / ah
    }

    internal fun clamp01(v: Float) = min(1f, max(0f, v))
}
