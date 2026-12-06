package dev.zremote.camera

/**
 * Aperçu JPEG rangé dans un fichier RAW au format TIFF (NEF, NRW) : le plus grand des JPEG que désignent les étiquettes
 * 0x201 / 0x202 de ses IFD (IFD0 et suivants, sous-IFD 0x14A). Les Nikon Z y gardent un JPEG en pleine définition : de
 * quoi fusionner un NEF sans le développer.
 */
object EmbeddedJpeg {
    /** Lit [n] octets à partir de [pos] (moins à la fin du fichier), ou null. */
    fun interface Source { fun read(pos: Long, n: Int): ByteArray? }

    /** Position et longueur du plus grand JPEG trouvé, ou null (pas un TIFF, rien d'utilisable). */
    fun largest(src: Source, size: Long): Pair<Long, Int>? {
        val head = src.read(0, 8) ?: return null
        if (head.size < 8) return null
        val little = when {
            head[0] == 'I'.code.toByte() && head[1] == 'I'.code.toByte() -> true
            head[0] == 'M'.code.toByte() && head[1] == 'M'.code.toByte() -> false
            else -> return null
        }
        fun u16(b: ByteArray, o: Int) = if (little) (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8)
            else ((b[o].toInt() and 0xFF) shl 8) or (b[o + 1].toInt() and 0xFF)
        fun u32(b: ByteArray, o: Int): Long = if (little) (u16(b, o).toLong() or (u16(b, o + 2).toLong() shl 16))
            else ((u16(b, o).toLong() shl 16) or u16(b, o + 2).toLong())
        if (u16(head, 2) != 42) return null
        var best: Pair<Long, Int>? = null
        val seen = HashSet<Long>()
        val todo = ArrayDeque<Long>().apply { add(u32(head, 4)) }
        while (todo.isNotEmpty() && seen.size < MAX_IFDS) {
            val at = todo.removeFirst()
            if (at <= 0 || at >= size || !seen.add(at)) continue
            val cnt = src.read(at, 2)?.takeIf { it.size == 2 }?.let { u16(it, 0) } ?: continue
            if (cnt == 0 || cnt > 1000) continue
            val body = src.read(at + 2, cnt * 12 + 4) ?: continue
            if (body.size < cnt * 12) continue
            var offset = -1L; var length = -1L
            for (i in 0 until cnt) {
                val e = i * 12
                val tag = u16(body, e); val type = u16(body, e + 2); val count = u32(body, e + 4)
                val value = if (type == 3) u16(body, e + 8).toLong() else u32(body, e + 8)
                when (tag) {
                    0x201 -> offset = value
                    0x202 -> length = value
                    0x14A -> if (count == 1L) todo += value else if (count in 2..16) {
                        src.read(value, (count * 4).toInt())?.let { arr -> for (k in 0 until arr.size / 4) todo += u32(arr, k * 4) }
                    }
                }
            }
            if (body.size >= cnt * 12 + 4) todo += u32(body, cnt * 12)
            if (offset > 0 && length > 0 && offset + length <= size && length > (best?.second ?: 0)) {
                // Un JPEG commence par FF D8
                val soi = src.read(offset, 2)
                if (soi != null && soi.size == 2 && soi[0] == 0xFF.toByte() && soi[1] == 0xD8.toByte()) best = offset to length.toInt()
            }
        }
        return best
    }

    private const val MAX_IFDS = 32
}
