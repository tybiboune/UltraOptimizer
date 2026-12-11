package dev.zremote.app.ui

import kotlinx.coroutines.flow.StateFlow

import androidx.compose.ui.graphics.ImageBitmap
import dev.zremote.camera.AutoTransfer
import dev.zremote.camera.BracketPlan
import dev.zremote.camera.ControllerState
import dev.zremote.camera.Histogram
import dev.zremote.camera.IntervalPlan
import dev.zremote.camera.Look
import dev.zremote.camera.LookParams
import dev.zremote.camera.Looks
import dev.zremote.camera.PeakingLevel
import dev.zremote.camera.AfArea
import dev.zremote.camera.AfFrame
import dev.zremote.camera.AfServo
import dev.zremote.camera.AfSubject
import dev.zremote.camera.FocusStackPlan
import dev.zremote.camera.Preset
import dev.zremote.camera.Scene
import dev.zremote.camera.SequenceStatus
import dev.zremote.camera.TransferItem
import dev.zremote.ptp.DevicePropDesc
import dev.zremote.ptp.ObjectInfo
import dev.zremote.ptp.PtpValue

/** Niveau d'interface : Simple (scènes), Avancé (PASM, aides, séquences), Pro (vidéo, studio, automatismes). */
enum class UiLevel { SIMPLE, ADVANCED, PRO;
    val advanced get() = this != SIMPLE
    val label get() = when (this) { SIMPLE -> dev.zremote.app.R.string.level_simple; ADVANCED -> dev.zremote.app.R.string.level_advanced; PRO -> dev.zremote.app.R.string.level_pro }
}

/** TRACKING : le sujet est suivi par l'appli, le boîtier refait le point dessus en continu. */
enum class FocusState { PENDING, OK, FAILED, TRACKING }

data class FocusMark(val nx: Float, val ny: Float, val state: FocusState, val id: Long)

/** Aides visuelles superposées à la visée. */
data class Assists(
    val histogram: Boolean = false,
    val peaking: PeakingLevel? = null,
    val zebra: Boolean = false,
    val falseColor: Boolean = false,
    val lut: Boolean = false,
) {
    val any get() = histogram || peaking != null || zebra || falseColor || lut
}

/** Grille de composition posée sur la visée. */
enum class GridKind { OFF, THIRDS, FOUR, DIAGONALS }

/** Ce que fait un toucher sur la visée. */
enum class TouchMode { FOCUS, FOCUS_SHOT, OFF }

/** Déclenchement à la voix ; [SELFIE] : départ différé de 3 s, annoncé par trois bips et trois vibrations. */
enum class VoiceMode { OFF, ON, SELFIE }

/** Réglages de prise en main, propres à l'application et retenus d'une séance à l'autre. */
data class Handling(
    val grid: GridKind = GridKind.OFF,
    val touch: TouchMode = TouchMode.FOCUS,
    val voice: VoiceMode = VoiceMode.OFF,
    /** Tuiles épinglées du menu rapide, dans l'ordre ; null : le choix par défaut. */
    val favorites: List<String>? = null,
)

/**
 * Looks : celui de la visée, l'intensité de chacun, les looks personnels, et ce que le téléphone garde d'une prise.
 * L'original reste toujours sur la carte ; la version au look est calculée par le téléphone.
 */
data class LookState(
    val current: String = Looks.NATURAL,
    /** Intensité par look, en % (100 par défaut). */
    val intensity: Map<String, Int> = emptyMap(),
    val custom: List<Look> = emptyList(),
    /** Téléphone : version au look et original (sinon le look seul). */
    val keepOriginal: Boolean = true,
    /** Recette du look en cours retouchée et pas encore enregistrée, ou null (non retenue d'une séance à l'autre). */
    val edit: LookParams? = null,
    /** Couleur gardée choisie à la pipette (teinte 0..1), par look à couleur partielle. */
    val pick: Map<String, Float> = emptyMap(),
) {
    val all: List<Look> get() = Looks.BUILT_IN + custom
    fun look(id: String = current): Look = all.firstOrNull { it.id == id } ?: Looks.BUILT_IN[0]
    fun k(id: String = current): Int = intensity[id] ?: 100
    /** Recette appliquée à la visée et aux prises. */
    val params: LookParams get() = edit ?: base()
    /** Recette du look, avec la couleur choisie à la pipette. */
    fun base(id: String = current): LookParams = look(id).params.let { p -> pick[id]?.let { p.copy(pcH = it) } ?: p }
    /** Un look agit sur l'image (sinon la visée et les prises restent telles quelles). */
    val active: Boolean get() = !params.neutral && k() > 0
}

/** Séance studio en cours. */
data class StudioUi(
    val session: String,
    val files: Int,
    val lastFile: String?,
    val uploadTarget: String?,
    val uploadsDone: Int = 0,
    val uploadsPending: Int = 0,
    val uploadsFailed: Int = 0,
)

/** Diagnostic : version, sessions, plantages. */
data class DiagnosticUi(
    val version: String = "", val sessions: Int = 0, val crashes: Int = 0, val crashFreeRate: Double = 100.0, val reports: Int = 0,
    /** Résultat de la dernière vérification de mise à jour (texte) et lien de l'APK si une version plus récente existe. */
    val update: String? = null, val updateUrl: String? = null, val checkingUpdate: Boolean = false,
    /** Essai du boîtier (page « Essai du boîtier ») ; [cycle] : enchaînement mesuré. */
    val probe: ProbeUi = ProbeUi(), val cycle: dev.zremote.camera.ProbeItem? = null,
    /** Décompte du boîtier essayé après l'enchaînement (bloc 1.1). */
    val timer: dev.zremote.camera.ProbeItem? = null,
    val measuring: Boolean = false,
    /** Boîtier connecté : modèle et firmware installé (vide si aucun) pour la vérification du firmware. */
    val camModel: String = "", val camFirmware: String = "",
)

