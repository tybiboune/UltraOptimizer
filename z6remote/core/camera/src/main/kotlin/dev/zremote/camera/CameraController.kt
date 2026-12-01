package dev.zremote.camera

import dev.zremote.ptp.DeviceInfo
import dev.zremote.ptp.DevicePropDesc
import dev.zremote.ptp.Evt
import dev.zremote.ptp.NikonOp
import dev.zremote.ptp.NikonProp
import dev.zremote.ptp.Prop
import dev.zremote.ptp.PtpNames
import dev.zremote.ptp.PtpValue
import dev.zremote.ptp.Resp
import dev.zremote.ptpip.ConnectionState
import dev.zremote.ptpip.PtpIpClient
import dev.zremote.ptpip.PtpIpException
import dev.zremote.ptpip.PtpResponseException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException

/** Politique de reconnexion après une perte de liaison (délai doublé à chaque essai, plafonné). */
data class ReconnectPolicy(val maxAttempts: Int = 8, val initialDelayMs: Long = 500, val maxDelayMs: Long = 8_000) {
    fun delayFor(attempt: Int): Long = (initialDelayMs shl (attempt - 1).coerceIn(0, 20)).coerceAtMost(maxDelayMs)
}

sealed interface ControllerState {
    data object Idle : ControllerState
    data object Connecting : ControllerState
    /** [session] distingue deux connexions successives au même boîtier. */
    data class Connected(val info: DeviceInfo, val session: Int) : ControllerState
    data class Reconnecting(val attempt: Int, val maxAttempts: Int, val cause: Throwable?) : ControllerState
    data class Failed(val cause: Throwable) : ControllerState
}

sealed interface CameraNotice {
    data class CaptureDone(val timing: CaptureTiming) : CameraNotice
    data class ObjectAdded(val handle: Int) : CameraNotice
    data class Warning(val message: String) : CameraNotice
}

class NotConnectedException : IllegalStateException("Appareil non connecté")

/**
 * Session de pilotage : connexion et reconnexion automatique, miroir des propriétés d'exposition,
 * commandes (réglages, déclenchement, mise au point) et flux de visée.
 *
 * [openClient] fournit un client PTP/IP déjà connecté ; il est rappelé à chaque reconnexion
 * (sur Android il redemande le réseau Wi-Fi de l'appareil).
 */
