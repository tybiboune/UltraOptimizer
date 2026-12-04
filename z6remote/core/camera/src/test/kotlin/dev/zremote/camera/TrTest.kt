package dev.zremote.camera

import dev.zremote.ptp.Prop
import dev.zremote.ptp.PtpValue
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TrTest {
    @AfterTest fun reset() { Tr.override = null }

    private val placeholder = Regex("%\\d\\$[-+0-9.]*[sdxX]")

    @Test
    fun `memes cles et memes parametres dans les deux langues`() {
        assertEquals(Tr.FR.keys, Tr.EN.keys)
        for (k in Tr.FR.keys) {
            assertEquals(placeholder.findAll(Tr.FR.getValue(k)).map { it.value }.sorted().toList(),
                placeholder.findAll(Tr.EN.getValue(k)).map { it.value }.sorted().toList(), k)
            // Tous les « % » sont des paramètres ou des « %% »
            for (v in listOf(Tr.FR.getValue(k), Tr.EN.getValue(k))) assertTrue('%' !in v.replace(placeholder, "").replace("%%", ""), "$k : $v")
        }
    }

    @Test
    fun `textes en anglais`() {
        Tr.override = "en"
        assertEquals("Aperture", PropFormat.label(Prop.F_NUMBER))
        assertEquals("Cloudy", PropFormat.format(Prop.WHITE_BALANCE, PtpValue.Num(0x8010)))
        assertEquals("Landscape", Scenes.LANDSCAPE.name)
        assertEquals("Shoot 3 times (every 0.5 s)", Step.Capture(3, 500).describe())
        assertEquals("Repeat forever (2 step(s))", Step.Repeat(0, listOf(Step.Capture(), Step.Wait(1_000))).describe())
        assertEquals("Minimum interval: 0.5 s", IntervalPlan(100, 5).validate())
        assertEquals("Wait for motion (sensitivity 60 %)", Step.WaitMotion(0.6f).describe())
        assertEquals("Operation 0x9207 not announced by the camera", Tr.t("ptp.unsupported_op", 0x9207))
        Tr.override = "fr"
        assertEquals("Paysage", Scenes.LANDSCAPE.name)
        assertEquals("Opération 0x9207 non annoncée par l'appareil", Tr.t("ptp.unsupported_op", 0x9207))
    }

    @Test
    fun `cle inconnue rendue telle quelle`() = assertEquals("cle.absente", Tr.t("cle.absente"))
}