/**
 * Essai du boîtier (docs/maquettes/sonde-boitier.html, sonde-memoire.html) : phases choisies, avancement et journal
 * pendant l'essai, [stopping] après « Arrêter » ; [results] : essais de ce boîtier par liaison (« WIFI », « USB »),
 * enregistrés sur le téléphone ou celui qui vient de finir ; [link] : liaison en cours ; [choosing] : choix des
 * essais montré malgré des résultats (« Refaire l'essai ») ; [offer] : essai proposé à la connexion.
 */
/** Étapes de la recherche d'un réglage : choix, relevé avant, changement à faire sur le boîtier, relevé après, résultat. */
enum class FinderStep { PICK, BEFORE, CHANGE, AFTER, RESULT }

/**
 * Recherche guidée d'un réglage ([dev.zremote.camera.SettingFinder]). [target] : clé du réglage cherché ; [round] 2 : le
 * réglage a été remis comme avant, pour confirmer ; [done]/[total] : avancement d'un relevé ; [changes] : candidats ;
 * [confirmed] : ceux revenus à leur première valeur au tour 2 ; [noisy] : réglages mouvants écartés.
 */
data class FinderUi(
    val step: FinderStep = FinderStep.PICK,
    val target: String? = null,
    val round: Int = 1,
    val done: Int = 0,
    val total: Int = 0,
    val changes: List<dev.zremote.camera.SettingChange> = emptyList(),
    val confirmed: List<dev.zremote.camera.SettingChange> = emptyList(),
    val noisy: Int = 0,
    val failed: Boolean = false,
) {
    val reading: Boolean get() = step == FinderStep.BEFORE && total > 0 || step == FinderStep.AFTER
}

data class ProbeUi(
    val phases: List<dev.zremote.camera.ProbePhase> = emptyList(),
    val running: Boolean = false,
    val progress: dev.zremote.camera.ProbeProgress? = null,
    val log: List<String> = emptyList(),
    val stopping: Boolean = false,
    val results: Map<String, dev.zremote.camera.ProbeRecord> = emptyMap(),
    val link: String = "WIFI",
    val choosing: Boolean = false,
    val offer: dev.zremote.camera.ProbeOffer? = null,
    /** Recherche d'un réglage par comparaison, guidée (null : fermée). */
    val finder: FinderUi? = null,
) {
    /** Avancement d'ensemble (0..1), phase par phase. */
    val fraction: Float get() {
        val p = progress ?: return 0f
        val i = phases.indexOf(p.phase).coerceAtLeast(0)
        val inPhase = if (p.total > 0) p.done.toFloat() / p.total else 0f
        return ((i + inPhase) / phases.size.coerceAtLeast(1)).coerceIn(0f, 1f)
    }
}

/** Boîtier Nikon repéré en Bluetooth LE. */
data class BleDeviceUi(val address: String, val name: String?, val rssi: Int, val payload: String?)

data class BleUi(val scanning: Boolean = false, val devices: List<BleDeviceUi>? = null, val gatt: String? = null)

/** Boîtier supplémentaire (mode routeur). */
data class ExtraCameraUi(val host: String, val status: String, val connected: Boolean)

/** Boîtier trouvé sur le réseau (mDNS, bloc 11.4), pas encore ajouté. */
data class FoundCameraUi(val name: String, val host: String)

enum class UploadKind { NONE, FTP, SMB }

/** Formulaire de séance studio (les mots de passe ne sont jamais enregistrés). */
data class StudioForm(
    val session: String = "Seance",
    val pattern: String = "{session}_{n:0000}",
    val creator: String = "",
    val copyright: String = "",
    val keywords: String = "",
    val formats: AutoTransfer = AutoTransfer.ALL,
    val upload: UploadKind = UploadKind.NONE,
    val host: String = "",
    val port: String = "",
    val user: String = "",
    val password: String = "",
    val path: String = "",
)

