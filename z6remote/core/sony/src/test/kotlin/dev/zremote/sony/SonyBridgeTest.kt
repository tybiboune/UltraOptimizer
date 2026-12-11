package dev.zremote.sony

import dev.zremote.camera.CameraController
import dev.zremote.camera.CameraNotice
import dev.zremote.camera.ControllerState
import dev.zremote.camera.PropFormat
import dev.zremote.ptp.NikonProp
import dev.zremote.ptp.Prop
import dev.zremote.ptp.PtpValue
import dev.zremote.ptp.Resp
import dev.zremote.ptp.Op
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.ByteArrayOutputStream
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** L'interface de pilotage Nikon (CameraController) sur un Sony RX10 IV simulé, par le pont PTP. */
class SonyBridgeTest {
    /** JPEG minimal : SOI, SOF0 (largeur × hauteur), EOI. */
    private fun jpeg(w: Int, h: Int, tag: Int) = byteArrayOf(-1, -40, -1, -64, 0, 11, 8, (h shr 8).toByte(), h.toByte(), (w shr 8).toByte(), w.toByte(), 1, 1, 17, tag.toByte(), -1, -39)
    private val lv = listOf(jpeg(640, 480, 1), jpeg(640, 480, 2))
    private val sim = Rx10Simulator(warmup = 1, frames = lv)
    private val photo = jpeg(1616, 1080, 9)
    private val fetched = mutableListOf<String>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @AfterTest fun stop() { scope.cancel(); sim.stop() }

    private fun bridge() = SonyPtpBridge(SonyCamera(SonyHttp(sim.base)), fetch = { fetched += it; photo }, model = "DSC-RX10M4", pollMs = 100)
    private fun num(v: PtpValue?) = (v as PtpValue.Num).value

    private suspend fun connected(): CameraController {
        val ctl = CameraController(scope, { bridge().also { it.connect() } })
        ctl.connect()
        withTimeout(10_000) { ctl.state.first { it is ControllerState.Connected } }
        return ctl
    }

    private suspend fun CameraController.until(what: String, ok: (CameraController) -> Boolean) {
        withTimeout(5_000) { while (!ok(this@until)) delay(50) }
    }

    @Test fun `connexion - le RX10 IV vu comme un boitier, reglages codes comme ceux d'un Nikon`() = runBlocking {
        val ctl = connected()
        val info = (ctl.state.value as ControllerState.Connected).info
        assertEquals("Sony", info.manufacturer); assertEquals("DSC-RX10M4", info.model)
        assertTrue(info.supportsOperation(Op.INITIATE_CAPTURE))
        val p = ctl.properties.value
        assertEquals(3L, num(p[Prop.EXPOSURE_PROGRAM_MODE]!!.current)); assertFalse(p[Prop.EXPOSURE_PROGRAM_MODE]!!.writable)
        assertEquals("A", PropFormat.format(Prop.EXPOSURE_PROGRAM_MODE, p[Prop.EXPOSURE_PROGRAM_MODE]!!.current))
        assertEquals("f/2.5", PropFormat.format(Prop.F_NUMBER, p[Prop.F_NUMBER]!!.current)); assertFalse(p[Prop.F_NUMBER]!!.writable)
        assertEquals("1/30", PropFormat.format(NikonProp.SHUTTER_SPEED, p[NikonProp.SHUTTER_SPEED]!!.current))
        assertTrue(p[Prop.EXPOSURE_INDEX]!!.writable); assertEquals(1L, num(p[NikonProp.ISO_AUTO]!!.current))
        assertEquals(50L, num(p[Prop.BATTERY_LEVEL]!!.current))
        assertEquals("AF-S", PropFormat.format(Prop.FOCUS_MODE, p[Prop.FOCUS_MODE]!!.current))
        // 7 balances, dont une fluorescente : toutes ont un code (et un libellé) dans l'interface
        ctl.until("balance") { (it.properties.value[Prop.WHITE_BALANCE]?.form as? dev.zremote.ptp.PropForm.Enumeration)?.values?.size == sim.wbCandidates.size }
        assertTrue(ctl.properties.value[Prop.WHITE_BALANCE]!!.writable)
        assertEquals(1L, num(ctl.properties.value[Prop.STILL_CAPTURE_MODE]!!.current))   // « Single » : vue par vue
        // Carte : vues restantes de l'appareil (812), place estimée ; rien qui bloque une série
        val card = ctl.storage().single()
        assertEquals(812L, card.freeImages); assertEquals(812L * SonyPtpBridge.SHOT_BYTES, card.freeBytes); assertEquals("DSC-RX10M4", card.label)
        ctl.disconnect()
    }

