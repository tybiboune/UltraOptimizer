package dev.zremote.camera

import dev.zremote.ptp.DevicePropDesc
import dev.zremote.ptp.PtpValue
import dev.zremote.ptpip.PtpResponseException

/** Nature d'une différence entre deux relevés. */
enum class ChangeKind { CHANGED, APPEARED, DISAPPEARED }

/** Un réglage qui diffère entre « avant » et « après » : [before] / [after] en texte (null : absent de ce relevé). */
data class SettingChange(
    val code: Int, val label: String, val kind: ChangeKind, val before: String?, val after: String?,
    val writable: Boolean, val allowed: String,
) {
    val hex: String get() = "%X".format(code)
}

/**
 * Recherche d'un réglage par comparaison : le boîtier est relevé avant et après un changement fait à la main sur le
 * boîtier ; les réglages qui ont bougé sont les candidats. Les réglages qui bougent d'eux-mêmes (horloge, batterie,
 * pose restante…) sont écartés en relisant deux fois le relevé « avant » ([noisy]). Rien n'est écrit sur le boîtier.
 */
object SettingFinder {
    /** Relevé de [codes] (par défaut tous ceux du balayage) ; les codes inconnus du boîtier sont absents du résultat. */
    suspend fun snapshot(
        codes: Collection<Int> = CapabilityProbe.SWEEP, onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
        read: suspend (Int) -> DevicePropDesc,
    ): Map<Int, DevicePropDesc> {
        val out = linkedMapOf<Int, DevicePropDesc>()
        val list = codes.toList()
        list.forEachIndexed { i, code ->
            try { out[code] = read(code) } catch (_: PtpResponseException) { /* inconnu du boîtier */ }
            if (i % 16 == 15 || i == list.lastIndex) onProgress(i + 1, list.size)
        }
        return out
    }

    /** Réglages dont la valeur diffère entre deux relevés du même état : ils bougent seuls, donc à ignorer. */
    fun noisy(a: Map<Int, DevicePropDesc>, b: Map<Int, DevicePropDesc>): Set<Int> =
        (a.keys intersect b.keys).filter { a.getValue(it).current != b.getValue(it).current }.toSet()

    /** Différences entre [before] et [after], hors [ignore] : réglages modifiables d'abord, puis les moins touffus. */
    fun diff(before: Map<Int, DevicePropDesc>, after: Map<Int, DevicePropDesc>, ignore: Set<Int> = emptySet()): List<SettingChange> {
        fun change(code: Int, kind: ChangeKind, b: DevicePropDesc?, a: DevicePropDesc?): SettingChange {
            val ref = a ?: b!!
            return SettingChange(code, PropFormat.label(code), kind, b?.let { shown(code, it.current) }, a?.let { shown(code, it.current) },
                ref.writable, CapabilityProbe.describe(ref).removePrefix("= ${CapabilityProbe.value(ref.current)}").trim().removeSuffix("rw").removeSuffix("ro").trim())
        }
        val changes = mutableListOf<SettingChange>()
        for (code in (before.keys + after.keys).toSortedSet()) {
            if (code in ignore) continue
            val b = before[code]; val a = after[code]
            when {
                b != null && a != null -> if (b.current != a.current) changes += change(code, ChangeKind.CHANGED, b, a)
                a != null -> changes += change(code, ChangeKind.APPEARED, null, a)
                b != null -> changes += change(code, ChangeKind.DISAPPEARED, b, null)
            }
        }
        return changes.sortedWith(compareBy<SettingChange>({ !it.writable }, { it.kind.ordinal }, { it.code }))
    }

    /** Texte du résultat à partager. */
    fun text(changes: List<SettingChange>, noisyCount: Int): String = buildString {
        appendLine("--- Recherche d'un réglage : ${changes.size} différence(s), $noisyCount réglage(s) mouvant(s) écarté(s) ---")
        changes.forEach { c ->
            appendLine("%s %s : %s → %s %s%s".format(c.hex, c.label, c.before ?: "absent", c.after ?: "absent",
                if (c.writable) "rw" else "ro", if (c.allowed.isNotEmpty()) " " + c.allowed else ""))
        }
    }

    private fun shown(code: Int, v: PtpValue): String = CapabilityProbe.value(v).let { raw ->
        val f = runCatching { PropFormat.format(code, v) }.getOrNull()
        if (f == null || f == raw) raw else "$f ($raw)"
    }
}
