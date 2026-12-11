package dev.zremote.camera

/**
 * Lunettes noires : les deux yeux nettement plus sombres que la peau du visage (joues, front), sans le blanc de l'œil.
 * Un œil fermé a la clarté de la paupière (peau) ; un œil ouvert montre son blanc. Estimation : la détection de
 * visages ne le dit pas.
 */
object Sunglasses {
    /**
     * [lum] : luminance 0..255 du visage recadré sur son cadre, [n] × [n] ; [leftEye], [rightEye] : centres des yeux
     * dans ce recadrage (0..1).
     */
    fun detect(lum: IntArray, n: Int, leftEye: Pair<Float, Float>, rightEye: Pair<Float, Float>): Boolean {
        require(lum.size == n * n)
        fun patch(cx: Float, cy: Float, r: Float): IntArray {
            val x0 = ((cx - r) * n).toInt().coerceIn(0, n - 1); val x1 = ((cx + r) * n).toInt().coerceIn(0, n - 1)
            val y0 = ((cy - r) * n).toInt().coerceIn(0, n - 1); val y1 = ((cy + r) * n).toInt().coerceIn(0, n - 1)
            val out = ArrayList<Int>()
            for (y in y0..y1) for (x in x0..x1) out += lum[y * n + x]
            return out.toIntArray().also { it.sort() }
        }
        val eyeY = (leftEye.second + rightEye.second) / 2
        val gap = kotlin.math.abs(rightEye.first - leftEye.first).coerceAtLeast(.2f)
        // Peau de référence : sous chaque œil (pommettes) et le front ; la valeur du milieu écarte une mèche, une ombre
        val skin = listOf(
            patch(leftEye.first, eyeY + gap * .55f, .06f), patch(rightEye.first, eyeY + gap * .55f, .06f),
            patch((leftEye.first + rightEye.first) / 2, eyeY - gap * .5f, .06f),
        ).map { it.average() }.sorted()[1]
        if (skin < 12) return false   // visage trop sombre pour juger
        return listOf(leftEye, rightEye).all { (x, y) ->
            val p = patch(x, y, gap * .18f)
            val mean = p.average(); val bright = p[(p.size * 3) / 4]   // 3/4 des pixels sous cette valeur : un reflet ne suffit pas
            mean < skin * .5 && bright < skin * .8
        }
    }
}