data class CameraUi(
    val status: ControllerState = ControllerState.Idle,
    val properties: Map<Int, DevicePropDesc> = emptyMap(),
    val shutterCode: Int? = null,
    val frame: ImageBitmap? = null,
    val overlay: ImageBitmap? = null,
    val histogram: Histogram? = null,
    /** Suggestion d'exposition tirée de l'image (−1 baisser, +1 monter), ou null. */
    /** Conseil d'exposition du moment (levier adapté au mode), ou null. */
    val advice: dev.zremote.camera.ExposureAdvice? = null,
    val assists: Assists = Assists(),
    val handling: Handling = Handling(),
    val fps: Double = 0.0,
    val liveViewOn: Boolean = true,
    val level: UiLevel = UiLevel.SIMPLE,
    val focus: FocusMark? = null,
    /** Zone AF rapportée par le boîtier avec la dernière image de visée. */
    val af: AfFrame? = null,
    /** Repère de la dernière image de visée (zone affichée quand le boîtier agrandit). */
    val space: dev.zremote.camera.LvSpace? = null,
    /** Loupe de mise au point ouverte, ou null. */
    val loupe: LoupeUi? = null,
    /** Mode démo (simulateur intégré). */
    val demo: Boolean = false,
    /** Liaison par câble USB (sinon Wi-Fi ou démo). */
    val usb: Boolean = false,
    val lastCaptureMs: Long? = null,
    /** Vignette de la dernière prise (relecture d'un appui). */
    val lastShot: ImageBitmap? = null,
    /** Looks ; [original] : la visée sans look (avant · après, appui long), quand un look agit. */
    val looks: LookState = LookState(),
    val original: ImageBitmap? = null,
    /** Prises en cours de rendu au look. */
    val lookBusy: Int = 0,
    /** Calcul en cours sur le téléphone (fusion, HDR, ND, double exposition, pinceau lumineux), ou null. */
    val processing: ProcessingUi? = null,
    val capturing: Boolean = false,
    val sequence: SequenceStatus = SequenceStatus.Idle,
    val presets: List<Preset> = emptyList(),
    val geotag: Boolean = false,
    val electronicShutter: Boolean = true,
    /** Secondes restantes du retardateur (décompte en miroir), sinon null. */
    val timerLeft: Int? = null,
    /** Visée coupée par la série en cours (timelapse) : la dernière vue est montrée à la place. */
    val viewAsleep: Boolean = false,
    /** Dynamique de la scène (IL) estimée sur la visée, pour le HDR auto (bloc 3.4) ; null sans visée. */
    val sceneEv: Double? = null,
    /** Pose cumulée : l'empilement en cours, montré sur la visée coupée (bloc 4.6). */
    val stackPreview: androidx.compose.ui.graphics.ImageBitmap? = null,
    /** Dernier test haute ISO de nuit (bloc 4.3). */
    val isoTest: IsoTestUi? = null,
    /** Double exposition en cours (première vue choisie), sinon null. */
    val dexp: DexpUi? = null,
    /** Pinceau lumineux ouvert (dessin ou guide), sinon null. */
    val lightPaint: LightPaintUi? = null,
    /** Déclencheur automatique en cours (bloc 7), sinon null. */
    val auto: AutoUi? = null,
    /** Plage d'empilement en cours de définition (bloc 9.1), sinon null. */
    val stackRange: StackRangeUi? = null,
    /** Réglage prêt appliqué en dernier (scène ou préréglage), effacé dès qu'un réglage change (bloc 10.6). */
    val readyBadge: String? = null,
    /** Sauvegarde choisie, en attente de confirmation : réglages qui changeraient (bloc 11.6). */
    val restorePreview: RestorePreviewUi? = null,
    val control: Boolean? = null,
    val autoTransfer: AutoTransfer = AutoTransfer.OFF,
    val pendingTransfers: Int = 0,
    val recordingSince: Long? = null,
    val studio: StudioUi? = null,
    val extras: List<ExtraCameraUi> = emptyList(),
    /** Découverte des autres boîtiers : trouvés (null : pas encore cherché), recherche en cours. */
    val foundCameras: List<FoundCameraUi>? = null,
    val searchingCameras: Boolean = false,
    /** Écart de synchronisation mesuré au dernier déclenchement groupé (ms). */
    val groupSkewMs: Double? = null,
    val lutName: String? = null,
    val diagnostic: DiagnosticUi = DiagnosticUi(),
    val ble: BleUi = BleUi(),
    /** Zoom optique motorisé du boîtier (appareil Sony) : boutons T/W sur la visée. */
    val opticalZoom: Boolean = false,
) {
    val connected get() = status is ControllerState.Connected
    val sequenceRunning get() = sequence is SequenceStatus.Running
}

data class ConnectUi(
    val ssid: String,
    val host: String,
    val connecting: Boolean,
    val error: String?,
    /** Boîtier branché en USB, pilotable par le câble (nom), ou null. */
    val usbCamera: String? = null,
    val routerMode: Boolean = false,
    /** Réseaux Wi-Fi à proximité (null : pas encore cherchés). */
    val nearby: List<NearbyNetwork>? = null,
    val scanning: Boolean = false,
    /** Clé Wi-Fi retenue pour [ssid] : reconnexion d'un appui. */
    val savedKey: Boolean = false,
    /** Journal daté de la dernière tentative (diagnostic). */
    val log: List<String> = emptyList(),
    /** Cause probable d'une recherche Wi-Fi vide (localisation coupée, permission…). */
    val scanIssue: String? = null,
)

/** Réseau Wi-Fi vu par le téléphone ; [likelyCamera] si son nom ressemble à celui d'un boîtier Nikon. */
data class NearbyNetwork(val ssid: String, val likelyCamera: Boolean) {
    companion object {
        private val CAMERA = Regex("(?i)nikon|\\bz[ _]?[0-9]|^z[_0-9]")
        fun of(ssid: String) = NearbyNetwork(ssid, CAMERA.containsMatchIn(ssid))
        /** Boîtiers probables en tête, puis ordre alphabétique ; sans doublon ni nom vide. */
        fun sorted(ssids: List<String>) = ssids.filter { it.isNotBlank() }.distinct().map(::of)
            .sortedWith(compareByDescending<NearbyNetwork> { it.likelyCamera }.thenBy { it.ssid.lowercase() })
    }
}

data class GalleryUi(
    val handles: List<Int>? = null,
    val error: String? = null,
    val transfers: List<TransferItem> = emptyList(),
    val autoTransfer: AutoTransfer = AutoTransfer.OFF,
    /** Versions au look gardées sur le téléphone, par prise (clé : nom du fichier sans extension, en capitales). */
    val versions: Map<String, List<LookVersion>> = emptyMap(),
    /** Looks proposés pour une nouvelle version. */
    val looks: LookState = LookState(),
    /** Versions en cours de rendu. */
    val rendering: Int = 0,
    /** Empilements de mises au point : première vue (seule dans [handles]) → ses vues, dans l'ordre de prise. */
    val stacks: Map<Int, List<Int>> = emptyMap(),
    /** Look de l'image calculée de chaque groupe ([dev.zremote.app.FUSION]…), par première vue. */
    val stackKinds: Map<Int, String> = emptyMap(),
    /** Photos effacées de la galerie du téléphone, encore sur la carte. */
    val phoneDeleted: List<Int> = emptyList(),
    /** Choix de la première vue d'une double exposition : un toucher sur une photo la prend. */
    val pickingDexp: Boolean = false,
    /** Jours de prise, dans l'ordre de [handles] (la plus récente en tête) ; vide : pas de séparation par jour. */
    val days: List<GalleryDay> = emptyList(),
    /** Lecture des informations des fichiers en cours : (lus, total). */
    val reading: Pair<Int, Int>? = null,
    /** Images calculées sur le téléphone (fusion, HDR, ND, double exposition, pinceau lumineux), la plus récente en tête. */
    val creations: List<GalleryCreation> = emptyList(),
    /** Calcul en cours sur le téléphone, ou null. */
    val processing: ProcessingUi? = null,
    /** Création à ouvrir dès l'arrivée dans la galerie (bouton « Voir » de l'annonce de fin). */
    val focus: GalleryCreation? = null,
    /** Type de chaque fichier de la carte dont les informations sont lues (JPEG, RAW…), pour les filtres. */
    val types: Map<Int, FileKind> = emptyMap(),
    /** Fichiers de la carte dont une copie est sur le téléphone. */
    val onPhone: Set<Int> = emptySet(),
    /** Fichiers rangés sur le téléphone par l'application (Images › ZRemote), le plus récent en tête. */
    val phone: List<PhoneFile> = emptyList(),
    /** Vues de la carte marquées d'un éclair (bloc 7.6). */
    val flashes: Set<Int> = emptySet(),
    /** Séances Studio sur le téléphone (bloc 11.2), l'ouverte en tête. */
    val studioSessions: List<StudioFolderUi> = emptyList(),
    /** Séance ouverte : elle reçoit les vues à la place du transfert automatique. */
    val studioOpen: String? = null,
)

