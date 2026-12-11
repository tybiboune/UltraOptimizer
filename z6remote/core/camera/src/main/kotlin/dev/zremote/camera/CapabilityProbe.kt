package dev.zremote.camera

import dev.zremote.ptp.DevicePropDesc
import dev.zremote.ptp.Prop
import dev.zremote.ptp.PropForm
import dev.zremote.ptp.PtpValue
import dev.zremote.ptpip.PtpResponseException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

/** Réponse d'un essai de capacité : oui, non, ou impossible à dire d'ici (aucune commande connue, à voir sur le boîtier). */
enum class Verdict { YES, NO, UNKNOWN }

/** Groupe d'affichage d'un résultat (écran d'essai du boîtier). */
enum class ProbeGroup { PILOT, RELEASE, SERIES, IMAGE, CARD }

/**
 * Une capacité essayée : [key] nomme le libellé (Tr « probe.<key> »), [detail] les valeurs relevées, [then] ce que l'appli
 * en fait, [count] un nombre de vues (rafales). [decisions] : blocs de docs/decisions-outils.md que le résultat tranche.
 * Enregistré sur le téléphone avec l'essai ([ProbeRecord]).
 */
@Serializable
data class ProbeItem(val key: String, val verdict: Verdict, val detail: String, val then: String? = null, val count: Int? = null) {
    val label: String get() = Tr.t("probe.$key")
    val group: ProbeGroup get() = CapabilityProbe.GROUPS[key] ?: ProbeGroup.IMAGE
    val decisions: String get() = CapabilityProbe.DECISIONS[key].orEmpty()
}

/** Espace d'une carte (GetStorageInfo) ; [freeImages] : vues restantes selon le boîtier (-1 : inconnu). */
data class StorageSpace(val id: Int, val label: String, val maxBytes: Long, val freeBytes: Long, val freeImages: Long)

/** Ce que l'essai demande au boîtier : opérations annoncées, lecture et écriture d'un réglage, cartes, priorité, vues. */
interface ProbeTarget {
    val operations: Set<Int>
    /** Description d'un réglage ; [PtpResponseException] si le boîtier ne le connaît pas. */
    suspend fun desc(code: Int): DevicePropDesc
    suspend fun set(code: Int, value: PtpValue): PtpValue
    suspend fun storage(): List<StorageSpace>
    /** Valeur brute d'un réglage lue sans descripteur (GetDevicePropValue) : octets en petit-boutiste ; null si refusée ou non prise en charge. */
    suspend fun rawValue(code: Int): ByteArray? = null
    /** Réécrit [bytes] (valeur brute) sans descripteur ; vrai si le boîtier accepte. */
    suspend fun setRaw(code: Int, bytes: ByteArray): Boolean = false
    /** Priorité des commandes au téléphone ([host]) ou au boîtier ; false si refusée ou inconnue. */
    suspend fun priority(host: Boolean): Boolean = false
    /** Une vue, sans autofocus ; rend quand le boîtier est de nouveau prêt. */
    suspend fun capture() { throw UnsupportedOperationException() }
    /** Fichiers présents sur les cartes. */
    suspend fun files(): List<Int> = emptyList()
    suspend fun fileName(handle: Int): String = "#%X".format(handle)
    /** Efface des fichiers de la carte ; rend ceux qui n'ont pas pu l'être. */
    suspend fun delete(handles: List<Int>): List<Int> = handles
    /** Équivalent possible du demi-appui : mise au point lancée (AfDrive 0x90C1) ; false si refusé ou absent. */
    suspend fun halfPress(): Boolean = false
    /** Fin du demi-appui (AfDriveCancel 0x9206). */
    suspend fun halfRelease() {}
    /** Attente (le boîtier finit d'enregistrer) ; instantanée en test. */
    suspend fun pause(ms: Long) { delay(ms) }
}

/**
 * Essais à faire. [silent] : bascule passagère de l'obturateur silencieux (RAW, ISO relus). [writes] : écritures
 * réversibles des réglages de [CapabilityProbe.WRITE_TESTS]. [priority] : prise et rendu de la priorité des commandes.
 * [photos] : vues réelles (rafales, bracketing), toutes effacées de la carte ensuite.
 */
data class ProbeOptions(val silent: Boolean = true, val writes: Boolean = true, val priority: Boolean = true, val photos: Boolean = false) {
    companion object {
        /** Essai complet, vues de test comprises : celui proposé à la connexion. */
        val FULL = ProbeOptions(silent = true, writes = true, priority = true, photos = true)
    }
}

enum class ProbePhase { READ, WRITES, PRIORITY, PHOTOS }

/** Avancement : phase, pas faits sur le total de la phase, dernière ligne du journal, réglages touchés et rétablis. */
data class ProbeProgress(val phase: ProbePhase, val done: Int, val total: Int, val line: String? = null, val touched: Int = 0, val restored: Int = 0)

/**
 * Résultat complet : capacités, réglages trouvés par le balayage, cartes ; réglages touchés puis rétablis ([restored])
 * ou non ([unrestored]) ; vues de test prises ([shots]) et celles restées sur la carte faute d'effacement ([leftOnCard]) ;
 * journal ; [stopped] : essai arrêté avant la fin. [text] : pour le rapport partagé.
 */