    @Test fun `appareil sans carte - aucune carte annoncee`() = runBlocking {
        sim.noCard = true
        val ctl = connected()
        delay(400)   // premier getEvent avec storageInformation
        assertTrue(ctl.storage().isEmpty())
        ctl.disconnect()
    }

    @Test fun `reglages ecrits sur l'appareil, lecture seule refusee`() = runBlocking {
        val ctl = connected()
        ctl.setProperty(Prop.EXPOSURE_INDEX, PtpValue.Num(400)); assertEquals("400", sim.iso)
        // ISO auto coupé : annoncé par DevicePropChanged, relu par le contrôleur sans attendre l'écriture
        ctl.until("iso auto") { num(it.properties.value[NikonProp.ISO_AUTO]?.current) == 0L }
        ctl.setProperty(NikonProp.ISO_AUTO, PtpValue.Num(1)); assertEquals("AUTO", sim.iso)
        ctl.setProperty(NikonProp.ISO_AUTO, PtpValue.Num(0)); assertEquals("400", sim.iso)        // dernière ISO chiffrée rétablie
        ctl.setProperty(Prop.EXPOSURE_BIAS_COMPENSATION, PtpValue.Num(667)); assertEquals(2, sim.ev)
        assertEquals("+0.7", PropFormat.format(Prop.EXPOSURE_BIAS_COMPENSATION, ctl.properties.value[Prop.EXPOSURE_BIAS_COMPENSATION]!!.current))
        ctl.until("balance") { it.properties.value[Prop.WHITE_BALANCE]?.writable == true }
        ctl.setProperty(Prop.WHITE_BALANCE, PtpValue.Num(0x8011)); assertEquals("Shade", sim.wb)
        ctl.setProperty(Prop.FLASH_MODE, PtpValue.Num(0x8012)); assertEquals("rearSync", sim.flash)
        ctl.setProperty(Prop.STILL_CAPTURE_MODE, PtpValue.Num(2)); assertEquals("Spd Priority Cont.", sim.drive)
        val e = assertFailsWith<dev.zremote.ptpip.PtpResponseException> { ctl.setProperty(Prop.F_NUMBER, PtpValue.Num(400)) }
        assertEquals(Resp.ACCESS_DENIED, e.code)
        assertEquals(Resp.INVALID_DEVICE_PROP_VALUE, assertFailsWith<dev.zremote.ptpip.PtpResponseException> { ctl.setProperty(Prop.EXPOSURE_INDEX, PtpValue.Num(123)) }.code)
        ctl.disconnect()
    }

    @Test fun `changement fait sur l'appareil, propage a l'interface`() = runBlocking {
        val ctl = connected()
        sim.iso = "800"; sim.ev = -3
        ctl.until("iso") { num(it.properties.value[Prop.EXPOSURE_INDEX]?.current) == 800L }
        ctl.until("ev") { num(it.properties.value[Prop.EXPOSURE_BIAS_COMPENSATION]?.current) == -1000L }
        ctl.until("iso auto") { num(it.properties.value[NikonProp.ISO_AUTO]?.current) == 0L }
        ctl.disconnect()
    }