/** Séance Studio de l'onglet Téléphone : dossier, nombre de vues, ouverte ou non. */
data class StudioFolderUi(val name: String, val files: Int, val open: Boolean = false)

/** Type d'un fichier, pour les filtres et les pastilles de la galerie. */
enum class FileKind { JPEG, RAW, HEIF, VIDEO, OTHER;
    companion object {
        fun of(name: String): FileKind = when (name.substringAfterLast('.', "").lowercase(java.util.Locale.ROOT)) {
            "jpg", "jpeg" -> JPEG
            "nef", "nrw" -> RAW
            "hif", "heif", "heic" -> HEIF
            "mov", "mp4" -> VIDEO
            else -> OTHER
        }
    }
}

/**
 * Fichier rangé sur le téléphone par l'application : copie d'un fichier de la carte, version au look ou création
 * ([look] : son identifiant, [creation] : fusion, HDR, ND, double exposition, pinceau lumineux) ; [onCard] : le fichier
 * d'origine est sur la carte en ce moment (copie) ; sinon, il n'existe que sur le téléphone.
 */
data class PhoneFile(
    val id: Long, val name: String, val dateMs: Long = 0, val size: Long = 0, val kind: FileKind = FileKind.of(name),
    val look: String? = null, val creation: Boolean = false, val label: String? = null, val onCard: Boolean = false,
)

/** Calcul en cours sur le téléphone : [name] (fusion, HDR…), avancement [done] / [total] s'il est connu. */
data class ProcessingUi(val name: String, val done: Int = 0, val total: Int? = null)

/** Calcul terminé, annoncé par une fenêtre : réussi ou non, [detail], et la [creation] obtenue (pour « Voir »). */
data class ProcessDoneUi(val ok: Boolean, val name: String, val detail: String, val creation: GalleryCreation? = null)

/** Jour de prise dans la galerie : [date] « AAAAMMJJ » ("" : fichiers pas encore lus), et le nombre de vues qui suivent. */
data class GalleryDay(val date: String, val count: Int)

/** Image calculée gardée sur le téléphone ; [lead] : la photo de la carte qu'elle accompagne, si elle est dans la galerie. */
data class GalleryCreation(val version: LookVersion, val lead: Int?)

/** Version au look d'une photo, enregistrée sur le téléphone : [look] (identifiant) et son nom affiché. */
data class LookVersion(val id: Long, val look: String, val name: String)

/** Fichier en pleine définition montré au zoom : une photo de la carte, ou une version au look du téléphone. */
sealed interface HdSource {
    data class Card(val handle: Int) : HdSource
    data class Version(val id: Long) : HdSource
}

/** Clé des versions d'un fichier de la carte. */
internal fun versionKey(filename: String) = filename.substringBeforeLast('.').uppercase(java.util.Locale.ROOT)

