package dev.zremote.camera

/** Dernière version connue d'un firmware : numéro, date de parution et page de téléchargement Nikon. */
data class FirmwareRelease(val version: String, val date: String, val page: String)

enum class FirmwareStatus { UNKNOWN_MODEL, UNKNOWN_VERSION, UP_TO_DATE, AVAILABLE }

/**
 * Firmwares Nikon connus de l'appli (le boîtier n'accepte aucun envoi de fichier par PTP : la mise à jour se fait par la
 * carte). Table mise à jour avec l'appli ; la page Nikon fait foi si une version plus récente est parue entre-temps.
 */
object NikonFirmware {
    private const val Z6III_PAGE = "https://downloadcenter.nikonimglib.com/en/products/629/Z6III.html"
    private val LATEST = mapOf("Z63" to FirmwareRelease("2.01", "2026-10-14", Z6III_PAGE), "Z6III" to FirmwareRelease("2.01", "2026-10-14", Z6III_PAGE))

    private fun key(model: String) = model.filter { it.isLetterOrDigit() }.uppercase()

    fun latest(model: String): FirmwareRelease? = LATEST[key(model)]

    /** « V2.00 », « 2.01 » ou « C:Ver.2.01 » → [2, 0]… ; null si aucun numéro. */
    fun parse(v: String): List<Int>? = Regex("""\d+(?:\.\d+)*""").find(v)?.value?.split('.')?.map { it.toInt() }

    fun status(model: String, current: String): FirmwareStatus {
        val last = latest(model) ?: return FirmwareStatus.UNKNOWN_MODEL
        val cur = parse(current) ?: return FirmwareStatus.UNKNOWN_VERSION
        val new = parse(last.version)!!
        for (i in 0 until maxOf(cur.size, new.size)) {
            val a = cur.getOrElse(i) { 0 }; val b = new.getOrElse(i) { 0 }
            if (a != b) return if (a < b) FirmwareStatus.AVAILABLE else FirmwareStatus.UP_TO_DATE
        }
        return FirmwareStatus.UP_TO_DATE
    }
}
