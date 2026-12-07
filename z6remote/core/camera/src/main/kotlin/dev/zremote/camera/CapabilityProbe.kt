package dev.zremote.camera

import dev.zremote.ptp.DevicePropDesc
import dev.zremote.ptp.Prop
import dev.zremote.ptp.PropForm
import dev.zremote.ptp.PtpValue
import dev.zremote.ptpip.PtpResponseException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/** Réponse d'un essai de capacité : oui, non, ou impossible à dire d'ici (aucune commande connue, à voir sur le boîtier). */
enum class Verdict { YES, NO, UNKNOWN }

/** Une capacité essayée : [key] nomme le libellé (Tr « probe.<key> »), [detail] les valeurs relevées. */
data class ProbeItem(val key: String, val verdict: Verdict, val detail: String) {
    val label: String get() = Tr.t("probe.$key")
}

/** Espace d'une carte (GetStorageInfo) ; [freeImages] : vues restantes selon le boîtier (-1 : inconnu). */
data class StorageSpace(val id: Int, val label: String, val maxBytes: Long, val freeBytes: Long, val freeImages: Long)

/** Ce que l'essai demande au boîtier : opérations annoncées, lecture et écriture d'un réglage, cartes. */
interface ProbeTarget {
    val operations: Set<Int>
    /** Description d'un réglage ; [PtpResponseException] si le boîtier ne le connaît pas. */
    suspend fun desc(code: Int): DevicePropDesc
    suspend fun set(code: Int, value: PtpValue): PtpValue
    suspend fun storage(): List<StorageSpace>
}

/** Résultat complet : capacités, réglages trouvés par le balayage, cartes. [text] : pour le rapport partagé. */
data class ProbeReport(val items: List<ProbeItem>, val found: Map<Int, DevicePropDesc>, val swept: Int, val storage: List<StorageSpace>) {
    fun text(): String = buildString {
        appendLine("--- Capacités (essai) ---")
        items.forEach { appendLine("${it.label} : ${mark(it.verdict)} ${it.detail}") }
        appendLine("Balayage : ${found.size} réglages sur $swept codes")
        found.toSortedMap().forEach { (c, d) -> appendLine("%X %s".format(c, CapabilityProbe.describe(d))) }
    }

    private fun mark(v: Verdict) = when (v) { Verdict.YES -> "oui"; Verdict.NO -> "non"; Verdict.UNKNOWN -> "?" }
}

/**
 * Essai des capacités du boîtier, pour trancher ce que l'appli peut piloter (mode, retardateur, bracketing, pré-déclenchement,
 * obturateur électronique, réduction du bruit, qualité d'image, cartes…). Le Z6 III n'annonce pas ses réglages : chaque code
 * des plages Nikon est donc essayé ([SWEEP]). Codes nommés d'après libgphoto2 (camlibs/ptp2/ptp.h), à confirmer sur boîtier.
 * Seul [run] avec `writeTest` écrit : il bascule l'obturateur silencieux le temps de relire RAW et ISO, puis le rétablit.
 */
class CapabilityProbe(private val target: ProbeTarget) {

    suspend fun run(writeTest: Boolean = true, onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }): ProbeReport {
        val found = linkedMapOf<Int, DevicePropDesc>()
        SWEEP.forEachIndexed { i, code ->
            try { found[code] = target.desc(code) } catch (_: PtpResponseException) { /* inconnu du boîtier */ }
            if (i % 16 == 15 || i == SWEEP.lastIndex) onProgress(i + 1, SWEEP.size)
        }
        val storage = runCatchingIo { target.storage() }
        val silentTest = if (writeTest) silentWriteTest(found) else null
        return ProbeReport(items(found, storage, silentTest), found, SWEEP.size, storage.orEmpty())
    }

    /** Erreur de protocole (refus) : null ; liaison perdue ou annulation : propagée. */
    private suspend fun <T> runCatchingIo(block: suspend () -> T): T? = try { block() } catch (_: PtpResponseException) { null } catch (_: UnsupportedOperationException) { null }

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

    private fun items(found: Map<Int, DevicePropDesc>, storage: List<StorageSpace>?, silentTest: String?): List<ProbeItem> {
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
        return listOf(
            writable("mode", Prop.EXPOSURE_PROGRAM_MODE, absent = Tr.t("probe.absent")).let {
                if (it.verdict == Verdict.NO) it.copy(detail = Tr.t("probe.mode_dial") + " · " + it.detail) else it
            },
            writable("drive", Prop.STILL_CAPTURE_MODE, STILL_CAPTURE_QUICK),
            writable("self_timer", SELF_TIMER, SELF_TIMER_SHOTS, SELF_TIMER_INTERVAL),
            anyOf("continuous", SPEED_LOW, SPEED_HIGH),
            anyOf("pre_release", PRE_CAPTURE_BEFORE, PRE_CAPTURE_AFTER),
            writable("bracketing", BRACKETING, BRACKET_STEP, BRACKET_PROGRAM, BRACKET_COUNT),
            anyOf("shutter", SILENT, SHUTTER_TYPE),
            (silentTest?.let { ProbeItem("raw_bits", if (RAW_BITS in found) Verdict.YES else Verdict.UNKNOWN, it) }
                ?: writable("raw_bits", RAW_BITS)),
            anyOf("lv_apply", APPLY_LV_SETTING, VIEW_SHOW_EFFECTS),
            writable("nr_long", LONG_EXPOSURE_NR),
            writable("quality", Prop.COMPRESSION_SETTING, RAW_COMPRESSION),
            d(SPECIAL_SHOOTING)?.let { ProbeItem("focus_shift", Verdict.UNKNOWN, Tr.t("probe.no_command") + " · %X %s".format(SPECIAL_SHOOTING, describe(it))) }
                ?: ProbeItem("focus_shift", Verdict.UNKNOWN, Tr.t("probe.no_command")),
            ProbeItem("interval", Verdict.UNKNOWN, Tr.t("probe.no_command")),
            ProbeItem("gps", Verdict.UNKNOWN, Tr.t("probe.no_command")),
            when {
                storage == null -> ProbeItem("storage", Verdict.NO, Tr.t("probe.refused"))
                storage.isEmpty() -> ProbeItem("storage", Verdict.NO, Tr.t("probe.no_card"))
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
