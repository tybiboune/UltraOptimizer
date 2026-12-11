package dev.zremote.sony

import com.sun.net.httpserver.HttpServer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.InetSocketAddress

/**
 * Faux Sony RX10 IV (« Ctrl avec smartphone », Smart Remote Control 2.1.7) reproduisant le rapport d'un vrai boîtier :
 * 55 API, réglages d'exposition en lecture seule, valeurs permises de la balance des blancs absentes de getEvent,
 * startLiveview annoncée seulement après quelques getEvent (mise en route), erreurs de l'appareil.
 */
class Rx10Simulator(
    /** getEvent avant que startLiveview soit annoncée. */
    var warmup: Int = 2,
    /** Forme de la batterie dans getEvent : "nested", "flat", "unknown" (-1) ou "none". */
    var battery: String = "nested",
    /** actTakePicture rend 40403 (pose longue) : l'image arrive par awaitTakePicture. */
    var longExposure: Boolean = false,
    /** Flux de visée : images JPEG envoyées (paquets de cadres type 2 intercalés). */
    var frames: List<ByteArray> = listOf(byteArrayOf(-1, -40, 1, 2, -1, -39), byteArrayOf(-1, -40, 3, 4, 5, -1, -39)),
    /** Flux de visée coupé au milieu d'une image. */
    var truncateLiveview: Boolean = false,
    /** Versions de getEvent acceptées ; batterie et entraînement n'apparaissent qu'à partir de la 1.2 (comme sur le vrai boîtier). */
    var eventVersions: List<String> = listOf("1.0", "1.1", "1.2"),
    /** API annoncées seulement après la mise en route (le vrai boîtier complète sa liste au fil des getEvent). */
    var lateApis: Set<String> = emptySet(),
    /** Sélecteur sur M : ouverture et vitesse modifiables (setFNumber, setShutterSpeed), valeurs permises données. */
    var manual: Boolean = false,
    /** Lumière de la scène (EV100) ; la visée montre l'exposition des réglages en place (« Effet des réglages »). */
    var sceneEv: Double = 12.0,
    var viewFollows: Boolean = true,
    /** Images répétées par connexion au flux de visée, et pause entre deux (ms). */
    var liveRepeat: Int = 1,
    var frameGapMs: Long = 0,
) {
    val calls = mutableListOf<String>()
    var versions = mutableListOf<String>()
    private var events = 0
    var fNumber = "4.0"; var shutter = "1/125"; var focus = "AF-S"
    val fCandidates = listOf("2.4", "2.8", "3.2", "3.5", "4.0", "4.5", "5.0", "5.6", "6.3", "7.1", "8.0", "9.0", "10", "11", "13", "14", "16")
    val shutterCandidates = listOf("30\"", "15\"", "8\"", "4\"", "2\"", "1\"", "0.5\"", "1/4", "1/8", "1/15", "1/30", "1/60", "1/80", "1/100", "1/125",
        "1/160", "1/200", "1/250", "1/320", "1/400", "1/500", "1/640", "1/800", "1/1000", "1/1250", "1/1600", "1/2000", "1/4000", "1/8000", "1/16000", "1/32000")
    val focusCandidates = listOf("AF-S", "AF-C", "DMF", "MF")
    var iso = "AUTO"; var ev = 0; var selfTimer = 0; var wb = "Auto WB"; var flash = "off"; var drive = "Single"; var zoom = 3
    val isoCandidates = listOf("AUTO", "64", "80", "100", "125", "160", "200", "250", "320", "400", "500", "640", "800", "1000", "1250", "1600",
        "2000", "2500", "3200", "4000", "5000", "6400", "8000", "10000", "12800")
    val wbCandidates = listOf("Auto WB", "Daylight", "Shade", "Cloudy", "Incandescent", "Fluorescent: Warm White (-1)", "Flash", "Color Temperature")
    val flashCandidates = listOf("off", "auto", "on", "slowSync", "rearSync")
    val driveCandidates = listOf("Single", "Continuous", "Spd Priority Cont.")

    /** Liste exacte du rapport du boîtier (startLiveview ajoutée après la mise en route). */
    val apis = listOf("actHalfPressShutter", "actTakePicture", "actZoom", "awaitTakePicture", "cancelHalfPressShutter", "getApplicationInfo",
        "getAvailableApiList", "getAvailableContShootingMode", "getAvailableExposureCompensation", "getAvailableExposureMode",
        "getAvailableFNumber", "getAvailableFlashMode", "getAvailableIsoSpeedRate", "getAvailableSelfTimer", "getAvailableShootMode",
        "getAvailableShutterSpeed", "getAvailableWhiteBalance", "getContShootingMode", "getEvent", "getExposureCompensation", "getExposureMode",
        "getFNumber", "getFlashMode", "getIsoSpeedRate", "getSelfTimer", "getShootMode", "getShutterSpeed", "getSupportedContShootingMode",
        "getSupportedExposureCompensation", "getSupportedExposureMode", "getSupportedFNumber", "getSupportedFlashMode", "getSupportedFocusMode",
        "getSupportedIsoSpeedRate", "getSupportedMovieFileFormat", "getSupportedMovieQuality", "getSupportedNearModeInPF",
        "getSupportedProgramShift", "getSupportedSelfTimer", "getSupportedShootMode", "getSupportedShutterSpeed", "getSupportedViewAngleMode",
        "getSupportedWhiteBalance", "getTemporarilyUnavailableApiList", "getWhiteBalance", "setContShootingMode", "setExposureCompensation",
        "setFlashMode", "setIsoSpeedRate", "setSelfTimer", "setWhiteBalance", "startLiveview", "startMovieRec", "stopLiveview", "stopMovieRec")

    private val manualApis = listOf("setFNumber", "setShutterSpeed", "setFocusMode")
    /** Appareil occupé (prise de vue, mise au point) : réglages retirés un instant de la liste des API. */
    @Volatile var busy = false
    @Volatile var noCard = false
    /** Mise au point au toucher (absente du RX10 IV), point non trouvé au demi-appui, vidéo en cours, dernier point touché. */
    @Volatile var touch = false
    @Volatile var focusFails = false
    @Volatile var movie = false
    @Volatile var focusStatus: String? = null
    var touched: Pair<Double, Double>? = null
    var wbK = 5500
    private fun available() = (if (manual) apis + manualApis else apis).let { if (events > warmup) it else it - "startLiveview" - lateApis }
        .let { if (busy) it - "setIsoSpeedRate" - "setShutterSpeed" - "setFNumber" else it }
        .let { if (touch) it + "setTouchAFPosition" else it }

    /** Exposition des réglages en place (EV100) ; ISO « AUTO » vu comme 100. */
    fun settingsEv(): Double {
        val t = SonyExposure.seconds(shutter)!!
        return SonyExposure.Exposure(fNumber.toDouble(), t, iso.toIntOrNull() ?: 100).ev100
    }

    /** Luminance moyenne (linéaire) de la visée : gris moyen décalé de l'écart scène/réglages, écrêtée à 1. */
    fun luminance(): Float = if (!viewFollows) 0.18f else (0.18 * Math.pow(2.0, sceneEv - settingsEv())).coerceIn(0.0, 1.0).toFloat()
    private fun q(s: String) = "\"" + s.replace("\"", "\\\"") + "\""
    private fun list(l: List<String>) = l.joinToString(",", "[", "]") { q(it) }

    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/sony/camera") { ex ->
            val req = Json.parseToJsonElement(ex.requestBody.readBytes().decodeToString()).jsonObject
            val method = req["method"]!!.jsonPrimitive.content
            val params = req["params"]!!.jsonArray
            versions += req["version"]!!.jsonPrimitive.content
            calls += method + params.joinToString(",", "(", ")") { (it as? JsonPrimitive)?.content ?: it.toString() }
            val version = req["version"]!!.jsonPrimitive.content
            val body = if (method == "getEvent" && version !in eventVersions) err(14, "Unsupported Version") else answer(method, params, version)
            val bytes = body.toByteArray()
            ex.sendResponseHeaders(200, bytes.size.toLong()); ex.responseBody.use { it.write(bytes) }
        }
        createContext("/liveview/liveviewstream") { ex ->
            if (liveRepeat > 1) {
                // Flux continu : images envoyées une à une, comme la visée du boîtier
                ex.sendResponseHeaders(200, 0)
                runCatching {
                    ex.responseBody.use { out ->
                        repeat(liveRepeat) { i ->
                            val j = frames[i % frames.size]
                            out.write(SonyLiveview.packet(i, j, pad = 0)); out.flush()
                            Thread.sleep(frameGapMs)
                        }
                    }
                }
                return@createContext
            }
            var data = frames.withIndex().flatMap { (i, j) ->
                SonyLiveview.packet(2 * i, byteArrayOf(0, 1, 2, 3), type = 2).toList() + SonyLiveview.packet(2 * i + 1, j, pad = i).toList()
            }.toByteArray()
            if (truncateLiveview) data = data.copyOf(data.size - 3)
            ex.sendResponseHeaders(200, data.size.toLong()); ex.responseBody.use { it.write(data) }
        }
        // Flux de visée continu en parallèle des requêtes JSON
        executor = java.util.concurrent.Executors.newCachedThreadPool { r -> Thread(r).apply { isDaemon = true } }
        start()
    }
    val base get() = "http://127.0.0.1:${server.address.port}/sony"
    fun stop() = server.stop(0)

    private fun ok(vararg r: String) = """{"result":[${r.joinToString(",")}],"id":1}"""
    private fun err(code: Int, text: String) = """{"error":[$code,"$text"],"id":1}"""

    private fun answer(method: String, p: JsonArray, version: String): String {
        if (method != "getEvent" && method != "getVersions" && method !in available()) return err(if (method in apis || method in manualApis) 40401 else 12, "No Such Method")
        return when (method) {
            "getVersions" -> ok(list(listOf("1.0", "1.1", "1.2", "1.3", "1.4", "1.5", "1.6", "1.7", "1.8")))
            "getApplicationInfo" -> ok(q("Smart Remote Control __SAK__"), q("2.1.7"))
            "getEvent" -> { events++; event(version >= "1.2") }
            "setIsoSpeedRate" -> p[0].jsonPrimitive.content.let { if (it in isoCandidates) { iso = it; ok("0") } else err(3, "Illegal Argument") }
            "setExposureCompensation" -> p[0].jsonPrimitive.content.toInt().let { if (it in -9..9) { ev = it; ok("0") } else err(3, "Illegal Argument") }
            "setFNumber" -> p[0].jsonPrimitive.content.let { if (it in fCandidates) { fNumber = it; ok("0") } else err(3, "Illegal Argument") }
            "setShutterSpeed" -> p[0].jsonPrimitive.content.let { if (it in shutterCandidates) { shutter = it; ok("0") } else err(3, "Illegal Argument") }
            "setFocusMode" -> p[0].jsonPrimitive.content.let { if (it in focusCandidates) { focus = it; ok("0") } else err(3, "Illegal Argument") }
            "setSelfTimer" -> { selfTimer = p[0].jsonPrimitive.content.toInt(); ok("0") }
            "setWhiteBalance" -> {
                wb = p[0].jsonPrimitive.content
                if (p.getOrNull(1)?.jsonPrimitive?.content == "true") wbK = p[2].jsonPrimitive.content.toInt()
                if (wb == "Color Temperature" && p.getOrNull(1)?.jsonPrimitive?.content != "true") err(3, "Illegal Argument") else ok("0")
            }
            "actHalfPressShutter" -> { focusStatus = if (focusFails) "Failed" else "Focused"; ok("0") }
            "cancelHalfPressShutter" -> { focusStatus = "Not Focusing"; ok("0") }
            "setTouchAFPosition" -> { touched = p[0].jsonPrimitive.content.toDouble() to p[1].jsonPrimitive.content.toDouble(); ok("0", """{"AFResult":true,"AFType":"Touch"}""") }
            "startMovieRec" -> { movie = true; ok("0") }
            "stopMovieRec" -> { movie = false; ok(q("")) }
            "setFlashMode" -> { flash = p[0].jsonPrimitive.content; ok("0") }
            // Comme le vrai boîtier : objet {"contShootingMode": …}, le texte seul est refusé
            "setContShootingMode" -> (p[0] as? kotlinx.serialization.json.JsonObject)?.get("contShootingMode")?.jsonPrimitive?.content
                ?.let { drive = it; ok("0") } ?: err(3, "Illegal Argument")
            "getAvailableWhiteBalance" -> ok("""{"whiteBalanceMode":${q(wb)},"colorTemperature":-1}""",
                wbCandidates.joinToString(",", "[", "]") { """{"whiteBalanceMode":${q(it)},"colorTemperatureRange":${if (it == "Color Temperature") "[9900,2500,100]" else "[]"}}""" })
            "getAvailableFlashMode" -> ok(q(flash), list(flashCandidates))
            "getAvailableContShootingMode" -> ok("""{"contShootingMode":${q(drive)}}""", """{"candidate":${list(driveCandidates)}}""")
            "actZoom" -> { zoom = (zoom + if (p[0].jsonPrimitive.content == "in") 10 else -10).coerceIn(0, 100); ok("0") }
            "actTakePicture" -> if (longExposure) err(40403, "Still Capturing Not Finished") else ok(list(listOf("http://192.168.122.1:8080/postview/pict.jpg")))
            "awaitTakePicture" -> ok(list(listOf("http://192.168.122.1:8080/postview/long.jpg")))
            "startLiveview" -> ok(q("http://127.0.0.1:${server.address.port}/liveview/liveviewstream"))
            else -> ok("0")
        }
    }

    /** getEvent : tableau positionnel, des null pour ce qui n'a pas changé, certaines entrées en tableaux ; [rich] (1.2) : batterie, entraînement. */
    private fun event(rich: Boolean): String {
        val bat = if (!rich) "null" else when (battery) {
            "nested" -> """[{"type":"batteryInfo","batteryInfo":[{"batteryID":"1","status":"active","additionalStatus":"","levelNumer":2,"levelDenom":4,"description":""}]}]"""
            "flat" -> """[{"type":"batteryInfo","batteryID":"1","status":"active","levelNumer":3,"levelDenom":4}]"""
            "unknown" -> """[{"type":"batteryInfo","batteryID":"1","status":"active","levelNumer":-1,"levelDenom":-1}]"""
            else -> "null"
        }
        return ok(
            """{"type":"availableApiList","names":${list(available())}}""",
            """{"type":"cameraStatus","cameraStatus":"IDLE"}""",
            "null",
            """{"type":"liveviewStatus","liveviewStatus":true}""",
            "null", "[]",
            """[{"type":"zoomInformation","zoomPosition":$zoom,"zoomNumberBox":1,"zoomIndexCurrentBox":0,"zoomPositionCurrentBox":$zoom}]""".removePrefix("[").removeSuffix("]"),
            "null", "null", "null",
            if (noCard) """[{"type":"storageInformation","storageID":"No Media","recordTarget":true,"numberOfRecordableImages":-1,"recordableTime":-1,"storageDescription":""}]"""
            else """[{"type":"storageInformation","storageID":"Memory Card 1","recordTarget":true,"numberOfRecordableImages":812,"recordableTime":-1,"storageDescription":"Memory Card"}]""",
            bat,
            "null", "null", "null", "null", "null", "null",
            """{"type":"exposureMode","currentExposureMode":${q(if (manual) "Manual" else "Aperture")},"exposureModeCandidates":[]}""",
            "null",
            """{"type":"selfTimer","currentSelfTimer":$selfTimer,"selfTimerCandidates":[0,2,5,10]}""",
            """{"type":"shootMode","currentShootMode":"still","shootModeCandidates":["still","movie","super slow rec"]}""",
            "null", "null", "null",
            """{"type":"exposureCompensation","currentExposureCompensation":$ev,"maxExposureCompensation":9,"minExposureCompensation":-9,"stepIndexOfExposureCompensation":1}""",
            """{"type":"flashMode","currentFlashMode":${q(flash)},"flashModeCandidates":[]}""",
            if (manual) """{"type":"fNumber","currentFNumber":${q(fNumber)},"fNumberCandidates":${list(fCandidates)}}"""
            else """{"type":"fNumber","currentFNumber":"2.5","fNumberCandidates":[]}""",
            """{"type":"focusMode","currentFocusMode":${q(focus)},"focusModeCandidates":${if (manual) list(focusCandidates) else "[]"}}""",
            """{"type":"isoSpeedRate","currentIsoSpeedRate":${q(iso)},"isoSpeedRateCandidates":${list(isoCandidates)}}""",
            "null",
            if (manual) """{"type":"shutterSpeed","currentShutterSpeed":${q(shutter)},"shutterSpeedCandidates":${list(shutterCandidates)}}"""
            else """{"type":"shutterSpeed","currentShutterSpeed":"1/30","shutterSpeedCandidates":[]}""",
            """{"type":"whiteBalance","checkAvailability":true,"currentWhiteBalanceMode":${q(wb)},"currentColorTemperature":${if (wb == "Color Temperature") wbK else -1}}""",
            "null", "null", "null", "null", "null", "null", "null", "null",
            if (rich) """{"type":"contShootingMode","contShootingMode":${q(drive)}}""" else "null",
            focusStatus?.let { """{"type":"focusStatus","focusStatus":${q(it)}}""" } ?: "null",
        )
    }
}
