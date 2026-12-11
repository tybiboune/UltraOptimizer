package dev.zremote.app

import android.app.Application
import android.content.Intent
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import dev.zremote.app.ui.GridKind
import dev.zremote.app.ui.LookState
import dev.zremote.camera.Look
import dev.zremote.camera.LookCodec
import dev.zremote.camera.Txt
import dev.zremote.app.ui.Handling
import dev.zremote.app.ui.TouchMode
import dev.zremote.app.ui.UiLevel
import dev.zremote.app.ui.VoiceMode
import dev.zremote.camera.AutoTransfer
import dev.zremote.camera.CameraController
import dev.zremote.camera.NikonPairing
import dev.zremote.camera.ControllerState
import dev.zremote.camera.ReconnectPolicy
import dev.zremote.camera.PeakingLevel
import dev.zremote.camera.SequenceRunner
import dev.zremote.camera.SequenceStatus
import dev.zremote.camera.TransferManager
import dev.zremote.camera.TransferState
import dev.zremote.camera.CameraGroup
import dev.zremote.camera.CubeLut
import dev.zremote.camera.PropFormat
import dev.zremote.ptp.Prop
import dev.zremote.studio.NamePattern
import dev.zremote.studio.StudioConfig
import dev.zremote.studio.StudioSession
import dev.zremote.studio.UploadQueue
import dev.zremote.studio.Uploader
import dev.zremote.sim.FakeCamera
import dev.zremote.sim.PtpIpSimulator
import dev.zremote.ptpip.PTPIP_PORT
import dev.zremote.ptpip.PtpIpClient
import dev.zremote.ptpip.PtpIpConfig
import dev.zremote.ptpip.PtpIpInitFailedException
import dev.zremote.ptpip.PtpTransport
import dev.zremote.ptpip.PtpUsbClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import androidx.glance.appwidget.updateAll
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.net.SocketFactory
import java.io.IOException

/** Support de la liaison en cours. */
enum class Link { WIFI, USB, DEMO }

data class Settings(
    val ssid: String,
    val host: String,
    val level: UiLevel,
    val autoTransfer: AutoTransfer,
    val histogram: Boolean,
    val peaking: PeakingLevel?,
    val zebra: Boolean,
    val falseColor: Boolean = false,
    val lutOn: Boolean = false,
    /** Boîtier joint via le routeur du lieu (mode infrastructure) plutôt qu'en connexion directe. */
    val routerMode: Boolean = false,
    val handling: Handling = Handling(),
    val looks: LookState = LookState(),
    /** Position du téléphone inscrite dans les JPEG enregistrés sur le téléphone. */
    val geotag: Boolean = false,
    /** Obturateur électronique réglé par l'appli à chaque connexion (bloc 0.13) ; sinon le boîtier garde le sien. */
    val electronicShutter: Boolean = true,
    /** Décompte du retardateur par le boîtier, d'après l'essai (bloc 1.1) : null pas encore essayé, faux : par le téléphone. */
    val cameraTimer: Boolean? = null,
)

/**
 * Session de prise de vue au niveau de l'application : elle survit aux écrans et à leur
 * recréation ; le service de premier plan la maintient en vie écran éteint.
 */