data class ProbeReport(
    val items: List<ProbeItem>, val found: Map<Int, DevicePropDesc>, val swept: Int, val storage: List<StorageSpace>,
    val restored: List<String> = emptyList(), val unrestored: List<String> = emptyList(), val shots: Int = 0,
    val leftOnCard: List<String> = emptyList(), val log: List<String> = emptyList(), val stopped: Boolean = false,
) {
    fun text(): String = buildString {
        appendLine("--- Capacités (essai) ---")
        items.forEach { appendLine("${it.label} : ${mark(it.verdict)} ${it.detail}") }
        if (restored.isNotEmpty() || unrestored.isNotEmpty()) appendLine("Rétablis : ${restored.joinToString()} ; non rétablis : ${unrestored.joinToString()}")
        if (shots > 0) appendLine("Vues de test : $shots ; restées sur la carte : ${leftOnCard.joinToString().ifEmpty { "aucune" }}")
        log.forEach { appendLine("  $it") }
        appendLine("Balayage : ${found.size} réglages sur $swept codes")
        found.toSortedMap().forEach { (c, d) -> appendLine("%X %s".format(c, CapabilityProbe.describe(d))) }
    }

    private fun mark(v: Verdict) = when (v) { Verdict.YES -> "oui"; Verdict.NO -> "non"; Verdict.UNKNOWN -> "?" }
}

/**
 * Essai des capacités du boîtier, pour trancher ce que l'appli peut piloter (mode, retardateur, bracketing, pré-déclenchement,
 * obturateur électronique, réduction du bruit, qualité d'image, cartes…). Le Z6 III n'annonce pas ses réglages : chaque code
 * des plages Nikon est donc essayé ([SWEEP]). Codes nommés d'après libgphoto2 (camlibs/ptp2/ptp.h), à confirmer sur boîtier.
 * Tout réglage modifié est rétabli, même sur arrêt, erreur ou liaison coupée ; toute vue de test est effacée de la carte.
 */
class CapabilityProbe(private val target: ProbeTarget) {
    /** Réglages modifiés et pas encore rétablis : valeur d'origine. */
    private val touched = linkedMapOf<Int, PtpValue>()
    private val restoredLabels = mutableListOf<String>()
    private val unrestored = mutableListOf<String>()
    private val log = mutableListOf<String>()
    private var touchedCount = 0
    private var onProgress: (ProbeProgress) -> Unit = {}
    private var phase = ProbePhase.READ
    private var step = 0
    private var steps = 0

