package dev.zremote.sim

import java.io.ByteArrayOutputStream

/**
 * EXIF minimal à la façon d'un hybride Nikon (TIFF petit-boutiste, MakerNote « Nikon » avec un bloc AFInfo2), pour
 * les JPEG du simulateur et les tests : réglages de prise et zone AF.
 */
object ExifBuilder {
    /** [af] : largeur et hauteur de l'image AF, centre x et y de la zone, largeur et hauteur de la zone. */
    class Shot(
        val exposure: Pair<Int, Int> = 1 to 250, val fNumber: Pair<Int, Int> = 40 to 10, val iso: Int = 400,
        val bias: Pair<Int, Int> = -1 to 3, val focal: Pair<Int, Int> = 50 to 1, val program: Int = 3, val metering: Int = 5,
        val lens: String = "NIKKOR Z 24-70mm f/4 S", val model: String = "NIKON Z6_3", val date: String = "2026:12:01 10:15:30",
        val orientation: Int = 1, val af: IntArray? = intArrayOf(6048, 4032, 3990, 1900, 600, 600), val afVersion: String = "0400",
    )

    private class E(val tag: Int, val type: Int, val count: Int, val data: ByteArray)

    private fun le16(v: Int) = byteArrayOf(v.toByte(), (v shr 8).toByte())
    private fun le32(v: Int) = byteArrayOf(v.toByte(), (v shr 8).toByte(), (v shr 16).toByte(), (v shr 24).toByte())
    private fun short(tag: Int, v: Int) = E(tag, 3, 1, le16(v))
    private fun long(tag: Int, v: Int) = E(tag, 4, 1, le32(v))
    private fun ratio(tag: Int, r: Pair<Int, Int>, signed: Boolean = false) = E(tag, if (signed) 10 else 5, 1, le32(r.first) + le32(r.second))
    private fun ascii(tag: Int, s: String) = (s.toByteArray(Charsets.ISO_8859_1) + 0).let { E(tag, 2, it.size, it) }

    private fun size(es: List<E>) = 2 + 12 * es.size + 4 + es.sumOf { if (it.data.size > 4) (it.data.size + 1) / 2 * 2 else 0 }

    /** Un IFD placé à [start] (offsets comptés depuis l'en-tête TIFF), ses données longues juste après. */
    private fun ifd(start: Int, entries: List<E>): ByteArray {
        val es = entries.sortedBy { it.tag }
        val head = ByteArrayOutputStream(); val tail = ByteArrayOutputStream()
        var data = start + 2 + 12 * es.size + 4
        head.write(le16(es.size))
        for (e in es) {
            head.write(le16(e.tag)); head.write(le16(e.type)); head.write(le32(e.count))
            if (e.data.size <= 4) head.write(e.data + ByteArray(4 - e.data.size))
            else {
                head.write(le32(data)); tail.write(e.data); if (e.data.size % 2 == 1) tail.write(0)
                data += (e.data.size + 1) / 2 * 2
            }
        }
        head.write(le32(0))
        return head.toByteArray() + tail.toByteArray()
    }

    private fun tiff(ifds: (Int) -> List<List<E>>): ByteArray = ByteArrayOutputStream().apply {
        write(byteArrayOf('I'.code.toByte(), 'I'.code.toByte(), 42, 0)); write(le32(8))
        var at = 8
        for (es in ifds(0)) { write(ifd(at, es)); at += size(es) }
    }.toByteArray()

    private fun makerNote(s: Shot): ByteArray {
        val af = s.af ?: return ByteArray(0)
        val block = ByteArray(0x3E + 12 + 8)
        s.afVersion.toByteArray(Charsets.ISO_8859_1).copyInto(block, 0)
        val at = if (s.afVersion.startsWith("01")) 0x10 else 0x3E
        af.forEachIndexed { i, v -> le16(v).copyInto(block, at + 2 * i) }
        val inner = tiff { listOf(listOf(E(0x00B7, 7, block.size, block))) }
        return "Nikon".toByteArray(Charsets.ISO_8859_1) + byteArrayOf(0, 2, 0x11, 0, 0) + inner
    }

    /** TIFF complet (IFD0 puis IFD EXIF) : ce qu'un NEF porte en tête de fichier. */
    fun tiff(s: Shot): ByteArray {
        val mn = makerNote(s)
        val exif = listOfNotNull(
            ratio(0x829A, s.exposure), ratio(0x829D, s.fNumber), short(0x8822, s.program), short(0x8827, s.iso),
            ascii(0x9003, s.date), ratio(0x9204, s.bias, signed = true), short(0x9207, s.metering), short(0x9209, 16),
            ratio(0x920A, s.focal), short(0xA405, s.focal.first / s.focal.second), ascii(0xA434, s.lens),
            if (mn.isNotEmpty()) E(0x927C, 7, mn.size, mn) else null,
        )
        return tiff { _ ->
            val ifd0 = listOf(ascii(0x0110, s.model), short(0x0112, s.orientation), long(0x8769, 0))
            val exifAt = 8 + size(ifd0)
            listOf(listOf(ascii(0x0110, s.model), short(0x0112, s.orientation), long(0x8769, exifAt)), exif)
        }
    }

    /** Le JPEG [jpeg] avec un segment APP1 « Exif » juste après SOI. */
    fun jpeg(jpeg: ByteArray, s: Shot): ByteArray {
        val payload = "Exif".toByteArray(Charsets.ISO_8859_1) + byteArrayOf(0, 0) + tiff(s)
        val len = payload.size + 2
        return jpeg.copyOfRange(0, 2) + byteArrayOf(0xFF.toByte(), 0xE1.toByte(), (len shr 8).toByte(), len.toByte()) + payload + jpeg.copyOfRange(2, jpeg.size)
    }
}