interface CameraActions {
    fun capture()
    /** Déclenchement sans nouvelle mise au point (après une mi-course). */
    fun capture(autofocus: Boolean) { capture() }
    /** Rafale : prises enchaînées jusqu'à l'arrêt ([cancelSequence]). */
    fun startBurst() {}
    /** Aperçu grand format de la dernière prise, ou null. */
    suspend fun lastShotPreview(): ImageBitmap? = null
    fun focusAt(nx: Float, ny: Float)
    fun step(code: Int, delta: Int)
    fun set(code: Int, value: PtpValue)
    fun applyScene(scene: Scene)
    fun setLevel(level: UiLevel)
    fun toggleLiveView()
    fun disconnect()
    fun setAssists(assists: Assists) {}
    fun setHandling(handling: Handling) {}
    /** Toucher « mise au point + photo » : le point à l'endroit touché, puis la vue. */
    fun focusAndCapture(nx: Float, ny: Float) { focusAt(nx, ny); capture() }
    // Looks
    fun setLook(id: String) {}
    fun setLookIntensity(id: String, percent: Int) {}
    /** Recette retouchée en direct (null : revenir à celle du look). */
    fun editLook(params: LookParams?) {}
    /** Crée un look personnel à partir de [params] et le choisit. */
    fun saveLookAs(params: LookParams) {}
    fun deleteLook(id: String) {}
    /** Ambiance d'une photo : choisir une image du téléphone, dont les couleurs et le contraste deviennent un look. */
    fun pickAmbiance() {}
    fun setKeepOriginal(keep: Boolean) {}
    /** Couleur partielle : garder la couleur de l'image au point touché (coordonnées 0..1). */
    fun pickLookColor(nx: Float, ny: Float) {}
    /** Relecture : enregistre la dernière prise avec le look [id]. */
    fun saveShotWithLook(id: String) {}
    /** Comme [saveShotWithLook], avec la recette et l'intensité retouchées après la prise. */
    fun saveShotWithLookAs(id: String, params: LookParams, k: Float) { saveShotWithLook(id) }
    fun openGallery() {}
    /** Retardateur (bloc 1) : délai [seconds], [shots] vues à 1 s d'écart. */
    fun startSelfTimer(seconds: Int, shots: Int = dev.zremote.camera.SelfTimer.DEFAULT_SHOTS) {}
    /** [dayNight] : exposition corrigée vue après vue (jour → nuit), boîtier en mode M. */
    /** [fps] : cadence de l'aperçu vidéo proposé à la fin (bloc 2.10). */
    fun startInterval(plan: IntervalPlan, dayNight: Boolean = false, fps: Int = 25) {}
    /** Calendrier du soleil et de la lune, d'après la position du téléphone (null : pas encore localisé). */
    val sky: StateFlow<SkyUi?> get() = NO_SKY
    /** Localise le téléphone pour le calendrier ; [ask] : demande la permission s'il le faut. */
    fun loadSky(ask: Boolean) {}
    /** [hdr] : vues fusionnées ensuite sur le téléphone. */
    fun startBracket(plan: BracketPlan, hdr: Boolean = false, deghost: Boolean = true) {}
    /** Pose longue simulée : comme une pose de [effectS] s ; [median] : « Effacer les passants », sinon « Lisser ». */
    fun startSimulatedLong(effectS: Int, median: Boolean) {}
    /**
     * Déclencheur automatique (mouvement, éclair, son, visages, geste) ; [maxShots] 0 : sans limite ; [people] : visages
     * et geste ; [perHit] vues par détection (mouvement, éclair, son) ; [test] : essai, détections montrées sans photo ;
     * [nightS] : éclair de nuit, poses de [nightS] s enchaînées (0 : détection sur la visée).
     */
    fun startAutoTrigger(kind: dev.zremote.camera.TriggerKind, sensitivity: Int, cooldownMs: Long, maxShots: Int,
        people: dev.zremote.camera.PeopleRule = dev.zremote.camera.PeopleRule(), perHit: Int = 1, test: Boolean = false, nightS: Int = 0) {}
    /** Seuil du déclencheur en cours, sur sa jauge (1–100). */
    fun autoThreshold(value: Int) {}
    /** Zone de détection du déclencheur en cours (mouvement, éclair). */
    fun autoZone(zone: dev.zremote.camera.TriggerZone) {}
    /** Essai en cours : la surveillance continue, pour de vrai. */
    fun autoGoLive() {}
    fun startLongExposure(seconds: Int, infinity: Boolean = false) {}
    fun startIsoTest() {}
    fun useIsoTest(iso: Int, seconds: Int) {}
    fun startCumulative(totalS: Int, subS: Int) {}
    fun cancelSequence() {}
    /** Pause ou reprise de la série en cours (timelapse). */
    fun pauseSequence() {}
    /** Visée rallumée ([on]) ou coupée pendant un timelapse. */
    fun wakeView(on: Boolean) {}
    fun dismissSequence() {}
    fun savePreset(name: String) {}
    fun applyPreset(preset: Preset) {}
    fun deletePreset(name: String) {}
    fun importPresets() {}
    fun exportPresets() {}
    fun setAutoTransfer(mode: AutoTransfer) {}
    /** Priorité des commandes : téléphone (vrai) ou boîtier. */
    /** Géolocalisation des photos par le téléphone. */
    fun setGeotag(on: Boolean) {}
    /** Obturateur électronique réglé par l'appli à chaque connexion (bloc 0.13). */
    fun setElectronicShutter(on: Boolean) {}
    /** Double exposition : [fromHandle] première vue (photo de la carte), sinon une vue prise maintenant. */
    fun startDoubleExposure(fromHandle: Int? = null, total: Int = 2) {}
    /** Double exposition à partir d'une photo existante : choisie dans la galerie de l'appli, ou ([phone]) du téléphone. */
    fun pickDoubleExposure(phone: Boolean, total: Int = 2) {}
    /** Pose de la première vue : déplacement (fractions de l'image), zoom, rotation (degrés). */
    fun dexpMove(dx: Float, dy: Float, zoom: Float, turn: Float) {}
    fun dexpSettings(settings: dev.zremote.camera.DexpSettings) {}
    /** Pose et réglages conseillés. */
    fun dexpReset() {}
    /** Le geste place la visée ou le montage déjà fait (bloc 6.5). */
    fun dexpSwap() {}
    fun cancelDoubleExposure() {}
    /** Pinceau lumineux : ouvre le dessin sur la visée figée. */
    fun openLightPainting() {}
    /** Remplace le dessin (trait ajouté, annulé, modèle). */
    fun lpDraw(drawing: dev.zremote.camera.LightDrawing) {}
    fun lpSettings(pace: dev.zremote.camera.LpPace, durationS: Int, mirror: Boolean) {}
    /** Pose du pinceau lumineux : sensibilité et ouverture (null : celle du boîtier). */
    fun lpExposure(iso: Int, fNumber: Double?) {}
    /** Autre lampe : taille de la figure dans la scène (m). */
    fun lpScene(sceneM: Double) {}
    /** Calage par la visée (torche allumée, repérée) ouvert ou fermé. */
    fun lpPlacing(on: Boolean) {}
    /** Vue test : pose courte, trace mesurée, ISO et ouverture ajustées. */
    fun lpTestShot() {}
    fun lpFollow(on: Boolean, level: Int) {}
    /** Pose en direct : la caméra frontale montre la lumière cumulée pendant la pose. */
    fun lpLiveBack(on: Boolean) {}
    /** Poses enchaînées ([chain]) de [frameS] s, ou une seule pose. */
    fun lpChain(chain: Boolean, frameS: Float) {}
    /** Réglages du pinceau-téléphone. */
    fun lpBrush(brush: LpBrush) {}
    /** Pinceau-téléphone : visée calibrée, le compte à rebours part. */
    fun lpBrushReady() {}
    /** Pinceau-téléphone : dessin fini (la pose se referme) ; [result] : bilan d'une répétition. */
    fun lpBrushDone(result: LpBrushResult? = null) {}
    /** Relevé de la caméra frontale : position 0..1 (null : rien vu), rapport largeur/hauteur de son image. */
    fun lpSeen(x: Float?, y: Float?, aspect: Float) {}
    fun lpFollowUnavailable() {}
    /** [rehearsal] : le guide se joue sans déclencher ; sinon pose B synchronisée. */
    fun startLightPainting(rehearsal: Boolean) {}
    fun stopLightPainting() {}
    fun closeLightPainting() {}
    // Pro
    fun toggleRecording() {}
    fun importLut() {}
    fun startFocusStack(plan: FocusStackPlan) {}
    /** Empilement par points A et B (bloc 9.1) : [gap] écart en pas, 0 = mesuré sur la visée (9.2). */
    fun openStackRange(gap: Int, settleMs: Int) {}
    /** Point A posé (là où est la mise au point) : les pas comptent dès lors. */
    fun stackRangeA() {}
    /** Mise au point déplacée de [steps] pas (positif : vers l'infini). */
    fun stackRangeMove(steps: Int) {}
    /** Point B posé : la série part de B vers A. */
    fun stackRangeGo() {}
    fun closeStackRange() {}
    fun startStudio(form: StudioForm) {}
    fun stopStudio() {}
    fun reconcileStudio() {}
    fun retryUploads() {}
    fun backupConfig() {}
    fun restoreConfig() {}
    /** Aperçu accepté : la sauvegarde est appliquée. */
    fun confirmRestore() {}
    fun cancelRestore() {}
    fun addCamera(host: String) {}
    fun removeCamera(host: String) {}
    fun captureAll() {}
    fun discoverCameras() {}
    // Finition
    fun shareDiagnostic() {}
    fun clearDiagnostic() {}
    fun sendFeedback() {}
    fun scanBle() {}
    fun checkUpdate() {}
    /** Essai du boîtier selon [options] : réglages toujours rétablis, vues de test effacées de la carte. */
    fun probeCamera(options: dev.zremote.camera.ProbeOptions) {}
    /** Arrêt de l'essai au pas suivant : réglages rétablis, vues effacées, résultats partiels. */
    fun stopProbe() {}
    /** Choix des essais montré ([on]) pour refaire l'essai, ou retour aux résultats. */
    fun chooseProbe(on: Boolean) {}
    /** Recherche d'un réglage par comparaison : ouverte ([on]) ou fermée. */
    fun openFinder(on: Boolean) {}
    /** Réglage cherché choisi ([target] : prerelease, selftimer, raw12, focusshift, other) : passe à la préparation. */
    fun finderPick(target: String) {}
    /** Premier relevé du boîtier (état de départ). */
    fun finderBefore() {}
    /** Second relevé, après le changement fait sur le boîtier, puis comparaison. */
    fun finderAfter() {}
    /** Confirmation : le réglage est remis comme avant sur le boîtier, nouveau relevé et comparaison. */
    fun finderConfirm() {}
    /** Retour au choix du réglage cherché. */
    fun finderRestart() {}
    /** Proposition d'essai écartée pour cette connexion (reproposée à la suivante). */
    fun probeLater() {}
    /** Ne plus proposer l'essai pour ce boîtier. */
    fun probeNever() {}
    /** Mesure de l'enchaînement : 3 vues et une au retardateur, effacées de la carte ensuite. */
    fun measureCycle() {}
    fun openUrl(url: String) {}
    fun exploreBle(address: String) {}
    // Mise au point
    fun setServo(servo: AfServo) {}
    fun setAfArea(area: AfArea) {}
    fun setSubject(subject: AfSubject) {}
    fun autofocusNow() {}
    fun manualFocus(steps: Int) {}
    // Loupe de mise au point (maquette loupe-mise-au-point)
    /** Pincement : un cran de plus ([dir] > 0) ou de moins ; ouvre la loupe sur le point AF, la ferme à la vue entière. */
    fun loupeZoom(dir: Int) {}
    /** Zoom optique d'un cran ([tele] : téléobjectif). */
    fun opticalZoom(tele: Boolean) {}
    /** Double toucher : loupe à 100 % sur ce point (0..1 de l'image entière), ou retour à la vue entière. */
    fun loupeToggle(nx: Float, ny: Float) {}
    /** Glisser dans la loupe : la zone agrandie suit le doigt ([dx], [dy] : fraction de la zone affichée). */
    fun loupePan(dx: Float, dy: Float) {}
    /** Bague et touches de volume : pas moteur vers le lointain (positif) ou le proche, regroupés. */
    fun loupeFocus(steps: Int) {}
    fun closeLoupe() {}
}