    /** Lecture, et (si [writeTest]) bascule passagère de l'obturateur silencieux. */
    suspend fun run(writeTest: Boolean = true, onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }): ProbeReport =
        run(ProbeOptions(silent = writeTest, writes = false, priority = false, photos = false)) { p -> if (p.phase == ProbePhase.READ) onProgress(p.done, p.total) }

    /** Essai complet selon [options] ; [stop] vrai : arrêt au pas suivant, réglages rétablis et vues effacées, résultats partiels. */
    suspend fun run(options: ProbeOptions, stop: () -> Boolean = { false }, onProgress: (ProbeProgress) -> Unit): ProbeReport {
        this.onProgress = onProgress
        // Priorité au téléphone d'abord : réglages lus tels que l'appli peut les changer
        if (options.writes || options.priority || options.photos) runCatchingIo { target.priority(true) }
        val found = linkedMapOf<Int, DevicePropDesc>()
        SWEEP.forEachIndexed { i, code ->
            try { found[code] = target.desc(code) } catch (_: PtpResponseException) { /* inconnu du boîtier */ }
            if (i % 16 == 15 || i == SWEEP.lastIndex) emit(ProbePhase.READ, i + 1, SWEEP.size)
        }
        val storage = runCatchingIo { target.storage() }
        var silentTest: String? = null
        val writes = linkedMapOf<String, ProbeItem>()
        var priority: ProbeItem? = null
        val photos = mutableListOf<ProbeItem>()
        var shots = 0
        var left = emptyList<String>()
        var stopped = false
        try {
            if (options.silent && !stop()) silentTest = silentWriteTest(found)
            if (options.writes) {
                begin(ProbePhase.WRITES, WRITE_TESTS.size + 1)
                for ((key, code) in WRITE_TESTS) {
                    if (stop()) { stopped = true; break }
                    writeTest(key, selfTimerCode(key, code, found), found)?.let { writes[key] = it }
                    next()
                }
                if (!stopped && !stop()) {
                    cModeWrites(found).forEach { writes[it.key] = it }
                    directTest()?.let { writes[it.key] = it }
                    next()
                }
            }
            if (options.priority && !stopped && !stop()) {
                begin(ProbePhase.PRIORITY, 1)
                priority = priorityTest(found)
                next()
            }
            if (options.photos && !stopped && !stop()) {
                val r = photoTests(found, stop)
                photos += r.items; shots = r.shots; left = r.left
            }
            if (stop()) stopped = true
        } finally {
            withContext(NonCancellable) { restoreAll() }
        }
        return ProbeReport(items(found, storage, silentTest, writes, priority, photos), found, SWEEP.size, storage.orEmpty(),
            restoredLabels.toList(), unrestored.toList(), shots, left, log.toList(), stopped)
    }

    private fun emit(phase: ProbePhase, done: Int, total: Int, line: String? = null) =
        onProgress(ProbeProgress(phase, done, total, line, touchedCount, restoredLabels.size))

    private fun begin(p: ProbePhase, total: Int) { phase = p; step = 0; steps = total; emit(p, 0, total) }
    private fun next() { step++; emit(phase, step, steps) }
    private fun line(text: String) { log += text; emit(phase, step, steps, text) }

    /** Erreur de protocole (refus) : null ; liaison perdue ou annulation : propagée. */
    private suspend fun <T> runCatchingIo(block: suspend () -> T): T? = try { block() } catch (_: PtpResponseException) { null } catch (_: UnsupportedOperationException) { null }

    /** Valeur affichée : nom connu de la table des réglages, sinon format d'exposition, sinon le nombre. */
    private fun fmt(code: Int, v: PtpValue?): String {
        v ?: return "?"
        CameraSettings.ALL.firstOrNull { it.code == code }?.takeIf { it.choice(v) != null }?.let { return it.label(v) }
        return PropFormat.format(code, v)
    }

    /** Autre valeur permise que la valeur en place ; pour le mode, une des quatre P/S/A/M. */
    private fun otherValue(code: Int, d: DevicePropDesc): PtpValue? {
        val allowed = d.allowedValues(maxRange = 64).orEmpty().filter { it != d.current }
        val preferred = PREFERRED[code].orEmpty().map { PtpValue.Num(it) as PtpValue }.firstOrNull { it in allowed }
        return preferred ?: if (code == Prop.EXPOSURE_PROGRAM_MODE && allowed.isNotEmpty()) null else allowed.firstOrNull()
    }

    /** Écrit [value] dans [code] (valeur d'origine retenue pour la rétablir) ; motif du refus, ou null si accepté. */
    private suspend fun setTouched(code: Int, value: PtpValue, original: PtpValue): String? {
        val fresh = code !in touched
        if (fresh) touched[code] = original
        return try {
            target.set(code, value)
            if (fresh) touchedCount++
            null
        } catch (e: PtpResponseException) {
            // Refusé : rien à rétablir si le réglage n'avait pas déjà été changé
            if (fresh) touched.remove(code)
            "%04X".format(e.code)
        }
    }

    /** Rétablit [code] s'il a été touché, puis vérifie la valeur relue. */
    private suspend fun restore(code: Int) {
        val orig = touched.remove(code) ?: return
        val ok = try {
            target.set(code, orig)
            runCatchingIo { target.desc(code) }?.current?.let { it == orig } ?: true
        } catch (_: PtpResponseException) { false }
        (if (ok) restoredLabels else unrestored) += PropFormat.label(code)
    }

    private suspend fun restoreAll() { touched.keys.toList().forEach { runCatching { restore(it) } } }

    /**
     * Écriture réversible : une autre valeur permise est écrite, relue, puis la valeur d'origine rétablie. Oui seulement
     * si la valeur relue est celle écrite. null si le réglage est absent.
     */
    private suspend fun writeTest(key: String, code: Int, found: Map<Int, DevicePropDesc>): ProbeItem? {
        val d = runCatchingIo { target.desc(code) } ?: found[code] ?: return null
        val other = otherValue(code, d)
            ?: return ProbeItem(key, if (d.writable) Verdict.YES else Verdict.NO, Tr.t("probe.single_value", fmt(code, d.current)), then(key, d.writable))
        val from = fmt(code, d.current); val to = fmt(code, other)
        val refused = setTouched(code, other, d.current)
        val back = if (refused == null) runCatchingIo { target.desc(code) }?.current else null
        if (refused == null) restore(code)
        val ok = refused == null && back == other
        val detail = when {
            refused != null -> Tr.t("probe.write_refused", from, to, refused)
            ok -> Tr.t("probe.write_ok", from, to)
            else -> Tr.t("probe.write_ignored", from, to, fmt(code, back))
        }
        line("${Tr.t("probe.$key")} : $detail")
        return ProbeItem(key, if (ok) Verdict.YES else Verdict.NO, detail, then(key, ok))
    }

    /**
     * Pré-déclenchement sans descripteur : 0x1D025 et 0x1D026 lus par GetDevicePropValue, puis réécrits à l'identique
     * (rien ne change, rien à rétablir). Oui si le boîtier accepte les deux ; null si la lecture directe n'existe pas.
     */
    private suspend fun directTest(): ProbeItem? {
        val parts = mutableListOf<String>()
        var ok = true; var any = false
        for (code in listOf(PRE_CAPTURE_BEFORE, PRE_CAPTURE_AFTER)) {
            val raw = try { target.rawValue(code) } catch (e: PtpResponseException) { parts += "%X lecture refusée %04X".format(code, e.code); ok = false; any = true; continue }
            if (raw == null) { ok = false; continue }
            any = true
            val v = raw.foldIndexed(0L) { i, a, b -> a or ((b.toLong() and 0xFF) shl (8 * i)) }
            val wrote = try { target.setRaw(code, raw) } catch (_: PtpResponseException) { false }
            parts += "%X = %d (%d o), écriture %s".format(code, v, raw.size, if (wrote) "acceptée" else "refusée")
            if (!wrote) ok = false
        }
        if (!any) return null
        val detail = parts.joinToString(" · ")
        line("${Tr.t("probe.pre_direct")} : $detail")
        return ProbeItem("pre_direct", if (ok) Verdict.YES else Verdict.NO, detail)
    }

    /**
     * Mode C (capture haute vitesse+, 7.5) écrit et relu, puis le pré-déclenchement écrit dans ce mode (il n'existe que
     * là) ; tout est rétabli. Rien si le boîtier n'annonce pas de mode C.
     */
    private suspend fun cModeWrites(found: Map<Int, DevicePropDesc>): List<ProbeItem> {
        val drive = Prop.STILL_CAPTURE_MODE
        val d = runCatchingIo { target.desc(drive) } ?: found[drive] ?: return emptyList()
        val c = cMode(d) ?: return emptyList()
        val to = fmt(drive, PtpValue.Num(c)); val from = fmt(drive, d.current)
        val refused = setTouched(drive, PtpValue.Num(c), d.current)
        val back = if (refused == null) runCatchingIo { target.desc(drive) }?.current else null
        val ok = refused == null && back == PtpValue.Num(c)
        val detail = when {
            refused != null -> Tr.t("probe.write_refused", from, to, refused)
            ok -> Tr.t("probe.write_ok", from, to)
            else -> Tr.t("probe.write_ignored", from, to, fmt(drive, back))
        }
        line("${Tr.t("probe.c_mode")} : $detail")
        val items = mutableListOf(ProbeItem("c_mode", if (ok) Verdict.YES else Verdict.NO, detail, Tr.t(if (ok) "probe.then_c_mode_yes" else "probe.then_c_mode_no")))
        if (ok) writeTest("pre_release", PRE_CAPTURE_BEFORE, found)?.let { items += it.copy(detail = "$to · ${it.detail}") }
        restore(drive)
        return items
    }

    /** Une autre valeur écrite puis rétablie ; vrai si relue telle quelle, faux si refusée ou ignorée. */
    private suspend fun writeAndRestore(code: Int): Boolean {
        val d = runCatchingIo { target.desc(code) } ?: return false
        val other = otherValue(code, d) ?: return false
        val refused = setTouched(code, other, d.current)
        if (refused != null) return false
        val back = runCatchingIo { target.desc(code) }?.current
        restore(code)
        return back == other
    }

    /**
     * Priorité des commandes (bloc 12.1) : le téléphone prend la main et écrit la correction d'exposition, la rend au
     * boîtier et réessaie : on sait si le boîtier verrouille ses réglages quand il a la priorité. Le téléphone reprend
     * la main ensuite (suite de l'essai) ; l'appli remet la priorité comme avant à la fin.
     */
    private suspend fun priorityTest(found: Map<Int, DevicePropDesc>): ProbeItem {
        if (runCatchingIo { target.priority(true) } != true) return ProbeItem("priority", Verdict.NO, Tr.t("probe.priority_refused"), Tr.t("probe.then_priority_no"))
        val code = Prop.EXPOSURE_BIAS_COMPENSATION
        val hostWrite = if (code in found) writeAndRestore(code) else null
        val released = runCatchingIo { target.priority(false) } == true
        val cameraWrite = if (released && code in found) writeAndRestore(code) else null
        runCatchingIo { target.priority(true) }
        val detail = listOfNotNull(
            Tr.t(if (released) "probe.priority_both" else "probe.priority_kept"),
            when (hostWrite) { true -> Tr.t("probe.priority_host_ok"); false -> Tr.t("probe.priority_host_refused"); null -> null },
            when (cameraWrite) { false -> Tr.t("probe.priority_locked"); true -> Tr.t("probe.priority_open"); null -> null },
        ).joinToString(" · ")
        line("${Tr.t("probe.priority")} : $detail")
        val ok = hostWrite != false
        return ProbeItem("priority", if (ok) Verdict.YES else Verdict.NO, detail,
            Tr.t(when { !ok -> "probe.then_priority_no"; cameraWrite == true -> "probe.then_priority_open"; else -> "probe.then_priority_auto" }))
    }

    private class Photos(val items: List<ProbeItem>, val shots: Int, val left: List<String>)

    /**
     * Vues réelles : une vue simple (fichiers par vue), une commande en rafale L puis H, un bracketing en rafale ; on
     * compte les fichiers créés. Cadence et bracketing rétablis ; **toutes les vues créées sont effacées de la carte**,
     * même sur arrêt ou erreur (celles qui résistent sont nommées dans le rapport).
     */
    private suspend fun photoTests(found: Map<Int, DevicePropDesc>, stop: () -> Boolean): Photos {
        val tests = 6
        begin(ProbePhase.PHOTOS, tests)
        val before = target.files().toSet()
        val seen = HashSet<Int>()
        val items = mutableListOf<ProbeItem>()
        var shots = 0
        var left = emptyList<String>()
        suspend fun created(): List<Int> {
            target.pause(SETTLE_MS)
            return (target.files().toSet() - before - seen).toList().also { seen += it }
        }
        /** Fichiers créés une fois l'enregistrement fini (compte stable d'un relevé à l'autre, 20 s au plus) : rafales C. */
        suspend fun settled(): List<Int> {
            target.pause(SETTLE_MS)
            var cur = target.files().toSet() - before - seen
            for (i in 0 until 20) {
                target.pause(1_000)
                val again = target.files().toSet() - before - seen
                if (again.size == cur.size) break
                cur = again
            }
            seen += cur
            return cur.toList()
        }
        val drive = Prop.STILL_CAPTURE_MODE
        suspend fun allowed(code: Int, v: Long) = runCatchingIo { target.desc(code) }?.allowedValues(maxRange = 64)?.contains(PtpValue.Num(v)) == true
        suspend fun setDrive(v: Long): String? {
            val d = runCatchingIo { target.desc(drive) } ?: return Tr.t("probe.absent")
            if (d.current == PtpValue.Num(v)) return null
            return setTouched(drive, PtpValue.Num(v), touched[drive] ?: d.current)
        }
        try {
            // Vue simple : combien de fichiers par vue (NEF + JPEG : 2)
            if (found[drive] != null && allowed(drive, 1)) setDrive(1)
            target.capture()
            val perShot = created().size.coerceAtLeast(1)
            shots++
            line(Tr.t("probe.single_shot", perShot))
            next()
            for ((key, v) in listOf("burst_l" to 0x8010L, "burst_h" to 2L)) {
                if (stop()) break
                if (found[drive] == null || !allowed(drive, v)) { items += ProbeItem(key, Verdict.UNKNOWN, Tr.t("probe.absent")); next(); continue }
                val r = setDrive(v)
                if (r != null) { items += ProbeItem(key, Verdict.NO, Tr.t("probe.refused") + " ($r)"); next(); continue }
                val t0 = System.nanoTime()
                target.capture()
                val ms = (System.nanoTime() - t0) / 1_000_000
                val files = created().size
                val frames = (files + perShot - 1) / perShot
                shots += frames
                val detail = Tr.t("probe.burst_detail", frames, ms, files)
                line("${Tr.t("probe.$key")} : $detail")
                items += ProbeItem(key, if (frames > 1) Verdict.YES else Verdict.NO, detail,
                    Tr.t(if (frames > 1) "probe.then_burst_salvo" else "probe.then_burst_one"), count = frames)
                next()
            }
            if (!stop()) {
                val b = runCatchingIo { target.desc(BRACKETING) }
                val on = b?.allowedValues(maxRange = 64)?.firstOrNull { it != b.current && (it as? PtpValue.Num)?.value != 0L }
                if (b == null || on == null) items += ProbeItem("bracket_burst", Verdict.UNKNOWN, Tr.t("probe.absent"))
                else {
                    val refused = setTouched(BRACKETING, on, b.current)
                    if (refused != null) items += ProbeItem("bracket_burst", Verdict.NO, Tr.t("probe.refused") + " ($refused)", Tr.t("probe.then_bracket_app"))
                    else {
                        if (allowed(drive, 0x8010)) setDrive(0x8010)
                        target.capture()
                        val frames = (created().size + perShot - 1) / perShot
                        shots += frames
                        val detail = Tr.t("probe.bracket_detail", frames)
                        line("${Tr.t("probe.bracket_burst")} : $detail")
                        items += ProbeItem("bracket_burst", if (frames >= 3) Verdict.YES else Verdict.NO, detail,
                            Tr.t(if (frames >= 3) "probe.then_bracket_camera" else "probe.then_bracket_app"), count = frames)
                    }
                }
                next()
            }
            if (!stop()) {
                val r = cBurstTests(drive, { setDrive(it) }, { settled() }, stop)
                items += r.items; shots += r.shots
            }
        } catch (e: PtpResponseException) {
            // Déclenchement refusé (carte pleine, pas de mise au point…) : essais photo arrêtés, résultats gardés
            line(Tr.t("probe.refused") + " (%04X)".format(e.code))
        } catch (_: UnsupportedOperationException) {
            line(Tr.t("probe.refused"))
        } finally {
            withContext(NonCancellable) {
                restoreAll()
                target.pause(SETTLE_MS)
                val all = runCatching { target.files() }.getOrDefault(emptyList()).toSet()
                val made = ((all - before) + seen.filter { it in all }).distinct()
                val failed = runCatching { target.delete(made) }.getOrDefault(made)
                left = failed.map { runCatching { target.fileName(it) }.getOrDefault("#%X".format(it)) }
                line(Tr.t("probe.deleted", made.size - failed.size, made.size))
            }
        }
        return Photos(items, shots, left)
    }

    /**
     * Capture haute vitesse+ (7.5, 7.7) : un mode C, 1 s de tampon avant l'appui et 1 s après. Une commande de prise
     * d'abord (la rafale part-elle, les vues d'avant l'appui sont-elles là ?), puis AfDrive en guise de demi-appui,
     * 1,5 s d'attente et une commande : des vues en plus disent que le tampon s'est rempli. Vues effacées avec les autres.
     */
    private suspend fun cBurstTests(drive: Int, setDrive: suspend (Long) -> String?, settled: suspend () -> List<Int>,
                                    stop: () -> Boolean): Photos {
        val items = mutableListOf<ProbeItem>()
        var shots = 0
        val d = runCatchingIo { target.desc(drive) }
        val c = d?.let { cMode(it) }
        if (c == null) {
            items += ProbeItem("c_burst", Verdict.UNKNOWN, Tr.t("probe.absent"))
            items += ProbeItem("half_press", Verdict.UNKNOWN, Tr.t("probe.absent"))
            next(); next()
            return Photos(items, 0, emptyList())
        }
        val fps = CameraSettings.highSpeedFps(c) ?: 30
        val name = fmt(drive, PtpValue.Num(c))
        val refused = setDrive(c)
        if (refused != null) {
            items += ProbeItem("c_burst", Verdict.NO, "$name · " + Tr.t("probe.refused") + " ($refused)", Tr.t("probe.then_c_burst_none"))
            items += ProbeItem("half_press", Verdict.UNKNOWN, Tr.t("probe.refused"))
            next(); next()
            return Photos(items, 0, emptyList())
        }
        val pre = setRelease(PRE_CAPTURE_BEFORE, 10)
        setRelease(PRE_CAPTURE_AFTER, 10)
        val t0 = System.nanoTime()
        target.capture()
        val ms = (System.nanoTime() - t0) / 1_000_000
        val plain = settled().size                     // modes C : JPEG seul, un fichier par vue
        shots += plain
        val detail = Tr.t("probe.c_burst_detail", name, plain, ms, fps)
        line("${Tr.t("probe.c_burst")} : $detail")
        items += ProbeItem("c_burst", if (plain > 1) Verdict.YES else Verdict.NO, detail, Tr.t(when {
            plain <= 1 -> "probe.then_c_burst_none"
            pre && plain >= fps * 3 / 2 -> "probe.then_c_burst_buffer"
            else -> "probe.then_c_burst_after"
        }), count = plain)
        next()
        if (stop()) return Photos(items, shots, emptyList())
        if (!pre || plain <= 1) {
            items += ProbeItem("half_press", Verdict.UNKNOWN, Tr.t(if (!pre) "probe.half_press_no_pre" else "probe.then_c_burst_none"))
        } else {
            val s0 = bufferState()
            val pressed = runCatchingIo { target.halfPress() } == true
            target.pause(1_500)
            val s1 = bufferState()
            try { target.capture() } finally { runCatchingIo { target.halfRelease() } }
            val held = settled().size
            shots += held
            val filled = pressed && held - plain >= fps / 2
            val hd = if (pressed) Tr.t("probe.half_press_detail", held, plain, s0, s1) else Tr.t("probe.half_press_refused")
            line("${Tr.t("probe.half_press")} : $hd")
            items += ProbeItem("half_press", if (filled) Verdict.YES else Verdict.NO, hd,
                Tr.t(if (filled) "probe.then_half_yes" else "probe.then_half_no"), count = held)
        }
        next()
        return Photos(items, shots, emptyList())
    }

    /** Durée du pré-déclenchement ([code] avant / après l'appui) réglée à [tenths] dixièmes de s ; false si impossible. */
    private suspend fun setRelease(code: Int, tenths: Long): Boolean {
        val d = runCatchingIo { target.desc(code) } ?: return false
        if (d.current == PtpValue.Num(tenths)) return true
        if (d.allowedValues(maxRange = 64)?.contains(PtpValue.Num(tenths)) != true) return false
        return setTouched(code, PtpValue.Num(tenths), touched[code] ?: d.current) == null
    }

    /** État du tampon de pré-déclenchement (0x1D05D), ou « ? ». */
    private suspend fun bufferState(): String = runCatchingIo { target.desc(CameraSettings.PRE_CAPTURE_STATE) }?.current?.let { value(it) } ?: "?"

    /**
     * Obturateur silencieux (électronique) basculé, RAW et ISO relus, puis rétabli : dit si le boîtier passe en RAW 12 bits
     * ou limite les ISO en électronique. null si le réglage n'est pas modifiable.
     */
    private suspend fun silentWriteTest(found: Map<Int, DevicePropDesc>): String? {
        val silent = found[SILENT] ?: return null
        if (!silent.writable) return null
        val other = silent.allowedValues().orEmpty().firstOrNull { it != silent.current } ?: return null
        val before = snapshot()
        var restored = false
        try {
            val r = try {
                target.set(SILENT, other)
                Tr.t("probe.silent_test", value(other), before, snapshot())
            } catch (e: PtpResponseException) {
                Tr.t("probe.silent_refused", "%04X".format(e.code))
            }
            restored = withContext(NonCancellable) { runCatching { target.set(SILENT, silent.current) }.isSuccess }
            return if (restored) r else r + " · " + Tr.t("probe.restore_failed")
        } finally {
            // Interrompu (annulation) : le réglage d'origine est rétabli quand même
            if (!restored) withContext(NonCancellable) { runCatching { target.set(SILENT, silent.current) } }
        }
    }

    private suspend fun snapshot(): String {
        val bits = runCatchingIo { target.desc(RAW_BITS) }?.let { "RAW ${value(it.current)}" } ?: "RAW ?"
        val iso = runCatchingIo { target.desc(Prop.EXPOSURE_INDEX) }?.allowedValues()?.mapNotNull { (it as? PtpValue.Num)?.value }
        return bits + (iso?.takeIf { it.isNotEmpty() }?.let { ", ISO ${it.min()}–${it.max()}" } ?: "")
    }

    /** Ce que l'appli fait du résultat d'une écriture. */
    private fun then(key: String, ok: Boolean): String? = when (key) {
        "mode", "drive", "self_timer", "bracketing", "quality", "nr_long" -> Tr.t("probe.then_${key}_" + if (ok) "yes" else "no")
        else -> null
    }

    private fun items(found: Map<Int, DevicePropDesc>, storage: List<StorageSpace>?, silentTest: String?,
                      writes: Map<String, ProbeItem>, priority: ProbeItem?, photos: List<ProbeItem>): List<ProbeItem> {
        fun d(code: Int) = found[code]
        /** Oui si modifiable, non si en lecture seule, ? si absent. */
        fun writable(key: String, code: Int, vararg extra: Int, absent: String = Tr.t("probe.absent")): ProbeItem {
            val p = d(code)
            val detail = (listOf(code) + extra.toList()).mapNotNull { c -> d(c)?.let { "%X %s".format(c, describe(it)) } }.joinToString(" · ")
            return when {
                p == null -> ProbeItem(key, Verdict.UNKNOWN, detail.ifEmpty { absent })
                p.writable -> ProbeItem(key, Verdict.YES, detail)
                else -> ProbeItem(key, Verdict.NO, Tr.t("probe.read_only") + " · " + detail)
            }
        }
        fun anyOf(key: String, vararg codes: Int): ProbeItem {
            val present = codes.filter { it in found }
            if (present.isEmpty()) return ProbeItem(key, Verdict.UNKNOWN, Tr.t("probe.absent"))
            val detail = present.joinToString(" · ") { c -> "%X %s".format(c, describe(found.getValue(c))) }
            return ProbeItem(key, if (present.any { found.getValue(it).writable }) Verdict.YES else Verdict.NO, detail)
        }
        fun written(key: String, fallback: () -> ProbeItem) = writes[key] ?: fallback()
        /** Modes C du mode de déclenchement (0x8100 + vues/s) : le pré-déclenchement n'existe que là. */
        fun preRelease(item: ProbeItem): ProbeItem {
            val fps = d(Prop.STILL_CAPTURE_MODE)?.allowedValues(maxRange = 64).orEmpty()
                .mapNotNull { (it as? PtpValue.Num)?.value?.let(CameraSettings::highSpeedFps) }
            if (fps.isEmpty()) return item
            val modes = "5013 " + fps.joinToString("/") { "C$it" }
            return item.copy(detail = if (item.verdict == Verdict.UNKNOWN) modes else "$modes · ${item.detail}")
        }
        val mode = written("mode") {
            writable("mode", Prop.EXPOSURE_PROGRAM_MODE).let { if (it.verdict == Verdict.NO) it.copy(detail = Tr.t("probe.mode_dial") + " · " + it.detail) else it }
        }.let { if (it.verdict == Verdict.NO && writes["mode"] != null) it.copy(detail = it.detail + " · " + Tr.t("probe.mode_dial")) else it }
        return listOfNotNull(
            mode,
            priority,
            written("drive") { writable("drive", Prop.STILL_CAPTURE_MODE, STILL_CAPTURE_QUICK) },
            written("self_timer") { writable("self_timer", selfTimerCode("self_timer", SELF_TIMER, found), SELF_TIMER_SHOTS, SELF_TIMER_INTERVAL) },
            if (photos.none { it.key.startsWith("burst") }) anyOf("continuous", SPEED_LOW, SPEED_HIGH) else null,
        ) + photos.filter { it.key.startsWith("burst") } + listOfNotNull(
            writes["c_mode"],
            preRelease(written("pre_release") { anyOf("pre_release", PRE_CAPTURE_BEFORE, PRE_CAPTURE_AFTER, CameraSettings.PRE_CAPTURE_STATE) }),
            writes["pre_direct"],
        ) + photos.filter { it.key == "c_burst" || it.key == "half_press" } + listOfNotNull(
            written("bracketing") { writable("bracketing", BRACKETING, BRACKET_STEP, BRACKET_PROGRAM, BRACKET_COUNT) },
        ) + photos.filter { it.key == "bracket_burst" } + listOf(
            d(SPECIAL_SHOOTING)?.let { ProbeItem("focus_shift", Verdict.UNKNOWN, Tr.t("probe.no_command") + " · %X %s".format(SPECIAL_SHOOTING, describe(it))) }
                ?: ProbeItem("focus_shift", Verdict.UNKNOWN, Tr.t("probe.no_command")),
            ProbeItem("interval", Verdict.UNKNOWN, Tr.t("probe.no_command")),
            anyOf("shutter", SILENT, SHUTTER_TYPE),
            (silentTest?.let { ProbeItem("raw_bits", if (RAW_BITS in found) Verdict.YES else Verdict.UNKNOWN, it) }
                ?: writable("raw_bits", RAW_BITS)),
            anyOf("lv_apply", APPLY_LV_SETTING, VIEW_SHOW_EFFECTS),
            written("nr_long") { writable("nr_long", LONG_EXPOSURE_NR) },
            written("quality") { writable("quality", Prop.COMPRESSION_SETTING, RAW_COMPRESSION) },
            ProbeItem("gps", Verdict.UNKNOWN, Tr.t("probe.no_command")),
            when {
                storage == null -> ProbeItem("storage", Verdict.NO, Tr.t("probe.refused"))
                storage.isEmpty() -> ProbeItem("storage", Verdict.NO, Tr.t("probe.no_card"))
                storage.all { it.maxBytes <= 0 && it.freeImages < 0 } -> ProbeItem("storage", Verdict.UNKNOWN,
                    storage.joinToString(" · ") { Tr.t("probe.card_unknown", it.label.ifBlank { "%X".format(it.id) }) })
                else -> ProbeItem("storage", Verdict.YES, storage.joinToString(" · ") { s ->
                    Tr.t("probe.card", s.label.ifBlank { "%X".format(s.id) }, gb(s.freeBytes), gb(s.maxBytes)) +
                        (if (s.freeImages >= 0) " " + Tr.t("probe.card_shots", s.freeImages) else "")
                })
            },
        )
    }

    companion object {
        // Codes Nikon (libgphoto2, camlibs/ptp2/ptp.h)
        const val SELF_TIMER = 0xD063
        /** Délai du retardateur (s : 0, 2, 5, 10, 20, 30) sur le Z6 III, où D063 est absent : candidat, à confirmer sur le boîtier. */
        const val SELF_TIMER_DELAY = 0xD06A
        const val SELF_TIMER_SHOTS = 0xD0F5
        const val SELF_TIMER_INTERVAL = 0xD0FE
        const val STILL_CAPTURE_QUICK = 0xD0F6
        const val SPEED_LOW = 0xD068
        const val SPEED_HIGH = 0xD186
        const val LONG_EXPOSURE_NR = 0xD06B
        const val RAW_COMPRESSION = 0xD016
        const val BRACKETING = 0xD0C0
        const val BRACKET_STEP = 0xD0C1
        const val BRACKET_PROGRAM = 0xD0C2
        const val BRACKET_COUNT = 0xD0C3
        const val RAW_BITS = 0xD149
        const val APPLY_LV_SETTING = 0xD17B
        const val SHUTTER_TYPE = 0xD20D
        const val SILENT = 0xD315
        const val SPECIAL_SHOOTING = 0x1D002
        const val PRE_CAPTURE_BEFORE = 0x1D025
        const val PRE_CAPTURE_AFTER = 0x1D026
        const val VIEW_SHOW_EFFECTS = 0x1D036

        /**
         * Version de la batterie d'essais. **À monter à chaque changement de la reconnaissance des codes** (essai ou code
         * ajouté, modifié, retiré) : l'essai complet est alors reproposé à la connexion suivante de chaque boîtier, même
         * refusé avant ([ProbeOffer.decide]). Ce qu'apporte chaque version : Tr « probe.news_<version> ».
         * 1 : essai d'origine. 2 : modes C (C30/C60/C120), pré-déclenchement écrit, rafale C, demi-appui (AfDrive).
         */
        const val VERSION = 3

        /** Mode C à essayer parmi ceux du boîtier : C30 d'abord (rafale courte), sinon le plus lent. */
        internal fun cMode(d: DevicePropDesc): Long? {
            val c = d.allowedValues(maxRange = 64).orEmpty().mapNotNull { (it as? PtpValue.Num)?.value }.filter { CameraSettings.highSpeedFps(it) != null }
            return c.firstOrNull { it == 0x811EL } ?: c.minOrNull()
        }

        /** Laisse le boîtier enregistrer une vue avant de compter les fichiers. */
        const val SETTLE_MS = 1_500L

        /** Réglage du retardateur : [SELF_TIMER], sinon [SELF_TIMER_DELAY] s'il est annoncé ; autres capacités inchangées. */
        internal fun selfTimerCode(key: String, code: Int, found: Map<Int, DevicePropDesc>): Int =
            if (key == "self_timer" && code !in found && SELF_TIMER_DELAY in found) SELF_TIMER_DELAY else code

        /** Écritures réversibles essayées : capacité et réglage. */
        val WRITE_TESTS: List<Pair<String, Int>> = listOf(
            "mode" to Prop.EXPOSURE_PROGRAM_MODE, "drive" to Prop.STILL_CAPTURE_MODE, "self_timer" to SELF_TIMER,
            "bracketing" to BRACKETING, "quality" to Prop.COMPRESSION_SETTING, "nr_long" to LONG_EXPOSURE_NR,
        )

        /** Valeurs essayées en priorité : modes P/S/A/M (pas les scènes), vue par vue ou rafale L. */
        private val PREFERRED: Map<Int, List<Long>> = mapOf(
            Prop.EXPOSURE_PROGRAM_MODE to listOf(4L, 3L, 2L, 1L), Prop.STILL_CAPTURE_MODE to listOf(0x8010L, 1L),
        )

        /** Blocs de docs/decisions-outils.md tranchés par chaque capacité. */
        val DECISIONS: Map<String, String> = mapOf(
            "mode" to "3.2 · 4.1 · 10.1", "priority" to "12.1", "drive" to "0.1", "self_timer" to "1.1", "continuous" to "0.1",
            "burst_l" to "0.1", "burst_h" to "0.1", "pre_release" to "7.5 · 7.7", "pre_direct" to "7.5 · 7.7", "c_mode" to "7.5", "c_burst" to "7.5 · 7.7", "half_press" to "7.5 · 7.7", "camera_timer" to "1.1", "cycle" to "2",
            "bracketing" to "3.1", "bracket_burst" to "3.1", "focus_shift" to "9.3", "interval" to "0.6",
            "shutter" to "0.13 · 2.8 · 9.4", "raw_bits" to "2.8", "lv_apply" to "6.1", "nr_long" to "4.4", "quality" to "5.4",
            "gps" to "12.4", "storage" to "0.1",
        )

        /** Groupe d'affichage de chaque capacité. */
        val GROUPS: Map<String, ProbeGroup> =
            listOf("mode", "priority").associateWith { ProbeGroup.PILOT } +
                listOf("drive", "self_timer", "continuous", "burst_l", "burst_h", "c_mode", "pre_release", "pre_direct", "c_burst", "half_press", "camera_timer", "cycle").associateWith { ProbeGroup.RELEASE } +
                listOf("bracketing", "bracket_burst", "focus_shift", "interval").associateWith { ProbeGroup.SERIES } +
                listOf("shutter", "raw_bits", "lv_apply", "nr_long", "quality", "gps").associateWith { ProbeGroup.IMAGE } +
                mapOf("storage" to ProbeGroup.CARD)

        /** Codes essayés : standard (0x5000…), Nikon (0xD000…0xD3FF) et Nikon étendus (0x1D000…0x1D0FF). */
        val SWEEP: List<Int> = (0x5000..0x5020) + (0xD000..0xD3FF) + (0x1D000..0x1D0FF)

        fun value(v: PtpValue): String = (v as? PtpValue.Num)?.value?.let { if (it > 0xFFFF) "0x%X".format(it) else it.toString() } ?: v.toString()

        /** « = valeur [permises] rw » : de quoi identifier un réglage dans le rapport. */
        fun describe(d: DevicePropDesc): String {
            val allowed = when (val f = d.form) {
                is PropForm.Enumeration -> f.values.take(24).joinToString(",", "[", if (f.values.size > 24) ",…]" else "]") { value(it) }
                is PropForm.Range -> "[${value(f.min)}..${value(f.max)}/${value(f.step)}]"
                else -> ""
            }
            return "= ${value(d.current)} $allowed ${if (d.writable) "rw" else "ro"}".replace("  ", " ")
        }

        private fun gb(bytes: Long) = String.format(java.util.Locale.ROOT, "%.1f", bytes / 1e9)

        /**
         * Enchaînement de [count] vues prises l'une après l'autre : durée de la commande, durée jusqu'à la vue enregistrée,
         * et l'écart entre deux vues une fois la pose ([exposureS]) déduite.
         */
        suspend fun measureCycle(count: Int, exposureS: Double?, capture: suspend () -> CaptureTiming, clock: () -> Long = { System.nanoTime() / 1_000_000 }): ProbeItem {
            val starts = ArrayList<Long>()
            val timings = ArrayList<CaptureTiming>()
            repeat(count) { starts += clock(); timings += capture() }
            val end = clock()
            val cycles = (1 until count).map { starts[it] - starts[it - 1] } + listOf(end - starts.last())
            val avg = cycles.average().toLong()
            val gap = (avg - ((exposureS ?: 0.0) * 1000).toLong()).coerceAtLeast(0)
            return ProbeItem("cycle", Verdict.YES, Tr.t("probe.cycle_detail", count, timings.map { it.commandMs }.average().toLong(), avg, gap))
        }
    }
}
