package dev.zremote.camera

import dev.zremote.ptp.NikonProp
import dev.zremote.ptp.Prop
import dev.zremote.ptpip.PtpIpClient
import dev.zremote.ptpip.PtpIpConfig
import dev.zremote.sim.FakeCamera
import dev.zremote.sim.PtpIpSimulator
import dev.zremote.sim.SceneFrame
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Mise au point (asservissement, zone, détection, suivi) et suppression de fichiers, contre le simulateur. */
class FocusTest {
    private val clock = AtomicLong(0)

    private fun run(cam: FakeCamera = FakeCamera(clockMs = { clock.get() }), block: suspend CoroutineScope.(CameraController, FakeCamera) -> Unit) =
        PtpIpSimulator(cam).use { sim ->
            runBlocking {
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
                val ctl = CameraController(scope, {
                    PtpIpClient(PtpIpConfig("127.0.0.1", sim.port, readTimeoutMs = 5_000)).also { c -> try { c.connect() } catch (t: Throwable) { c.close(); throw t } }
                }, ReconnectPolicy(3, 20, 100), heartbeatMs = 200)
                ctl.connect()
                withTimeout(5_000) { ctl.state.filterIsInstance<ControllerState.Connected>().first() }
                try { withTimeout(30_000) { block(ctl, cam) } } finally { ctl.disconnect(); scope.cancel() }
            }
        }

    /** Position de la balle (normalisée) à l'instant [ms] de l'horloge simulée. */
    private fun ball(ms: Long) = SceneFrame(640, 426, 1.0, ms / 1000.0 * 0.6).let { it.ballX / 640f to it.ballY / 426f }

    @Test
    fun `reglages AF lus, y compris le code 32 bits de detection`() = run { ctl, _ ->
        val props = ctl.properties.value
        assertEquals(NikonProp.STILL_FOCUS_MODE, Focus.servoCode(props))
        assertEquals(Focus.Snapshot(AfServo.SINGLE, AfArea.SINGLE, AfSubject.AUTO), Focus.snapshot(props))
        assertEquals(listOf(AfServo.SINGLE, AfServo.CONTINUOUS, AfServo.FULL_TIME, AfServo.MANUAL), Focus.servoOptions(NikonProp.STILL_FOCUS_MODE, props.getValue(NikonProp.STILL_FOCUS_MODE)))
        assertEquals(AfArea.entries.toList(), Focus.areaOptions(props.getValue(NikonProp.AF_AREA_MODE)))
        assertEquals(AfSubject.entries.toList(), Focus.subjectOptions(props.getValue(NikonProp.AF_SUBJECT_DETECTION)))
        ctl.setServo(AfServo.CONTINUOUS); ctl.setAfArea(AfArea.TRACKING_3D); ctl.setSubject(AfSubject.ANIMALS)
        assertEquals(Focus.Snapshot(AfServo.CONTINUOUS, AfArea.TRACKING_3D, AfSubject.ANIMALS), Focus.snapshot(ctl.properties.value))
        assertFailsWith<IllegalStateException> { ctl.setServo(AfServo.AUTO) } // AF-A non proposé
        assertEquals("3D tracking", Tr.run { override = "en"; try { PropFormat.format(NikonProp.AF_AREA_MODE, ctl.properties.value.getValue(NikonProp.AF_AREA_MODE).current) } finally { override = null } })
    }

    @Test
    fun `les scenes reglent aussi la mise au point`() = run { ctl, _ ->
        val expected = mapOf(
            Scenes.AUTO to Focus.Snapshot(AfServo.SINGLE, AfArea.AUTO, AfSubject.AUTO), // AF-A absent : repli AF-S
            Scenes.PORTRAIT to Focus.Snapshot(AfServo.CONTINUOUS, AfArea.AUTO, AfSubject.PEOPLE),
            Scenes.LANDSCAPE to Focus.Snapshot(AfServo.SINGLE, AfArea.SINGLE, AfSubject.OFF),
            Scenes.SPORT to Focus.Snapshot(AfServo.CONTINUOUS, AfArea.TRACKING_3D, AfSubject.AUTO),
            Scenes.ANIMALS to Focus.Snapshot(AfServo.CONTINUOUS, AfArea.AUTO, AfSubject.ANIMALS),
            Scenes.LOW_LIGHT to Focus.Snapshot(AfServo.SINGLE, AfArea.WIDE_L, AfSubject.AUTO),
        )
        for ((scene, snap) in expected) {
            val r = ctl.applyScene(scene)
            assertTrue(r.fullyApplied, r.summary())
            assertEquals(snap, Focus.snapshot(ctl.properties.value), scene.id)
        }
    }