/**
 * Loupe de mise au point : cran ([dev.zremote.camera.Loupe.LEVELS]) ; [phone] : le boîtier a refusé son zoom, l'appli
 * agrandit elle-même l'image de visée autour de ([cx], [cy]) (0..1 de l'image entière).
 */
data class LoupeUi(val level: Long, val phone: Boolean = false, val cx: Float = 0.5f, val cy: Float = 0.5f)

interface GalleryActions {
    fun back()
    /** Série à « meilleure photo » : [handle] devient la vue montrée à la place de [lead]. */
    fun seriesFavorite(lead: Int, handle: Int) {}
    /** Suppression qui ne garde que la préférée de chaque série de [handles] (le reste s'efface comme d'habitude). */
    fun deleteKeepingFavorites(handles: List<Int>) {}
    /** La création demandée ([GalleryUi.focus]) est ouverte. */
    fun focusShown() {}
    /** Garder sur la carte les photos effacées du téléphone (ne plus les proposer). */
    fun keepOnCamera(handles: List<Int>) {}
    fun refresh()
    fun download(handle: Int)
    /** Copie plusieurs fichiers de la carte vers le téléphone (JPEG, NEF, vidéos). */
    fun download(handles: List<Int>) { handles.forEach(::download) }
    /** Image d'un fichier du téléphone ([max] pixels sur le grand côté ; NEF : son aperçu intégré). */
    suspend fun phoneImage(file: PhoneFile, max: Int): ImageBitmap? = null
    /** Efface des fichiers du téléphone (ceux de la carte ne bougent pas). */
    fun deletePhone(files: List<PhoneFile>) {}
    fun setAutoTransfer(mode: AutoTransfer)
    fun clearFinished()
    suspend fun thumbnail(handle: Int): ImageBitmap?
    suspend fun info(handle: Int): ObjectInfo?
    /** Aperçu grand format pour la visionneuse ; à défaut, la vignette. */
    suspend fun preview(handle: Int): ImageBitmap? = thumbnail(handle)
    /** Réglages de prise et zone AF lus dans l'EXIF du fichier, ou null. */
    suspend fun shot(handle: Int): dev.zremote.camera.ShotMeta? = null
    /** Supprime des fichiers de la carte (après confirmation). */
    fun delete(handles: List<Int>) {}
    /** Dimensions de l'image en pleine définition de [src] (fichier rapatrié au besoin), ou null si indisponible. */
    suspend fun hdSize(src: HdSource): androidx.compose.ui.unit.IntSize? = null
    /** Zone [region] (pixels de l'image pleine définition) de [src], sous-échantillonnée par [sample] (puissance de 2). */
    suspend fun hdRegion(src: HdSource, region: android.graphics.Rect, sample: Int): ImageBitmap? = null
    /** Image d'une version au look ([max] pixels sur le grand côté). */
    suspend fun versionImage(version: LookVersion, max: Int): ImageBitmap? = null
    /** Rend la photo [handle] au look [look] en pleine définition et l'ajoute à ses versions. */
    fun addLook(handle: Int, look: String) {}
    /** Comme [addLook], avec la recette [params] et l'intensité [k] (0..1) retouchées dans la galerie. */
    fun addLookWith(handle: Int, look: String, params: LookParams, k: Float) { addLook(handle, look) }
    /** Enregistre une recette retouchée comme nouveau look personnel. */
    fun saveLookAs(params: LookParams) {}
    /** Efface une version du téléphone (la photo reste sur la carte). */
    fun deleteVersion(version: LookVersion) {}
    /** La double exposition est proposée (niveau Avancé ou Pro, boîtier relié). */
    val doubleExposureReady: Boolean get() = false
    /** Double exposition avec cette photo comme première vue : retour à la visée. */
    fun doubleExposure(handle: Int) {}
    /** Fin du choix de la première vue d'une double exposition, sans photo choisie. */
    fun cancelPick() {}
}

