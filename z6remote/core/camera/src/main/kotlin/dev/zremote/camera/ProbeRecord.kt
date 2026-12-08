package dev.zremote.camera

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Essai du boîtier enregistré sur le téléphone : un par boîtier (modèle et numéro de série) et par liaison ([link] :
 * « WIFI » ou « USB »), le plus récent. [found] : réglages trouvés par le balayage (code → valeur, valeurs permises,
 * rw / ro), pour le rapport et la comparaison des liaisons. [stopped] : essai arrêté avant la fin, montré mais pas
 * enregistré. [at] : date de l'essai (ms depuis 1970).
 */
@Serializable
data class ProbeRecord(
    val model: String, val serial: String, val firmware: String, val link: String, val at: Long,
    val items: List<ProbeItem>, val found: Map<Int, String> = emptyMap(), val swept: Int = 0,
    val restored: List<String> = emptyList(), val unrestored: List<String> = emptyList(),
    val shots: Int = 0, val leftOnCard: List<String> = emptyList(), val stopped: Boolean = false,
) {
    fun text(): String = buildString {
        appendLine("--- Essai du boîtier : $model $serial, firmware $firmware, $link${if (stopped) " (arrêté)" else ""} ---")
        items.forEach { appendLine("${it.label} : ${mark(it.verdict)}${it.count?.let { n -> " ($n)" }.orEmpty()} ${it.detail}") }
        if (restored.isNotEmpty() || unrestored.isNotEmpty()) appendLine("Rétablis : ${restored.joinToString()} ; non rétablis : ${unrestored.joinToString()}")
        if (shots > 0) appendLine("Vues de test : $shots ; restées sur la carte : ${leftOnCard.joinToString().ifEmpty { "aucune" }}")
        appendLine("Balayage : ${found.size} réglages sur $swept codes")
        found.toSortedMap().forEach { (c, d) -> appendLine("%X %s".format(c, d)) }
    }

    private fun mark(v: Verdict) = when (v) { Verdict.YES -> "oui"; Verdict.NO -> "non"; Verdict.UNKNOWN -> "?" }

    companion object {
        /** Essai qui vient de finir, mis en forme pour être enregistré. */
        fun of(r: ProbeReport, model: String, serial: String, firmware: String, link: String, at: Long) = ProbeRecord(
            model, serial, firmware, link, at, r.items, r.found.mapValues { CapabilityProbe.describe(it.value) }, r.swept,
            r.restored, r.unrestored, r.shots, r.leftOnCard, r.stopped,
        )
    }
}

/** Une capacité dont le résultat change d'une liaison à l'autre : [a] et [b] (null : pas essayée sur cette liaison). */
data class ProbeDiff(val key: String, val a: ProbeItem?, val b: ProbeItem?)

/**
 * Deux essais du même boîtier par deux liaisons : capacités au résultat différent (réponse ou nombre de vues ; les
 * valeurs relevées, comme la place libre, changent d'elles-mêmes et ne comptent pas), capacités identiques, et
 * réglages trouvés d'un seul côté ou modifiables d'un seul côté.
 */
class ProbeComparison(val a: ProbeRecord, val b: ProbeRecord) {
    val diffs: List<ProbeDiff>
    val same: List<ProbeItem>
    init {
        val keys = (a.items.map { it.key } + b.items.map { it.key }).distinct()
        val byA = a.items.associateBy { it.key }; val byB = b.items.associateBy { it.key }
        val d = ArrayList<ProbeDiff>(); val s = ArrayList<ProbeItem>()
        for (k in keys) {
            val x = byA[k]; val y = byB[k]
            if (x != null && y != null && x.verdict == y.verdict && x.count == y.count) s += x else d += ProbeDiff(k, x, y)
        }
        diffs = d; same = s
    }
    /** Réglages trouvés seulement par [a], seulement par [b]. */
    val onlyA: List<Int> get() = (a.found.keys - b.found.keys).sorted()
    val onlyB: List<Int> get() = (b.found.keys - a.found.keys).sorted()
    /** Réglages trouvés des deux côtés mais modifiables d'un seul. */
    val writableDiff: List<Int> get() = a.found.keys.intersect(b.found.keys).filter { rw(a.found.getValue(it)) != rw(b.found.getValue(it)) }.sorted()

