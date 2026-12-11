package dev.zremote.camera

/** Couleur d'une ligne du contrôle avant départ (bloc 0.1). */
enum class CheckLevel { OK, ADJUSTED, BLOCKING }

/**
 * Une ligne : [title] en gras, [detail] dessous. [override] : action « c'est fait » qui lève le blocage (batterie
 * branchée) ; [fix] : correction proposée par l'appli (intervalle allongé, « suit la lumière »), qui relance le contrôle.
 */
data class PreflightCheck(val key: String, val level: CheckLevel, val title: String, val detail: String, val override: String? = null,
                          val fix: String? = null)

/** Ce qu'une série va demander : vues (null : sans fin), durée (null : jusqu'à l'arrêt). */
data class SeriesPlan(val shots: Int?, val durationMs: Long?)

/**
 * Contrôle avant départ : carte et batterie (bloc 0.1b : insuffisant = averti ET bloqué), puis les réglages que l'outil
 * change le temps de la série ([adjusted], bloc 0.1a : corrigés en silence, rétablis à la fin).
 */
data class Preflight(val title: String, val plan: SeriesPlan, val checks: List<PreflightCheck>, val adjusted: List<String>) {
    val blocked: Boolean get() = checks.any { it.level == CheckLevel.BLOCKING }
    /** La feuille ne s'affiche que s'il y a quelque chose à voir (une ligne non verte). */
    val needsSheet: Boolean get() = checks.any { it.level != CheckLevel.OK }

    /** Blocage levé par l'utilisateur (« C'est branché ») : la ligne passe au vert. */
    fun overridden(key: String): Preflight = copy(checks = checks.map { if (it.key == key && it.override != null) it.copy(level = CheckLevel.OK, override = null) else it })

    companion object {
        /** Consommation supposée du boîtier en série, visée coupée (%/h) : 78 % ≈ 5 h. À affiner sur Z6 III. */
        const val BATTERY_PCT_PER_HOUR = 15.0
        /** En dessous, même une série courte ou sans fin est bloquée. */
        const val BATTERY_FLOOR_PCT = 10

        /** [extra] : lignes propres à l'outil (timelapse…), montrées en tête. */
        fun evaluate(title: String, plan: SeriesPlan, storage: List<StorageSpace>?, batteryPct: Int?, adjusted: List<String> = emptyList(),
                     extra: List<PreflightCheck> = emptyList()): Preflight =
            Preflight(title, plan, extra + listOf(card(plan, storage), battery(plan, batteryPct)), adjusted)

        /** Carte : vues restantes selon le boîtier (à la qualité réglée) contre vues demandées. */
        fun card(plan: SeriesPlan, storage: List<StorageSpace>?): PreflightCheck {
            val cards = storage.orEmpty().filter { it.maxBytes > 0 }
            if (storage == null || cards.isEmpty()) return PreflightCheck("card", CheckLevel.ADJUSTED, Tr.t("pf.card_unknown"), Tr.t("pf.card_unknown_detail"))
            val free = cards.sumOf { it.freeBytes }
            val shotsLeft = cards.filter { it.freeImages >= 0 }.takeIf { it.isNotEmpty() }?.sumOf { it.freeImages }
            val title = Tr.t("pf.card_free", gb(free))
            val need = plan.shots
            return when {
                shotsLeft == null || need == null -> PreflightCheck("card", if (shotsLeft == 0L) CheckLevel.BLOCKING else CheckLevel.OK, title,
                    shotsLeft?.let { Tr.t("pf.card_shots_left", it) } ?: "")
                need > shotsLeft -> PreflightCheck("card", CheckLevel.BLOCKING, title, Tr.t("pf.card_short", need, shotsLeft))
                else -> PreflightCheck("card", CheckLevel.OK, title, Tr.t("pf.card_enough", need, shotsLeft))
            }
        }

        /** Batterie : autonomie estimée ([BATTERY_PCT_PER_HOUR]) contre durée de la série. */
        fun battery(plan: SeriesPlan, pct: Int?): PreflightCheck {
            if (pct == null) return PreflightCheck("battery", CheckLevel.OK, Tr.t("pf.battery_unknown"), "")
            val hoursLeft = pct / BATTERY_PCT_PER_HOUR
            val title = Tr.t("pf.battery", pct)
            val autonomy = Tr.t("pf.battery_autonomy", hours(hoursLeft))
            val need = plan.durationMs?.let { it / 3_600_000.0 }
            return when {
                pct < BATTERY_FLOOR_PCT || (need != null && need > hoursLeft) ->
                    PreflightCheck("battery", CheckLevel.BLOCKING, title, autonomy + " · " + Tr.t("pf.battery_plug"), override = Tr.t("pf.battery_plugged"))
                else -> PreflightCheck("battery", CheckLevel.OK, title, autonomy)
            }
        }

        private fun gb(bytes: Long) = String.format(java.util.Locale.ROOT, "%.1f", bytes / 1e9)

        /** « 1 h 10 », « 45 min ». */
        fun hours(h: Double): String {
            val m = Math.round(h * 60)
            return if (m < 60) "$m min" else "${m / 60} h" + (m % 60).takeIf { it > 0 }?.let { " %02d".format(it) }.orEmpty()
        }
    }
}
