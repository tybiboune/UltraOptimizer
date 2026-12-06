package dev.zremote.app

import dev.zremote.app.ui.GalleryDay
import dev.zremote.ptp.ObjectFormat
import dev.zremote.ptp.ObjectInfo
import org.junit.Assert.assertEquals
import org.junit.Test

/** Ordre de la galerie : la prise la plus récente en tête, d'après les dates, quels que soient les numéros d'objet. */
class GalleryOrderTest {
    private fun info(name: String, date: String, format: Int = ObjectFormat.JPEG) =
        ObjectInfo(0x00010001, format, compressedSize = 1, filename = name, captureDate = date)

    @Test
    fun `plus recente en tete, dossiers ecartes, numeros d'objet sans rapport`() {
        // Numéros d'objet dans le désordre (dont un au-delà de 0x7FFFFFFF, négatif en Int) ; un dossier
        val infos = mapOf(
            0x10 to info("DSC_0100.JPG", "20261205T101500"),
            0x7 to info("DSC_0102.JPG", "20261206T090000"),
            0x90000001.toInt() to info("DSC_0103.NEF", "20261206T093000", ObjectFormat.UNDEFINED),
            0x2 to info("DSC_0101.JPG", "20261205T101500"),
            0x1 to info("100NZ6_3", "", ObjectFormat.ASSOCIATION),
        )
        val order = GalleryOrder.order(infos.keys.toList(), infos)
        assertEquals(listOf(0x90000001.toInt(), 0x7, 0x2, 0x10), order)
        assertEquals(listOf(GalleryDay("20261206", 2), GalleryDay("20261205", 2)), GalleryOrder.days(order, infos, emptySet(), "20261206"))
    }

    @Test
    fun `prise de la session pas encore lue - tout en haut, du jour ; les autres non lus a la fin`() {
        val infos = mapOf(0x5 to info("DSC_0005.JPG", "20261201T080000"))
        val order = GalleryOrder.order(listOf(0x5, 0x3, 0x9), infos, recent = listOf(0x9))
        assertEquals(listOf(0x9, 0x5, 0x3), order)
        assertEquals(listOf(GalleryDay("20261206", 1), GalleryDay("20261201", 1), GalleryDay("", 1)),
            GalleryOrder.days(order, infos, setOf(0x9), "20261206"))
    }
}
