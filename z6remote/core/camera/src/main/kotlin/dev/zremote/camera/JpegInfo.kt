package dev.zremote.camera

/** Dimensions d'un JPEG lues dans son segment SOF, sans décoder l'image. */
object JpegInfo {
    fun size(b: ByteArray): Pair<Int, Int>? {
        if (b.size < 4 || b[0] != 0xFF.toByte() || b[1] != 0xD8.toByte()) return null
        var i = 2
        while (i + 9 < b.size) {
            if (b[i] != 0xFF.toByte()) return null
            val m = b[i + 1].toInt() and 0xFF
            when {
                m == 0xFF -> { i++; continue }
                m == 0x01 || m in 0xD0..0xD7 -> { i += 2; continue }
                m == 0xD9 || m == 0xDA -> return null // fin ou début des données sans SOF
            }
            val len = u16(b, i + 2)
            if (m in 0xC0..0xCF && m != 0xC4 && m != 0xC8 && m != 0xCC) {
                return u16(b, i + 7) to u16(b, i + 5) // largeur, hauteur
            }
            i += 2 + len
        }
        return null
    }

    private fun u16(b: ByteArray, i: Int) = ((b[i].toInt() and 0xFF) shl 8) or (b[i + 1].toInt() and 0xFF)
}