private val NO_SKY: StateFlow<SkyUi?> = kotlinx.coroutines.flow.MutableStateFlow(null)

/** Calendrier photo du lieu : aujourd'hui et demain, phase de la lune. */
data class SkyUi(val today: dev.zremote.camera.SunDay, val tomorrow: dev.zremote.camera.SunDay, val moon: dev.zremote.camera.MoonPhase) {
    /** Prochain instant (millisecondes) de l'événement [pick], aujourd'hui ou demain, après [now]. */
    fun next(now: Long, pick: (dev.zremote.camera.SunDay) -> java.time.ZonedDateTime?): Long? =
        listOf(today, tomorrow).mapNotNull { pick(it)?.toInstant()?.toEpochMilli() }.firstOrNull { it > now }
}

/**
 * Exposition multiple en cours : [first] vignette du montage déjà fait, [preview] visée fusionnée en direct,
 * [suggestion] réglages conseillés d'après le montage. [loading] : vue en cours de prise ou de lecture ; [waiting] :
 * première vue à prendre (l'utilisateur déclenche). [taken] vues dans le montage sur [total] (bloc 6.3) ; [moveNew] :
 * le geste place la visée plutôt que le montage (bloc 6.5).
 */
data class DexpUi(
    val settings: dev.zremote.camera.DexpSettings = dev.zremote.camera.DexpSettings(),
    val layer: dev.zremote.camera.DexpLayer = dev.zremote.camera.DexpLayer(),
    val suggestion: dev.zremote.camera.DexpSuggestion? = null,
    val first: ImageBitmap? = null,
    val preview: ImageBitmap? = null,
    val loading: Boolean = false,
    val waiting: Boolean = false,
    val total: Int = 2,
    val taken: Int = 0,
    val moveNew: Boolean = false,
    /** Une personne est détourée dans le montage (bloc 6.2) : silhouette par détourage possible. */
    val person: Boolean = false,
) {
    val ready get() = !loading && first != null
}

/**
 * Déclencheur automatique en cours (bloc 7) : [level] mesure sur la jauge et [threshold] seuil (0–100, mouvement, éclair,
 * son), [zone] regardée (mouvement, éclair), [test] essai sans photo et ses détections [hits].
 */
/**
 * Plage d'empilement (bloc 9.1) : [atB] faux, on cherche A (toucher la visée fait la mise au point) ; vrai, A est posé et
 * [steps] compte les pas faits depuis (positif : vers l'infini) ; [limit] : butée atteinte au dernier déplacement.
 * [gap] : écart entre vues en pas (0 : mesuré), [settleMs] : pause avant chaque vue.
 */
data class StackRangeUi(
    val atB: Boolean = false,
    val steps: Int = 0,
    val limit: Boolean = false,
    val gap: Int = 0,
    val settleMs: Int = 300,
)

data class AutoUi(
    val kind: dev.zremote.camera.TriggerKind,
    val level: Int = 0,
    val threshold: Int = dev.zremote.camera.AutoTrigger.DEFAULT_THRESHOLD,
    val zone: dev.zremote.camera.TriggerZone = dev.zremote.camera.TriggerZone.FULL,
    val test: Boolean = false,
    val hits: Int = 0,
)

/**
 * Pinceau lumineux : le dessin, son rythme, la durée voulue du tracé (0 : automatique), le miroir (écran tourné vers le
 * modèle) ; [frame] : visée figée à l'ouverture, fond du dessin ; [run] : guide en cours.
 */