    @Test
    fun `scene sur un boitier sans reglages AF Nikon - repli sur la propriete standard`() {
        // Le simulateur sans 0xD061 n'existe pas : on vérifie le choix de valeur directement sur 0x500A
        val d = dev.zremote.ptp.DevicePropDesc(Prop.FOCUS_MODE, dev.zremote.ptp.DataType.UINT16, true,
            dev.zremote.ptp.PtpValue.Num(0x8010), dev.zremote.ptp.PtpValue.Num(0x8010),
            dev.zremote.ptp.PropForm.Enumeration(listOf(1L, 0x8010L, 0x8011L, 0x8012L).map { dev.zremote.ptp.PtpValue.Num(it) }))
        assertEquals(dev.zremote.ptp.PtpValue.Num(0x8011), Focus.servoStep(AfServo.CONTINUOUS).pick(d))
        assertEquals(dev.zremote.ptp.PtpValue.Num(0x8012), Focus.servoStep(AfServo.AUTO, AfServo.SINGLE).pick(d))
        assertEquals(AfServo.MANUAL, Focus.servo(Prop.FOCUS_MODE, dev.zremote.ptp.PtpValue.Num(1)))
    }

    @Test
    fun `AF-C en zone automatique - le collimateur suit le sujet`() = run { ctl, cam ->
        ctl.setServo(AfServo.CONTINUOUS); ctl.setAfArea(AfArea.AUTO)
        for (t in listOf(1_000L, 3_000L, 5_000L)) {
            clock.set(t)
            val f = ctl.liveView().first()
            val af = assertNotNull(f.af)
            val (bx, by) = ball(t)
            assertTrue(abs(af.cx - bx) < 0.01f && abs(af.cy - by) < 0.01f, "t=$t af=$af balle=$bx,$by")
            assertTrue(cam.tracking)
        }
        // Plusieurs images au même instant : la mise au point converge sur la profondeur de la balle
        repeat(6) { ctl.liveView().first() }
        assertTrue(abs(cam.focusPosition / 10_000.0 - SceneFrame.depthOf(5.0 * 0.6)) < 0.03)
    }

    @Test
    fun `AF-S - la mise au point reste ou on l'a faite`() = run { ctl, cam ->
        ctl.liveView().first() // le toucher se fait sur la visée : son en-tête donne le repère du boîtier
        clock.set(2_000)
        val (bx, by) = ball(2_000)
        assertTrue(ctl.focusAt(bx, by))
        val atBall = cam.focusPosition
        assertTrue(abs(atBall / 10_000.0 - SceneFrame.depthOf(2.0 * 0.6)) < 0.01)
        clock.set(4_000)
        repeat(3) { ctl.liveView().first() }
        assertEquals(atBall, cam.focusPosition) // pas de suivi en AF-S
        val af = assertNotNull(ctl.liveView().first().af)
        assertTrue(abs(af.cx - bx) < 0.01f && !af.driving)
        // Toucher le ciel : mise au point à l'horizon
        assertTrue(ctl.focusAt(0.5f, 0.05f))
        assertEquals(10_000, cam.focusPosition)
    }

    @Test
    fun `suivi 3D - toucher le sujet l'accroche, toucher ailleurs le decroche`() = run { ctl, cam ->
        ctl.liveView().first() // le toucher se fait sur la visée : son en-tête donne le repère du boîtier
        ctl.setServo(AfServo.CONTINUOUS); ctl.setAfArea(AfArea.TRACKING_3D)
        clock.set(1_000)
        val (bx, by) = ball(1_000)
        ctl.focusAt(bx, by)
        assertTrue(cam.tracking)
        clock.set(2_500)
        val af = assertNotNull(ctl.liveView().first().af)
        assertTrue(abs(af.cx - ball(2_500).first) < 0.01f)
        ctl.focusAt(0.5f, 0.05f)
        assertFalse(cam.tracking)
    }