class CameraController(
    private val scope: CoroutineScope,
    private val openClient: suspend () -> PtpIpClient,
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
            withTimeoutOrNull(2_000) { runCatching { cam?.client?.transaction(dev.zremote.ptp.Op.CLOSE_SESSION) } }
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
            _state.value = if (everConnected) ControllerState.Reconnecting(attempt, policy.maxAttempts, cause) else ControllerState.Connecting
            var client: PtpIpClient? = null
            try {
                client = openClient()
                val cam = NikonCamera(client)
                val info = cam.open()
                loadProperties(cam)
                camera = cam
                everConnected = true
                attempt = 0
                _state.value = ControllerState.Connected(info, ++sessions)
                cause = supervise(cam)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                cause = t
            } finally {
                camera = null
                client?.close()
            }
            if (!everConnected) {
                _state.value = ControllerState.Failed(cause ?: PtpIpException("Connexion impossible"))
                return
            }
            attempt++
            if (attempt > policy.maxAttempts) {
                _state.value = ControllerState.Failed(cause ?: PtpIpException("Liaison perdue"))
                return
            }
            _state.value = ControllerState.Reconnecting(attempt, policy.maxAttempts, cause)
            delay(policy.delayFor(attempt))
        }
    }

    /** Surveille la liaison ; rend la cause de la perte. */
    private suspend fun supervise(cam: NikonCamera): Throwable = coroutineScope {
        val jobs = listOf(
            launch { cam.client.events.collect { handleEvent(cam, it.code, it.params.firstOrNull()) } },
            launch { watch(cam) },
        )
        val end = cam.client.state.first { it !is ConnectionState.Connected }
        jobs.forEach { it.cancel() }
        (end as? ConnectionState.Failed)?.cause ?: PtpIpException("Connexion fermée")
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
            Evt.OBJECT_ADDED -> if (param != null) _notices.tryEmit(CameraNotice.ObjectAdded(param))
        }
    }

    private suspend fun loadProperties(cam: NikonCamera) {
        val available = cam.deviceInfo.devicePropertiesSupported.toSet() +
            (if (cam.supports(NikonOp.GET_VENDOR_PROP_CODES)) runCatching { cam.vendorPropCodes() }.getOrDefault(emptyList()) else emptyList())
        val loaded = propertyCodes.filter { it in available }
            .mapNotNull { code -> runCatching { cam.propDesc(code) }.getOrNull()?.let { code to it } }
            .toMap()
        _properties.value = loaded
    }

    private suspend fun refresh(cam: NikonCamera, code: Int) {
        val d = cam.propDesc(code)
        _properties.update { it + (code to d) }
    }

    private fun cam(): NikonCamera {
        val c = camera
        if (c == null || _state.value !is ControllerState.Connected) throw NotConnectedException()
        return c
    }

    /** Écrit un réglage et renvoie la valeur réellement appliquée. Un changement de mode recharge tout. */
    suspend fun setProperty(code: Int, value: PtpValue): PtpValue {
        val cam = cam()
        val d = _properties.value[code] ?: cam.propDesc(code)
        val applied = cam.setProp(code, d.dataType, value)
        if (code == Prop.EXPOSURE_PROGRAM_MODE) loadProperties(cam) else refresh(cam, code)
        return applied
    }

    /** Avance d'un ou plusieurs crans ; null si en butée, en lecture seule ou non pas-à-pas. */
    suspend fun step(code: Int, delta: Int): PtpValue? {
        val d = _properties.value[code] ?: return null
        if (!d.writable) return null
        val v = d.stepped(delta) ?: return null
        return setProperty(code, v)
    }

    suspend fun capture(autofocus: Boolean = true): CaptureTiming =
        cam().capture(autofocus).also { _notices.tryEmit(CameraNotice.CaptureDone(it)) }

    /**
     * Mise au point sur un point de l'image (coordonnées normalisées 0..1).
     * Repère : dimensions de la dernière image de visée (hypothèse H9, à valider sur boîtier).
     */
    suspend fun focusAt(nx: Float, ny: Float): Boolean {
        val cam = cam()
        val (w, h) = lastFrameSize ?: (640 to 480)
        if (cam.supports(NikonOp.CHANGE_AF_AREA)) {
            cam.changeAfArea((nx * w).toInt().coerceIn(0, w - 1), (ny * h).toInt().coerceIn(0, h - 1))
        }
        return if (cam.supports(NikonOp.AF_DRIVE)) cam.autofocus() else false
    }

    /** Applique une scène du mode Simple ; chaque étape impossible est expliquée dans le rapport. */
    suspend fun applyScene(scene: Scene): SceneReport {
        cam()
        val outcomes = scene.steps.map { step ->
            val code = step.codes.firstOrNull { it in _properties.value }
                ?: return@map StepOutcome.Skipped(step.codes.firstOrNull(), "non disponible")
            val d = _properties.value.getValue(code)
            val target = step.pick(d) ?: return@map StepOutcome.Skipped(code, "valeur indisponible")
            when {
                target == d.current -> StepOutcome.Applied(code, PropFormat.format(code, target))
                !d.writable -> StepOutcome.Skipped(code, "réglé sur le boîtier")
                else -> try {
                    StepOutcome.Applied(code, PropFormat.format(code, setProperty(code, target)))
                } catch (e: PtpResponseException) {
                    StepOutcome.Skipped(code, "refusé (${PtpNames.resp(e.code)})")
                }
            }
        }
        return SceneReport(scene, outcomes)
    }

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
                            send(f)
                        } catch (e: PtpResponseException) {
                            when (e.code) {
                                Resp.DEVICE_BUSY -> delay(30)
                                dev.zremote.ptp.NikonResp.NOT_LIVE_VIEW -> { started = false; delay(200) }
                                else -> { _notices.tryEmit(CameraNotice.Warning("Visée : ${e.message}")); delay(500) }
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
        val SHUTTER_CODES = listOf(NikonProp.SHUTTER_SPEED, Prop.EXPOSURE_TIME)
        val DEFAULT_PROPERTIES = listOf(
            Prop.EXPOSURE_PROGRAM_MODE, Prop.F_NUMBER, NikonProp.SHUTTER_SPEED, Prop.EXPOSURE_TIME, Prop.EXPOSURE_INDEX,
            Prop.EXPOSURE_BIAS_COMPENSATION, Prop.WHITE_BALANCE, Prop.FOCUS_MODE, Prop.BATTERY_LEVEL,
        )
    }
}