    private fun rw(d: String) = d.trimEnd().endsWith(" rw")
}

/**
 * Essais enregistrés dans [dir] : un fichier par boîtier et liaison, plus la liste des boîtiers pour lesquels l'essai
 * ne doit plus être proposé.
 */
class ProbeStore(private val dir: File) {
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true }

    private fun safe(s: String) = s.replace(Regex("[^A-Za-z0-9_-]"), "_").ifEmpty { "_" }
    private fun camera(model: String, serial: String) = safe(model) + "-" + safe(serial)
    private fun file(model: String, serial: String, link: String) = File(dir, "${camera(model, serial)}-${safe(link)}.json")
    private val declinedFile get() = File(dir, "declined.txt")

    @Synchronized
    fun load(model: String, serial: String, link: String): ProbeRecord? =
        runCatching { json.decodeFromString(ProbeRecord.serializer(), file(model, serial, link).readText()) }.getOrNull()

    /** Essais de ce boîtier, toutes liaisons. */
    @Synchronized
    fun all(model: String, serial: String): List<ProbeRecord> {
        val prefix = camera(model, serial) + "-"
        return dir.listFiles { f -> f.name.startsWith(prefix) && f.name.endsWith(".json") }.orEmpty().sortedBy { it.name }
            .mapNotNull { f -> runCatching { json.decodeFromString(ProbeRecord.serializer(), f.readText()) }.getOrNull() }
    }

    /** Enregistre l'essai (remplace le précédent de ce boîtier et de cette liaison) ; un essai arrêté n'est pas gardé. */
    @Synchronized
    fun save(r: ProbeRecord): Boolean {
        if (r.stopped) return false
        dir.mkdirs()
        val f = file(r.model, r.serial, r.link)
        val tmp = File(dir, f.name + ".tmp")
        tmp.writeText(json.encodeToString(ProbeRecord.serializer(), r))
        return tmp.renameTo(f) || run { f.delete(); tmp.renameTo(f) }
    }

    @Synchronized
    fun declined(model: String, serial: String): Boolean =
        runCatching { declinedFile.readLines() }.getOrDefault(emptyList()).contains(camera(model, serial))

    /** Ne plus proposer l'essai pour ce boîtier. */
    @Synchronized
    fun decline(model: String, serial: String) {
        if (declined(model, serial)) return
        dir.mkdirs()
        declinedFile.appendText(camera(model, serial) + "\n")
    }
}

/** Pourquoi l'essai est proposé à la connexion. */
enum class ProbeOfferKind { FIRST, OTHER_LINK, FIRMWARE }

/**
 * Proposition d'essai à la connexion de [model] par [link] : [FIRST] jamais essayé (ni par une autre liaison),
 * [OTHER_LINK] essayé seulement par [otherLink], [FIRMWARE] essayé sous [oldFirmware], boîtier passé en [firmware].
 */
data class ProbeOffer(val kind: ProbeOfferKind, val model: String, val link: String, val firmware: String,
                      val otherLink: String? = null, val oldFirmware: String? = null) {
    companion object {
        /**
         * Que proposer à la connexion : rien si l'essai de cette liaison est à jour ou si le boîtier a été refusé
         * ([declined]) ; [records] : essais enregistrés de ce boîtier, toutes liaisons.
         */
        fun decide(model: String, firmware: String, link: String, records: List<ProbeRecord>, declined: Boolean): ProbeOffer? {
            if (declined) return null
            val mine = records.firstOrNull { it.link == link }
            return when {
                mine == null -> records.firstOrNull()?.let { ProbeOffer(ProbeOfferKind.OTHER_LINK, model, link, firmware, otherLink = it.link) }
                    ?: ProbeOffer(ProbeOfferKind.FIRST, model, link, firmware)
                mine.firmware != firmware -> ProbeOffer(ProbeOfferKind.FIRMWARE, model, link, firmware, oldFirmware = mine.firmware)
                else -> null
            }
        }
    }
}
