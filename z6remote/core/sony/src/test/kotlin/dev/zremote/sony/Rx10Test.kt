package dev.zremote.sony

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.io.ByteArrayInputStream
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Pilotage complet d'un Sony RX10 IV simulé d'après le rapport d'un vrai boîtier ([Rx10Simulator]). */
class Rx10Test {
    private val sim = Rx10Simulator()
    @AfterTest fun stop() = sim.stop()
    private fun camera() = runBlocking { SonyCamera(SonyHttp(sim.base)).also { it.connect() } }

    @Test fun `connexion - identite, 55 API et reglages du rapport`() {
        val cam = camera()
        assertEquals("Smart Remote Control __SAK__", cam.appName); assertEquals("2.1.7", cam.appVersion)
        assertEquals((0..8).map { "1.$it" }, cam.versions)
        val s = cam.state.value
        assertEquals("IDLE", s.status); assertEquals(3, s.zoom); assertTrue(s.liveview)
        assertEquals(54, s.apis.size)                                           // startLiveview pas encore annoncée
        assertEquals("AUTO", s.param("iso")!!.current); assertEquals(25, s.param("iso")!!.candidates.size)
        assertEquals((-9..9).map { "$it" }, s.param(SonyParams.EV)!!.candidates)
        assertEquals(listOf("0", "2", "5", "10"), s.param("selfTimer")!!.candidates)
        assertEquals(listOf("still", "movie", "super slow rec"), s.param("shootMode")!!.candidates)
        assertEquals("Aperture", s.param("exposureMode")!!.current); assertEquals("2.5", s.param("fNumber")!!.current)
        assertEquals("1/30", s.param("shutter")!!.current); assertEquals("AF-S", s.param("focusMode")!!.current)
        assertEquals("Memory Card", s.storage)
        assertTrue("startRecMode()" !in sim.calls)                              // déjà en mode enregistrement
        // getEvent en 1.2 (batterie, entraînement), le reste en 1.0
        sim.calls.zip(sim.versions).forEach { (c, v) -> assertEquals(if (c.startsWith("getEvent")) "1.2" else "1.0", v, c) }
    }

    @Test fun `valeurs permises completees par getAvailable pour les reglages modifiables`() {
        val s = camera().state.value
        assertEquals(sim.wbCandidates, s.param(SonyParams.WB)!!.candidates); assertEquals("Auto WB", s.param(SonyParams.WB)!!.current)
        assertEquals(sim.flashCandidates, s.param("flashMode")!!.candidates)
        assertEquals(sim.driveCandidates, s.param("contShootingMode")!!.candidates); assertEquals("Single", s.param("contShootingMode")!!.current)
        // Lecture seule sur ce boîtier : pas de requête inutile, valeurs permises vides
        assertTrue(sim.calls.none { it.startsWith("getAvailableFNumber") || it.startsWith("getAvailableShutterSpeed") || it.startsWith("getAvailableExposureMode") })
        assertTrue(s.param("fNumber")!!.candidates.isEmpty())
    }

    @Test fun `getEvent 1_2 refuse - repli en 1_0, entrainement lu par getAvailable`() = runBlocking {
        sim.eventVersions = listOf("1.0")
        val cam = camera(); repeat(2) { cam.refresh() }
        val s = cam.state.value
        assertNull(s.batteryPercent)                                            // la 1.0 ne donne pas la batterie
        assertEquals("Single", s.param("contShootingMode")!!.current); assertEquals(sim.driveCandidates, s.param("contShootingMode")!!.candidates)
        assertEquals(sim.wbCandidates, s.param(SonyParams.WB)!!.candidates)
        val ev = sim.calls.zip(sim.versions).filter { it.first.startsWith("getEvent") }.map { it.second }
        assertEquals(listOf("1.2") + List(ev.size - 1) { "1.0" }, ev)        // une seule tentative en 1.2
    }

    @Test fun `API d'ecriture annoncees apres la mise en route - valeurs permises demandees ensuite, une fois`() = runBlocking {
        sim.lateApis = setOf("setWhiteBalance", "getAvailableWhiteBalance", "setContShootingMode", "getAvailableContShootingMode")
        val cam = camera()
        assertTrue(cam.state.value.param(SonyParams.WB)!!.candidates.isEmpty())
        assertTrue(sim.calls.none { it.startsWith("getAvailableWhiteBalance") })
        repeat(4) { cam.refresh() }
        assertEquals(sim.wbCandidates, cam.state.value.param(SonyParams.WB)!!.candidates)
        assertEquals(sim.driveCandidates, cam.state.value.param("contShootingMode")!!.candidates)
        assertEquals(1, sim.calls.count { it.startsWith("getAvailableWhiteBalance") })
        assertEquals(1, sim.calls.count { it.startsWith("getAvailableContShootingMode") })
    }