    @Test
    fun `MF - pas d'autofocus, mise au point motorisee`() = run { ctl, cam ->
        ctl.setServo(AfServo.MANUAL)
        assertFailsWith<dev.zremote.ptpip.PtpResponseException> { ctl.autofocus() }
        assertTrue(ctl.focusAt(0.2f, 0.3f)) // le toucher place seulement le collimateur
        assertEquals(128 to 144, cam.lastAfArea) // repère par défaut 640×480 sans image de visée
        val start = cam.focusPosition
        assertTrue(ctl.manualFocus(300)) // démarre la visée si besoin
        assertEquals(start + 300, cam.focusPosition)
        assertTrue(ctl.manualFocus(-1000))
        assertEquals(start - 700, cam.focusPosition)
        assertTrue(ctl.manualFocus(20_000))
        assertFalse(ctl.manualFocus(100)) // butée
    }

    /** Loupe : la zone affichée est un détail de l'image entière ; un toucher et la zone AF s'y rapportent. */
    @Test
    fun `repere de visee - image entiere et loupe`() {
        fun header(vararg v: Pair<Int, Int>) = ByteArray(64).also { b -> v.forEach { (o, x) -> b[o] = (x shr 8).toByte(); b[o + 1] = x.toByte() } }
        val full = assertNotNull(LvSpace.parse(header(4 to 6048, 6 to 4032)))   // zone affichée absente : l'image entière
        assertEquals(3024 to 2016, full.toCamera(0.5f, 0.5f))
        assertEquals(6047 to 4031, full.toCamera(1f, 1f))
        // Loupe ×4 centrée sur (4000, 1000) : 1512 × 1008 affichés
        val h = header(4 to 6048, 6 to 4032, 8 to 1512, 10 to 1008, 12 to 4000, 14 to 1000, 16 to 300, 18 to 300, 20 to 4000, 22 to 1000)
        val zoom = assertNotNull(LvSpace.parse(h))
        assertEquals(4000 to 1000, zoom.toCamera(0.5f, 0.5f))
        assertEquals(3244 to 496, zoom.toCamera(0f, 0f))
        val af = assertNotNull(AfFrame.parse(h))
        assertEquals(0.5f, af.cx, 1e-3f); assertEquals(0.5f, af.cy, 1e-3f)
        assertEquals(300f / 1512, af.w, 1e-3f)
        assertNull(LvSpace.parse(header(4 to 10, 6 to 10)))
    }

    @Test
    fun `en-tete de visee incoherent - pas de zone AF`() {
        assertNull(AfFrame.parse(ByteArray(384)))
        assertNull(AfFrame.parse(ByteArray(12)))
        val b = ByteArray(64)
        listOf(4 to 0x02, 5 to 0x80, 6 to 0x01, 7 to 0xAA, 17 to 10, 19 to 10, 20 to 0x7F, 21 to 0x7F).forEach { (o, v) -> b[o] = v.toByte() }
        assertNull(AfFrame.parse(b)) // centre hors de l'image
    }

    @Test
    fun `suppression - fichiers supprimes, refus motives, evenement recu`() = run(FakeCamera(initialImages = 4, clockMs = { clock.get() })) { ctl, cam ->
        val handles = ctl.objectHandles()
        assertEquals(4, handles.size)
        val removed = async { ctl.notices.filterIsInstance<CameraNotice.ObjectRemoved>().first() }
        cam.protectedHandles += handles[1]
        val r = Tr.run { override = "fr"; try { kotlinx.coroutines.runBlocking { ctl.deleteObjects(listOf(handles[0], handles[1])) } } finally { override = null } }
        assertEquals(listOf(handles[0]), r.deleted)
        assertEquals(mapOf(handles[1] to "fichier protégé"), r.failed)
        assertEquals(handles[0], withTimeout(3_000) { removed.await() }.handle)
        assertEquals(3, ctl.objectHandles().size)
        cam.cardLocked = true
        assertEquals(setOf(handles[2]), ctl.deleteObjects(listOf(handles[2])).failed.keys)
        cam.cardLocked = false
        assertEquals(setOf(handles[0]), ctl.deleteObjects(listOf(handles[0])).failed.keys) // déjà supprimé
        assertEquals(listOf(handles[2], handles[3]), ctl.deleteObjects(listOf(handles[2], handles[3])).deleted)
        assertEquals(listOf(handles[1]), ctl.objectHandles())
    }

