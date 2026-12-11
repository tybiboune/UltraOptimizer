package dev.zremote.camera

import dev.zremote.ptp.DeviceInfo
import dev.zremote.ptp.DevicePropDesc
import dev.zremote.ptp.Evt
import dev.zremote.ptp.NikonOp
import dev.zremote.ptp.NikonProp
import dev.zremote.ptp.ObjectInfo
import dev.zremote.ptp.Prop
import dev.zremote.ptp.PtpNames
import dev.zremote.ptp.PtpValue
import dev.zremote.ptp.Resp
import dev.zremote.ptpip.ConnectionState
import dev.zremote.ptpip.PtpTransport
import dev.zremote.ptpip.PtpIpException
import dev.zremote.ptpip.PtpResponseException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException

/**
 * Politique de reconnexion après une perte de liaison (délai doublé à chaque essai, plafonné).
 * [standbyDelayMs] : passé [maxAttempts] essais, au lieu d'abandonner, on considère le boîtier en veille
 * et on réessaie à ce rythme sans limite (la liaison reprend dès qu'il se réveille). Nul : abandon.
 */
data class ReconnectPolicy(
    val maxAttempts: Int = 8,
    val initialDelayMs: Long = 500,
    val maxDelayMs: Long = 8_000,
    val standbyDelayMs: Long? = null,
) {
    fun delayFor(attempt: Int): Long = (initialDelayMs shl (attempt - 1).coerceIn(0, 20)).coerceAtMost(maxDelayMs)
}

sealed interface ControllerState {
    data object Idle : ControllerState
    data object Connecting : ControllerState
    /** [session] distingue deux connexions successives au même boîtier. */
    data class Connected(val info: DeviceInfo, val session: Int) : ControllerState
    /** [standby] : essais rapides épuisés, boîtier probablement en veille ; attente sans limite. */
    data class Reconnecting(val attempt: Int, val maxAttempts: Int, val cause: Throwable?, val standby: Boolean = false) : ControllerState
    data class Failed(val cause: Throwable) : ControllerState
}

sealed interface CameraNotice {
    data class CaptureDone(val timing: CaptureTiming) : CameraNotice
    data class ObjectAdded(val handle: Int) : CameraNotice
    data class Warning(val message: String) : CameraNotice
    data class ObjectRemoved(val handle: Int) : CameraNotice
}

/** Résultat d'une suppression : fichiers supprimés et refus motivés. */
data class DeleteReport(val deleted: List<Int>, val failed: Map<Int, String>)

class NotConnectedException : IllegalStateException(Tr.t("err.not_connected"))

/**
 * Session de pilotage : connexion et reconnexion automatique, miroir des propriétés d'exposition,
 * commandes (réglages, déclenchement, mise au point) et flux de visée.
 *
 * [openClient] fournit un client PTP/IP déjà connecté ; il est rappelé à chaque reconnexion
 * (sur Android il redemande le réseau Wi-Fi de l'appareil).
 */
