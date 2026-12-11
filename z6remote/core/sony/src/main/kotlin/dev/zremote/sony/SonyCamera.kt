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
        fillCandidates()
    }

    /**
     * Valeurs permises que getEvent laisse vides (le RX10 IV, par exemple, ne les donne pas pour la balance des blancs) :
     * demandées par getAvailable… pour chaque réglage que l'appareil laisse modifier. Un refus laisse le réglage tel quel.
     */
    suspend fun fillCandidates() {
        val setters = SonyParams.SPECS.map { it.key to it.setMethod } + (SonyParams.WB to "setWhiteBalance")
        for ((key, setter) in setters) {
            val s = _state.value
            if (key in asked || !s.can(setter) || s.param(key)?.candidates?.isNotEmpty() == true) continue
            val getter = "getAvailable" + setter.removePrefix("set")
            if (!s.can(getter)) continue
            asked += key
            val r = try { rpc.call(getter) } catch (e: SonyException) { if (e.code == -1) { asked -= key; throw e } else continue }
            // Selon le réglage : [courant, [valeurs]], objets ({whiteBalanceMode}, {contShootingMode}) ou {candidate: [...]}
            fun name(e: kotlinx.serialization.json.JsonElement?) = e.text() ?: e.obj()?.values?.firstNotNullOfOrNull { it.text() }
            val cands = r.getOrNull(1).list().mapNotNull { name(it) }
                .ifEmpty { r.firstNotNullOfOrNull { it.obj()?.get("candidate") }.strings() }
            val cur = name(r.getOrNull(0)) ?: s.param(key)?.current ?: continue
            if (cands.isNotEmpty()) _state.value = s.copy(params = s.params + (key to SonyParam(cur, cands)))
            if (key == SonyParams.WB) kelvinRange(r.getOrNull(1))?.let { _state.value = _state.value.copy(kelvinRange = it) }
        }
    }

    /** Plage de la balance « Color Temperature » ([max, min, pas] ou [min, max, pas] selon l'appareil) → [min, max, pas]. */
    private fun kelvinRange(cands: kotlinx.serialization.json.JsonElement?): List<Int>? {
        val r = cands.list().firstNotNullOfOrNull { e -> e.obj()?.takeIf { it["whiteBalanceMode"].text() == "Color Temperature" }?.get("colorTemperatureRange") }
            .list().mapNotNull { it.int() }
        if (r.size < 3 || r[2] <= 0) return null
        return listOf(minOf(r[0], r[1]), maxOf(r[0], r[1]), r[2])
    }

    /** getEvent : état courant ([longPoll] vrai : attend un changement, jusqu'à ~20 s). */
    suspend fun refresh(longPoll: Boolean = false): SonyState {
        val r = try { rpc.call("getEvent", JsonPrimitive(longPoll), version = eventVersion) }
        catch (e: SonyException) {
            if (e.code !in VERSION_REFUSED || eventVersion == "1.0") throw e
            eventVersion = "1.0"
            rpc.call("getEvent", JsonPrimitive(longPoll), version = eventVersion)
        }
        _state.value = SonyParams.apply(r, _state.value)
        // Les API d'écriture arrivent parfois après la connexion (mise en route) : valeurs permises demandées dès qu'elles paraissent
        fillCandidates()
        return _state.value
    }

    /** getEvent 1.2 donne batterie et entraînement, absents de la 1.0 sur le RX10 IV ; 1.0 si l'appareil refuse la 1.2. */
    private var eventVersion = "1.2"
    /** Réglages dont les valeurs permises ont déjà été demandées (une seule requête getAvailable… par réglage). */
    private val asked = mutableSetOf<String>()
    /** Version refusée : erreur générale (1), méthode inconnue dans cette version (12), version non prise en charge (14). */
    private val VERSION_REFUSED = setOf(1, 12, 14)

    /**
     * Attend que l'appareil annonce [api] : juste après la connexion (passage en mode enregistrement), la liste des API
     * se complète en quelques secondes au fil de getEvent. Faux si rien avant [timeoutMs].
     */
    suspend fun awaitApi(api: String, timeoutMs: Long = 20_000): Boolean =
        withTimeoutOrNull(timeoutMs) { state.first { it.can(api) } } != null

    private fun need(api: String) { if (!_state.value.can(api)) throw SonyException(12, "$api indisponible dans ce mode") }

    /** Écrit un réglage de [SonyParams.SPECS] ; relit l'état ensuite. */
    suspend fun set(key: String, value: String) {
        if (key == SonyParams.WB) return setWhiteBalance(value)
        val spec = SonyParams.BY_KEY[key] ?: throw SonyException(-1, "réglage inconnu : $key")
        need(spec.setMethod)
        val v = if (spec.numeric) JsonPrimitive(value.toIntOrNull() ?: throw SonyException(-1, "valeur numérique attendue")) else JsonPrimitive(value)
        // setContShootingMode attend {"contShootingMode": "Continuous"} (le RX10 IV refuse le texte seul : erreur 3)
        rpc.call(spec.setMethod, if (spec.wrapped) kotlinx.serialization.json.JsonObject(mapOf(spec.current to v)) else v)
        refresh()
    }

    suspend fun setExposureCompensation(index: Int) { need("setExposureCompensation"); rpc.call("setExposureCompensation", JsonPrimitive(index)); refresh() }

    suspend fun setWhiteBalance(mode: String, kelvin: Int? = null) {
        need("setWhiteBalance")
        rpc.call("setWhiteBalance", JsonPrimitive(mode), JsonPrimitive(kelvin != null), JsonPrimitive(kelvin ?: -1)); refresh()
    }

    /**
     * Une vue ; rend les URL de l'aperçu (postview) renvoyées par l'appareil. Pose longue ou traitement en cours (erreur
     * 40403) : l'appareil rend la main avant la fin, awaitTakePicture attend l'image.
     */
    suspend fun takePicture(): List<String> {
        need("actTakePicture")
        return try { rpc.call("actTakePicture").firstOrNull().strings() } catch (e: SonyException) {
            if (e.code != STILL_CAPTURING || !_state.value.can("awaitTakePicture")) throw e
            rpc.call("awaitTakePicture").firstOrNull().strings()
        }
    }

    private companion object { const val STILL_CAPTURING = 40403 }

    /** Demi-appui (mise au point) : l'état de la mise au point repart de zéro, getEvent dira « Focused » ou « Failed ». */
    suspend fun halfPress(on: Boolean) {
        if (on) { need("actHalfPressShutter"); _state.value = _state.value.copy(focusStatus = null) }
        rpc.call(if (on) "actHalfPressShutter" else "cancelHalfPressShutter")
    }

    suspend fun startMovie() { need("startMovieRec"); rpc.call("startMovieRec") }
    suspend fun stopMovie() { rpc.call("stopMovieRec") }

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
        appendLine("État : ${s.status} · batterie : ${s.batteryPercent ?: "?"} % · zoom : ${s.zoom ?: "?"} · visée : ${s.liveview} · getEvent $eventVersion · vues restantes : ${s.recordable ?: "?"}")
        appendLine("API disponibles (${s.apis.size}) : ${s.apis.sorted().joinToString(" ")}")
        s.params.toSortedMap().forEach { (k, p) -> appendLine("$k = ${p.current} [${p.candidates.joinToString(",")}]") }
    }
}
