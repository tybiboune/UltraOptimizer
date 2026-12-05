package dev.zremote.app

import org.junit.Assert.assertEquals
import org.junit.Test

/** Galerie : un empilement de mises au point montré comme une seule photo. */
class StackStoreTest {
    @Test
    fun regroupement() {
        // Vues 10 (JPEG) + 11 (RAW), 12 + 13, 14 + 15 ; la galerie liste la plus récente en tête
        val g = StackGroup(lead = 10, name = "DSC_0010.JPG", members = listOf(10, 12, 14), all = listOf(10, 11, 12, 13, 14, 15))
        val handles = listOf(20, 15, 14, 13, 12, 11, 10, 5)
        val (shown, stacks) = StackStore.group(handles, listOf(g))
        assertEquals(listOf(20, 10, 5), shown)
        assertEquals(mapOf(10 to listOf(10, 12, 14)), stacks)
        // Une vue effacée de la carte : l'empilement garde les autres
        assertEquals(mapOf(10 to listOf(10, 14)), StackStore.group(handles - 12, listOf(g)).second)
        // Première vue effacée : plus d'empilement, les autres vues reparaissent
        assertEquals(handles - 10, StackStore.group(handles - 10, listOf(g)).first)
        assertEquals(null to emptyMap<Int, List<Int>>(), StackStore.group(null, listOf(g)))
    }
}
