package dev.zremote.sony

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import java.net.HttpURLConnection
import java.net.URL

/** Appareil Sony piloté par la Camera Remote API (Wi-Fi, JSON-RPC sur HTTP) : réglages, déclenchement, zoom, visée. */
class SonyCamera(private val rpc: SonyRpc) {
    private val _state = MutableStateFlow(SonyState())
    val state: StateFlow<SonyState> = _state.asStateFlow()

    /** Identité lue à la connexion (getApplicationInfo, getVersions) : nom du logiciel de l'appareil, versions de l'API. */
    var appName: String = ""; private set
    var appVersion: String = ""; private set
    var versions: List<String> = emptyList(); private set

    suspend fun connect() {
        versions = rpc.call("getVersions").firstOrNull().strings()
        rpc.call("getApplicationInfo").let { appName = it.getOrNull(0).text().orEmpty(); appVersion = it.getOrNull(1).text().orEmpty() }
        refresh()
        if (!_state.value.can("actTakePicture") && _state.value.can("startRecMode")) {
            rpc.call("startRecMode")
            kotlinx.coroutines.delay(2000)
            refresh()
        }
    }

    /** getEvent : état courant ([longPoll] vrai : attend un changement, jusqu'à ~20 s). */
    suspend fun refresh(longPoll: Boolean = false): SonyState {
        val r = rpc.call("getEvent", JsonPrimitive(longPoll))
        _state.value = SonyParams.apply(r, _state.value)
        return _state.value
    }

    /**
     * Attend que l'appareil annonce [api] : juste après la connexion (passage en mode enregistrement), la liste des API
     * se complète en quelques secondes au fil de getEvent. Faux si rien avant [timeoutMs].
     */
    suspend fun awaitApi(api: String, timeoutMs: Long = 20_000): Boolean =
        withTimeoutOrNull(timeoutMs) { state.first { it.can(api) } } != null

    private fun need(api: String) { if (!_state.value.can(api)) throw SonyException(12, "$api indisponible dans ce mode") }

    /** Écrit un réglage de [SonyParams.SPECS] ; relit l'état ensuite. */
    suspend fun set(key: String, value: String) {
        val spec = SonyParams.BY_KEY[key] ?: throw SonyException(-1, "réglage inconnu : $key")
        need(spec.setMethod)
        val v = if (spec.numeric) JsonPrimitive(value.toIntOrNull() ?: throw SonyException(-1, "valeur numérique attendue")) else JsonPrimitive(value)
        rpc.call(spec.setMethod, v)
        refresh()
    }

    suspend fun setExposureCompensation(index: Int) { need("setExposureCompensation"); rpc.call("setExposureCompensation", JsonPrimitive(index)); refresh() }

    suspend fun setWhiteBalance(mode: String, kelvin: Int? = null) {
        need("setWhiteBalance")
        rpc.call("setWhiteBalance", JsonPrimitive(mode), JsonPrimitive(kelvin != null), JsonPrimitive(kelvin ?: -1)); refresh()
    }

    /** Une vue ; rend les URL de l'aperçu (postview) renvoyées par l'appareil. */
    suspend fun takePicture(): List<String> {
        need("actTakePicture")
        return rpc.call("actTakePicture").firstOrNull().strings()
    }

    suspend fun halfPress(on: Boolean) { rpc.call(if (on) "actHalfPressShutter" else "cancelHalfPressShutter") }

    /** Mise au point au toucher, en pour-cent de l'image (0..100). */
    suspend fun touchAf(xPercent: Double, yPercent: Double) { need("setTouchAFPosition"); rpc.call("setTouchAFPosition", JsonPrimitive(xPercent), JsonPrimitive(yPercent)) }

    /** Zoom : [direction] « in »/« out », [action] « start », « stop » ou « 1shot ». */
    suspend fun zoom(direction: String, action: String) { need("actZoom"); rpc.call("actZoom", JsonPrimitive(direction), JsonPrimitive(action)) }

    suspend fun startLiveview(): String { need("startLiveview"); return rpc.call("startLiveview").firstOrNull().text() ?: throw SonyException(-1, "pas d'URL de visée") }
    suspend fun stopLiveview() { rpc.call("stopLiveview") }

    /** Images JPEG de la visée jusqu'à la fin du flux ou l'annulation. */
    fun liveview(url: String, open: (URL) -> java.net.URLConnection = { it.openConnection() }): Flow<ByteArray> = flow {
        val c = open(URL(url)) as HttpURLConnection
        try {
            c.connectTimeout = 5000; c.readTimeout = 10000
            c.inputStream.use { s -> while (true) emit(SonyLiveview.nextFrame(s) ?: break) }
        } finally { c.disconnect() }
    }.flowOn(Dispatchers.IO)

    /** Rapport texte de l'appareil pour le diagnostic : versions, API disponibles, réglages et valeurs permises. */
    fun report(): String = buildString {
        val s = _state.value
        appendLine("--- Appareil Sony (Camera Remote API) ---")
        appendLine("Logiciel : $appName $appVersion · versions de l'API : ${versions.joinToString()}")
        appendLine("État : ${s.status} · batterie : ${s.batteryPercent ?: "?"} % · zoom : ${s.zoom ?: "?"} · visée : ${s.liveview}")
        appendLine("API disponibles (${s.apis.size}) : ${s.apis.sorted().joinToString(" ")}")
        s.params.toSortedMap().forEach { (k, p) -> appendLine("$k = ${p.current} [${p.candidates.joinToString(",")}]") }
    }
}
