package dev.zremote.camera

import dev.zremote.ptp.DataType
import dev.zremote.ptp.DevicePropDesc
import dev.zremote.ptp.Prop
import dev.zremote.ptp.PropForm
import dev.zremote.ptp.PtpValue
import dev.zremote.ptp.Resp
import dev.zremote.ptpip.PtpResponseException
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CapabilityProbeTest {
    @BeforeTest fun fr() { Tr.override = "fr" }
    @AfterTest fun reset() { Tr.override = null }

    private fun n(v: Long) = PtpValue.Num(v)
    private fun pd(code: Int, cur: Long, writable: Boolean, vararg values: Long) =
        DevicePropDesc(code, DataType.UINT16, writable, n(cur), n(cur), PropForm.Enumeration(values.map(::n)))

    /** Boîtier simulé : l'obturateur silencieux fait passer le RAW en 12 bits et plafonne l'ISO à 25600. */
    private inner class Fake(val writableMode: Boolean = false, val refuseSilent: Boolean = false) : ProbeTarget {
        val props = mutableMapOf(
            Prop.EXPOSURE_PROGRAM_MODE to pd(Prop.EXPOSURE_PROGRAM_MODE, 1, writableMode, 1, 2, 3, 4),
            Prop.STILL_CAPTURE_MODE to pd(Prop.STILL_CAPTURE_MODE, 1, true, 1, 2, 0x8010),
            Prop.EXPOSURE_INDEX to pd(Prop.EXPOSURE_INDEX, 100, true, 100, 200, 51200),
            CapabilityProbe.SILENT to pd(CapabilityProbe.SILENT, 0, true, 0, 1),
            CapabilityProbe.RAW_BITS to pd(CapabilityProbe.RAW_BITS, 1, false, 0, 1),
            CapabilityProbe.LONG_EXPOSURE_NR to pd(CapabilityProbe.LONG_EXPOSURE_NR, 0, true, 0, 1),
            CapabilityProbe.PRE_CAPTURE_BEFORE to pd(CapabilityProbe.PRE_CAPTURE_BEFORE, 0, true, 0, 1, 2),
        )
        val writes = mutableListOf<Pair<Int, PtpValue>>()
        override val operations = emptySet<Int>()
        override suspend fun desc(code: Int) = props[code] ?: throw PtpResponseException(Resp.DEVICE_PROP_NOT_SUPPORTED, 0x1014)
        override suspend fun set(code: Int, value: PtpValue): PtpValue {
            if (refuseSilent && code == CapabilityProbe.SILENT && value == n(1)) throw PtpResponseException(0xA005, 0x1016)
            writes += code to value
            props[code] = props.getValue(code).copy(current = value)
            if (code == CapabilityProbe.SILENT) {
                val on = value == n(1)
                props[CapabilityProbe.RAW_BITS] = props.getValue(CapabilityProbe.RAW_BITS).copy(current = n(if (on) 0 else 1))
                props[Prop.EXPOSURE_INDEX] = pd(Prop.EXPOSURE_INDEX, 100, true, *(if (on) longArrayOf(100, 200, 25600) else longArrayOf(100, 200, 51200)))
            }
            return value
        }
        override suspend fun storage() = listOf(StorageSpace(1, "SD", 64_000_000_000, 32_000_000_000, 1234))
    }

    private fun ProbeReport.item(key: String) = items.first { it.key == key }

    @Test
    fun `balayage - reglages trouves et verdicts`() = runBlocking {
        val r = CapabilityProbe(Fake()).run(writeTest = false)
        assertEquals(7, r.found.size)
        assertEquals(CapabilityProbe.SWEEP.size, r.swept)
        assertEquals(Verdict.NO, r.item("mode").verdict)              // molette du boîtier
        assertTrue("molette" in r.item("mode").detail)
        assertEquals(Verdict.YES, r.item("drive").verdict)
        assertEquals(Verdict.YES, r.item("nr_long").verdict)
        assertEquals(Verdict.YES, r.item("pre_release").verdict)
        assertEquals(Verdict.UNKNOWN, r.item("bracketing").verdict)   // réglage absent
        assertEquals(Verdict.UNKNOWN, r.item("gps").verdict)
        assertEquals(Verdict.YES, r.item("storage").verdict)
        assertTrue("32.0" in r.item("storage").detail && "1234" in r.item("storage").detail)
    }

    @Test
    fun `mode modifiable a distance`() = runBlocking {
        assertEquals(Verdict.YES, CapabilityProbe(Fake(writableMode = true)).run(writeTest = false).item("mode").verdict)
    }

    @Test
    fun `sans essai d'ecriture rien n'est ecrit`() = runBlocking {
        val f = Fake()
        CapabilityProbe(f).run(writeTest = false)
        assertTrue(f.writes.isEmpty())
    }

    @Test
    fun `obturateur silencieux bascule puis retabli - RAW et ISO relus`() = runBlocking {
        val f = Fake()
        val r = CapabilityProbe(f).run(writeTest = true)
        assertEquals(listOf<Pair<Int, PtpValue>>(CapabilityProbe.SILENT to n(1), CapabilityProbe.SILENT to n(0)), f.writes)
        assertEquals<PtpValue>(n(0), f.props.getValue(CapabilityProbe.SILENT).current)
        val d = r.item("raw_bits").detail
        assertTrue("ISO 100–51200" in d && "ISO 100–25600" in d, d)
        assertTrue("RAW 1" in d && "RAW 0" in d, d)
    }

    @Test
    fun `bascule refusee - motif dans le detail et rien a retablir de casse`() = runBlocking {
        val f = Fake(refuseSilent = true)
        val r = CapabilityProbe(f).run(writeTest = true)
        assertTrue("A005" in r.item("raw_bits").detail)
        assertEquals<PtpValue>(n(0), f.props.getValue(CapabilityProbe.SILENT).current)
    }

    @Test
    fun `rapport texte - balayage complet`() = runBlocking {
        val t = CapabilityProbe(Fake()).run(writeTest = false).text()
        assertTrue("D315 = 0 [0,1] rw" in t, t)
        assertTrue("Balayage : 7 réglages" in t)
    }

    @Test
    fun `enchainement mesure - ecart hors pose`() = runBlocking {
        var now = 0L
        val item = CapabilityProbe.measureCycle(3, exposureS = 0.5, capture = { now += 900; CaptureTiming(40, 900) }, clock = { now })
        assertEquals(Verdict.YES, item.verdict)
        assertTrue("cycle 900 ms" in item.detail && "écart hors pose 400 ms" in item.detail && "commande 40 ms" in item.detail, item.detail)
    }

    @Test
    fun `attente de fin de vue selon la pose`() {
        assertEquals(10_000L, captureWaitMs(null))
        assertEquals(10_000L, captureWaitMs(0.0))
        assertEquals(15_008L, captureWaitMs(1 / 250.0))
        assertEquals(55_000L, captureWaitMs(20.0))
        assertEquals(75_000L, captureWaitMs(30.0))
    }
}
