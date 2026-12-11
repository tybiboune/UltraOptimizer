package dev.zremote.camera

import dev.zremote.ptp.PtpValue
import java.io.File

/**
 * Journal des réglages changés par une série (bloc 0.7) : la valeur d'origine de chaque réglage, notée au premier
 * changement, et le boîtier concerné (numéro de série). Écrit sur disque à chaque changement : si l'appli meurt en pleine
 * série, la connexion suivante au même boîtier propose de tout rétablir. Valeurs numériques seulement (les réglages
 * qu'une série modifie : mode, vitesse, ouverture, ISO, déclenchement, mise au point, obturateur…).
 */
class SettingsJournal(private val file: File?) {
    data class Entry(val code: Int, val original: PtpValue.Num)

    private val lock = Any()
    private var serial: String = ""
    private val entries = LinkedHashMap<Int, PtpValue.Num>()

    /** Vrai si les entrées viennent d'un journal laissé par une session précédente de l'appli (morte en pleine série). */
    @Volatile var fromPreviousRun: Boolean = false
        private set

    init {
        file?.takeIf { it.exists() }?.let { f ->
            runCatching {
                val lines = f.readLines()
                serial = lines.firstOrNull()?.removePrefix("serial=").orEmpty()
                lines.drop(1).forEach { l ->
                    val (c, v) = l.split('=', limit = 2)
                    entries[c.toInt(16)] = PtpValue.Num(v.toLong())
                }
            }.onFailure { entries.clear() }
            fromPreviousRun = entries.isNotEmpty()
        }
    }

    val isEmpty: Boolean get() = synchronized(lock) { entries.isEmpty() }

    /** Réglages à rétablir, dans l'ordre où ils ont été changés. */
    fun entries(): List<Entry> = synchronized(lock) { entries.map { (c, v) -> Entry(c, v) } }

    /** Ces entrées concernent-elles ce boîtier ? (série inconnue : oui, faute de mieux) */
    fun belongsTo(serialNumber: String): Boolean = synchronized(lock) { serial.isEmpty() || serialNumber.isEmpty() || serial == serialNumber }

    /** Note la valeur d'origine de [code], au premier changement seulement ; une valeur non numérique est ignorée. */
    fun record(serialNumber: String, code: Int, original: PtpValue) {
        val n = original as? PtpValue.Num ?: return
        synchronized(lock) {
            if (entries.isEmpty()) serial = serialNumber
            if (code in entries) return
            entries[code] = n
            save()
        }
    }

    /** Réglage rétabli (ou abandonné) : retiré du journal. */
    fun forget(code: Int) = synchronized(lock) { if (entries.remove(code) != null) save() }

    fun clear() = synchronized(lock) { entries.clear(); fromPreviousRun = false; save() }

    private fun save() {
        val f = file ?: return
        runCatching {
            if (entries.isEmpty()) { f.delete(); return }
            val tmp = File(f.path + ".tmp")
            tmp.writeText(buildString {
                appendLine("serial=$serial")
                entries.forEach { (c, v) -> appendLine("%X=%d".format(c, v.value)) }
            })
            if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
        }
    }
}
