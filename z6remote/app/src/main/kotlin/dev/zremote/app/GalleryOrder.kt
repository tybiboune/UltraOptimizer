package dev.zremote.app

import dev.zremote.app.ui.GalleryDay
import dev.zremote.ptp.ObjectFormat
import dev.zremote.ptp.ObjectInfo

/**
 * Ordre de la galerie : de la prise la plus récente à la plus ancienne, d'après la date de prise de chaque fichier (les
 * numéros d'objet du boîtier ne suivent pas forcément l'ordre de prise). Les dossiers et les fichiers qui ne sont ni des
 * photos ni des vidéos sont écartés.
 */
object GalleryOrder {
    private val MEDIA = setOf("jpg", "jpeg", "nef", "nrw", "hif", "heif", "heic", "tif", "tiff", "mov", "mp4")

    fun isMedia(info: ObjectInfo): Boolean =
        !ObjectFormat.isFolder(info.format) && ObjectFormat.extension(info.format, info.filename) in MEDIA

    /** Date de prise « AAAAMMJJThhmmss » (date de modification à défaut), "" si inconnue. */
    fun date(info: ObjectInfo): String = info.captureDate.ifEmpty { info.modificationDate }.take(15)

    private val NUMBER = Regex("""(\d+)\D*$""")
    private fun number(name: String) = NUMBER.find(name.substringBeforeLast('.'))?.groupValues?.get(1)?.toLongOrNull() ?: -1L

    /**
     * [handles] rangés : d'abord [recent] (prises de la session, la dernière en tête) dont les informations manquent
     * encore ; puis les fichiers lus ([infos]), par date de prise décroissante, puis numéro de fichier, puis numéro
     * d'objet ; enfin ceux pas encore lus, par numéro d'objet décroissant.
     */
    fun order(handles: List<Int>, infos: Map<Int, ObjectInfo>, recent: List<Int> = emptyList()): List<Int> {
        val known = handles.filter { infos[it]?.let(::isMedia) == true }
        val pending = handles.filter { infos[it] == null }
        val fresh = recent.filter { it in pending }
        val rest = pending.filter { it !in fresh }.sortedByDescending { it.toUInt() }
        val sorted = known.sortedWith(
            compareByDescending<Int> { date(infos.getValue(it)) }
                .thenByDescending { number(infos.getValue(it).filename) }
                .thenByDescending { it.toUInt() },
        )
        return fresh + sorted + rest
    }

    /** Jours de prise de [ordered] (dans son ordre) ; les prises de la session pas encore lues ([recent]) sont du jour [today]. */
    fun days(ordered: List<Int>, infos: Map<Int, ObjectInfo>, recent: Collection<Int>, today: String): List<GalleryDay> {
        val days = ArrayList<GalleryDay>()
        for (h in ordered) {
            val d = infos[h]?.let { date(it).take(8) } ?: if (h in recent) today else ""
            if (days.lastOrNull()?.date == d) days[days.lastIndex] = days.last().let { it.copy(count = it.count + 1) } else days += GalleryDay(d, 1)
        }
        return days
    }
}
