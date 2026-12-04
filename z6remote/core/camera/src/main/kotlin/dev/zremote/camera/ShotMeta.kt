package dev.zremote.camera

import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** Zone AF retenue pour une prise, en fractions de l'image (centre [x], [y] ; largeur [w], hauteur [h]). */
data class AfBox(val x: Float, val y: Float, val w: Float, val h: Float)

/**
 * Réglages d'une prise lus dans son EXIF (JPEG ou NEF), pour les rappeler sur la photo comme pendant la visée.
 * Valeurs physiques : [exposureS] en secondes, [biasEv] en IL ; [program] et [metering] : codes EXIF.
 */
data class ShotMeta(
    val exposureS: Double? = null, val fNumber: Double? = null, val iso: Int? = null, val biasEv: Double? = null,
    val focalMm: Double? = null, val focal35: Int? = null, val program: Int? = null, val metering: Int? = null,
    val flashFired: Boolean? = null, val lens: String? = null, val model: String? = null, val date: String? = null,
    /** Orientation EXIF (1 normale, 3 à 180°, 6 à 90° horaire, 8 à 270°). */
    val orientation: Int = 1,
    val af: AfBox? = null,
) {
    val shutter: String? get() = exposureS?.takeIf { it > 0 }?.let(PropFormat::shutter)
    val aperture: String? get() = fNumber?.takeIf { it > 0 }?.let { "f/" + trim(it) }
    val isoText: String? get() = iso?.takeIf { it > 0 }?.let { "ISO $it" }
    /** « +0,7 », « −1,3 », « ±0 » (tiers d'IL arrondis). */
    val bias: String? get() = biasEv?.let { ev ->
        val r = (ev * 10).roundToInt() / 10.0
        when { abs(r) < 0.05 -> "±0"; r > 0 -> "+" + decimal(r); else -> "−" + decimal(-r) }
    }
    val focal: String? get() = focalMm?.takeIf { it > 0 }?.let { trim(it) + " mm" }
    /** Lettre du mode d'exposition (P, A, S, M), ou null. */
    val mode: String? get() = when (program) { 1 -> "M"; 2 -> "P"; 3 -> "A"; 4 -> "S"; else -> null }
    /** Rotation à appliquer à l'image pour l'afficher droite, en degrés. */
    val rotation: Int get() = when (orientation) { 3 -> 180; 6 -> 90; 8 -> 270; else -> 0 }

    private fun trim(d: Double) = if (abs(d - d.roundToInt()) < 0.05) d.roundToInt().toString() else String.format(Locale.ROOT, "%.1f", d)
    private fun decimal(d: Double) = String.format(Locale.FRANCE, "%.1f", d)
}

/**
 * Lecture de l'EXIF d'un début de fichier (le reste peut manquer : seules les valeurs présentes sont lues).
 * JPEG : segment APP1 « Exif » ; NEF : le fichier est lui-même un TIFF.
 * Zone AF : MakerNote Nikon, bloc AFInfo2 (0x00B7). Positions d'après ExifTool (hypothèse H26, à confirmer sur un
 * Z6 III) : versions « 01xx » (Z de première génération) à 0x10, versions « 03xx »/« 04xx » (Z9, Z8, Z6 III) à 0x3E,
 * chacune : largeur et hauteur de l'image AF, centre x et y de la zone, largeur et hauteur de la zone (int16u).
 */
object ExifReader {
    fun read(b: ByteArray): ShotMeta? {
        val at = tiffStart(b) ?: return null
        return runCatching { Tiff(b, at).meta() }.getOrNull()
    }

    /** Début de l'en-tête TIFF : en tête du fichier (NEF) ou dans le segment APP1 « Exif » d'un JPEG. */
    internal fun tiffStart(b: ByteArray): Int? {
        if (isTiff(b, 0)) return 0
        if (b.size < 4 || b[0] != 0xFF.toByte() || b[1] != 0xD8.toByte()) return null
        var i = 2
        while (i + 4 <= b.size && b[i] == 0xFF.toByte()) {
            val m = b[i + 1].toInt() and 0xFF
            if (m == 0xD9 || m == 0xDA) return null
            val len = ((b[i + 2].toInt() and 0xFF) shl 8) or (b[i + 3].toInt() and 0xFF)
            if (m == 0xE1 && i + 10 <= b.size && String(b, i + 4, 4, Charsets.ISO_8859_1) == "Exif" && isTiff(b, i + 10)) return i + 10
            i += 2 + len
        }
        return null
    }

    private fun isTiff(b: ByteArray, i: Int) = i + 8 <= b.size &&
        ((b[i] == 'I'.code.toByte() && b[i + 1] == 'I'.code.toByte() && b[i + 2] == 42.toByte() && b[i + 3] == 0.toByte()) ||
            (b[i] == 'M'.code.toByte() && b[i + 1] == 'M'.code.toByte() && b[i + 2] == 0.toByte() && b[i + 3] == 42.toByte()))

    private class Entry(val type: Int, val count: Int, val at: Int)

