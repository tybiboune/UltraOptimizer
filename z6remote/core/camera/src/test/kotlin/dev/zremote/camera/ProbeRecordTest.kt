package dev.zremote.camera

import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ProbeRecordTest {
    @BeforeTest fun fr() { Tr.override = "fr" }
    @AfterTest fun reset() { Tr.override = null }

    private fun rec(link: String, firmware: String = "1.10", burstH: Int = 1, found: Map<Int, String> = mapOf(0xD0C0 to "= 0 [0,1] rw"), stopped: Boolean = false,
                    version: Int = CapabilityProbe.VERSION) =
        ProbeRecord("Z6_3", "3001234", firmware, link, 1_765_000_000_000, listOf(
            ProbeItem("mode", Verdict.NO, "molette"),
            ProbeItem("burst_h", Verdict.YES, "vues : $burstH", count = burstH),
            ProbeItem("storage", Verdict.YES, "SD : ${if (link == "USB") "109.8" else "112.4"} Go"),
        ), found, 1313, stopped = stopped, version = version)

    @Test
    fun `relance - garde ce qui etait tranche et les reglages deja trouves`() {
        val old = rec("WIFI", found = mapOf(0xD06A to "= 0 [0,2,5] rw")).let { it.copy(items = it.items + ProbeItem("c_burst", Verdict.YES, "225", count = 225)) }
        val new = rec("WIFI", found = mapOf(0xD0C0 to "= 1 [0,1] rw")).let {
            it.copy(items = it.items.map { i -> if (i.key == "burst_h") i.copy(verdict = Verdict.UNKNOWN, detail = "?") else i })
        }
        val k = new.keeping(old)
        assertEquals(Verdict.YES, k.items.first { it.key == "burst_h" }.verdict)        // « ? » ne remplace pas un oui
        assertEquals(225, k.items.first { it.key == "c_burst" }.count)                  // essai non refait : conservé
        assertEquals(setOf(0xD06A, 0xD0C0), k.found.keys)
        assertEquals(new, new.keeping(old.copy(link = "USB")))                          // autre liaison : rien repris
    }

    @Test
    fun `enregistre puis recharge par boitier et liaison`() {
        val store = ProbeStore(createTempDirectory("probe").toFile())
        assertTrue(store.save(rec("WIFI")))
        val back = store.load("Z6_3", "3001234", "WIFI")
        assertEquals(rec("WIFI"), back)
        assertNull(store.load("Z6_3", "3001234", "USB"))
        assertNull(store.load("Z6_3", "9999999", "WIFI"))                  // autre boîtier du même modèle
        store.save(rec("USB", burstH = 5))
        assertEquals(listOf("USB", "WIFI"), store.all("Z6_3", "3001234").map { it.link })
    }

    @Test
    fun `essai arrete - pas enregistre`() {
        val store = ProbeStore(createTempDirectory("probe").toFile())
        assertTrue(!store.save(rec("WIFI", stopped = true)))
        assertNull(store.load("Z6_3", "3001234", "WIFI"))
    }

    @Test
    fun `proposition - premiere fois, autre liaison, firmware, refus`() {
        assertEquals(ProbeOfferKind.FIRST, ProbeOffer.decide("Z6_3", "1.10", "WIFI", emptyList(), declined = false)?.kind)
        val usb = ProbeOffer.decide("Z6_3", "1.10", "USB", listOf(rec("WIFI")), declined = false)
        assertEquals(ProbeOfferKind.OTHER_LINK, usb?.kind)
        assertEquals("WIFI", usb?.otherLink)
        assertNull(ProbeOffer.decide("Z6_3", "1.10", "WIFI", listOf(rec("WIFI")), declined = false))     // à jour
        val fw = ProbeOffer.decide("Z6_3", "1.20", "WIFI", listOf(rec("WIFI")), declined = false)
        assertEquals(ProbeOfferKind.FIRMWARE, fw?.kind)
        assertEquals("1.10", fw?.oldFirmware)
        assertNull(ProbeOffer.decide("Z6_3", "1.10", "WIFI", emptyList(), declined = true))
    }

    @Test
    fun `essais mis a jour - toute la batterie reproposee, nouveautes nommees`() {
        val old = ProbeOffer.decide("Z6_3", "1.10", "WIFI", listOf(rec("WIFI", version = 1)), declined = false)
        assertEquals(ProbeOfferKind.UPDATED, old?.kind)
        assertEquals(1, old?.oldVersion)
        assertTrue("C30" in old!!.news, old.news)
        assertNull(ProbeOffer.decide("Z6_3", "1.10", "WIFI", listOf(rec("WIFI")), declined = false))
        // Enregistré, puis relu : la version suit l'essai ; un essai d'avant la version (champ absent) vaut 1
        val store = ProbeStore(createTempDirectory("probe").toFile())
        store.save(rec("USB"))
        assertEquals(CapabilityProbe.VERSION, store.load("Z6_3", "3001234", "USB")?.version)
        assertEquals(1, kotlinx.serialization.json.Json { ignoreUnknownKeys = true }.decodeFromString(ProbeRecord.serializer(),
            """{"model":"Z6_3","serial":"1","firmware":"1.00","link":"WIFI","at":0,"items":[]}""").version)
    }

    @Test
    fun `refus valable jusqu'a la version suivante des essais`() {
        val store = ProbeStore(createTempDirectory("probe").toFile())
        store.decline("Z6_3", "3001234", version = 1)                       // refusé avant la mise à jour des essais
        assertEquals(1, store.declinedVersion("Z6_3", "3001234"))
        assertTrue(!store.declined("Z6_3", "3001234"))                      // reproposé
        store.decline("Z6_3", "3001234")
        assertTrue(store.declined("Z6_3", "3001234"))
    }

    @Test
    fun `refus garde par boitier`() {
        val store = ProbeStore(createTempDirectory("probe").toFile())
        assertTrue(!store.declined("Z6_3", "3001234"))
        store.decline("Z6_3", "3001234")
        store.decline("Z6_3", "3001234")
        assertTrue(store.declined("Z6_3", "3001234"))
        assertTrue(!store.declined("Z6_3", "3009999"))
    }

    @Test
    fun `comparaison wifi usb - reponses et reglages trouves`() {
        val wifi = rec("WIFI", found = mapOf(0xD0C0 to "= 0 [0,1] rw", 0xD100 to "= 1 [0,1] ro"))
        val usb = rec("USB", burstH = 5, found = mapOf(0xD0C0 to "= 1 [0,1] rw", 0xD100 to "= 1 [0,1] rw", 0x1D025 to "= 0 [0,1,2] rw"))
        val c = ProbeComparison(wifi, usb)
        assertEquals(listOf("burst_h"), c.diffs.map { it.key })            // la place libre change d'elle-même : pas comptée
        assertEquals(listOf("mode", "storage"), c.same.map { it.key })
        assertEquals(emptyList(), c.onlyA)
        assertEquals(listOf(0x1D025), c.onlyB)
        assertEquals(listOf(0xD100), c.writableDiff)
    }

    @Test
    fun `rapport texte - liaison et reglages trouves`() {
        val t = rec("USB").text()
        assertTrue("USB" in t && "3001234" in t && "D0C0 = 0 [0,1] rw" in t, t)
    }
}
