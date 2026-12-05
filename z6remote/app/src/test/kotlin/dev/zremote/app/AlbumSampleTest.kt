package dev.zremote.app

import org.junit.Test
import org.junit.Assert.assertEquals

/** Vignettes des versions au look : sous-échantillonnage gardant au moins la taille demandée. */
class AlbumSampleTest {
    @Test
    fun `sous-echantillonnage par puissances de 2`() {
        assertEquals(16, MediaStoreAlbum.sampleFor(6048, 4032, 240))   // 378 px ≥ 240
        assertEquals(2, MediaStoreAlbum.sampleFor(6048, 4032, 2048))   // 3024 px
        assertEquals(1, MediaStoreAlbum.sampleFor(640, 424, 640))
        assertEquals(1, MediaStoreAlbum.sampleFor(100, 80, 240))
    }
}