    @Test fun `les valeurs permises survivent aux getEvent suivants`() = runBlocking {
        val cam = camera()
        repeat(3) { cam.refresh() }
        assertEquals(sim.wbCandidates, cam.state.value.param(SonyParams.WB)!!.candidates)
        assertEquals(sim.flashCandidates, cam.state.value.param("flashMode")!!.candidates)
    }

    @Test fun `reglages en lecture seule refuses sans requete`() = runBlocking {
        val cam = camera()
        for ((key, v) in listOf("fNumber" to "4.0", "shutter" to "1/100", "exposureMode" to "Manual", "focusMode" to "MF", "shootMode" to "movie")) {
            val before = sim.calls.size
            assertEquals(12, assertFailsWith<SonyException>(key) { cam.set(key, v) }.code)
            assertEquals(before, sim.calls.size, key)
        }
        assertEquals(12, assertFailsWith<SonyException> { cam.touchAf(50.0, 50.0) }.code)
        assertFailsWith<SonyException> { cam.set("inconnu", "x") }
        Unit
    }

    @Test fun `ISO - ecrit en texte, relu, valeur refusee par l'appareil`() = runBlocking {
        val cam = camera()
        cam.set("iso", "400")
        assertEquals("400", sim.iso); assertEquals("400", cam.state.value.param("iso")!!.current)
        assertTrue("setIsoSpeedRate(400)" in sim.calls)
        assertEquals(3, assertFailsWith<SonyException> { cam.set("iso", "51200") }.code)
        assertEquals("400", cam.state.value.param("iso")!!.current)
    }

    @Test fun `correction d'exposition, retardateur, balance des blancs, flash, entrainement`() = runBlocking {
        val cam = camera()
        cam.setExposureCompensation(-3); assertEquals("-3", cam.state.value.param(SonyParams.EV)!!.current)
        assertEquals(3, assertFailsWith<SonyException> { cam.setExposureCompensation(12) }.code)
        cam.set("selfTimer", "10"); assertEquals("10", cam.state.value.param("selfTimer")!!.current)
        assertFailsWith<SonyException> { cam.set("selfTimer", "dix") }
        cam.set(SonyParams.WB, "Daylight")
        assertTrue("setWhiteBalance(Daylight,false,-1)" in sim.calls); assertEquals("Daylight", cam.state.value.param(SonyParams.WB)!!.current)
        cam.set("flashMode", "on"); assertEquals("on", cam.state.value.param("flashMode")!!.current)
        cam.set("contShootingMode", "Continuous"); assertEquals("Continuous", cam.state.value.param("contShootingMode")!!.current)
    }

    @Test fun `zoom par crans`() = runBlocking {
        val cam = camera()
        cam.zoom("in", "1shot"); cam.zoom("in", "1shot"); cam.refresh()
        assertEquals(23, cam.state.value.zoom)
        cam.zoom("out", "1shot"); cam.refresh()
        assertEquals(13, cam.state.value.zoom)
        assertTrue("actZoom(in,1shot)" in sim.calls)
    }

    @Test fun `declenchement simple et pose longue`() = runBlocking {
        val cam = camera()
        assertEquals(listOf("http://192.168.122.1:8080/postview/pict.jpg"), cam.takePicture())
        sim.longExposure = true
        assertEquals(listOf("http://192.168.122.1:8080/postview/long.jpg"), cam.takePicture())
        assertTrue(sim.calls.last() == "awaitTakePicture()")
    }

    @Test fun `visee - attendue pendant la mise en route puis images du flux`() = runBlocking {
        val cam = camera()
        assertFalse(cam.state.value.can("startLiveview"))
        assertEquals(12, assertFailsWith<SonyException> { cam.startLiveview() }.code)
        // Le long-poll getEvent du pilotage tient l'état à jour pendant que la visée attend
        val poll = launchPolling(cam)
        try { assertTrue(cam.awaitApi("startLiveview", timeoutMs = 5_000)) } finally { poll.cancel() }
        val frames = cam.liveview(cam.startLiveview()).toList()
        assertEquals(sim.frames.map { it.toList() }, frames.map { it.toList() })
        assertTrue(sim.calls.any { it == "getEvent(true)" })
    }

    @Test fun `visee - flux coupe ou desynchronise`() = runBlocking {
        sim.warmup = 0; sim.truncateLiveview = true
        val cam = camera()
        assertEquals(1, cam.liveview(cam.startLiveview()).toList().size)      // l'image coupée est abandonnée, fin propre
        assertNull(SonyLiveview.nextFrame(ByteArrayInputStream(ByteArray(0))))
        assertEquals(-1, assertFailsWith<SonyException> { SonyLiveview.nextFrame(ByteArrayInputStream(ByteArray(200) { 7 })) }.code)
    }