    @Test fun `declenchement - l'apercu devient un fichier de la galerie`() = runBlocking {
        val ctl = connected()
        val added = async { ctl.notices.first { it is CameraNotice.ObjectAdded } as CameraNotice.ObjectAdded }
        ctl.capture()
        val h = withTimeout(5_000) { added.await() }.handle
        assertEquals(listOf("http://192.168.122.1:8080/postview/pict.jpg"), fetched)
        assertEquals(listOf(h), ctl.objectHandles())
        val info = ctl.objectInfo(h)
        assertEquals("DSC00001.JPG", info.filename); assertEquals(1616, info.imageWidth); assertEquals(1080, info.imageHeight)
        val out = ByteArrayOutputStream(); ctl.download(h, out); assertContentEquals(photo, out.toByteArray())
        assertContentEquals(photo, ctl.thumbnail(h))
        ctl.deleteObjects(listOf(h)); assertTrue(ctl.objectHandles().isEmpty())
        sim.longExposure = true; ctl.capture()                                  // 40403 : l'image arrive par awaitTakePicture
        ctl.until("pose longue") { fetched.size == 2 }
        assertEquals("http://192.168.122.1:8080/postview/long.jpg", fetched.last())
        ctl.disconnect()
    }

    @Test fun `visee et zoom`() = runBlocking {
        val ctl = connected()
        val f = withTimeout(10_000) { ctl.liveView().first() }
        assertTrue(lv.any { it.contentEquals(f.jpeg) }); assertEquals(640 to 480, f.size)
        assertTrue(ctl.canZoom())
        assertTrue(ctl.zoom(true)); assertEquals(13, sim.zoom)
        assertTrue(ctl.zoom(false)); assertEquals(3, sim.zoom)
        ctl.disconnect()
    }

    @Test fun `valeurs sans equivalent ecartees, sauf la valeur en cours`() = runBlocking {
        val wbs = listOf("Auto WB", "Fluorescent: Warm White (-1)", "Fluorescent: Cool White (0)", "Underwater Auto", "Daylight")
        val cam = SonyCamera { _, m, _, _ ->
            kotlinx.serialization.json.Json.parseToJsonElement(when (m) {
                "getEvent" -> """[{"type":"availableApiList","names":["setWhiteBalance","getAvailableWhiteBalance"]},
                    {"type":"whiteBalance","currentWhiteBalanceMode":"Underwater Auto","currentColorTemperature":-1}]"""
                "getAvailableWhiteBalance" -> """[{"whiteBalanceMode":"Underwater Auto"},[""" + wbs.joinToString(",") { "{\"whiteBalanceMode\":\"$it\"}" } + "]]"
                else -> "[0]"
            }) as kotlinx.serialization.json.JsonArray
        }
        cam.refresh()
        val b = SonyPtpBridge(cam, fetch = { ByteArray(0) })
        val d = b.props()[Prop.WHITE_BALANCE]!!
        val vs = (d.form as dev.zremote.ptp.PropForm.Enumeration).values.map { num(it) }
        assertEquals(SonyPtpBridge.EXTRA, num(d.current))
        assertEquals(listOf(2L, 5L, SonyPtpBridge.EXTRA, 4L), vs)                 // 2e fluorescente écartée, la valeur en cours gardée
        assertEquals("AUTO", PropFormat.format(Prop.EXPOSURE_PROGRAM_MODE, PtpValue.Num(0x8010)))
    }

    @Test fun `codes - vitesses, ouvertures, correction`() {
        assertEquals((1L shl 16) or 250, SonyPtpBridge.shutter("1/250"))
        assertEquals((25L shl 16) or 10, SonyPtpBridge.shutter("2.5\""))
        assertEquals((30L shl 16) or 1, SonyPtpBridge.shutter("30\""))
        assertEquals(0xFFFF_FFFFL, SonyPtpBridge.shutter("BULB"))
        assertEquals("2.5\"", PropFormat.format(NikonProp.SHUTTER_SPEED, PtpValue.Num(SonyPtpBridge.shutter("2.5\"")!!)))
        assertEquals(280L, SonyPtpBridge.fNumber("2.8")); assertEquals(1100L, SonyPtpBridge.fNumber("11"))
        assertEquals(listOf(-3000L, -333L, 0L, 333L, 667L, 3000L), listOf(-9, -1, 0, 1, 2, 9).map(SonyPtpBridge::ev))
        assertEquals(1616 to 1080, SonyPtpBridge.jpegSize(photo))
    }
}
