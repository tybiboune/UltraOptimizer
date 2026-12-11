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
    @Test
    fun `retardateur - D063 d'abord, sinon D06A (Z6 III)`() {
        fun desc(c: Int) = DevicePropDesc(c, DataType.UINT8, true, PtpValue.Num(0), PtpValue.Num(0), PropForm.None)
        val st = CapabilityProbe.SELF_TIMER; val alt = CapabilityProbe.SELF_TIMER_DELAY
        assertEquals(alt, CapabilityProbe.selfTimerCode("self_timer", st, mapOf(alt to desc(alt))))
        assertEquals(st, CapabilityProbe.selfTimerCode("self_timer", st, mapOf(st to desc(st), alt to desc(alt))))
        assertEquals(st, CapabilityProbe.selfTimerCode("self_timer", st, emptyMap()))
        assertEquals(Prop.STILL_CAPTURE_MODE, CapabilityProbe.selfTimerCode("drive", Prop.STILL_CAPTURE_MODE, mapOf(alt to desc(alt))))
    }

    @BeforeTest fun fr() { Tr.override = "fr" }
    @AfterTest fun reset() { Tr.override = null }

    private fun n(v: Long) = PtpValue.Num(v)
    private fun pd(code: Int, cur: Long, writable: Boolean, vararg values: Long) =
        DevicePropDesc(code, DataType.UINT16, writable, n(cur), n(cur), PropForm.Enumeration(values.map(::n)))

    /** Boîtier simulé : l'obturateur silencieux fait passer le RAW en 12 bits et plafonne l'ISO à 25600. */
    private inner class Fake(val writableMode: Boolean = false, val refuseSilent: Boolean = false,
        val space: List<StorageSpace> = listOf(StorageSpace(1, "SD", 64_000_000_000, 32_000_000_000, 1234))) : ProbeTarget {
        val props = mutableMapOf(
            Prop.EXPOSURE_PROGRAM_MODE to pd(Prop.EXPOSURE_PROGRAM_MODE, 1, writableMode, 1, 2, 3, 4),
            Prop.STILL_CAPTURE_MODE to pd(Prop.STILL_CAPTURE_MODE, 1, true, 1, 2, 0x8010, 0x8011, 0x8019, 0x811E, 0x813C, 0x8178),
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
        override suspend fun storage() = space
        var direct = false
        val rawWrites = mutableListOf<Int>()
        override suspend fun rawValue(code: Int): ByteArray? = if (direct && code in listOf(CapabilityProbe.PRE_CAPTURE_BEFORE, CapabilityProbe.PRE_CAPTURE_AFTER)) byteArrayOf(10, 0)
            else if (code in listOf(CapabilityProbe.PRE_CAPTURE_BEFORE, CapabilityProbe.PRE_CAPTURE_AFTER)) throw PtpResponseException(0x200A, 0x1015) else null
        override suspend fun setRaw(code: Int, bytes: ByteArray): Boolean { rawWrites += code; return true }
    }

    @Test
    fun `lecture directe du pre-declenchement sans descripteur`() = runBlocking {
        val ok = Fake().also { it.direct = true }
        val r = CapabilityProbe(ok).run(ProbeOptions(silent = false, writes = true, priority = false, photos = false)) {}
        assertEquals(Verdict.YES, r.item("pre_direct").verdict)
        assertTrue("1D025 = 10 (2 o)" in r.item("pre_direct").detail, r.item("pre_direct").detail)
        assertEquals(listOf(CapabilityProbe.PRE_CAPTURE_BEFORE, CapabilityProbe.PRE_CAPTURE_AFTER), ok.rawWrites)
        val no = CapabilityProbe(Fake()).run(ProbeOptions(silent = false, writes = true, priority = false, photos = false)) {}
        assertEquals(Verdict.NO, no.item("pre_direct").verdict)
        assertTrue("200A" in no.item("pre_direct").detail, no.item("pre_direct").detail)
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
        assertTrue(r.item("pre_release").detail.startsWith("5013 C30/C60/C120"), r.item("pre_release").detail)   // modes C du Z6 III
        assertEquals(Verdict.UNKNOWN, r.item("bracketing").verdict)   // réglage absent
        assertEquals(Verdict.UNKNOWN, r.item("gps").verdict)
        assertEquals(Verdict.YES, r.item("storage").verdict)
        assertTrue("32.0" in r.item("storage").detail && "1234" in r.item("storage").detail)
    }

    @Test
    fun `carte sans place communiquee - inconnu, pas 0 Go`() = runBlocking {
        val r = CapabilityProbe(Fake(space = listOf(StorageSpace(1, "Memory Card", 0, 0, -1)))).run(writeTest = false)
        assertEquals(Verdict.UNKNOWN, r.item("storage").verdict)
        assertTrue("non communiqué" in r.item("storage").detail, r.item("storage").detail)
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

    /**
     * Boîtier simulé pour les essais complets : réglages verrouillés quand le boîtier a la priorité ([lockWhenCamera]),
     * écritures refusées ([refuse]) ou ignorées ([ignore]) ; chaque vue crée NEF + JPEG, la cadence et le bracketing
     * décident du nombre de vues par commande ; [stuck] : fichiers que l'effacement ne peut pas retirer.
     */
    private inner class Cam(
        val lockWhenCamera: Boolean = true, val refuse: Set<Int> = emptySet(), val ignore: Set<Int> = emptySet(),
        val stuck: Set<Int> = emptySet(), val failCaptureAt: Int = -1,
        /** Modes C (C30, C120) et pré-déclenchement ; [halfPressFills] : AfDrive remplit le tampon. */
        val cModes: Boolean = false, val halfPressFills: Boolean = true,
    ) : ProbeTarget {
        val props = mutableMapOf(
            Prop.EXPOSURE_PROGRAM_MODE to pd(Prop.EXPOSURE_PROGRAM_MODE, 3, true, 1, 2, 3, 4),
            Prop.STILL_CAPTURE_MODE to (if (cModes) pd(Prop.STILL_CAPTURE_MODE, 1, true, 1, 2, 0x8010, 0x811E, 0x8178)
                else pd(Prop.STILL_CAPTURE_MODE, 1, true, 1, 2, 0x8010)),
            Prop.EXPOSURE_BIAS_COMPENSATION to pd(Prop.EXPOSURE_BIAS_COMPENSATION, 0, true, 0, 1, 2),
            CapabilityProbe.LONG_EXPOSURE_NR to pd(CapabilityProbe.LONG_EXPOSURE_NR, 0, true, 0, 1),
            CapabilityProbe.BRACKETING to pd(CapabilityProbe.BRACKETING, 0, true, 0, 1),
        ).apply {
            if (cModes) {
                put(CapabilityProbe.PRE_CAPTURE_BEFORE, pd(CapabilityProbe.PRE_CAPTURE_BEFORE, 0, true, 0, 3, 5, 10))
                put(CapabilityProbe.PRE_CAPTURE_AFTER, pd(CapabilityProbe.PRE_CAPTURE_AFTER, 30, true, 10, 20, 30))
                put(CameraSettings.PRE_CAPTURE_STATE, pd(CameraSettings.PRE_CAPTURE_STATE, 0, false, 0, 1))
            }
        }
        val original = values()
        private var half = false
        var host = false
        var captures = 0
        val files = mutableListOf(0x100, 0x101)
        private var next = 0x200
        fun values() = props.mapValues { it.value.current }
        private fun cur(code: Int) = (props.getValue(code).current as PtpValue.Num).value
        override val operations = emptySet<Int>()
        override suspend fun desc(code: Int) = props[code] ?: throw PtpResponseException(Resp.DEVICE_PROP_NOT_SUPPORTED, 0x1014)
        override suspend fun set(code: Int, value: PtpValue): PtpValue {
            if (code in refuse || (lockWhenCamera && !host)) throw PtpResponseException(0x2019, 0x1016)
            if (code !in ignore) props[code] = props.getValue(code).copy(current = value)
            return value
        }
        override suspend fun storage() = listOf(StorageSpace(1, "SD", 64_000_000_000, 32_000_000_000, 1234))
        override suspend fun priority(host: Boolean): Boolean { this.host = host; return true }
        override suspend fun capture() {
            captures++
            if (captures == failCaptureAt) throw PtpResponseException(0x2019, 0x100E)
            if (cur(Prop.STILL_CAPTURE_MODE) > 0x8100) {
                // Mode C, 30 vues/s, JPEG seul : la durée après l'appui, plus le tampon s'il s'est rempli (demi-appui)
                val tenths = cur(CapabilityProbe.PRE_CAPTURE_AFTER) + if (half) cur(CapabilityProbe.PRE_CAPTURE_BEFORE) else 0
                repeat((30 * tenths / 10).toInt()) { files += next++ }
                return
            }
            val frames = if (cur(CapabilityProbe.BRACKETING) != 0L) 3 else when (cur(Prop.STILL_CAPTURE_MODE)) { 2L -> 5; 0x8010L -> 3; else -> 1 }
            repeat(frames * 2) { files += next++ }
        }
        override suspend fun halfPress(): Boolean {
            if (!halfPressFills) return false
            half = true
            props[CameraSettings.PRE_CAPTURE_STATE] = props.getValue(CameraSettings.PRE_CAPTURE_STATE).copy(current = n(1))
            return true
        }
        override suspend fun halfRelease() {
            half = false
            props[CameraSettings.PRE_CAPTURE_STATE]?.let { props[CameraSettings.PRE_CAPTURE_STATE] = it.copy(current = n(0)) }
        }
        override suspend fun files() = files.toList()
        override suspend fun fileName(handle: Int) = "DSC_%04d.NEF".format(handle)
        override suspend fun delete(handles: List<Int>): List<Int> {
            val failed = handles.filter { it in stuck }
            files.removeAll((handles - failed.toSet()).toSet())
            return failed
        }
        override suspend fun pause(ms: Long) {}
    }

    private val noPhotos = ProbeOptions(silent = false, writes = true, priority = true, photos = false)
    private val photosOnly = ProbeOptions(silent = false, writes = false, priority = false, photos = true)

    @Test
    fun `ecritures reversibles - relues puis retablies`() = runBlocking {
        val cam = Cam(refuse = setOf(CapabilityProbe.LONG_EXPOSURE_NR), ignore = setOf(Prop.STILL_CAPTURE_MODE))
        val r = CapabilityProbe(cam).run(noPhotos.copy(priority = false)) {}
        assertEquals(Verdict.YES, r.item("mode").verdict)
        assertEquals(Verdict.YES, r.item("bracketing").verdict)
        assertEquals(Verdict.NO, r.item("drive").verdict)             // écriture ignorée : relue inchangée
        assertTrue("relu" in r.item("drive").detail, r.item("drive").detail)
        assertEquals(Verdict.NO, r.item("nr_long").verdict)
        assertTrue("refusé (2019)" in r.item("nr_long").detail, r.item("nr_long").detail)
        assertEquals(cam.original, cam.values())                       // tout est revenu à l'origine
        assertTrue(r.unrestored.isEmpty(), r.unrestored.toString())
        assertTrue(r.restored.isNotEmpty())
    }

    @Test
    fun `priorite - prise rendue et reglages verrouilles cote boitier`() = runBlocking {
        val cam = Cam(lockWhenCamera = true)
        val r = CapabilityProbe(cam).run(noPhotos.copy(writes = false)) {}
        val p = r.item("priority")
        assertEquals(Verdict.YES, p.verdict)
        assertTrue("verrouillés" in p.detail && "prise et rendue" in p.detail, p.detail)
        assertTrue("automatique" in p.then.orEmpty(), p.then)
        assertTrue(cam.host)                                            // le téléphone a repris la main
        assertEquals(cam.original, cam.values())
    }

    @Test
    fun `priorite - reglages ouverts quand le boitier l'a`() = runBlocking {
        val r = CapabilityProbe(Cam(lockWhenCamera = false)).run(noPhotos.copy(writes = false)) {}
        assertTrue("modifiables" in r.item("priority").detail, r.item("priority").detail)
    }

    @Test
    fun `essais photo - vues comptees puis toutes effacees de la carte`() = runBlocking {
        val cam = Cam()
        val r = CapabilityProbe(cam).run(photosOnly) {}
        assertEquals(3, r.item("burst_l").count)
        assertEquals(5, r.item("burst_h").count)
        assertEquals(3, r.item("bracket_burst").count)
        assertEquals(Verdict.YES, r.item("bracket_burst").verdict)
        assertEquals(12, r.shots)
        assertEquals(listOf(0x100, 0x101), cam.files)                   // seules les vues d'avant restent
        assertTrue(r.leftOnCard.isEmpty())
        assertTrue(r.log.any { "24 sur 24" in it }, r.log.toString())
        assertEquals(cam.original, cam.values())                        // cadence et bracketing rétablis
        assertTrue(r.items.none { it.key == "continuous" })
    }

    @Test
    fun `modes C - ecrits, rafale et demi-appui, vues effacees et reglages retablis`() = runBlocking {
        val cam = Cam(cModes = true)
        val r = CapabilityProbe(cam).run(ProbeOptions.FULL) {}
        assertEquals(Verdict.YES, r.item("c_mode").verdict)
        assertTrue("C30" in r.item("c_mode").detail, r.item("c_mode").detail)
        assertEquals(Verdict.YES, r.item("pre_release").verdict)           // écrit dans le mode C, relu, rétabli
        assertTrue(r.item("pre_release").detail.startsWith("5013 C30/C120"), r.item("pre_release").detail)
        assertEquals(30, r.item("c_burst").count)                          // 1 s après l'appui, tampon vide
        assertEquals(Verdict.YES, r.item("c_burst").verdict)
        assertEquals(60, r.item("half_press").count)                       // + 1 s de tampon rempli par AfDrive
        assertEquals(Verdict.YES, r.item("half_press").verdict)
        assertTrue("0 → 1" in r.item("half_press").detail, r.item("half_press").detail)
        assertEquals(listOf(0x100, 0x101), cam.files)                     // rafales C effacées comme les autres vues
        assertEquals(cam.original, cam.values())                          // mode, durées avant et après rétablis
        assertTrue(r.unrestored.isEmpty(), r.unrestored.toString())
    }

    @Test
    fun `demi-appui refuse - pas de tampon, verdict non`() = runBlocking {
        val cam = Cam(cModes = true, halfPressFills = false)
        val r = CapabilityProbe(cam).run(photosOnly) {}
        assertEquals(Verdict.NO, r.item("half_press").verdict)
        assertEquals(30, r.item("half_press").count)
        assertEquals(listOf(0x100, 0x101), cam.files)
        assertEquals(cam.original, cam.values())
    }

    @Test
    fun `boitier sans mode C - essais C inconnus, pas de vue en plus`() = runBlocking {
        val r = CapabilityProbe(Cam()).run(photosOnly) {}
        assertEquals(Verdict.UNKNOWN, r.item("c_burst").verdict)
        assertEquals(Verdict.UNKNOWN, r.item("half_press").verdict)
        assertEquals(12, r.shots)
    }

    @Test
    fun `vue impossible a effacer - nommee dans le rapport`() = runBlocking {
        val cam = Cam(stuck = setOf(0x201))
        val r = CapabilityProbe(cam).run(photosOnly) {}
        assertEquals(listOf("DSC_0513.NEF"), r.leftOnCard)
        assertEquals(listOf(0x100, 0x101, 0x201), cam.files)
        assertTrue("DSC_0513.NEF" in r.text())
    }

    @Test
    fun `arret - essais coupes mais vues effacees et reglages retablis`() = runBlocking {
        val cam = Cam()
        val r = CapabilityProbe(cam).run(photosOnly, stop = { cam.captures >= 1 }) {}
        assertTrue(r.stopped)
        assertEquals(1, cam.captures)
        assertEquals(listOf(0x100, 0x101), cam.files)
        assertEquals(cam.original, cam.values())
    }

    @Test
    fun `declenchement refuse - vues deja prises effacees quand meme`() = runBlocking {
        val cam = Cam(failCaptureAt = 2)                                // refus pendant la rafale L
        val r = CapabilityProbe(cam).run(photosOnly) {}
        assertEquals(listOf(0x100, 0x101), cam.files)
        assertEquals(cam.original, cam.values())
        assertTrue(r.log.any { "2019" in it }, r.log.toString())
    }

    @Test
    fun `avancement - phases dans l'ordre et reglages rendus`() = runBlocking {
        val seen = mutableListOf<ProbeProgress>()
        CapabilityProbe(Cam()).run(ProbeOptions(silent = false, writes = true, priority = true, photos = true)) { seen += it }
        assertEquals(listOf(ProbePhase.READ, ProbePhase.WRITES, ProbePhase.PRIORITY, ProbePhase.PHOTOS), seen.map { it.phase }.distinct())
        val last = seen.last()
        assertTrue(last.touched > 0 && last.restored == last.touched, last.toString())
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