    @Test fun `paquets de visee - taille sur 3 octets et remplissage`() {
        val big = ByteArray(70_000) { (it % 251).toByte() }
        val stream = SonyLiveview.packet(1, byteArrayOf(9), type = 2) + SonyLiveview.packet(2, big, pad = 5) + SonyLiveview.packet(3, byteArrayOf(1, 2))
        val input = ByteArrayInputStream(stream)
        assertContentEquals(big, SonyLiveview.nextFrame(input)); assertContentEquals(byteArrayOf(1, 2), SonyLiveview.nextFrame(input))
        assertNull(SonyLiveview.nextFrame(input))
    }

    @Test fun `batterie - imbriquee, a plat, inconnue, absente`() {
        assertEquals(50, camera().state.value.batteryPercent)
        sim.battery = "flat"; assertEquals(75, camera().state.value.batteryPercent)
        sim.battery = "unknown"; assertNull(camera().state.value.batteryPercent)
        sim.battery = "none"; assertNull(camera().state.value.batteryPercent)
    }

    @Test fun `rapport de diagnostic comme celui du boitier`() {
        val r = camera().report()
        assertTrue(r.contains("Logiciel : Smart Remote Control __SAK__ 2.1.7 · versions de l'API : 1.0, 1.1, 1.2"), r)
        assertTrue(r.contains("État : IDLE · batterie : 50 % · zoom : 3 · visée : true"), r)
        assertTrue(r.contains("API disponibles (54)"), r)
        assertTrue(r.contains("iso = AUTO [AUTO,64,80"), r)
        assertTrue(r.contains("exposureCompensation = 0 [-9,-8"), r)
    }

    @Test fun `appareil injoignable - erreur de transport`() {
        val cam = camera()
        sim.stop()
        assertEquals(-1, assertFailsWith<SonyException> { runBlocking { cam.refresh() } }.code)
    }

    @Test fun `methode inconnue et API indisponible`() = runBlocking {
        val rpc = SonyHttp(sim.base)
        assertEquals(12, assertFailsWith<SonyException> { rpc.call("setTouchAFPosition", JsonPrimitiveOf(50.0), JsonPrimitiveOf(50.0)) }.code)
        assertEquals(40401, assertFailsWith<SonyException> { rpc.call("startLiveview") }.code)   // annoncée plus tard seulement
        Unit
    }

    @Test fun `decouverte - description du RX10 IV`() {
        val xml = """<?xml version="1.0"?><root xmlns="urn:schemas-upnp-org:device-1-0"><device><friendlyName>DSC-RX10M4</friendlyName>
            <av:X_ScalarWebAPI_DeviceInfo xmlns:av="urn:schemas-sony-com:av"><av:X_ScalarWebAPI_Version>1.0</av:X_ScalarWebAPI_Version><av:X_ScalarWebAPI_ServiceList>
            <av:X_ScalarWebAPI_Service><av:X_ScalarWebAPI_ServiceType>guide</av:X_ScalarWebAPI_ServiceType><av:X_ScalarWebAPI_ActionList_URL>http://192.168.122.1:10000/sony</av:X_ScalarWebAPI_ActionList_URL></av:X_ScalarWebAPI_Service>
            <av:X_ScalarWebAPI_Service><av:X_ScalarWebAPI_ServiceType>camera</av:X_ScalarWebAPI_ServiceType><av:X_ScalarWebAPI_ActionList_URL>http://192.168.122.1:10000/sony</av:X_ScalarWebAPI_ActionList_URL></av:X_ScalarWebAPI_Service>
            <av:X_ScalarWebAPI_Service><av:X_ScalarWebAPI_ServiceType>system</av:X_ScalarWebAPI_ServiceType><av:X_ScalarWebAPI_ActionList_URL>http://192.168.122.1:10000/sony</av:X_ScalarWebAPI_ActionList_URL></av:X_ScalarWebAPI_Service>
            </av:X_ScalarWebAPI_ServiceList></av:X_ScalarWebAPI_DeviceInfo></device></root>"""
        val d = SonyDiscovery.parseDescription(xml)!!
        assertEquals("DSC-RX10M4", d.name); assertEquals("http://192.168.122.1:10000/sony", d.camera); assertEquals(3, d.services.size)
    }

    @Test fun `QR code du RX10 IV`() {
        val w = SonyQr.parse("W01:S:phC3;P:Ab3dEf7h;C:DSC-RX10M4;M:F8DFA8123456;")!!
        assertEquals("DIRECT-phC3:DSC-RX10M4", w.ssid); assertEquals("Ab3dEf7h", w.password); assertEquals("DSC-RX10M4", w.model)
    }
}

private fun JsonPrimitiveOf(v: Double) = kotlinx.serialization.json.JsonPrimitive(v)

/** Long-poll getEvent en tâche de fond, comme le pilotage de l'appli. */
private fun kotlinx.coroutines.CoroutineScope.launchPolling(cam: SonyCamera) = launch(Dispatchers.IO) {
    while (isActive) { runCatching { cam.refresh(longPoll = true) }; delay(50) }
}