class CameraSession(private val app: Application) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val prefs = app.getSharedPreferences("zremote", 0)
    private val wifi = WifiConnector(app)
    /** Clé Wi-Fi de la session ; retenue chiffrée par [keys] pour la reconnexion d'un appui. */
    @Volatile private var passphrase = ""
    private val keys = WifiKeys(app)

    val settings = MutableStateFlow(
        Settings(
            ssid = prefs.getString("ssid", "") ?: "",
            host = prefs.getString("host", "192.168.1.1") ?: "192.168.1.1",
            level = enumPref("level", UiLevel.SIMPLE),
            autoTransfer = enumPref("autoTransfer", AutoTransfer.OFF),
            histogram = prefs.getBoolean("histogram", false),
            peaking = prefs.getString("peaking", null)?.let { runCatching { PeakingLevel.valueOf(it) }.getOrNull() },
            zebra = prefs.getBoolean("zebra", false),
            falseColor = prefs.getBoolean("falseColor", false),
            // Avant 0.8.0 : SSID vide et adresse modifiée = mode routeur
            routerMode = prefs.getBoolean("routerMode",
                prefs.getString("ssid", "").isNullOrBlank() && (prefs.getString("host", "192.168.1.1") ?: "192.168.1.1") != "192.168.1.1"),
            handling = Handling(
                grid = enumPref("grid", GridKind.OFF), touch = enumPref("touch", TouchMode.FOCUS), voice = enumPref("voice", VoiceMode.OFF),
                favorites = prefs.getString("favorites", null)?.split(',')?.filter { it.isNotBlank() },
            ),
            looks = LookState(
                current = prefs.getString("look", null) ?: LookState().current,
                intensity = prefs.getString("lookK", null)?.split(',')?.mapNotNull { e ->
                    e.split('=').takeIf { it.size == 2 }?.let { (id, k) -> k.toIntOrNull()?.let { id to it.coerceIn(0, 100) } }
                }?.toMap() ?: emptyMap(),
                custom = prefs.getString("lookCustom", null)?.lines()?.mapNotNull { line ->
                    line.split('\t').takeIf { it.size == 3 }?.let { (id, name, p) -> Look(id, Txt(name, name), Txt("", ""), LookCodec.decode(p), custom = true) }
                } ?: emptyList(),
                keepOriginal = prefs.getBoolean("lookOriginal", true),
                pick = prefs.getString("lookPick", null)?.split(',')?.mapNotNull { e ->
                    e.split('=').takeIf { it.size == 2 }?.let { (id, h) -> h.toFloatOrNull()?.let { id to it } }
                }?.toMap() ?: emptyMap(),
            ),
            geotag = prefs.getBoolean("geotag", false),
            electronicShutter = prefs.getBoolean("electronicShutter", true),
            cameraTimer = prefs.getInt("cameraTimer", -1).takeIf { it >= 0 }?.let { it == 1 },
        ),
    )

    private inline fun <reified E : Enum<E>> enumPref(key: String, def: E): E =
        prefs.getString(key, null)?.let { v -> enumValues<E>().firstOrNull { it.name == v } } ?: def

    fun updateSettings(f: (Settings) -> Settings) {
        val s = settings.updateAndGet(f)
        prefs.edit {
            putString("ssid", s.ssid); putString("host", s.host); putString("level", s.level.name)
            putString("autoTransfer", s.autoTransfer.name); putBoolean("histogram", s.histogram)
            putString("peaking", s.peaking?.name); putBoolean("zebra", s.zebra); putBoolean("falseColor", s.falseColor)
            putBoolean("routerMode", s.routerMode); remove("immersive"); remove("phonePriority"); putBoolean("geotag", s.geotag); putBoolean("electronicShutter", s.electronicShutter)
            putInt("cameraTimer", s.cameraTimer?.let { if (it) 1 else 0 } ?: -1)
            putString("grid", s.handling.grid.name); putString("touch", s.handling.touch.name); putString("voice", s.handling.voice.name)
            putString("favorites", s.handling.favorites?.joinToString(","))
            putString("look", s.looks.current); putBoolean("lookOriginal", s.looks.keepOriginal)
            putString("lookK", s.looks.intensity.entries.joinToString(",") { "${it.key}=${it.value}" })
            putString("lookPick", s.looks.pick.entries.joinToString(",") { "${it.key}=${it.value}" })
            putString("lookCustom", s.looks.custom.joinToString("\n") { "${it.id}\t${it.name.fr.replace('\t', ' ')}\t${LookCodec.encode(it.params)}" })
        }
        transfers.auto = s.autoTransfer
    }

    private fun MutableStateFlow<Settings>.updateAndGet(f: (Settings) -> Settings): Settings { update(f); return value }

    /**
     * GUID stable : le boîtier lie l'appairage d'un profil au GUID de l'hôte. Celui déjà retenu est gardé ; sinon il est
     * tiré de l'identifiant Android de l'appli (stable pour ce téléphone, même après réinstallation ou effacement des
     * données) : l'appairage n'est jamais à refaire, ni le profil du boîtier à recréer.
     */
    private val guid: ByteArray by lazy {
        prefs.getString("guid", null)?.let { h -> ByteArray(16) { h.substring(it * 2, it * 2 + 2).toInt(16).toByte() } }
            ?: stableGuid().also { g -> prefs.edit { putString("guid", g.joinToString("") { "%02x".format(it) }) } }
    }

    @android.annotation.SuppressLint("HardwareIds")
    private fun stableGuid(): ByteArray {
        val id = android.provider.Settings.Secure.getString(app.contentResolver, android.provider.Settings.Secure.ANDROID_ID)
        if (id.isNullOrBlank()) return PtpIpConfig.randomGuid()
        return java.security.MessageDigest.getInstance("SHA-256").digest("zremote-ptpip:$id".toByteArray()).copyOf(16)
    }

    /**
     * Ouverture de l'appli : si le téléphone est déjà sur le Wi-Fi du boîtier retenu (réseau enregistré), connexion
     * sans rien toucher. Rend vrai si elle est lancée.
     */
    fun autoConnect(): Boolean {
        val s = settings.value
        if (demo != null || usbDevice != null || sony != null || s.routerMode || s.ssid.isBlank()) return false
        val st = controller.state.value
        if (st !is ControllerState.Idle && st !is ControllerState.Failed) return false
        if (wifi.existing(s.ssid, s.host.trim().ifEmpty { "192.168.1.1" }) == null) return false
        connect(s.ssid, s.host, "")
        log("ouverture de l'appli : téléphone déjà sur « ${s.ssid} », connexion automatique")
        return true
    }

    /** Passé les essais rapides, le boîtier est supposé en veille : on l'attend sans limite (essai toutes les 5 s). */
    /** Réglages changés par la série en cours, ou laissés par une série interrompue (bloc 0.7). */
    val journal = dev.zremote.camera.SettingsJournal(java.io.File(app.filesDir, "series-journal.txt"))
    val controller = CameraController(scope, ::openClient, ReconnectPolicy(standbyDelayMs = 5_000)).also { c ->
        c.journal = journal
    }
    /**
     * Toute série (bloc 0) : transferts suspendus (0.5), réglages changés notés puis rétablis à la fin, en une ligne du
     * résumé (0.1a) ; ce qui n'a pu l'être (liaison perdue) l'est à la reconnexion.
     */
    val runner = SequenceRunner(scope) { series ->
        transfers.paused.value = true
        controller.beginSeries()
        try {
            val summary = series()
            val back = withContext(NonCancellable) { runCatching { controller.endSeries() }.getOrDefault(emptyList()) }
            if (back.isEmpty()) summary else summary + "\n" + app.getString(R.string.series_restored, back.joinToString(", "))
        } finally {
            withContext(NonCancellable) { runCatching { controller.endSeries() } }
            transfers.paused.value = false
        }
    }

    /** Réglages laissés modifiés par une série dont l'appli n'a pas vu la fin : l'interface demande avant de rétablir. */
    val journalPrompt = MutableStateFlow<List<dev.zremote.camera.SettingsJournal.Entry>?>(null)
    /** Messages de la session pour l'interface (réglages rétablis à la reconnexion…). */
    val notes = kotlinx.coroutines.flow.MutableSharedFlow<String>(extraBufferCapacity = 4)

    /** Seconde du décompte du retardateur sur le téléphone : bip ; les 3 dernières, bip double et vibration. */
    fun timerTick(left: Int) {
        val last = left <= 3
        runCatching {
            val tone = android.media.ToneGenerator(android.media.AudioManager.STREAM_NOTIFICATION, 80)
            tone.startTone(if (last) android.media.ToneGenerator.TONE_PROP_BEEP2 else android.media.ToneGenerator.TONE_PROP_BEEP, 200)
            scope.launch { delay(500); tone.release() }
        }
        if (last) runCatching { app.getSystemService(android.os.Vibrator::class.java)?.vibrate(android.os.VibrationEffect.createOneShot(80L, android.os.VibrationEffect.DEFAULT_AMPLITUDE)) }
    }

    /** Visée perdue (une longue vibration) ou retrouvée (une courte) : la série attend sans qu'on regarde l'écran. */
    fun nudge(back: Boolean) {
        runCatching { app.getSystemService(android.os.Vibrator::class.java)?.vibrate(android.os.VibrationEffect.createOneShot(if (back) 120L else 500L, android.os.VibrationEffect.DEFAULT_AMPLITUDE)) }
    }

    /** Deux vibrations courtes et un bip d'accord (série finie), ou deux longues et un bip grave (arrêt, erreur). */
    private suspend fun alertSeriesEnd(ok: Boolean) {
        val tone = runCatching { android.media.ToneGenerator(android.media.AudioManager.STREAM_NOTIFICATION, 90) }.getOrNull()
        val vibrator = app.getSystemService(android.os.Vibrator::class.java)
        try {
            runCatching {
                vibrator?.vibrate(android.os.VibrationEffect.createWaveform(if (ok) longArrayOf(0, 150, 120, 150) else longArrayOf(0, 400, 150, 400), -1))
            }
            tone?.startTone(if (ok) android.media.ToneGenerator.TONE_PROP_ACK else android.media.ToneGenerator.TONE_PROP_NACK, 400)
            delay(600)
        } finally {
            tone?.release()
        }
    }

    /** Rétablit les réglages du journal (réponse « Rétablir ») ; [keep] : les garder tels quels et oublier le journal. */
    fun answerJournal(restore: Boolean) {
        journalPrompt.value = null
        if (!restore) { journal.clear(); return }
        scope.launch {
            val back = runCatching { controller.restoreJournal() }.getOrDefault(emptyList())
            if (back.isNotEmpty()) notes.tryEmit(app.getString(R.string.series_restored, back.joinToString(", ")))
            if (journal.isEmpty) journal.clear()
        }
    }
    /** Copies faites dans la galerie du téléphone : pour proposer d'effacer du boîtier ce qui a été effacé du téléphone. */
    val transferLog = TransferLog(java.io.File(app.filesDir, "transfers.json"))
    /** Essais du boîtier enregistrés, par boîtier et liaison (rechargés à la connexion). */
    val probes = dev.zremote.camera.ProbeStore(java.io.File(app.filesDir, "probes"))
    val transfers = TransferManager(scope, controller, MediaStoreSink(app)).also { t ->
        t.auto = settings.value.autoTransfer
        t.shrink = JpegShrink(app.cacheDir)::shrink
        t.onStored = { h, info, loc -> if (loc != null) transferLog.add(TransferLog.Entry(h, info.filename, info.compressedSize, loc)) }
    }
    val presets = PresetStore(app)
    private val gallerySink = transfers.sink

    // --- Studio ---

    data class StudioState(val session: StudioSession, val uploads: UploadQueue?, val baseline: Set<Int>)

    val studio = MutableStateFlow<StudioState?>(null)

    /** Démarre une séance studio : les fichiers vont dans Téléchargements/ZRemote/<séance>, renommés et enrichis. */
    suspend fun startStudio(config: StudioConfig, upload: Uploader?) {
        val storage = MediaStoreStorage(app, "Download/ZRemote/${NamePattern.sanitize(config.session)}")
        val uploads = upload?.let { UploadQueue(scope, it, storage) }
        val session = StudioSession(storage, config, uploads, settingsSnapshot = ::settingsSummary)
        val baseline = runCatching { controller.objectHandles().toSet() }.getOrDefault(emptySet())
        studio.value = StudioState(session, uploads, baseline)
        transfers.sink = session
        transfers.auto = config.formats
    }

    /** Rapprochement avec la carte : rattrape les vues dont l'événement a été perdu. */
    suspend fun reconcileStudio(): Int {
        val st = studio.value ?: return 0
        return st.session.reconcile(controller, transfers, st.baseline)
    }

    fun stopStudio() {
        studio.value = null
        transfers.sink = gallerySink
        transfers.auto = settings.value.autoTransfer
    }

    private fun settingsSummary(): String {
        val p = controller.properties.value
        return listOfNotNull(Prop.F_NUMBER, controller.shutterCode, Prop.EXPOSURE_INDEX, Prop.EXPOSURE_BIAS_COMPENSATION)
            .mapNotNull { code -> p[code]?.let { PropFormat.format(code, it.current) } }.joinToString(" · ")
    }

    // --- Plusieurs boîtiers (mode routeur) ---

    data class ExtraCamera(val host: String, val controller: CameraController)

    val extras = MutableStateFlow<List<ExtraCamera>>(emptyList())

    /** Adresse du boîtier principal (la dernière jointe), écartée de la découverte. */
    @Volatile private var mainHost: String? = null

    /**
     * Découverte automatique (bloc 11.4) : boîtiers PTP/IP annoncés en mDNS sur le Wi-Fi du téléphone, hors boîtier
     * principal et boîtiers déjà ajoutés.
     */
    suspend fun discoverCameras(): List<dev.zremote.ptpip.Mdns.Service> {
        val n = wifi.active() ?: return emptyList()
        val known = extras.value.mapTo(HashSet()) { it.host } + listOfNotNull(mainHost, settings.value.host.trim().ifEmpty { null })
        return wifi.discoverPtp(n).filter { sv -> sv.ip.let { it != null && it !in known } }.distinctBy { it.ip }
    }

    fun addExtraCamera(host: String) {
        val h = host.trim()
        if (h.isEmpty() || extras.value.any { it.host == h }) return
        val ctl = CameraController(scope, {
            PtpIpClient(PtpIpConfig(h, PTPIP_PORT, guid, "ZRemote Android", readTimeoutMs = 10_000)).also { c ->
                try { c.connect() } catch (t: Throwable) { c.close(); throw t }
            }
        })
        ctl.connect()
        extras.update { it + ExtraCamera(h, ctl) }
    }

    suspend fun removeExtraCamera(host: String) {
        extras.value.firstOrNull { it.host == host }?.controller?.disconnect()
        extras.update { l -> l.filterNot { it.host == host } }
    }

    fun group(): CameraGroup = CameraGroup(
        listOf((controller.state.value as? ControllerState.Connected)?.info?.model.orEmpty().ifEmpty { app.getString(R.string.camera_main) } to controller) +
            extras.value.map { it.host to it.controller },
    )

    // --- Aperçu étalonné ---

    val lut = MutableStateFlow<CubeLut?>(null)

    // --- Mode démo : boîtier simulé dans l'application, sur l'interface locale ---

    @Volatile private var demo: PtpIpSimulator? = null

    /** Démo : vue prise avec le déclencheur du boîtier simulé (essais). */
    internal fun demoShutter() = demo?.shutterOnBody()
    val demoActive get() = demo != null

    private val demoStarting = java.util.concurrent.atomic.AtomicBoolean(false)

    /**
     * Démarre un Z6 III simulé (127.0.0.1, port libre) et s'y connecte : découverte sans boîtier.
     * Hors du fil principal : le simulateur génère ses photos de démonstration à la création.
     */
    fun startDemo() {
        if (controller.state.value is ControllerState.Connected || !demoStarting.compareAndSet(false, true)) return
        scope.launch {
            try {
                demo?.close()
                dropSony()
                demo = PtpIpSimulator(FakeCamera(model = "Z6III (demo)", initialImages = 6, renderer = BitmapRenderer(), bodyPriority = true, vendorCodesOp = true))
                usbDevice = null; link.value = Link.DEMO
                controller.connect()
            } finally {
                demoStarting.set(false)
            }
        }
    }

    /** Un appareil est relié (ou en cours de connexion) ou une tâche longue tourne. */
    val serviceNeeded =
        combine(controller.state, runner.status, transfers.items) { st, rs, items ->
            st is ControllerState.Connected || st is ControllerState.Reconnecting || st is ControllerState.Connecting ||
                rs is SequenceStatus.Running || items.any { it.state == TransferState.QUEUED || it.state == TransferState.RUNNING }
        }

    // --- Liaison par câble USB ---

    /** Boîtiers branchés en USB (mode MTP/PTP). */
    val usb = UsbCameraLink(app)
    /** Boîtier USB utilisé pour la session en cours, ou null (Wi-Fi ou démo). */
    @Volatile private var usbDevice: android.hardware.usb.UsbDevice? = null
    val link = MutableStateFlow(Link.WIFI)

    /**
     * Bascule sur le câble : la liaison en cours (Wi-Fi ou démo) est fermée, puis la session reprend
     * par USB — mêmes commandes, latence et débit bien meilleurs. Renvoie false si l'accès est refusé.
     */
    suspend fun connectUsb(device: android.hardware.usb.UsbDevice): Boolean {
        if (!usb.requestPermission(device)) return false
        controller.disconnect()
        wifi.release()
        dropSony()
        demo?.close(); demo = null
        usbDevice = device
        link.value = Link.USB
        controller.connect()
        return true
    }

    /** Câble débranché pendant la session : on s'arrête proprement plutôt que de retenter en boucle. */
    private suspend fun onUsbDetached() {
        if (usbDevice == null) return
        usbDevice = null
        controller.disconnect()
        link.value = Link.WIFI
    }

    // --- Appareil Sony (Camera Remote API), présenté comme un boîtier par SonyPtpBridge ---

    private class SonyLink(val release: () -> Unit, val open: suspend () -> PtpTransport)
    @Volatile private var sony: SonyLink? = null

    /**
     * Pilote un appareil Sony déjà joint en Wi-Fi : [open] fournit le pont (à chaque reconnexion), [release] rend le
     * réseau ; [notes] (étapes de connexion, rapport de l'appareil) ouvrent le journal de connexion.
     */
    fun connectSony(notes: List<String>, release: () -> Unit, open: suspend () -> PtpTransport) {
        demo?.close(); demo = null
        usbDevice = null; link.value = Link.WIFI
        dropSony()
        connectLog.value = emptyList()
        notes.forEach(::log)
        sony = SonyLink(release, open)
        controller.connect()
    }

    private fun dropSony() { sony?.release?.invoke(); sony = null }

    private suspend fun openClient(): PtpTransport {
        sony?.let { return it.open() }
        usbDevice?.let { d ->
            val client = PtpUsbClient(usb.open(d), readTimeoutMs = 10_000)
            client.connect()
            return client
        }
        demo?.let { sim ->
            val client = PtpIpClient(PtpIpConfig("127.0.0.1", sim.port, guid, "ZRemote Android", readTimeoutMs = 10_000))
            try { client.connect() } catch (t: Throwable) { client.close(); throw t }
            return client
        }
        val s = settings.value
        val direct = !s.routerMode && s.ssid.isNotBlank()
        val standby = (controller.state.value as? ControllerState.Reconnecting)?.standby == true
        if (direct && standby && wifi.visible(s.ssid) == false) throw IOException("${s.ssid} hors de portée (boîtier en veille)")
        val key = "paired:" + (if (direct) s.ssid else s.host.trim())
        log(if (direct) "Wi-Fi direct « ${s.ssid} », hôte ${s.host.trim()}" else "Mode routeur, hôte ${s.host.trim().ifEmpty { "?" }}")

        var host = s.host.trim(); var port = PTPIP_PORT
        var discovered = false

        /** Réseau du boîtier (redemandé s'il a été perdu, p. ex. Wi-Fi du boîtier redémarré) ; mDNS au premier essai. */
        suspend fun route(): Pair<SocketFactory, Pair<String, Int>> {
            val n = if (direct) {
                val had = wifi.connected
                wifi.onStep = ::log
                wifi.connect(s.ssid, passphrase.ifEmpty { null }, s.host.trim().ifEmpty { "192.168.1.1" }, askUser = { wifiPanel.tryEmit(passphrase) })
                    .also { if (!had) log("Wi-Fi obtenu, téléphone ${wifi.localAddresses(it)}") }
            } else wifi.active()
            n?.takeUnless { discovered }?.let { net ->
                discovered = true
                val found = wifi.discoverPtp(net)
                if (found.isEmpty()) log("mDNS : aucun service PTP annoncé")
                found.forEach { log("mDNS : $it") }
                found.firstOrNull { it.ip != null }?.let { sv ->
                    if (sv.ip != host) log("adresse annoncée ${sv.ip} utilisée")
                    host = sv.ip!!; port = sv.port ?: PTPIP_PORT
                    when (sv.needsPairing) {
                        true -> if (prefs.getBoolean(key, false)) { log("le boîtier demande un appairage"); prefs.edit { remove(key) } }
                        false -> prefs.edit { putBoolean(key, true) }
                        null -> {}
                    }
                }
            }
            if (host.isEmpty()) throw IOException(app.getString(R.string.err_no_host))
            mainHost = host
            return (if (direct) n!!.socketFactory else SocketFactory.getDefault()) to (host to port)
        }

        /** Connexion PTP/IP ; refus ou absence de route réessayés jusqu'à [deadlineMs] (service pas encore prêt). */
        suspend fun dial(deadlineMs: Long, pause: Long): PtpIpClient {
            val end = System.currentTimeMillis() + deadlineMs
            var n = 0
            while (true) {
                n++
                var c: PtpIpClient? = null
                try {
                    val (factory, target) = route()
                    c = PtpIpClient(PtpIpConfig(target.first, target.second, guid, "ZRemote Android", readTimeoutMs = 10_000), factory)
                    c.connect(); log("PTP/IP ${target.first}:${target.second} : session d'initialisation acceptée (essai $n)"); return c
                } catch (e: CancellationException) {
                    c?.close(); throw e
                } catch (t: Throwable) {
                    c?.close()
                    log("essai $n : ${t.javaClass.simpleName} ${t.message.orEmpty().take(120)}")
                    // Raison 1 : le profil du boîtier est appairé à un autre hôte → appairage à refaire
                    if (t is PtpIpInitFailedException) { prefs.edit { remove(key) }; throw t }
                    // Réseau du boîtier perdu (Wi-Fi redémarré : ENONET, ENETUNREACH…) : le redemander à Android
                    if (direct && (!wifi.connected || (t is java.net.SocketException && t !is java.net.ConnectException))) {
                        log("réseau du boîtier perdu : nouvelle demande au prochain essai")
                        wifi.release()
                    }
                    if (System.currentTimeMillis() + pause > end) throw t
                    delay(pause)
                }
            }
        }

        val client = dial(if (standby) 0 else 20_000, 2_000)
        if (prefs.getBoolean(key, false)) { log("déjà appairé avec ce boîtier : pas de code à valider"); return client }
        val outcome = try {
            NikonPairing.pair(client, ::askPairingCode, { pairing.value?.done?.await() }, log = ::log)
        } catch (t: Throwable) {
            log("appairage interrompu : ${t.javaClass.simpleName} ${t.message.orEmpty()}")
            client.close(); throw t
        } finally {
            pairing.value = null
        }
        prefs.edit { putBoolean(key, true) }
        if (outcome == NikonPairing.Outcome.NOT_NEEDED) return client
        // Appairé : fermer sans CloseSession ; le boîtier redémarre son Wi-Fi, puis on se reconnecte avec le même GUID
        client.close()
        log("sockets fermés sans CloseSession ; attente du boîtier")
        delay(3_000)
        return dial(120_000, 3_000)
    }

    /** Demande d'ouvrir les réglages Wi-Fi (clé à copier) : Android n'a pas rejoint le réseau du boîtier seul. */
    val wifiPanel = kotlinx.coroutines.flow.MutableSharedFlow<String>(extraBufferCapacity = 1)

    /** Journal de la dernière connexion (étapes datées), affiché et partageable en cas d'échec. */
    val connectLog = MutableStateFlow<List<String>>(emptyList())
    private var logStart = 0L

    internal fun log(line: String) {
        val now = System.currentTimeMillis()
        if (connectLog.value.isEmpty()) logStart = now
        connectLog.update { (it + "+%.1f s  %s".format((now - logStart) / 1000.0, line)).takeLast(120) }
    }

    /** Demande d'appairage en cours (code à comparer avec celui du boîtier), affichée par l'interface. */
    class PairingPrompt(val code: String) {
        val answer = CompletableDeferred<Boolean>()
        val done = CompletableDeferred<Unit>()
        val confirmed = MutableStateFlow(false)
        fun reply(ok: Boolean) { confirmed.value = ok; answer.complete(ok) }
    }

    val pairing = MutableStateFlow<PairingPrompt?>(null)

    private suspend fun askPairingCode(code: String): Boolean {
        val p = PairingPrompt(code)
        pairing.value = p
        return p.answer.await()
    }

    /** Oublie l'appairage Wi-Fi (le boîtier le redemandera à la prochaine connexion). */
    fun forgetPairing() {
        val s = settings.value
        prefs.edit { remove("paired:" + s.ssid); remove("paired:" + s.host.trim()) }
    }

    /** Réseaux Wi-Fi visibles par le téléphone (pour retrouver celui du boîtier). */
    suspend fun nearbyNetworks(): List<String> = wifi.nearbyNetworks()

    /** Cause probable d'un balayage vide. */
    val scanIssue get() = wifi.lastScanIssue

    fun connect(ssid: String, host: String, pass: String, routerMode: Boolean = false) {
        demo?.close(); demo = null
        dropSony()
        usbDevice = null; link.value = Link.WIFI
        val net = ssid.trim()
        // Clé vide : celle retenue pour ce boîtier (reconnexion d'un appui)
        passphrase = if (routerMode) "" else pass.ifEmpty { keys.get(net).orEmpty() }
        if (!routerMode && pass.isNotEmpty()) keys.put(net, pass)
        updateSettings { it.copy(ssid = net, host = host.trim(), routerMode = routerMode) }
        connectLog.value = emptyList()
        controller.connect()
    }

    /** Une clé est-elle retenue pour ce réseau ? */
    fun hasKey(ssid: String) = keys.has(ssid)

    /** Oublie le boîtier en Wi-Fi direct : réseau et clé ; l'assistant repart du début. */
    fun forgetCamera() {
        keys.remove(settings.value.ssid)
        updateSettings { it.copy(ssid = "") }
    }

    suspend fun disconnect() {
        runner.cancel()
        extras.value.forEach { it.controller.disconnect() }
        extras.value = emptyList()
        controller.disconnect()
        wifi.release()
        dropSony()
        demo?.close()
        demo = null
        usbDevice = null
        link.value = Link.WIFI
    }

    // En dernier : les tâches lancées ici tournent sur d'autres fils et lisent des propriétés
    // déclarées plus haut, qui doivent déjà être initialisées (sinon NullPointerException au démarrage).
    init {
        // Widget d'écran d'accueil tenu à jour (modèle, batterie)
        scope.launch {
            combine(controller.state, controller.properties) { st, p -> (st as? ControllerState.Connected)?.info?.model to p[Prop.BATTERY_LEVEL]?.current }
                .distinctUntilChanged().collect { runCatching { ShutterWidget().updateAll(app) } }
        }
        // Service de premier plan tant qu'un appareil est relié ou qu'une tâche longue tourne.
        // La session ne fait que le démarrer : c'est le service qui s'arrête lui-même, après s'être
        // déclaré au premier plan (un arrêt avant startForeground() ferme l'application).
        // Débranchement du boîtier utilisé : fin de session propre
        scope.launch {
            usb.attached.collect { d -> if (d == null) onUsbDetached() }
        }
        // Fin de série ou erreur (bloc 0.10) : vibration et son, même téléphone en poche ; la fenêtre reste à l'écran
        scope.launch {
            runner.status.collect { st -> if (st is dev.zremote.camera.SequenceStatus.Finished) alertSeriesEnd(st.ok) }
        }
        // Connexion : obturateur électronique (bloc 0.13), hors série en cours
        scope.launch {
            controller.state.collect { st ->
                if (st is ControllerState.Connected && settings.value.electronicShutter && !runner.isRunning) runCatching { controller.setElectronicShutter(true) }
            }
        }
        // Connexion : réglages laissés modifiés par une série (bloc 0.6, 0.7). Série interrompue dans cette session
        // (liaison perdue) : rétablis aussitôt ; laissés par une session morte de l'appli : on demande d'abord.
        scope.launch {
            controller.state.collect { st ->
                if (st !is ControllerState.Connected || runner.isRunning || journal.isEmpty || !journal.belongsTo(st.info.serialNumber)) return@collect
                if (journal.fromPreviousRun) journalPrompt.value = journal.entries()
                else {
                    val back = runCatching { controller.restoreJournal() }.getOrDefault(emptyList())
                    if (back.isNotEmpty()) notes.tryEmit(app.getString(R.string.series_restored, back.joinToString(", ")))
                }
            }
        }
        scope.launch {
            serviceNeeded.distinctUntilChanged().collect { needed ->
                if (needed) runCatching { ContextCompat.startForegroundService(app, Intent(app, SessionService::class.java)) }
            }
        }
    }
}