class CameraController(
    private val scope: CoroutineScope,
    private val openClient: suspend () -> PtpTransport,
    private val policy: ReconnectPolicy = ReconnectPolicy(),
    /** Intervalle de surveillance de la liaison quand le boîtier n'offre pas GetEvent. */
    private val heartbeatMs: Long = 2_000,
    /** Intervalle d'interrogation GetEvent (boîtiers Nikon). */
    private val eventPollMs: Long = 500,
    val propertyCodes: List<Int> = DEFAULT_PROPERTIES,
) {
    private val _state = MutableStateFlow<ControllerState>(ControllerState.Idle)
    val state: StateFlow<ControllerState> = _state.asStateFlow()

    private val _properties = MutableStateFlow<Map<Int, DevicePropDesc>>(emptyMap())
    val properties: StateFlow<Map<Int, DevicePropDesc>> = _properties.asStateFlow()

    private val _notices = MutableSharedFlow<CameraNotice>(extraBufferCapacity = 64)
    val notices: SharedFlow<CameraNotice> = _notices.asSharedFlow()

    @Volatile private var camera: NikonCamera? = null
    @Volatile private var loop: Job? = null
    private var sessions = 0
    /** Taille de la dernière image de visée : repère des coordonnées de mise au point. */
    @Volatile var lastFrameSize: Pair<Int, Int>? = null
        private set
    /** Repère du boîtier lu dans le dernier en-tête de visée (image entière, zone affichée) : celui de ChangeAfArea. */
    @Volatile var lastSpace: LvSpace? = null
        private set
    @Volatile private var lastHeader: ByteArray? = null
    @Volatile private var lastFocus: String? = null
    /** Étapes du dernier empilement de mises au point (diagnostic). */
    @Volatile internal var stackLog: List<String> = emptyList()

    /**
     * Priorité des commandes automatique (bloc 12.1) : le boîtier garde ses molettes ; l'appli prend la priorité quand
     * elle impose un réglage (écriture, série) et la rend [controlLingerMs] après le dernier, hors série. Faux : le
     * téléphone la garde tant qu'il est connecté. À régler avant la connexion.
     */
    @Volatile var autoControl: Boolean = true
    /** Délai avant de rendre la priorité au boîtier après le dernier réglage imposé (ms). */
    @Volatile var controlLingerMs: Long = CONTROL_LINGER_MS
    /** Réglages modifiables quand le téléphone a la priorité (relevés à la connexion) : montrés modifiables quand le boîtier l'a. */
    @Volatile private var hostWritable: Set<Int> = emptySet()
    private val controlLock = kotlinx.coroutines.sync.Mutex()
    @Volatile private var controlGen = 0L
    private val _control = MutableStateFlow<Boolean?>(null)
    /** Priorité obtenue du boîtier : vrai = téléphone, faux = boîtier, null = pas de bascule possible (opération absente ou refusée). */
    val control: StateFlow<Boolean?> = _control.asStateFlow()

    /** Rapport technique du boîtier (à partager depuis le diagnostic) : opérations, priorité, réglages figés, repère de visée. */
    fun report(): String = buildString {
        fun hex(v: Int) = "%04X".format(v)
        appendLine("--- Boîtier ---")
        val st = _state.value
        appendLine("État : " + when (st) {
            ControllerState.Idle -> "inactif"; ControllerState.Connecting -> "connexion"; is ControllerState.Connected -> "connecté"
            is ControllerState.Reconnecting -> "reconnexion"; is ControllerState.Failed -> "échec"
        })
        if (st is ControllerState.Connected) {
            val i = st.info
            appendLine("${i.manufacturer} ${i.model} ${i.deviceVersion} (ext ${i.vendorExtensionId}/${i.vendorExtensionVersion})")
            appendLine("Opérations : " + i.operationsSupported.sorted().joinToString(" ") { hex(it) })
        }
        appendLine("Priorité : ${if (autoControl) "automatique" else "téléphone"}, actuelle ${_control.value ?: "aucune"}")
        val p = _properties.value
        (st as? ControllerState.Connected)?.let { c ->
            appendLine("Réglages annoncés : " + c.info.devicePropertiesSupported.sorted().joinToString(" ") { hex(it) })
        }
        appendLine("Codes annoncés (toutes sources) : " + announced.sorted().joinToString(" ") { "%X".format(it) })
        if (vendorRaw.isNotEmpty()) appendLine("GetVendorCodes : $vendorRaw")
        appendLine("Réglages refusés : " + refused.toSortedMap().entries.joinToString(" ") { (c, r) -> "%X=%s".format(c, r) })
        appendLine("Réglages lus : " + p.keys.sorted().joinToString(" ") { "%X".format(it) })
        p.toSortedMap().forEach { (c, d) ->
            val vals = when (val f = d.form) {
                is dev.zremote.ptp.PropForm.Enumeration -> f.values.take(40).joinToString(",") { v -> (v as? PtpValue.Num)?.value?.toString() ?: "…" }
                is dev.zremote.ptp.PropForm.Range -> "${f.min}..${f.max}/${f.step}"
                else -> "-"
            }
            appendLine("  %X t%X %s = %s [%s]".format(c, d.dataType, if (d.writable) "rw" else "ro", (d.current as? PtpValue.Num)?.value ?: "…", vals))
        }
        appendLine("Réglages : ${p.size}, en lecture seule : " + p.values.filter { !it.writable }.map { hex(it.code) }.sorted().joinToString(" "))
        appendLine("Visée : JPEG ${lastFrameSize?.let { "${it.first}x${it.second}" } ?: "-"}, repère ${lastSpace ?: "-"}")
        lastHeader?.let { h -> appendLine("En-tête (${h.size} o) : " + h.take(96).joinToString("") { "%02X".format(it) }) }
        appendLine("Dernier toucher : ${lastFocus ?: "-"}")
        stackLog.takeIf { it.isNotEmpty() }?.let { l -> appendLine("Empilement : " + synchronized(l) { l.joinToString(" | ") }) }
        lastSpace?.let { appendLine("Cadre AF : " + (lastHeader?.let(AfFrame::parse) ?: "-")) }
    }

    /** Connexion : priorité prise pour lire les réglages tels que le téléphone peut les changer ; null si le boîtier refuse. */
    private suspend fun applyControl(cam: NikonCamera) {
        hostWritable = emptySet()
        _control.value = if (runCatching { cam.changeCameraMode(true) }.getOrDefault(false)) true else null
    }

    /** Après la lecture des réglages à la connexion : en automatique, la priorité revient aussitôt au boîtier. */
    private suspend fun settleControl(cam: NikonCamera) {
        if (!autoControl || _control.value != true) return
        hostWritable = _properties.value.filterValues { it.writable }.keys
        if (runCatching { cam.changeCameraMode(false) }.getOrDefault(false)) _control.value = false
    }

    /** Un réglage va être imposé : la priorité passe au téléphone (si le boîtier l'avait). */
    private suspend fun takeControl(cam: NikonCamera) = controlLock.withLock {
        controlGen++
        if (_control.value == false && runCatching { cam.changeCameraMode(true) }.getOrDefault(false)) _control.value = true
    }

    /** Priorité rendue au boîtier [controlLingerMs] après le dernier réglage imposé, sauf série en cours ou réglage plus récent. */
    private fun scheduleRelease() {
        if (!autoControl || seriesActive || _control.value != true) return
        val gen = controlGen
        scope.launch {
            delay(controlLingerMs)
            controlLock.withLock {
                val cam = camera ?: return@withLock
                if (gen == controlGen && !seriesActive && _control.value == true &&
                    runCatching { cam.changeCameraMode(false) }.getOrDefault(false)) _control.value = false
            }
        }
    }

    /** Réglage tel que montré : modifiable s'il l'est quand le téléphone a la priorité (elle sera prise à l'écriture). */
    private fun shown(d: DevicePropDesc): DevicePropDesc =
        if (!d.writable && autoControl && d.code in hostWritable) d.copy(writable = true) else d

    /** Code de la vitesse d'obturation : propriété Nikon si disponible, sinon standard. */
    val shutterCode: Int? get() = SHUTTER_CODES.firstOrNull { it in _properties.value }

    fun connect() {
        if (loop?.isActive == true) return
        loop = scope.launch { connectionLoop() }
    }

    /** Ferme proprement la session puis arrête toute reconnexion. */
    suspend fun disconnect() {
        val cam = camera
        withContext(NonCancellable) {
            withTimeoutOrNull(2_000) {
                // Le boîtier reprend la main avant la fermeture de session
                if (_control.value == true) runCatching { cam?.changeCameraMode(false) }
                runCatching { cam?.client?.transaction(dev.zremote.ptp.Op.CLOSE_SESSION) }
            }
            _control.value = null
            loop?.cancelAndJoin()
            loop = null
            cam?.client?.close()
            camera = null
            _properties.value = emptyMap()
            _state.value = ControllerState.Idle
        }
    }

    private suspend fun connectionLoop() {
        var everConnected = false
        var attempt = 0
        var cause: Throwable? = null
        while (true) {
            _state.value = if (everConnected) ControllerState.Reconnecting(attempt, policy.maxAttempts, cause, attempt > policy.maxAttempts)
                else ControllerState.Connecting
            var client: PtpTransport? = null
            try {
                client = openClient()
                val cam = NikonCamera(client)
                val info = cam.open()
                applyControl(cam)
                loadProperties(cam)
                settleControl(cam)
                camera = cam
                everConnected = true
                attempt = 0
                // Nouvelle session : les numéros de fichiers peuvent avoir changé (carte remplacée, formatée, vues
                // effacées sur le boîtier) ; ce qui était lu de la précédente ne vaut plus
                infoCache.clear(); metaCache.clear(); listings.clear()
                cause = supervise(cam) { _state.value = ControllerState.Connected(info, ++sessions) }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                cause = t
            } finally {
                camera = null
                _recording.value = null
                client?.close()
            }
            if (!everConnected) {
                _state.value = ControllerState.Failed(cause ?: PtpIpException(Tr.t("err.connect")))
                return
            }
            attempt++
            if (attempt > policy.maxAttempts) {
                val wait = policy.standbyDelayMs
                if (wait == null) {
                    _state.value = ControllerState.Failed(cause ?: PtpIpException(Tr.t("err.link_lost")))
                    return
                }
                _state.value = ControllerState.Reconnecting(attempt, policy.maxAttempts, cause, standby = true)
                delay(wait)
                continue
            }
            _state.value = ControllerState.Reconnecting(attempt, policy.maxAttempts, cause)
            delay(policy.delayFor(attempt))
        }
    }

    /**
     * Surveille la liaison ; rend la cause de la perte. L'abonnement aux événements est pris
     * avant d'annoncer la connexion ([onReady]) : aucun changement fait sur le boîtier ne se perd.
     */
    private suspend fun supervise(cam: NikonCamera, onReady: () -> Unit): Throwable = coroutineScope {
        val jobs = listOf(
            launch(start = CoroutineStart.UNDISPATCHED) { cam.client.events.collect { handleEvent(cam, it.code, it.params.firstOrNull()) } },
            launch { watch(cam) },
        )
        onReady()
        val end = cam.client.state.first { it !is ConnectionState.Connected }
        jobs.forEach { it.cancel() }
        (end as? ConnectionState.Failed)?.cause ?: PtpIpException(Tr.t("err.closed"))
    }

    private suspend fun watch(cam: NikonCamera) {
        val polling = cam.supports(NikonOp.GET_EVENT)
        while (true) {
            delay(if (polling) eventPollMs else heartbeatMs)
            try {
                when {
                    polling -> cam.pollEvents().forEach { handleEvent(cam, it.code, it.param) }
                    Prop.BATTERY_LEVEL in _properties.value -> refresh(cam, Prop.BATTERY_LEVEL)
                    cam.supports(NikonOp.DEVICE_READY) -> cam.client.transaction(NikonOp.DEVICE_READY)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                // Une erreur de transport fait passer le client en échec : supervise() la traite.
            }
        }
    }

    private suspend fun handleEvent(cam: NikonCamera, code: Int, param: Int?) {
        when (code) {
            Evt.DEVICE_PROP_CHANGED -> if (param != null && param in propertyCodes) runCatching { refresh(cam, param) }
            Evt.OBJECT_ADDED -> if (param != null) { infoCache.remove(param); metaCache.remove(param); _notices.tryEmit(CameraNotice.ObjectAdded(param)) }
            Evt.OBJECT_REMOVED -> if (param != null) { infoCache.remove(param); _notices.tryEmit(CameraNotice.ObjectRemoved(param)) }
        }
    }

    /** Réglages annoncés par le boîtier (DeviceInfo, GetVendorPropCodes, GetVendorCodes) : pour le rapport. */
    @Volatile private var announced: Set<Int> = emptySet()
    /** Réglages connus refusés par le boîtier, avec la raison ; réponse brute de GetVendorCodes (rapport). */
    @Volatile private var refused: Map<Int, String> = emptyMap()
    @Volatile private var vendorRaw: String = ""

    private fun failure(e: Throwable) = (e as? PtpResponseException)?.let { "%04X".format(it.code) } ?: e.javaClass.simpleName

    /**
     * Lit chaque réglage connu de l'application. Les codes annoncés par le boîtier ne servent qu'au rapport : le Z6 III
     * n'annonce pas tous ses réglages Nikon (pas de GetVendorPropCodes), chacun est donc essayé directement ; un code
     * inconnu du boîtier est refusé aussitôt (DevicePropNotSupported) et simplement écarté.
     */
    private suspend fun loadProperties(cam: NikonCamera) {
        announced = cam.deviceInfo.devicePropertiesSupported.toSet() +
            (if (cam.supports(NikonOp.GET_VENDOR_PROP_CODES)) runCatching { cam.vendorPropCodes() }.getOrDefault(emptyList()) else emptyList()) +
            (if (cam.supports(NikonOp.GET_VENDOR_CODES)) runCatching { cam.vendorCodes() }.getOrDefault(emptyList()) else emptyList())
        val refused = mutableMapOf<Int, String>()
        val loaded = propertyCodes.distinct()
            .mapNotNull { code -> runCatching { shown(cam.propDesc(code)) }.onFailure { refused[code] = failure(it) }.getOrNull()?.let { code to (it to propClock.incrementAndGet()) } }
            .toMap()
        // Un réglage relu après (écriture, événement) garde sa valeur plus récente
        synchronized(propGen) {
            val fresh = loaded.mapValues { (c, v) -> if (v.second > (propGen[c] ?: 0L)) { propGen[c] = v.second; v.first } else null }
            _properties.update { cur -> fresh.mapValues { (c, d) -> d ?: cur[c] ?: loaded.getValue(c).first } }
        }
        this.refused = refused
        if (cam.supports(NikonOp.GET_VENDOR_CODES) && vendorRaw.isEmpty()) {
            val parts = mutableListOf<String>()
            for (p in 0..1) {
                val r = try { cam.vendorCodesRaw(p) } catch (e: CancellationException) { throw e } catch (e: Throwable) { e }
                parts += "($p) " + if (r is ByteArray) "${r.size} o " + r.take(48).joinToString("") { "%02X".format(it) } else failure(r as Throwable)
            }
            vendorRaw = parts.joinToString(" ; ")
        }
    }

    /**
     * Relectures concurrentes d'un même réglage (écriture, événement DevicePropChanged, rechargement complet) : chacune
     * est datée à sa réponse (les échanges avec le boîtier se font un par un) ; une réponse plus ancienne qui serait
     * publiée après une plus récente ne ramène pas une valeur périmée.
     */
    private val propClock = java.util.concurrent.atomic.AtomicLong()
    private val propGen = HashMap<Int, Long>()

    private suspend fun refresh(cam: NikonCamera, code: Int) {
        val d = shown(cam.propDesc(code))
        val g = propClock.incrementAndGet()
        synchronized(propGen) {
            if (g > (propGen[code] ?: 0L)) { propGen[code] = g; _properties.update { it + (code to d) } }
        }
    }

    private fun cam(): NikonCamera {
        val c = camera
        if (c == null || _state.value !is ControllerState.Connected) throw NotConnectedException()
        return c
    }

    /** Journal des réglages changés pendant une série (bloc 0.7) ; null : rien n'est noté. */
    @Volatile var journal: SettingsJournal? = null
    @Volatile private var seriesActive = false

    /** Début d'une série : chaque réglage changé ensuite est noté au journal, pour être rétabli à la fin. */
    fun beginSeries() { seriesActive = true }

    private val testDepth = java.util.concurrent.atomic.AtomicInteger()
    @Volatile private var testQuietUntil = 0L

    /**
     * Vues de test en cours (essai du boîtier, mesure de l'enchaînement), et 3 s après : les nouvelles vues ne sont ni
     * transférées, ni développées au look, ni montrées ; celui qui les prend les efface de la carte ensuite.
     */
    val testShooting: Boolean get() = testDepth.get() > 0 || System.currentTimeMillis() < testQuietUntil

    /** Exécute [block] en vues de test ([testShooting]). */
    suspend fun <T> testShots(block: suspend () -> T): T {
        testDepth.incrementAndGet()
        try {
            return block()
        } finally {
            testQuietUntil = System.currentTimeMillis() + TEST_QUIET_MS
            testDepth.decrementAndGet()
        }
    }

    /** Fin d'une série : les réglages notés sont rétablis ([restoreJournal]) ; rend leurs libellés. */
    suspend fun endSeries(): List<String> { seriesActive = false; return restoreJournal().also { scheduleRelease() } }

    /**
     * Rétablit les réglages du journal, du dernier changé au premier (le mode en dernier : il recharge tout). Ce qui
     * échoue (liaison perdue, refus) reste au journal pour la connexion suivante. Rend les libellés rétablis.
     */
    suspend fun restoreJournal(): List<String> {
        val j = journal ?: return emptyList()
        val st = _state.value as? ControllerState.Connected ?: return emptyList()
        if (j.isEmpty || !j.belongsTo(st.info.serialNumber)) return emptyList()
        val done = ArrayList<String>()
        for (e in j.entries().asReversed()) {
            val d = _properties.value[e.code] ?: continue        // réglage pas (encore) lu : gardé
            if (d.current == e.original) { j.forget(e.code); continue }
            try {
                setProperty(e.code, e.original)
                j.forget(e.code)
                done += PropFormat.label(e.code)
            } catch (c: CancellationException) {
                throw c
            } catch (_: Throwable) { /* gardé pour un nouvel essai */ }
        }
        return done
    }

    /** Écrit un réglage et renvoie la valeur réellement appliquée. Un changement de mode recharge tout. */
    suspend fun setProperty(code: Int, value: PtpValue): PtpValue {
        val cam = cam()
        val d = _properties.value[code] ?: cam.propDesc(code)
        if (seriesActive && d.current != value) journal?.record((_state.value as? ControllerState.Connected)?.info?.serialNumber.orEmpty(), code, d.current)
        takeControl(cam)
        try {
            val applied = cam.setProp(code, d.dataType, value)
            if (code == Prop.EXPOSURE_PROGRAM_MODE) loadProperties(cam) else refresh(cam, code)
            return applied
        } finally {
            scheduleRelease()
        }
    }

    /** Avance d'un ou plusieurs crans ; null si en butée, en lecture seule ou non pas-à-pas. */
    suspend fun step(code: Int, delta: Int): PtpValue? {
        val d = _properties.value[code] ?: return null
        if (!d.writable) return null
        val v = d.stepped(delta) ?: return null
        return setProperty(code, v)
    }

    /** Déclenche une vue ; l'attente de fin suit la vitesse ([expectedExposureS]) : une pose de 20 s n'échoue plus à 10 s. */
    suspend fun capture(autofocus: Boolean = true): CaptureTiming =
        cam().capture(autofocus, waitMs = captureWaitMs(expectedExposureS())).also { _notices.tryEmit(CameraNotice.CaptureDone(it)) }

    /**
     * Durée de pose attendue (s) : la vitesse réglée. Hors M et S, le boîtier choisit et peut aller jusqu'à 30 s, d'où
     * au moins 30 s. null : pose B ou vitesse inconnue.
     */
    fun expectedExposureS(): Double? {
        val set = shutterCode?.let { c -> _properties.value[c]?.current?.let { PropFormat.physical(c, it) } }
        val chosenByCamera = program()?.let { it != 1L && it != 4L } ?: false
        return if (chosenByCamera) maxOf(set ?: 0.0, 30.0) else set
    }

    /**
     * Mise au point sur un point de l'image (coordonnées normalisées 0..1).
     * Repère : dimensions de la dernière image de visée (hypothèse H9, à valider sur boîtier).
     */
    suspend fun focusAt(nx: Float, ny: Float): Boolean {
        val cam = cam()
        // Repère du boîtier (en-tête de visée) ; à défaut, celui du JPEG de visée
        val space = lastSpace ?: (lastFrameSize ?: (640 to 480)).let { (w, h) -> LvSpace(w, h, w, h, w / 2, h / 2) }
        if (cam.supports(NikonOp.CHANGE_AF_AREA)) {
            val (x, y) = space.toCamera(nx, ny)
            // Un refus (zone AF automatique, boîtier occupé) n'empêche pas l'autofocus
            // Visée coupée (après une vue, par exemple) : relancée, puis nouvel essai
            val r = runCatching {
                try { cam.changeAfArea(x, y) } catch (e: PtpResponseException) {
                    if (e.code != dev.zremote.ptp.NikonResp.NOT_LIVE_VIEW) throw e
                    cam.startLiveView(); cam.changeAfArea(x, y)
                }
            }
                .fold({ "OK" }, { e -> (e as? PtpResponseException)?.let { "0x%04X".format(it.code) } ?: e.javaClass.simpleName })
            lastFocus = "(%.3f, %.3f) -> (%d, %d) %s : %s".format(java.util.Locale.ROOT, nx, ny, x, y, space, r)
        }
        // En MF, le toucher ne fait que placer le collimateur (loupe, peaking) : pas d'autofocus
        if (Focus.snapshot(_properties.value).servo == AfServo.MANUAL) return true
        return if (cam.supports(NikonOp.AF_DRIVE)) cam.autofocus() else false
    }

    /** Réglages de mise au point : valeur refusée si le boîtier ne la propose pas. */
    suspend fun setServo(servo: AfServo) {
        val code = Focus.servoCode(_properties.value) ?: error(Tr.t("err.prop_unavailable", Tr.t("label.af_servo")))
        val d = _properties.value.getValue(code)
        setProperty(code, Focus.servoValue(code, servo, d) ?: error(Tr.t("err.af_value", Focus.servoLabel(servo))))
    }

    suspend fun setAfArea(area: AfArea) {
        val code = Focus.areaCode(_properties.value) ?: error(Tr.t("err.prop_unavailable", Tr.t("label.af_area")))
        setProperty(code, Focus.areaValue(area, _properties.value.getValue(code)) ?: error(Tr.t("err.af_value", Focus.areaLabel(area))))
    }

    suspend fun setSubject(subject: AfSubject) {
        val d = _properties.value[NikonProp.AF_SUBJECT_DETECTION] ?: error(Tr.t("err.prop_unavailable", Tr.t("label.af_subject")))
        setProperty(NikonProp.AF_SUBJECT_DETECTION, Focus.subjectValue(subject, d) ?: error(Tr.t("err.af_value", Focus.subjectLabel(subject))))
    }

    /** Mise au point immédiate sur le collimateur actuel (AF-ON) ; false si le boîtier n'a pas trouvé le point. */
    suspend fun autofocus(): Boolean {
        val cam = cam()
        return if (cam.supports(NikonOp.AF_DRIVE)) cam.autofocus() else false
    }

    /**
     * Mise au point manuelle motorisée : [steps] pas vers l'infini (positif) ou le proche (négatif).
     * Démarre la visée si le boîtier l'exige. false en butée.
     */
    suspend fun manualFocus(steps: Int): Boolean {
        if (steps == 0) return true
        val cam = cam()
        val dir = if (steps > 0) 2 else 1
        return try {
            cam.mfDrive(dir, kotlin.math.abs(steps))
        } catch (e: PtpResponseException) {
            if (e.code != dev.zremote.ptp.NikonResp.NOT_LIVE_VIEW) throw e
            cam.startLiveView()
            cam.mfDrive(dir, kotlin.math.abs(steps))
        }
    }

    /** Crans du zoom de visée que le boîtier accepte ([Loupe.LEVELS]) ; vide s'il n'en a pas ou ne le laisse pas changer. */
    fun loupeLevels(): List<Long> {
        val d = _properties.value[NikonProp.LV_ZOOM_RATIO]?.takeIf { it.writable } ?: return emptyList()
        val s = CameraSettings.ALL.firstOrNull { it.code == NikonProp.LV_ZOOM_RATIO } ?: return emptyList()
        return CameraSettings.options(s, d).mapNotNull { (it as? PtpValue.Num)?.value }.filter { it in Loupe.LEVELS }
    }

    /** Zoom de visée du boîtier (loupe de mise au point) ; false s'il n'en a pas ou le refuse. */
    suspend fun setLoupe(level: Long): Boolean {
        if (level != 0L && level !in loupeLevels()) return false
        if (_properties.value[NikonProp.LV_ZOOM_RATIO]?.writable != true) return false
        return try {
            setProperty(NikonProp.LV_ZOOM_RATIO, PtpValue.Num(level)); true
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            false
        }
    }

    /**
     * Point AF placé en coordonnées du boîtier, sans autofocus (loupe : la zone agrandie suit le point, hypothèse H29).
     * false si le boîtier ne le permet pas.
     */
    suspend fun moveAfPoint(x: Int, y: Int): Boolean {
        val cam = cam()
        if (!cam.supports(NikonOp.CHANGE_AF_AREA)) return false
        return try {
            try { cam.changeAfArea(x, y) } catch (e: PtpResponseException) {
                if (e.code != dev.zremote.ptp.NikonResp.NOT_LIVE_VIEW) throw e
                cam.startLiveView(); cam.changeAfArea(x, y)
            }
            true
        } catch (e: PtpResponseException) {
            false
        }
    }

    /** Une image de visée, prise à part du flux (mesure de netteté du point sur l'infini) ; démarre la visée si besoin. */
    suspend fun liveViewSnapshot(): LiveViewFrame {
        val cam = cam()
        return try {
            cam.liveViewFrame()
        } catch (e: PtpResponseException) {
            if (e.code != dev.zremote.ptp.NikonResp.NOT_LIVE_VIEW) throw e
            cam.startLiveView()
            delay(300)
            cam.liveViewFrame()
        }
    }

    /** Supprime des fichiers de la carte ; chaque refus est motivé (fichier protégé, carte verrouillée…). */
    suspend fun deleteObjects(handles: List<Int>): DeleteReport {
        val cam = cam()
        if (!cam.supports(dev.zremote.ptp.Op.DELETE_OBJECT)) throw UnsupportedOperationException(Tr.t("err.delete_unsupported"))
        val deleted = mutableListOf<Int>()
        val failed = linkedMapOf<Int, String>()
        for (h in handles) {
            try {
                cam.deleteObject(h)
                deleted += h
                infoCache.remove(h)
            } catch (e: PtpResponseException) {
                failed[h] = when (e.code) {
                    Resp.OBJECT_WRITE_PROTECTED -> Tr.t("delete.protected")
                    Resp.STORE_READ_ONLY -> Tr.t("delete.read_only")
                    Resp.ACCESS_DENIED -> Tr.t("delete.denied")
                    Resp.INVALID_OBJECT_HANDLE -> Tr.t("delete.gone")
                    else -> PtpNames.resp(e.code)
                }
            }
        }
        return DeleteReport(deleted, failed)
    }

    /** Applique une scène du mode Simple ; chaque étape impossible est expliquée dans le rapport. */
    suspend fun applyScene(scene: Scene): SceneReport {
        cam()
        val forMode = scene.forMode
        val preferred = scene.preferredMode
        if (forMode == null || preferred == null) return SceneReport(scene, scene.steps.map { applyStep(it) })
        // Bloc 10.1 : le mode voulu d'abord ; refusé (sélecteur du boîtier), la scène suit le mode en place
        val modeOutcome = applyStep(Scenes.modeStep(preferred))
        val now = (_properties.value[Prop.EXPOSURE_PROGRAM_MODE]?.current as? PtpValue.Num)?.value
        val adapted = now?.takeIf { it != preferred }
        val rest = forMode(now ?: preferred).map { applyStep(it) }
        return SceneReport(scene, (if (adapted != null) emptyList() else listOf(modeOutcome)) + rest, adapted)
    }

    /** Une étape de scène : première propriété qui propose une valeur voulue, réglée si besoin. */
    private suspend fun applyStep(step: SceneStep): StepOutcome = run {
            // Plusieurs codes possibles (zone AF : 0x501C ou 0xD05D) : le premier qui propose une valeur voulue
            val present = step.codes.filter { it in _properties.value }
            if (present.isEmpty()) return@run StepOutcome.Skipped(step.codes.firstOrNull(), Tr.t("skip.unavailable"))
            val code = present.firstOrNull { step.pick(_properties.value.getValue(it)) != null } ?: present.first()
            val d = _properties.value.getValue(code)
            val target = step.pick(d) ?: return@run StepOutcome.Skipped(code, Tr.t("skip.no_value"))
            when {
                target == d.current -> StepOutcome.Applied(code, PropFormat.format(code, target))
                !d.writable -> StepOutcome.Skipped(code, Tr.t("skip.on_camera"))
                else -> try {
                    StepOutcome.Applied(code, PropFormat.format(code, setProperty(code, target)))
                } catch (e: PtpResponseException) {
                    StepOutcome.Skipped(code, Tr.t("skip.refused", PtpNames.resp(e.code)))
                }
            }
    }

    /**
     * Pose longue en pose B (au-delà de 30 s). La vitesse d'origine est restaurée ensuite.
     * Sur les boîtiers Nikon, Bulb n'est proposé qu'en mode M. [onOpen] : appelé dès l'obturateur ouvert.
     */
    suspend fun longExposure(durationMs: Long, stop: kotlinx.coroutines.Deferred<Unit>? = null, onClosed: (Long) -> Unit = {}, onOpen: () -> Unit = {}): Long {
        val cam = cam()
        val code = shutterCode ?: error(Tr.t("err.no_shutter"))
        val d = _properties.value.getValue(code)
        val bulb = PtpValue.Num(PropFormat.BULB)
        require(bulb in d.allowedValues().orEmpty()) { Tr.t("err.bulb_needs_m") }
        val original = d.current
        if (original != bulb) setProperty(code, bulb)
        try {
            val t0 = System.nanoTime()
            val open = cam.bulb(durationMs, stop, onClosed, onOpen)
            val ms = (System.nanoTime() - t0) / 1_000_000
            _notices.tryEmit(CameraNotice.CaptureDone(CaptureTiming(ms, ms)))
            return open
        } finally {
            if (original != bulb) withContext(NonCancellable) { runCatching { setProperty(code, original) } }
        }
    }

    /**
     * Pose longue (bloc 4) : boîtier en M (sinon [ManualModeRequired]), vue par vue, ISO auto coupé, sans autofocus
     * (fait avant, mise au point verrouillée). Jusqu'à 30 s, vitesse fixe du boîtier quand il a exactement cette durée
     * (plus précise que la pose B) ; sinon pose B, que [stop] referme avant le terme (photo gardée). [onOpen] : avec vrai
     * en pose B ; [onClosed] : obturateur refermé (durée réelle, ms), en pose B. Tout est rétabli ensuite. Rend la durée
     * réelle (ms).
     */
    suspend fun timedExposure(seconds: Int, stop: kotlinx.coroutines.Deferred<Unit>? = null, onClosed: (Long) -> Unit = {}, onOpen: (bulb: Boolean) -> Unit = {}): Long {
        val cam = cam()
        val before = ensureManual()
        try {
            val modes = forceSettings(listOf(Prop.STILL_CAPTURE_MODE to PtpValue.Num(1), NikonProp.ISO_AUTO to PtpValue.Num(0)))
            try {
                val ms = seconds * 1000L
                val fixed = if (seconds <= 30) lightPaintShutter(ms)?.takeIf { kotlin.math.abs(kotlin.math.ln(it.second / seconds)) < 0.1 } else null
                if (fixed == null) return longExposure(ms, stop, onClosed) { onOpen(true) }
                val set = forceSettings(listOf((shutterCode ?: error(Tr.t("err.no_shutter"))) to fixed.first))
                try {
                    cam.capture(autofocus = false, onOpen = { onOpen(false) }, waitMs = (fixed.second * 2_000).toLong() + 30_000)
                        .also { _notices.tryEmit(CameraNotice.CaptureDone(it)) }
                    return (fixed.second * 1000).toLong()
                } finally {
                    withContext(NonCancellable) { restoreSettings(set) }
                }
            } finally {
                withContext(NonCancellable) { restoreSettings(modes) }
            }
        } finally {
            before?.let { withContext(NonCancellable) { runCatching { setProperty(Prop.EXPOSURE_PROGRAM_MODE, it) } } }
        }
    }

    /** Le boîtier n'est pas en M et refuse d'y passer à distance (sélecteur de mode). */
    fun manualNeedsDial(): Boolean {
        val d = _properties.value[Prop.EXPOSURE_PROGRAM_MODE] ?: return false
        return program() != 1L && (!d.writable || d.allowedValues()?.contains(PtpValue.Num(1)) == false)
    }

    /**
     * Réglages imposés le temps d'une prise (pinceau lumineux : mode M, vue par vue, ISO auto coupé), dans l'ordre
     * donné : chacun n'est changé que si le boîtier l'accepte. Renvoie les valeurs d'origine, pour [restoreSettings].
     */
    suspend fun forceSettings(wanted: List<Pair<Int, PtpValue>>): List<Pair<Int, PtpValue>> {
        val before = ArrayList<Pair<Int, PtpValue>>()
        for ((code, v) in wanted) {
            val d = _properties.value[code] ?: continue
            if (d.current == v || v !in d.allowedValues().orEmpty()) continue
            runCatching { setProperty(code, v) }.onSuccess { before += code to d.current }
        }
        return before
    }

    /** Rétablit les valeurs rendues par [forceSettings], dans l'ordre inverse. */
    suspend fun restoreSettings(before: List<Pair<Int, PtpValue>>) {
        for ((code, v) in before.asReversed()) runCatching { setProperty(code, v) }
    }

    /** Le boîtier enregistre en RAW seul (pas de JPEG à fusionner). */
    fun rawOnly(): Boolean = (_properties.value[Prop.COMPRESSION_SETTING]?.current as? PtpValue.Num)?.value == RAW_ONLY

    /**
     * Bloc 5.4 : boîtier en RAW seul, RAW + JPEG fin le temps de [block] (la fusion part des JPEG, les NEF restent sur
     * la carte), rétabli ensuite. Sans effet si le boîtier enregistre déjà un JPEG ou refuse.
     */
    suspend fun <T> withMergeJpeg(block: suspend () -> T): T {
        val set = if (rawOnly()) forceSettings(listOf(Prop.COMPRESSION_SETTING to PtpValue.Num(RAW_JPEG_FINE))) else emptyList()
        try {
            return block()
        } finally {
            withContext(NonCancellable) { restoreSettings(set) }
        }
    }

    /**
     * Pose du pinceau lumineux, couvrant au moins [durationMs] : boîtier en **M** (sinon [ManualModeRequired]), vue par
     * vue, ISO auto coupé, sensibilité [iso] et ouverture [fNumber] (au plus proche permis ; null : inchangée), sans
     * autofocus (dans le noir, il refuserait de déclencher). Jusqu'à 30 s : vitesse fixe, la plus courte qui couvre la
     * durée (plus sûr que la pose B) ; au-delà, ou si [stoppable] (pose interruptible), pose B. [onOpen] dès l'obturateur
     * ouvert, avec vrai si la pose peut être interrompue. Tout est rétabli ensuite.
     * Renvoie la durée d'exposition (ms).
     */
    suspend fun lightPaintExposure(durationMs: Long, iso: Int?, fNumber: Double?, stoppable: Boolean = false, onOpen: (stoppable: Boolean) -> Unit = {}): Long {
        val cam = cam()
        val before = ensureManual()
        try {
            val modes = forceSettings(listOf(Prop.STILL_CAPTURE_MODE to PtpValue.Num(1), NikonProp.ISO_AUTO to PtpValue.Num(0)))
            try {
                val code = shutterCode ?: error(Tr.t("err.no_shutter"))
                // Suivi de la lumière : pose B si possible, que l'on peut interrompre (annuler la coroutine) dès l'écart
                val timed = if (stoppable && bulbAvailable()) null else lightPaintShutter(durationMs)
                val wanted = buildList {
                    iso?.let { i -> _properties.value[Prop.EXPOSURE_INDEX]?.takeIf { it.writable }?.nearest(i.toDouble())?.let { add(Prop.EXPOSURE_INDEX to it) } }
                    fNumber?.let { f -> _properties.value[Prop.F_NUMBER]?.takeIf { it.writable }?.nearest(f)?.let { add(Prop.F_NUMBER to it) } }
                    timed?.let { add(code to it.first) }
                }
                val set = forceSettings(wanted)
                try {
                    if (timed == null) { longExposure(durationMs) { onOpen(true) }; return durationMs }
                    val ms = (timed.second * 1000).toLong()
                    cam.capture(autofocus = false, onOpen = { onOpen(false) }, waitMs = ms * 2 + 30_000).also { _notices.tryEmit(CameraNotice.CaptureDone(it)) }
                    return ms
                } finally {
                    withContext(NonCancellable) { restoreSettings(set) }
                }
            } finally {
                withContext(NonCancellable) { restoreSettings(modes) }
            }
        } finally {
            before?.let { withContext(NonCancellable) { runCatching { setProperty(Prop.EXPOSURE_PROGRAM_MODE, it) } } }
        }
    }

    /**
     * Pinceau lumineux en poses enchaînées : comme [lightPaintExposure] (M, vue par vue, ISO fixe, ouverture choisie,
     * sans AF), mais des vues de [frameS] s (la vitesse permise la plus proche) prises l'une après l'autre tant que
     * [more] le permet (rang de la vue suivante ; il peut attendre) : le téléphone peut montrer chaque vue dès qu'elle
     * est enregistrée, au lieu d'attendre la fin d'une pose unique. [onOpen] : rang de la vue et durée réelle de sa pose
     * (s), à l'ouverture. Rend le nombre de vues.
     */
    suspend fun lightPaintFrames(frameS: Double, iso: Int?, fNumber: Double?, onOpen: (index: Int, seconds: Double) -> Unit, more: suspend (next: Int) -> Boolean): Int {
        val cam = cam()
        val before = ensureManual()
        try {
            val modes = forceSettings(listOf(Prop.STILL_CAPTURE_MODE to PtpValue.Num(1), NikonProp.ISO_AUTO to PtpValue.Num(0)))
            try {
                val code = shutterCode ?: error(Tr.t("err.no_shutter"))
                val shutter = framesShutter(frameS) ?: error(Tr.t("err.no_shutter"))
                val wanted = buildList {
                    iso?.let { i -> _properties.value[Prop.EXPOSURE_INDEX]?.takeIf { it.writable }?.nearest(i.toDouble())?.let { add(Prop.EXPOSURE_INDEX to it) } }
                    fNumber?.let { f -> _properties.value[Prop.F_NUMBER]?.takeIf { it.writable }?.nearest(f)?.let { add(Prop.F_NUMBER to it) } }
                    add(code to shutter.first)
                }
                val set = forceSettings(wanted)
                try {
                    var n = 0
                    while (more(n)) {
                        val i = n
                        cam.capture(autofocus = false, onOpen = { onOpen(i, shutter.second) }, waitMs = (shutter.second * 2_000).toLong() + 15_000)
                            .also { _notices.tryEmit(CameraNotice.CaptureDone(it)) }
                        n++
                    }
                    return n
                } finally {
                    withContext(NonCancellable) { restoreSettings(set) }
                }
            } finally {
                withContext(NonCancellable) { restoreSettings(modes) }
            }
        } finally {
            before?.let { withContext(NonCancellable) { runCatching { setProperty(Prop.EXPOSURE_PROGRAM_MODE, it) } } }
        }
    }

    /** Vitesse des poses enchaînées : la permise la plus proche de [seconds] (hors pose B), et sa durée (s). */
    fun framesShutter(seconds: Double): Pair<PtpValue, Double>? {
        val code = shutterCode ?: return null
        return _properties.value[code]?.allowedValues().orEmpty()
            .mapNotNull { v -> PropFormat.physical(code, v)?.let { v to it } }
            .filter { it.second > 0 }
            .minByOrNull { kotlin.math.abs(kotlin.math.ln(it.second / seconds)) }
    }

    private fun program() = (_properties.value[Prop.EXPOSURE_PROGRAM_MODE]?.current as? PtpValue.Num)?.value

    /**
     * Passe le boîtier en mode M (avant tout le reste : un changement de mode recharge les réglages). Le boîtier peut
     * répondre occupé ou n'appliquer le mode qu'un instant après : jusqu'à 3 essais, relus. Renvoie le mode d'origine
     * (null : déjà en M, ou mode inconnu) ; [ManualModeRequired] si le boîtier refuse.
     */
    private suspend fun ensureManual(): PtpValue? {
        val d = _properties.value[Prop.EXPOSURE_PROGRAM_MODE] ?: return null
        if (program() == 1L) return null
        var why: Throwable? = null
        repeat(3) {
            runCatching { setProperty(Prop.EXPOSURE_PROGRAM_MODE, PtpValue.Num(1)) }.onFailure { why = it }
            if (program() == 1L) return d.current
            delay(400)
            runCatching { loadProperties(cam()) }
            if (program() == 1L) return d.current
        }
        throw ManualModeRequired(why?.message)
    }

    /** Vitesse fixe du pinceau lumineux : la plus courte (≤ 30 s) qui couvre [durationMs], et sa durée (s) ; null : pose B. */
    fun lightPaintShutter(durationMs: Long): Pair<PtpValue, Double>? {
        val code = shutterCode ?: return null
        val secs = durationMs / 1000.0
        return _properties.value[code]?.allowedValues().orEmpty()
            .mapNotNull { v -> PropFormat.physical(code, v)?.let { v to it } }
            .filter { it.second >= secs - 1e-6 && it.second <= 30.0 + 1e-6 }
            .minByOrNull { it.second }
    }

    /** Le boîtier n'est pas en M et refuse d'y passer à distance (sélecteur de mode). */
    class ManualModeRequired(val reason: String? = null) : IllegalStateException(Tr.t("err.m_refused") + (reason?.let { " ($it)" } ?: ""))

    /** Pose B possible (boîtier en mode M) : sinon [longExposure] échoue. */
    fun bulbAvailable(): Boolean {
        val code = shutterCode ?: return false
        return PtpValue.Num(PropFormat.BULB) in _properties.value[code]?.allowedValues().orEmpty()
    }

    /** Applique la fraction [fraction] (0..1) d'une rampe, interpolée en IL entre ses bornes. */
    suspend fun applyRamp(ramp: ExposureRamp, fraction: Double) {
        val d = _properties.value[ramp.code] ?: return
        val a = PropFormat.physical(ramp.code, ramp.from) ?: return
        val b = PropFormat.physical(ramp.code, ramp.to) ?: return
        val f = fraction.coerceIn(0.0, 1.0)
        val target = if (PropFormat.isLogScale(ramp.code) && a > 0 && b > 0) Math.exp(Math.log(a) + (Math.log(b) - Math.log(a)) * f) else a + (b - a) * f
        val v = d.nearest(target) ?: return
        if (v != d.current) setProperty(ramp.code, v)
    }

    /**
     * Obturateur électronique (bloc 0.13 : zéro usure, zéro vibration) par la prise de vue silencieuse (0xD315,
     * libgphoto2 ; à confirmer par l'essai des capacités). Rend false si le boîtier ne permet pas de le régler à distance.
     */
    suspend fun setElectronicShutter(on: Boolean): Boolean {
        val d = _properties.value[NikonProp.SILENT_PHOTOGRAPHY] ?: return false
        if (!d.writable) return false
        val v = PtpValue.Num(if (on) 1 else 0)
        if (d.current == v) return true
        if (d.allowedValues()?.contains(v) == false) return false
        return try { setProperty(NikonProp.SILENT_PHOTOGRAPHY, v); true } catch (c: CancellationException) { throw c } catch (_: Throwable) { false }
    }

    /**
     * Retardateur du boîtier (bloc 1.1) : cadence « retardateur » au délai [delayS] (voyant avant et bip du boîtier), une
     * vue, puis retour à la cadence d'avant. Pendant une série, délai et nombre de vues du retardateur sont notés au
     * journal (rétablis à la fin). Rend la durée de la prise (ms), ou null si le boîtier n'a pas ce délai ou refuse le
     * réglage : rien n'est pris, le décompte se fait alors sur le téléphone.
     */
    suspend fun captureWithCameraTimer(delayS: Int): Long? {
        val cam = cam()
        fun desc(c: Int) = _properties.value[c]
        suspend fun read(c: Int) = desc(c) ?: try { cam.propDesc(c) } catch (_: PtpResponseException) { null }
        val drive = read(Prop.STILL_CAPTURE_MODE)?.takeIf { it.writable } ?: return null
        // 0xD063 (délai par rang, libgphoto2) ; absent (Z6 III) : 0xD06A, délai en secondes
        val bySeconds = read(CapabilityProbe.SELF_TIMER) == null
        val timerCode = if (bySeconds) CapabilityProbe.SELF_TIMER_DELAY else CapabilityProbe.SELF_TIMER
        val code = (if (bySeconds) SelfTimer.cameraDelaySeconds(delayS) else SelfTimer.cameraDelayCode(delayS)) ?: return null
        val timer = read(timerCode)?.takeIf { it.writable } ?: return null
        val selfDrive = PtpValue.Num(SelfTimer.DRIVE_SELF_TIMER)
        if (drive.allowedValues()?.contains(selfDrive) == false || timer.allowedValues()?.contains(PtpValue.Num(code)) == false) return null
        try {
            setProperty(timerCode, PtpValue.Num(code))
            // Une vue par décompte : les suivantes sont prises par l'appli, à 1 s d'écart
            read(CapabilityProbe.SELF_TIMER_SHOTS)?.takeIf { it.writable }?.let { s ->
                s.allowedValues()?.filterIsInstance<PtpValue.Num>()?.minByOrNull { it.value }?.let { if (it != s.current) setProperty(CapabilityProbe.SELF_TIMER_SHOTS, it) }
            }
            setProperty(Prop.STILL_CAPTURE_MODE, selfDrive)
        } catch (_: PtpResponseException) {
            withContext(NonCancellable) { runCatching { if (desc(Prop.STILL_CAPTURE_MODE)?.current != drive.current) setProperty(Prop.STILL_CAPTURE_MODE, drive.current) } }
            return null
        }
        try {
            val t0 = System.nanoTime()
            val t = cam.capture(false, waitMs = delayS * 1_000L + captureWaitMs(expectedExposureS()))
            _notices.tryEmit(CameraNotice.CaptureDone(t))
            return (System.nanoTime() - t0) / 1_000_000
        } finally {
            withContext(NonCancellable) { runCatching { setProperty(Prop.STILL_CAPTURE_MODE, drive.current) } }
        }
    }

    /** Espace des cartes (contrôle avant départ) ; vide si le boîtier n'en annonce aucune. */
    suspend fun storage(): List<StorageSpace> { val cam = cam(); return cam.storageIds().map { cam.storageInfo(it) } }

    /** Niveau de batterie du boîtier (%), ou null. */
    fun batteryPercent(): Int? = (_properties.value[Prop.BATTERY_LEVEL]?.current as? PtpValue.Num)?.value?.toInt()

    /**
     * Essai des capacités du boîtier ([CapabilityProbe]) : balayage des réglages, cartes, et (si [writeTest]) bascule
     * passagère de l'obturateur silencieux. Les réglages sont relus ensuite.
     */
    suspend fun probeCapabilities(writeTest: Boolean = true, onProgress: (Int, Int) -> Unit = { _, _ -> }): ProbeReport =
        probeCapabilities(ProbeOptions(silent = writeTest, writes = false, priority = false, photos = false)) { p ->
            if (p.phase == ProbePhase.READ) onProgress(p.done, p.total)
        }

    /** Relevé des réglages pour [SettingFinder] (rien n'est écrit sur le boîtier) ; [codes] : par défaut tout le balayage. */
    suspend fun snapshotProps(codes: Collection<Int> = CapabilityProbe.SWEEP, onProgress: (Int, Int) -> Unit = { _, _ -> }): Map<Int, DevicePropDesc> {
        val cam = cam()
        return SettingFinder.snapshot(codes, onProgress) { cam.propDesc(it) }
    }

    /**
     * Essai complet du boîtier ([CapabilityProbe]) selon [options] : réglages relus ensuite, priorité des commandes remise
     * comme avant ; les vues de test sont effacées de la carte par l'essai. [stop] : arrêt au pas suivant.
     */
    suspend fun probeCapabilities(options: ProbeOptions, stop: () -> Boolean = { false }, onProgress: (ProbeProgress) -> Unit): ProbeReport {
        val cam = cam()
        val hadControl = _control.value
        val target = object : ProbeTarget {
            override val operations: Set<Int> = cam.deviceInfo.operationsSupported.toSet()
            override suspend fun desc(code: Int) = cam.propDesc(code)
            override suspend fun set(code: Int, value: PtpValue) = cam.setProp(code, cam.propDesc(code).dataType, value)
            override suspend fun rawValue(code: Int) = cam.propValueRaw(code)
            override suspend fun setRaw(code: Int, bytes: ByteArray) = try { cam.setPropRaw(code, bytes); true } catch (e: PtpResponseException) { false }
            override suspend fun storage() = cam.storageIds().map { cam.storageInfo(it) }
            override suspend fun priority(host: Boolean) = cam.changeCameraMode(host)
            override suspend fun capture() { cam.capture(autofocus = false, waitMs = captureWaitMs(expectedExposureS())) }
            // Candidat au demi-appui : AfDrive (accepté même sans netteté trouvée)
            override suspend fun halfPress(): Boolean {
                if (!cam.supports(NikonOp.AF_DRIVE)) return false
                return try { cam.autofocus(); true } catch (e: PtpResponseException) { false }
            }
            override suspend fun halfRelease() { try { cam.afDriveCancel() } catch (e: PtpResponseException) { } }
            override suspend fun files() = cam.storageIds().flatMap { id -> runCatching { cam.objectHandles(id) }.getOrDefault(emptyList()) }
            override suspend fun fileName(handle: Int) = objectInfo(handle).filename
            override suspend fun delete(handles: List<Int>): List<Int> =
                if (handles.isEmpty()) emptyList() else deleteObjects(handles).failed.keys.toList()
        }
        seriesActive = true
        return try {
            if (options.photos) testShots { CapabilityProbe(target).run(options, stop, onProgress) }
            else CapabilityProbe(target).run(options, stop, onProgress)
        } finally {
            withContext(NonCancellable) {
                seriesActive = false
                // Priorité remise comme avant l'essai (automatique : au boîtier)
                if (hadControl != null) runCatching { if (cam.changeCameraMode(hadControl == true)) _control.value = hadControl }
                runCatching { loadProperties(cam) }
            }
        }
    }

    /**
     * Mise au point verrouillée (bloc 0.4) : un autofocus au départ (aucun si déjà en MF), puis boîtier en MF le temps de
     * la série ; pendant une série, le journal rétablit l'asservissement à la fin. false si le passage en MF est refusé
     * (la série part quand même, l'AF de chaque vue restant alors celui du boîtier).
     */
    suspend fun lockFocus(): Boolean {
        if (Focus.snapshot(_properties.value).servo == AfServo.MANUAL) return true
        try { autofocus() } catch (c: CancellationException) { throw c } catch (_: Throwable) { /* pas de point : on garde la MAP actuelle */ }
        return try { setServo(AfServo.MANUAL); true } catch (c: CancellationException) { throw c } catch (_: Throwable) { false }
    }

    /** Cible de l'intervalomètre : prête quand la liaison est établie ; [autofocus] faux une fois la MAP verrouillée. */
    fun shotTarget(autofocus: Boolean = true): ShotTarget = object : ShotTarget {
        override val ready: StateFlow<Boolean> = readyFlow
        override suspend fun shoot(exposureMs: Long?) { if (exposureMs != null) longExposure(exposureMs) else capture(autofocus) }
        override suspend fun applyRamp(ramp: ExposureRamp, fraction: Double) = this@CameraController.applyRamp(ramp, fraction)
    }

    private val readyFlow: StateFlow<Boolean> by lazy {
        state.map { it is ControllerState.Connected }.stateIn(scope, SharingStarted.Eagerly, state.value is ControllerState.Connected)
    }

    private val infoCache = java.util.concurrent.ConcurrentHashMap<Int, ObjectInfo>()

    /** Dernière liste lue de chaque carte (connexion en cours), gardée quand une relecture échoue. */
    private val listings = java.util.concurrent.ConcurrentHashMap<Int, List<Int>>()

    /**
     * Handles des objets de toutes les cartes (dossiers compris), du plus grand au plus petit numéro (non signé). L'ordre
     * de prise vient des dates ([objectInfo]) : les numéros ne le suivent pas forcément. Un emplacement vide répond en
     * erreur ; un refus passager (boîtier occupé, juste après une prise) est réessayé, et à défaut la dernière liste lue
     * de cette carte est gardée, pour que ses photos ne disparaissent pas de la galerie.
     */
    suspend fun objectHandles(): List<Int> {
        val cam = cam()
        return cam.storageIds().flatMap { id ->
            var r = runCatching { cam.objectHandles(id) }
            for (wait in longArrayOf(300, 800)) { if (r.isSuccess) break; delay(wait); r = runCatching { cam.objectHandles(id) } }
            r.getOrNull()?.also { listings[id] = it } ?: listings[id].orEmpty()
        }.distinct().sortedByDescending { it.toUInt() }
    }

    /** Informations d'un objet (mises en cache : elles ne changent pas). */
    suspend fun objectInfo(handle: Int): ObjectInfo = infoCache[handle] ?: cam().objectInfo(handle).also { infoCache[handle] = it }

    suspend fun thumbnail(handle: Int): ByteArray = cam().thumbnail(handle)

    /** Aperçu grand format d'une prise, pour la relecture. */
    suspend fun preview(handle: Int): ByteArray = cam().largeThumbnail(handle)

    private val metaCache = java.util.concurrent.ConcurrentHashMap<Int, ShotMeta>()

    /** Réglages de prise et zone AF d'un fichier, lus dans son EXIF (début du fichier seulement) ; mis en cache. */
    suspend fun shotMeta(handle: Int): ShotMeta? {
        metaCache[handle]?.let { return it }
        val size = objectInfo(handle).compressedSize
        val bytes = cam().head(handle, minOf(size, EXIF_HEAD.toLong()).toInt()) ?: return null
        return ExifReader.read(bytes)?.also { metaCache[handle] = it }
    }

    suspend fun download(handle: Int, out: java.io.OutputStream, progress: (Long) -> Unit = {}) {
        val info = objectInfo(handle)
        cam().download(handle, info.compressedSize, out, progress = progress)
    }

    private val _recording = MutableStateFlow<Long?>(null)
    /** Début de l'enregistrement vidéo en cours (horloge système, ms), null si aucun. */
    val recording: StateFlow<Long?> = _recording.asStateFlow()

    /** Démarre l'enregistrement vidéo ; active la visée si le boîtier l'exige. */
    suspend fun startRecording() {
        val cam = cam()
        try {
            cam.startMovie()
        } catch (e: PtpResponseException) {
            if (e.code != dev.zremote.ptp.NikonResp.NOT_LIVE_VIEW) throw e
            cam.startLiveView()
            cam.startMovie()
        }
        _recording.value = System.currentTimeMillis()
    }

    suspend fun stopRecording() {
        try {
            cam().stopMovie()
        } finally {
            _recording.value = null
        }
    }

    /** Recharge le miroir des propriétés (après une restauration de configuration). */
    internal suspend fun setPropertyRefresh() = loadProperties(cam())

    /** Zoom optique motorisé offert (appareil Sony par le pont). */
    fun canZoom(): Boolean = camera?.supports(dev.zremote.ptp.BridgeOp.ZOOM) == true

    /** Zoom optique d'un cran ([tele] : vers le téléobjectif) ; faux si l'appareil ne l'offre pas. */
    suspend fun zoom(tele: Boolean): Boolean {
        val cam = cam()
        if (!cam.supports(dev.zremote.ptp.BridgeOp.ZOOM)) return false
        cam.client.call(dev.zremote.ptp.BridgeOp.ZOOM, if (tele) 1 else 0)
        return true
    }

    /** Accès direct aux opérations du boîtier pour les automatismes du module (empilement de mises au point…). */
    internal fun cameraOrThrow(): NikonCamera = cam()

    /**
     * Flux de visée : démarre à la collecte, s'arrête à l'annulation, reprend après reconnexion.
     * Les images en retard sont écartées (seule la plus récente compte).
     */
    fun liveView(): Flow<LiveViewFrame> = channelFlow {
        launch {
            state.collectLatest { s ->
                val cam = camera
                if (s !is ControllerState.Connected || cam == null) return@collectLatest
                var started = false
                try {
                    while (true) {
                        try {
                            if (!started) { cam.startLiveView(); started = true }
                            val f = cam.liveViewFrame()
                            f.size?.let { lastFrameSize = it }
                            f.space?.let { lastSpace = it }
                            lastHeader = f.header
                            send(f)
                        } catch (e: PtpResponseException) {
                            when (e.code) {
                                Resp.DEVICE_BUSY, dev.zremote.ptp.NikonResp.BULB_RELEASE_BUSY, dev.zremote.ptp.NikonResp.SILENT_RELEASE_BUSY,
                                dev.zremote.ptp.NikonResp.MOVIE_FRAME_RELEASE_BUSY -> delay(30)
                                dev.zremote.ptp.NikonResp.NOT_LIVE_VIEW -> { started = false; delay(200) }
                                else -> { _notices.tryEmit(CameraNotice.Warning(Tr.t("warn.liveview", e.message))); delay(500) }
                            }
                        }
                    }
                } catch (e: IOException) {
                    // Liaison perdue : la reprise suivra le retour à l'état Connected.
                } finally {
                    if (started && camera === cam) withContext(NonCancellable) { runCatching { withTimeoutOrNull(1_000) { cam.stopLiveView() } } }
                }
            }
        }
        awaitClose()
    }.buffer(Channel.CONFLATED)

    companion object {
        /** Qualité d'image (0x5004) Nikon : RAW seul, RAW + JPEG fin. */
        const val RAW_ONLY = 7L
        const val RAW_JPEG_FINE = 0x0CL
        /** Après des vues de test, leurs événements en retard sont encore ignorés ce délai (ms). */
        const val TEST_QUIET_MS = 3_000L
        val SHUTTER_CODES = listOf(NikonProp.SHUTTER_SPEED, Prop.EXPOSURE_TIME)
        /** Priorité rendue au boîtier ce délai après le dernier réglage imposé (ms) : quelques réglages à la suite sans bascule. */
        const val CONTROL_LINGER_MS = 8_000L
        /**
         * Codes libgphoto2 des Z récents, lus pour le rapport (valeurs à relever sur Z6 III avant d'en faire des tuiles) :
         * SilentMode 0x1D011, type d'obturateur 0xD20D, AF sans sujet détecté 0x1D014, zones larges C1/C2 0x1D046/7,
         * détection des visages 0xD09D.
         */
        val PROBE_PROPERTIES = listOf(0x1D011, 0xD20D, 0x1D014, 0x1D046, 0x1D047, 0xD09D)
        val DEFAULT_PROPERTIES = listOf(
            Prop.EXPOSURE_PROGRAM_MODE, Prop.F_NUMBER, NikonProp.SHUTTER_SPEED, Prop.EXPOSURE_TIME, Prop.EXPOSURE_INDEX,
            Prop.EXPOSURE_BIAS_COMPENSATION, Prop.WHITE_BALANCE, Prop.FOCUS_MODE, Prop.BATTERY_LEVEL,
            NikonProp.STILL_FOCUS_MODE, NikonProp.AF_AREA_MODE, Prop.FOCUS_METERING_MODE, NikonProp.AF_SUBJECT_DETECTION, NikonProp.EXPOSURE_INDICATE,
        ) + CameraSettings.CODES + PROBE_PROPERTIES
    }
}

/** Octets lus en tête de fichier pour l'EXIF : le segment APP1 d'un JPEG (64 Ko au plus), les IFD et le MakerNote d'un NEF. */
private const val EXIF_HEAD = 256 * 1024
