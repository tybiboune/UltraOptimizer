package dev.zremote.sony

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.InetSocketAddress
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SonyTest {
    private var fNumber = "4.0"
    private var apis = listOf("getEvent", "actTakePicture", "setFNumber", "setShutterSpeed", "startLiveview", "actZoom", "setSelfTimer", "setExposureCompensation")
    private val calls = mutableListOf<String>()
    private val jpegs = listOf(byteArrayOf(1, 2, 3), byteArrayOf(4, 5, 6, 7, 8))

    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/sony/camera") { ex ->
            val req = Json.parseToJsonElement(ex.requestBody.readBytes().decodeToString()).jsonObject
            val method = req["method"]!!.jsonPrimitive.content
            val params = req["params"]!!.jsonArray
            calls += method + params.joinToString(",", "(", ")") { it.jsonPrimitive.content }
            val body = when (method) {
                "getVersions" -> """{"result":[["1.0","1.1"]],"id":1}"""
                "getApplicationInfo" -> """{"result":["Sony Camera Remote","2.7.0"],"id":1}"""
                "getEvent" -> """{"result":[
                    {"type":"availableApiList","names":${apis.joinToString(",", "[", "]") { "\"$it\"" }}},
                    {"type":"cameraStatus","cameraStatus":"IDLE"},
                    {"type":"zoomInformation","zoomPosition":42},
                    {"type":"liveviewStatus","liveviewStatus":false},
                    [{"type":"takePicture","takePictureUrl":[]}],
                    {"type":"fNumber","currentFNumber":"$fNumber","fNumberCandidates":["2.4","4.0","8.0"]},
                    {"type":"shutterSpeed","currentShutterSpeed":"1/100","shutterSpeedCandidates":["1/50","1/100","1/200"]},
                    {"type":"selfTimer","currentSelfTimer":0,"selfTimerCandidates":[0,2,10]},
                    {"type":"exposureCompensation","currentExposureCompensation":0,"maxExposureCompensation":6,"minExposureCompensation":-6,"stepIndexOfExposureCompensation":3},
                    {"type":"whiteBalance","checkAvailability":true,"currentWhiteBalanceMode":"Auto WB","whiteBalanceCandidates":[{"whiteBalanceMode":"Auto WB","colorTemperatureRange":[]},{"whiteBalanceMode":"Daylight","colorTemperatureRange":[]}]},
                    [{"type":"batteryInfo","levelNumer":3,"levelDenom":4}],
                    null],"id":1}"""
                "setFNumber" -> { fNumber = params[0].jsonPrimitive.content; """{"result":[0],"id":1}""" }
                "actTakePicture" -> """{"result":[["http://x/pic.jpg"]],"id":1}"""
                "startLiveview" -> """{"result":["http://127.0.0.1:${address.port}/live"],"id":1}"""
                "setShutterSpeed" -> """{"error":[40401,"Not Available Now"],"id":1}"""
                else -> """{"result":[0],"id":1}"""
            }.toByteArray()
            ex.sendResponseHeaders(200, body.size.toLong()); ex.responseBody.use { it.write(body) }
        }
        createContext("/live") { ex ->
            val data = jpegs.withIndex().flatMap { (i, j) -> (if (i == 0) SonyLiveview.packet(0, byteArrayOf(9), type = 2).toList() else emptyList()) + SonyLiveview.packet(i + 1, j, pad = 2).toList() }.toByteArray()
            ex.sendResponseHeaders(200, data.size.toLong()); ex.responseBody.use { it.write(data) }
        }
        start()
    }
    private val base get() = "http://127.0.0.1:${server.address.port}/sony"

    @AfterTest fun stop() = server.stop(0)

    @Test
    fun `connexion - etat, reglages et valeurs permises`() = runBlocking {
        val cam = SonyCamera(SonyHttp(base)).also { it.connect() }
        assertEquals("Sony Camera Remote", cam.appName)
        val s = cam.state.value
        assertEquals("IDLE", s.status); assertEquals(42, s.zoom); assertEquals(75, s.batteryPercent)
        assertEquals("4.0", s.param("fNumber")!!.current); assertEquals(listOf("2.4", "4.0", "8.0"), s.param("fNumber")!!.candidates)
        assertEquals(listOf("0", "2", "10"), s.param("selfTimer")!!.candidates)
        assertEquals(13, s.param(SonyParams.EV)!!.candidates.size)
        assertEquals(listOf("Auto WB", "Daylight"), s.param(SonyParams.WB)!!.candidates)
        assertTrue(cam.report().contains("fNumber = 4.0"))
    }

    @Test
    fun `ecrit un reglage, relit l'etat, declenche, refus de l'appareil`() = runBlocking {
        val cam = SonyCamera(SonyHttp(base)).also { it.connect() }
        cam.set("fNumber", "8.0")
        assertEquals("8.0", cam.state.value.param("fNumber")!!.current)
        cam.set("selfTimer", "2"); assertTrue("setSelfTimer(2)" in calls)           // numérique envoyé en nombre
        assertEquals(listOf("http://x/pic.jpg"), cam.takePicture())
        val e = assertFailsWith<SonyException> { cam.set("shutter", "1/200") }
        assertEquals(40401, e.code)
        assertFailsWith<SonyException> { cam.set("iso", "100") }                    // setIsoSpeedRate absent de la liste : refusé avant l'envoi
        assertTrue(calls.none { it.startsWith("setIsoSpeedRate") })
    }

    @Test
    fun `visee - images JPEG du flux, paquets de cadres ignores`() = runBlocking {
        val cam = SonyCamera(SonyHttp(base)).also { it.connect() }
        val frames = cam.liveview(cam.startLiveview()).toList()
        assertEquals(jpegs.map { it.toList() }, frames.map { it.toList() })
    }

    @Test
    fun `visee attendue tant que l'appareil ne l'annonce pas`() = runBlocking {
        apis = listOf("getEvent", "actTakePicture")
        val cam = SonyCamera(SonyHttp(base)).also { it.connect() }
        assertEquals(false, cam.awaitApi("startLiveview", timeoutMs = 200))
        val wait = async { cam.awaitApi("startLiveview", timeoutMs = 5_000) }
        apis = apis + "startLiveview"
        cam.refresh()
        assertTrue(wait.await())
    }

    @Test
    fun `mode enregistrement lance quand l'appareil attend`() = runBlocking {
        apis = listOf("getEvent", "startRecMode")
        val cam = SonyCamera(SonyHttp(base)).also { it.connect() }
        assertTrue("startRecMode()" in calls)
        assertFailsWith<SonyException> { cam.takePicture() }
        Unit
    }

    @Test
    fun `decouverte - reponse SSDP et description`() {
        val ssdp = "HTTP/1.1 200 OK\r\nCACHE-CONTROL: max-age=1800\r\nLOCATION: http://192.168.122.1:64321/dd.xml\r\nST: ${SonyDiscovery.ST}\r\n\r\n"
        assertEquals("http://192.168.122.1:64321/dd.xml", SonyDiscovery.location(ssdp))
        assertNull(SonyDiscovery.location("HTTP/1.1 200 OK\r\n\r\n"))
        val xml = """<root><device><friendlyName>DSC-RX10M4</friendlyName><av:X_ScalarWebAPI_DeviceInfo><av:X_ScalarWebAPI_ServiceList>
            <av:X_ScalarWebAPI_Service><av:X_ScalarWebAPI_ServiceType>camera</av:X_ScalarWebAPI_ServiceType><av:X_ScalarWebAPI_ActionList_URL>http://192.168.122.1:8080/sony</av:X_ScalarWebAPI_ActionList_URL></av:X_ScalarWebAPI_Service>
            <av:X_ScalarWebAPI_Service><av:X_ScalarWebAPI_ServiceType>guide</av:X_ScalarWebAPI_ServiceType><av:X_ScalarWebAPI_ActionList_URL>http://192.168.122.1:8080/sony/</av:X_ScalarWebAPI_ActionList_URL></av:X_ScalarWebAPI_Service>
            </av:X_ScalarWebAPI_ServiceList></av:X_ScalarWebAPI_DeviceInfo></device></root>"""
        val d = assertNotNull(SonyDiscovery.parseDescription(xml))
        assertEquals("DSC-RX10M4", d.name); assertEquals("http://192.168.122.1:8080/sony", d.camera); assertEquals("http://192.168.122.1:8080/sony", d.services["guide"])
        assertNull(SonyDiscovery.parseDescription("<root/>"))
    }

    @Test
    fun `transport - erreur et reponse illisible`() {
        assertEquals(40403, assertFailsWith<SonyException> { SonyHttp.parseResponse("""{"error":[40403,"x"]}""") }.code)
        assertEquals(-1, assertFailsWith<SonyException> { SonyHttp.parseResponse("pas du json") }.code)
        assertEquals(-1, assertFailsWith<SonyException> { runBlocking { SonyHttp("http://127.0.0.1:1/sony", 500).call("getEvent") } }.code)
    }
}
