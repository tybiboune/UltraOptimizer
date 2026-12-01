package dev.zremote.studio

import dev.zremote.ptp.ObjectFormat
import dev.zremote.ptp.ObjectInfo
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.time.LocalDateTime
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StudioTest {
    private val at = LocalDateTime.of(2026, 12, 1, 14, 5, 9)

    private fun jpeg(w: Int = 64, h: Int = 48): ByteArray =
        ByteArrayOutputStream().also { ImageIO.write(BufferedImage(w, h, BufferedImage.TYPE_INT_RGB), "jpg", it) }.toByteArray()

    @Test
    fun `modele de nom`() {
        assertEquals("Mariage_0007.jpg", NamePattern.render("{session}_{n:0000}", "Mariage", 7, "DSC_1234.JPG", at))
        assertEquals("20261201_140509_DSC_1234.nef", NamePattern.render("{date}_{time}_{name}", "x", 1, "DSC_1234.NEF", at))
        assertEquals("a_b_c_12.jpg", NamePattern.render("{session}_{n}", "a/b:c", 12, "X.JPG", at))
        assertEquals("Le modèle doit contenir {n} ou {name} pour des noms uniques", NamePattern.validate("{session}"))
        assertNull(NamePattern.validate("{session}-{n:000}"))
    }

    @Test
    fun `XMP integre au JPEG, image intacte, XMP remplace`() {
        val meta = StudioMeta("Ada Lovelace", "© 2026 Ada", "Portrait & studio", listOf("mode", "studio"), rating = 4)
        val src = jpeg()
        val out = Xmp.injectJpeg(src, Xmp.packet(meta))
        val xmp = assertNotNull(Xmp.readJpeg(out))
        assertTrue("xmp:Rating=\"4\"" in xmp && "Ada Lovelace" in xmp && "Portrait &amp; studio" in xmp && "<rdf:li>studio</rdf:li>" in xmp)
        assertEquals(64, ImageIO.read(out.inputStream()).width) // toujours décodable
        val again = Xmp.injectJpeg(out, Xmp.packet(meta.copy(rating = 1)))
        assertEquals(1, Regex("xmp:Rating").findAll(String(again, Charsets.ISO_8859_1)).count()) // un seul XMP
        assertTrue("xmp:Rating=\"1\"" in Xmp.readJpeg(again)!!)
        assertEquals(out.size, again.size)
        assertNull(Xmp.readJpeg(src))
        assertFailsWith<IllegalArgumentException> { Xmp.injectJpeg(byteArrayOf(1, 2, 3, 4), "x") }
    }

    private fun info(name: String, size: Int, format: Int = if (name.endsWith(".JPG")) ObjectFormat.JPEG else ObjectFormat.UNDEFINED) =
        ObjectInfo(1, format, compressedSize = size.toLong(), filename = name)

    @Test
    fun `session - renommage, verification, journal, metadonnees, reprise`() {
        val dir = Files.createTempDirectory("studio").toFile()
        val meta = StudioMeta(creator = "Studio Z", keywords = listOf("catalogue"))
        val s = StudioSession(FileStorage(dir), StudioConfig("Catalogue", meta = meta), settingsSnapshot = { "f/8 · 1/125 · ISO 100" }) { at }
        val img = jpeg()
        s.open(info("DSC_0001.JPG", img.size)).apply { out.write(img); out.close(); commit() }
        val raw = ByteArray(100_000) { it.toByte() }
        s.open(info("DSC_0001.NEF", raw.size)).apply { out.write(raw); out.close(); commit() }
        // Fichier tronqué : refusé, rien n'est enregistré
        val bad = s.open(info("DSC_0002.NEF", 5_000))
        bad.out.write(ByteArray(10)); bad.out.close()
        assertFailsWith<StudioIntegrityException> { bad.commit() }
        assertEquals(listOf("Catalogue_0001.jpg", "Catalogue_0002.nef", "Catalogue_0002.xmp", "journal.csv"), dir.list()!!.sorted())
        assertTrue("Studio Z" in Xmp.readJpeg(dir.resolve("Catalogue_0001.jpg").readBytes())!!)
        assertContentEquals(raw, dir.resolve("Catalogue_0002.nef").readBytes())
        val journal = dir.resolve("journal.csv").readLines()
        assertEquals("2;Catalogue_0002.nef;DSC_0001.NEF;100000;2026-12-01T14:05:09;f/8 · 1/125 · ISO 100", journal[2])
        // Session rouverte : la numérotation continue, les doublons sont ignorés
        val again = StudioSession(FileStorage(dir), StudioConfig("Catalogue", meta = meta)) { at }
        assertTrue(again.contains(info("DSC_0001.NEF", raw.size)))
        again.open(info("DSC_0001.NEF", raw.size)).apply { out.write(raw); out.close(); commit() }
        again.open(info("DSC_0003.JPG", img.size)).apply { out.write(img); out.close(); commit() }
        assertEquals(listOf(1, 2, 3), again.files.value.map { it.n })
        assertEquals("Catalogue_0003.jpg", again.files.value.last().name)
    }
}