    /** Structure TIFF à partir de [base] (offsets relatifs à [base]). */
    private class Tiff(val b: ByteArray, val base: Int) {
        val little = b[base] == 'I'.code.toByte()

        fun u8(p: Int) = b[p].toInt() and 0xFF
        fun u16(p: Int) = if (little) u8(p) or (u8(p + 1) shl 8) else (u8(p) shl 8) or u8(p + 1)
        fun u32(p: Int): Long = if (little) (u16(p).toLong() or (u16(p + 2).toLong() shl 16)) else ((u16(p).toLong() shl 16) or u16(p + 2).toLong())

        fun ifd(off: Long): Map<Int, Entry> {
            val p = base + off.toInt()
            if (off <= 0 || p + 2 > b.size) return emptyMap()
            val n = u16(p)
            val out = HashMap<Int, Entry>()
            for (k in 0 until n) {
                val e = p + 2 + 12 * k
                if (e + 12 > b.size) break
                val type = u16(e + 2); val count = u32(e + 4).toInt()
                val size = count.toLong() * when (type) { 3, 8 -> 2; 4, 9, 11 -> 4; 5, 10, 12 -> 8; else -> 1 }
                val at = if (size <= 4) e + 8 else base + u32(e + 8).toInt()
                if (count >= 0 && at >= 0) out[u16(e)] = Entry(type, count, at)
            }
            return out
        }

        fun num(e: Entry?): Double? {
            if (e == null || e.count < 1) return null
            val p = e.at
            return when (e.type) {
                1, 7 -> if (p < b.size) u8(p).toDouble() else null
                3 -> if (p + 2 <= b.size) u16(p).toDouble() else null
                8 -> if (p + 2 <= b.size) u16(p).toShort().toDouble() else null
                4 -> if (p + 4 <= b.size) u32(p).toDouble() else null
                9 -> if (p + 4 <= b.size) u32(p).toInt().toDouble() else null
                5 -> if (p + 8 <= b.size) u32(p + 4).takeIf { it != 0L }?.let { u32(p).toDouble() / it } else null
                10 -> if (p + 8 <= b.size) u32(p + 4).toInt().takeIf { it != 0 }?.let { u32(p).toInt().toDouble() / it } else null
                else -> null
            }
        }

        fun text(e: Entry?): String? {
            if (e == null || e.type != 2 || e.at + e.count > b.size) return null
            return String(b, e.at, e.count, Charsets.ISO_8859_1).trimEnd('\u0000', ' ').takeIf { it.isNotBlank() }
        }

        fun meta(): ShotMeta {
            val ifd0 = ifd(u32(base + 4))
            val exif = ifd0[0x8769]?.let { num(it) }?.let { ifd(it.toLong()) }.orEmpty()
            val iso = num(exif[0x8827]) ?: num(exif[0x8833])
            return ShotMeta(
                exposureS = num(exif[0x829A]), fNumber = num(exif[0x829D]), iso = iso?.toInt(), biasEv = num(exif[0x9204]),
                focalMm = num(exif[0x920A]), focal35 = num(exif[0xA405])?.toInt()?.takeIf { it > 0 },
                program = num(exif[0x8822])?.toInt(), metering = num(exif[0x9207])?.toInt(),
                flashFired = num(exif[0x9209])?.let { it.toInt() and 1 == 1 },
                lens = text(exif[0xA434]), model = text(ifd0[0x0110]), date = text(exif[0x9003]),
                orientation = num(ifd0[0x0112])?.toInt() ?: 1,
                af = exif[0x927C]?.let { nikonAf(it) },
            )
        }

        /** Zone AF du MakerNote Nikon (« Nikon\0 », version, puis un TIFF propre, offsets relatifs à lui). */
        fun nikonAf(mn: Entry): AfBox? {
            val p = mn.at
            if (p + 18 > b.size || String(b, p, 5, Charsets.ISO_8859_1) != "Nikon") return null
            val inner = Tiff(b, p + 10)
            if (!isTiff(b, p + 10)) return null
            val af = inner.ifd(inner.u32(p + 14))[0x00B7] ?: return null
            val a = af.at
            if (a + 4 > b.size) return null
            val version = String(b, a, 4, Charsets.ISO_8859_1)
            val at = when { version.startsWith("01") -> 0x10; version.startsWith("03") || version.startsWith("04") -> 0x3E; else -> return null }
            if (af.count < at + 12 || a + at + 12 > b.size) return null
            val v = IntArray(6) { inner.u16(a + at + 2 * it) }
            val iw = v[0]; val ih = v[1]; val x = v[2]; val y = v[3]; val w = v[4]; val h = v[5]
            if (iw <= 0 || ih <= 0 || x !in 1 until iw || y !in 1 until ih || w > iw || h > ih) return null
            // Zone sans dimension (point unique) : un petit carré visible
            val fw = if (w > 0) w.toFloat() / iw else 0.04f
            val fh = if (h > 0) h.toFloat() / ih else 0.04f * iw / ih
            return AfBox(x.toFloat() / iw, y.toFloat() / ih, fw, fh)
        }
    }
}