    @Test
    fun `en-tete Z6 III releve sur le boitier`() {
        // Rapport du boîtier, firmware 2.00 : en-tête décalé de 8 octets (taille de l'en-tête, des données)
        val h = ("0000017800012594028001A817A00FC017A00FC00BD007E00125013C019D013800000000000000000000000000000E10" +
            "000100000167D0A80163957CFFFFFFFF").chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        assertEquals(8, lvBase(h))
        val s = LvSpace.parse(h)!!
        assertEquals(LvSpace(6048, 4032, 6048, 4032, 3024, 2016), s)
        assertEquals(2292 to 2108, s.toCamera(0.379f, 0.523f))
        val f = AfFrame.parse(h)!!
        assertEquals(413f / 6048, f.cx, 1e-4f)
        assertEquals(312f / 4032, f.cy, 1e-4f)
        assertEquals(293f / 6048, f.w, 1e-4f)
        assertFalse(f.driving)
    }

    @Test
    fun `zone AF des hybrides Z par FocusMeteringMode 0x501C`() {
        fun d(code: Int, cur: Long, vararg v: Long) = dev.zremote.ptp.DevicePropDesc(code, dev.zremote.ptp.DataType.UINT16, true,
            dev.zremote.ptp.PtpValue.Num(cur), dev.zremote.ptp.PtpValue.Num(cur), dev.zremote.ptp.PropForm.Enumeration(v.map { dev.zremote.ptp.PtpValue.Num(it) }))
        val z = d(Prop.FOCUS_METERING_MODE, 0x8010, 0x8017, 0x8010, 0x0002, 0x8018, 0x8019, 0x801E, 0x801F, 0x8012, 0x8011)
        val d05d = d(NikonProp.AF_AREA_MODE, 7, 0x40, 0x41)        // valeurs inconnues : ignorée
        val props = mapOf(z.code to z, d05d.code to d05d)
        assertEquals(Prop.FOCUS_METERING_MODE, Focus.areaCode(props))
        assertEquals(listOf(AfArea.PINPOINT, AfArea.SINGLE, AfArea.DYNAMIC_M, AfArea.WIDE_S, AfArea.WIDE_L, AfArea.WIDE_C1, AfArea.WIDE_C2,
            AfArea.TRACKING_3D, AfArea.AUTO), Focus.areaOptions(Prop.FOCUS_METERING_MODE, z))
        assertEquals(AfArea.SINGLE, Focus.snapshot(props).area)
        assertEquals(dev.zremote.ptp.PtpValue.Num(0x8012), Focus.areaValue(AfArea.TRACKING_3D, z))
        assertEquals("3D tracking", Tr.run { override = "en"; try { PropFormat.format(Prop.FOCUS_METERING_MODE, dev.zremote.ptp.PtpValue.Num(0x8012)) } finally { override = null } })
        // Sans 0x501C : la propriété Nikon
        assertEquals(NikonProp.AF_AREA_MODE, Focus.areaCode(mapOf(d05d.code to d05d)))
        // 0xD05D des Z (StillFocusMeteringMode) aux valeurs standard : même table que 0x501C
        val zD05d = d(NikonProp.AF_AREA_MODE, 0x8012, 0x8010, 0x0002, 0x8012, 0x8011)
        assertEquals(listOf(AfArea.SINGLE, AfArea.DYNAMIC_M, AfArea.TRACKING_3D, AfArea.AUTO), Focus.areaOptions(NikonProp.AF_AREA_MODE, zD05d))
        assertEquals(AfArea.TRACKING_3D, Focus.snapshot(mapOf(zD05d.code to zD05d)).area)
        // 0xD061 des Z aux valeurs standard : AF-S, AF-C, AF-F, MF
        val zD061 = d(NikonProp.STILL_FOCUS_MODE, 0x8011, 0x8010, 0x8011, 0x8013, 1)
        assertEquals(listOf(AfServo.SINGLE, AfServo.CONTINUOUS, AfServo.FULL_TIME, AfServo.MANUAL), Focus.servoOptions(NikonProp.STILL_FOCUS_MODE, zD061))
        assertEquals(AfServo.CONTINUOUS, Focus.snapshot(mapOf(zD061.code to zD061)).servo)
        assertEquals(dev.zremote.ptp.PtpValue.Num(1), Focus.servoValue(NikonProp.STILL_FOCUS_MODE, AfServo.MANUAL, zD061))
    }
}
