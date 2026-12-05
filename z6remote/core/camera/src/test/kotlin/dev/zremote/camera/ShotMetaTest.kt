package dev.zremote.camera

import dev.zremote.ptp.ObjectFormat
import dev.zremote.ptpip.PtpIpClient
import dev.zremote.ptpip.PtpIpConfig
import dev.zremote.sim.ExifBuilder
import dev.zremote.sim.FakeCamera
import dev.zremote.sim.PtpIpSimulator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class ShotMetaTest {
    /** Un JPEG réduit à SOI, un segment APP0 et EOI : l'EXIF s'insère après SOI. */
    private val bare = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0, 4, 0, 0, 0xFF.toByte(), 0xD9.toByte())

    @Test
    fun `JPEG - reglages et zone AF du MakerNote`() {
        val m = assertNotNull(ExifReader.read(ExifBuilder.jpeg(bare, ExifBuilder.Shot())))
        assertEquals("1/250", m.shutter)
        assertEquals("f/4", m.aperture)
        assertEquals("ISO 400", m.isoText)
        assertEquals("−0,3", m.bias)
        assertEquals("50 mm", m.focal)
        assertEquals("A", m.mode)
        assertEquals(5, m.metering)
        assertEquals(false, m.flashFired)
        assertEquals("NIKKOR Z 24-70mm f/4 S", m.lens)
        assertEquals("NIKON Z6_3", m.model)
        assertEquals("2026:12:01 10:15:30", m.date)
        val af = assertNotNull(m.af)
        assertEquals(3990f / 6048, af.x, 1e-4f)
        assertEquals(1900f / 4032, af.y, 1e-4f)
        assertEquals(600f / 6048, af.w, 1e-4f)
        assertEquals(600f / 4032, af.h, 1e-4f)
    }

    @Test
    fun `NEF - TIFF en tete, AFInfo2 version 01, portrait`() {
        val shot = ExifBuilder.Shot(exposure = 5 to 2, fNumber = 56 to 10, bias = 2 to 3, orientation = 6, afVersion = "0101",
            af = intArrayOf(6048, 4032, 1000, 3000, 0, 0))
        val m = assertNotNull(ExifReader.read(ExifBuilder.tiff(shot) + ByteArray(1000)))
        assertEquals("2.5\"", m.shutter)
        assertEquals("f/5.6", m.aperture)
        assertEquals("+0,7", m.bias)
        assertEquals(90, m.rotation)
        val af = assertNotNull(m.af)
        assertEquals(1000f / 6048, af.x, 1e-4f)
        assertEquals(0.04f, af.w, 1e-4f) // point sans dimension : petit carré
    }

    @Test
    fun `donnees absentes, tronquees ou incoherentes`() {
        assertNull(ExifReader.read(bare))
        assertNull(ExifReader.read(ByteArray(0)))
        assertNull(ExifReader.read(ByteArray(64) { 0x55 }))
        // Zone AF hors de l'image : ignorée, le reste est lu
        val off = ExifReader.read(ExifBuilder.jpeg(bare, ExifBuilder.Shot(af = intArrayOf(6048, 4032, 7000, 100, 10, 10))))
        assertNull(assertNotNull(off).af)
        assertEquals("ISO 400", off.isoText)
        // Version inconnue : pas de zone
        assertNull(ExifReader.read(ExifBuilder.jpeg(bare, ExifBuilder.Shot(afVersion = "0200")))!!.af)
        // Tronqué n'importe où : jamais d'exception
        val full = ExifBuilder.jpeg(bare, ExifBuilder.Shot())
        for (n in 0..full.size) ExifReader.read(full.copyOf(n))
        assertEquals(ShotMeta(), ShotMeta().copy())
        assertEquals("±0", ShotMeta(biasEv = 0.01).bias)
    }

    @Test
    fun `boitier - EXIF lu en tete du fichier, JPEG et NEF`() = PtpIpSimulator(FakeCamera(rawPlusJpeg = true, initialImages = 2)).use { sim ->
        runBlocking {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val ctl = CameraController(scope, {
                PtpIpClient(PtpIpConfig("127.0.0.1", sim.port, readTimeoutMs = 5_000)).also { c -> try { c.connect() } catch (t: Throwable) { c.close(); throw t } }
            }, ReconnectPolicy(5, 20, 100), heartbeatMs = 200)
            try {
                ctl.connect()
                withTimeout(5_000) { ctl.state.filterIsInstance<ControllerState.Connected>().first() }
                val handles = ctl.objectHandles()
                assertEquals(4, handles.size)
                handles.forEach { h ->
                    val m = assertNotNull(ctl.shotMeta(h), ctl.objectInfo(h).filename)
                    assertEquals("ISO 400", m.isoText)
                    assertNotNull(m.af)
                }
                val (nef, jpg) = handles.partition { ctl.objectInfo(it).format == ObjectFormat.UNDEFINED }
                assertEquals(2, nef.size); assertEquals(2, jpg.size)
            } finally { ctl.disconnect(); scope.cancel() }
        }
    }
}
