package dev.zremote.camera

import kotlin.math.floor

/**
 * Fausses couleurs : chaque pixel est remplacé selon sa luminance (en % IRE). Les plages repères
 * (bouché, ombres, gris moyen, peau, hautes lumières, écrêté) sont colorées, le reste passe en gris.
 */
object FalseColor {
    private val bands = listOf(
        0.0 to 2.5 to 0xFF7E2BC9.toInt(),   // bouché : violet
        2.5 to 10.0 to 0xFF1E5BFF.toInt(),  // ombres profondes : bleu
        38.0 to 48.0 to 0xFF3CC24A.toInt(), // gris moyen 18 % : vert
        52.0 to 58.0 to 0xFFFF7FB0.toInt(), // peau claire : rose
        93.0 to 99.0 to 0xFFFFD21E.toInt(), // hautes lumières : jaune
        99.0 to 101.0 to 0xFFFF2A2A.toInt(), // écrêté : rouge
    )

    fun colorFor(luma: Int): Int {
        val ire = luma * 100.0 / 255
        for ((range, color) in bands) if (ire >= range.first && ire < range.second) return color
        val g = luma / 2 + 40 // gris atténué pour faire ressortir les repères
        return (0xFF shl 24) or (g shl 16) or (g shl 8) or g
    }

    fun apply(px: IntArray): IntArray = IntArray(px.size) { colorFor(ImageAnalysis.luma(px[it])) }
}

/**
 * LUT 3D au format .cube (Adobe / Resolve), appliquée par interpolation trilinéaire :
 * aperçu étalonné d'un profil plat (N-Log…) pendant la visée.
 */
class CubeLut(val title: String, val size: Int, private val data: FloatArray, private val domainMin: FloatArray, private val domainMax: FloatArray) {
    init {
        require(size in 2..256) { Tr.t("lut.size", size) }
        require(data.size == size * size * size * 3) { Tr.t("lut.incomplete") }
    }

    /** Valeurs r, g, b, r variant le plus vite (envoyées telles quelles au GPU). */
    val values: FloatArray get() = data
    fun domainMinOf(c: Int) = domainMin[c]
    fun domainMaxOf(c: Int) = domainMax[c]

    private fun at(r: Int, g: Int, b: Int, c: Int) = data[((b * size + g) * size + r) * 3 + c]

    /** Applique la LUT à un pixel ARGB (alpha conservé). */
    fun map(argb: Int): Int {
        val inp = floatArrayOf(((argb shr 16) and 0xFF) / 255f, ((argb shr 8) and 0xFF) / 255f, (argb and 0xFF) / 255f)
        val pos = FloatArray(3) { c ->
            val t = ((inp[c] - domainMin[c]) / (domainMax[c] - domainMin[c])).coerceIn(0f, 1f)
            t * (size - 1)
        }
        val i0 = IntArray(3) { floor(pos[it]).toInt().coerceAtMost(size - 2) }
        val f = FloatArray(3) { pos[it] - i0[it] }
        val out = FloatArray(3)
        for (c in 0 until 3) {
            fun v(dr: Int, dg: Int, db: Int) = at(i0[0] + dr, i0[1] + dg, i0[2] + db, c)
            val c00 = v(0, 0, 0) * (1 - f[0]) + v(1, 0, 0) * f[0]
            val c10 = v(0, 1, 0) * (1 - f[0]) + v(1, 1, 0) * f[0]
            val c01 = v(0, 0, 1) * (1 - f[0]) + v(1, 0, 1) * f[0]
            val c11 = v(0, 1, 1) * (1 - f[0]) + v(1, 1, 1) * f[0]
            val c0 = c00 * (1 - f[1]) + c10 * f[1]
            val c1 = c01 * (1 - f[1]) + c11 * f[1]
            out[c] = c0 * (1 - f[2]) + c1 * f[2]
        }
        fun q(x: Float) = (x * 255f + 0.5f).toInt().coerceIn(0, 255)
        return (argb and 0xFF000000.toInt()) or (q(out[0]) shl 16) or (q(out[1]) shl 8) or q(out[2])
    }

    fun apply(px: IntArray): IntArray = IntArray(px.size) { map(px[it]) }

    companion object {
        /** Lit un fichier .cube ; IllegalArgumentException avec numéro de ligne en cas d'erreur. */
        fun parse(text: String): CubeLut {
            var title = ""
            var size = 0
            val min = floatArrayOf(0f, 0f, 0f)
            val max = floatArrayOf(1f, 1f, 1f)
            val values = ArrayList<Float>()
            text.lineSequence().forEachIndexed { n, raw ->
                val line = raw.trim()
                if (line.isEmpty() || line.startsWith("#")) return@forEachIndexed
                val parts = line.split(Regex("\\s+"))
                fun floats(k: Int) = parts.drop(1).take(k).map { it.toFloatOrNull() ?: throw IllegalArgumentException(Tr.t("lut.number", n + 1)) }
                when (parts[0].uppercase()) {
                    "TITLE" -> title = line.substringAfter("TITLE").trim().trim('"')
                    "LUT_3D_SIZE" -> size = parts.getOrNull(1)?.toIntOrNull() ?: throw IllegalArgumentException(Tr.t("lut.bad_size", n + 1))
                    "LUT_1D_SIZE" -> throw IllegalArgumentException(Tr.t("lut.1d"))
                    "DOMAIN_MIN" -> floats(3).forEachIndexed { i, v -> min[i] = v }
                    "DOMAIN_MAX" -> floats(3).forEachIndexed { i, v -> max[i] = v }
                    else -> {
                        if (parts.size != 3) throw IllegalArgumentException(Tr.t("lut.three", n + 1))
                        parts.forEach { values += it.toFloatOrNull() ?: throw IllegalArgumentException(Tr.t("lut.number", n + 1)) }
                    }
                }
            }
            require(size > 0) { Tr.t("lut.no_size") }
            require(values.size == size * size * size * 3) { Tr.t("lut.count", values.size / 3, size * size * size) }
            return CubeLut(title, size, values.toFloatArray(), min, max)
        }
    }
}