data class LightPaintUi(
    val drawing: dev.zremote.camera.LightDrawing = dev.zremote.camera.LightDrawing(emptyList()),
    val pace: dev.zremote.camera.LpPace = dev.zremote.camera.LpPace.DRAWN,
    val durationS: Int = 0,
    val mirror: Boolean = true,
    /** Réglages de la pose : sensibilité basse et ouverture moyenne, pour que seule la lumière tracée s'inscrive. */
    val iso: Int = 100,
    val fNumber: Double? = 8.0,
    /** Suivi de la lumière réelle par la caméra frontale ; au-delà de la tolérance [followLevel] (0 souple … 2 stricte), on recommence. */
    val follow: Boolean = false,
    val followLevel: Int = 1,
    /** Caméra frontale indisponible (absente ou autorisation refusée). */
    val followUnavailable: Boolean = false,
    /**
     * Pose en direct : le boîtier n'envoie aucune image pendant la pose ; la caméra frontale la reconstitue (lumière
     * cumulée, basse définition), recalée dans le cadre du boîtier, sous le dessin.
     */
    val liveBack: Boolean = true,
    /**
     * Poses enchaînées : au lieu d'une pose B, des vues de [frameS] s prises l'une après l'autre ; chacune paraît sur
     * le téléphone dès qu'elle est enregistrée (la pose se construit sous les yeux, vue du boîtier), et la photo finale
     * est leur fusion sur le téléphone, les temps morts entre vues comblés en suivant le dessin.
     */
    val chain: Boolean = false,
    val frameS: Float = 0.5f,
    val frame: ImageBitmap? = null,
    val run: LpRun? = null,
    /** Le téléphone est la lumière (tenu en main, écran vers l'appareil) ; sinon il guide une autre lampe. */
    val brush: LpBrush = LpBrush(),
    /** Bilan de la dernière répétition au pinceau : trace relevée et score. */
    val brushResult: LpBrushResult? = null,
    /** Autre lampe : taille de la figure dans la scène (m), pour la distance conseillée (bloc 8.1). */
    val sceneM: Double = 2.0,
    /** Focale (équivalent 24 × 36, mm) lue à l'ouverture, ou celle de la dernière photo ; null : inconnue. */
    val focal35: Double? = null,
    /** Visée mesurée à l'ouverture, pour prévoir le fond pendant la pose (bloc 8.3) ; null : pas de mesure. */
    val lv: LpLv? = null,
    /** Calage par la visée en cours (bloc 8.1) : torche allumée, [spot] sa position repérée (fractions du cadre). */
    val placing: Boolean = false,
    val spot: Pair<Float, Float>? = null,
    /** Vue test en cours (bloc 8.2), et son bilan. */
    val testing: Boolean = false,
    val testNote: String? = null,
)

/** Visée mesurée : niveau moyen (0–255) à [s0] s, ISO [iso0], f/[f0]. */
data class LpLv(val mean: Double, val s0: Double, val iso0: Double, val f0: Double)

/**
 * Réglages du pinceau-téléphone : [on] (le téléphone est la lumière), rythme [timed] (minuté : suivre le tempo du
 * dessin ; sinon à son allure), [spanDeg] (angle du bras pour toute la largeur du cadre), couleur [color] (0xRRGGBB) ou
 * [rainbow], [size] de la lumière (0 écran entier, 1 moyenne, 2 fine), guidage par [sound] et [vibrate], tolérance
 * [level] (0 souple … 2 stricte).
 */
data class LpBrush(
    val on: Boolean = true, val timed: Boolean = false, val spanDeg: Int = 70, val color: Int = 0xFFFFFF, val rainbow: Boolean = false,
    val size: Int = 0, val sound: Boolean = true, val vibrate: Boolean = true, val level: Int = 1,
) {
    val tolerance: Float get() = when (level) { 0 -> 0.08f; 2 -> 0.035f; else -> 0.055f }
}

/** Répétition au pinceau : trace (x, y, allumé) et bilan. */
data class LpBrushResult(val trace: List<Triple<Float, Float, Boolean>>, val score: dev.zremote.camera.BrushScore)

/**
 * Guide en cours : [startAtMs] (horloge de [System.nanoTime], en ms) est l'instant 0 du tracé — compte à rebours avant,
 * puis, pour une vraie pose, recalé à l'ouverture de l'obturateur ([open]). [frozenAtMs] : instant figé (captures d'essai).
 */
data class LpRun(
    val plan: dev.zremote.camera.LightPlan,
    val startAtMs: Long,
    val rehearsal: Boolean,
    val open: Boolean,
    val frozenAtMs: Long? = null,
    /** Essai en cours (suivi de la lumière : recommencé après un écart). */
    val attempt: Int = 1,
    /** Suivi : état, et dernière position vue recalée dans le cadre (0..1). */
    val follow: dev.zremote.camera.LpFollow? = null,
    val seen: Pair<Float, Float>? = null,
    /** Recalage de l'image du téléphone dans le cadre du boîtier (voir [dev.zremote.camera.LightFollower.warp]). */
    val warp: List<Float>? = null,
    /** Pose en direct : vues du boîtier cumulées (poses enchaînées) ; sinon celle de la caméra frontale. */
    val liveImage: ImageBitmap? = null,
    /** Poses enchaînées : vues reçues et cumulées. */
    val frames: Int? = null,
    /** Pourquoi l'essai précédent a été annulé. */
    val restarted: dev.zremote.camera.LpFollow? = null,
    /** Pinceau-téléphone : visée calibrée ([armed] : compte à rebours lancé, [startAtMs] valable). */
    val brush: Boolean = false,
    val armed: Boolean = true,
)

/** Test haute ISO (bloc 4.3) : ISO et durée (s) de la vue d'essai, son écart d'exposition (IL). */
data class IsoTestUi(val iso: Int, val seconds: Double, val errEv: Double) {
    /** ISO et durée (s) de la pose à chaque ISO du tableau. */
    val rows: List<Pair<Int, Int>> get() = dev.zremote.camera.IsoTest.rows(iso, seconds, errEv)
}

/** Aperçu d'une restauration (bloc 11.6) : boîtier de la sauvegarde et réglages qui changeraient. */
data class RestorePreviewUi(val model: String, val diffs: List<dev.zremote.camera.RestoreDiff>)
