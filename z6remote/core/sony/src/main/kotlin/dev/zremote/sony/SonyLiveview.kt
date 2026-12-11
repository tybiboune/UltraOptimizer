package dev.zremote.sony

import java.io.InputStream

/**
 * Flux de visée (startLiveview) : en-tête commun de 8 octets (0xFF, type, n° de série, horodatage), puis pour une
 * image (type 1) un en-tête de 128 octets (code 0x24356879, taille JPEG sur 3 octets, remplissage sur 1 octet), le JPEG
 * et son remplissage.
 */
object SonyLiveview {
    /** Prochaine image JPEG, ou null en fin de flux. Les autres paquets (type 2 : cadres) sont ignorés. */
    fun nextFrame(input: InputStream): ByteArray? {
        while (true) {
            val common = readExactly(input, 8) ?: return null
            if (common[0] != 0xFF.toByte()) throw SonyException(-1, "flux de visée désynchronisé")
            val type = common[1].toInt() and 0xFF
            val head = readExactly(input, 128) ?: return null
            val size = ((head[4].toInt() and 0xFF) shl 16) or ((head[5].toInt() and 0xFF) shl 8) or (head[6].toInt() and 0xFF)
            val pad = head[7].toInt() and 0xFF
            val payload = readExactly(input, size) ?: return null
            if (pad > 0) readExactly(input, pad) ?: return null
            if (type == 1) return payload
        }
    }

    private fun readExactly(input: InputStream, n: Int): ByteArray? {
        val b = ByteArray(n)
        var o = 0
        while (o < n) {
            val r = input.read(b, o, n - o)
            if (r < 0) return null
            o += r
        }
        return b
    }

    /** Paquet de visée tel que l'appareil l'envoie (pour les tests et le simulateur). */
    fun packet(seq: Int, jpeg: ByteArray, pad: Int = 0, type: Int = 1): ByteArray {
        val common = byteArrayOf(0xFF.toByte(), type.toByte(), (seq shr 8).toByte(), seq.toByte(), 0, 0, 0, 0)
        val head = ByteArray(128).also {
            it[0] = 0x24; it[1] = 0x35; it[2] = 0x68; it[3] = 0x79
            it[4] = (jpeg.size shr 16).toByte(); it[5] = (jpeg.size shr 8).toByte(); it[6] = jpeg.size.toByte(); it[7] = pad.toByte()
        }
        return common + head + jpeg + ByteArray(pad)
    }
}
