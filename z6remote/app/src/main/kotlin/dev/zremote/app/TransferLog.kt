package dev.zremote.app

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Fichiers copiés du boîtier vers la galerie du téléphone (fichier JSON de l'appli, 2 000 au plus) : de quoi retrouver,
 * sur la carte, une photo que l'on a effacée du téléphone (même prise : numéro, nom et taille identiques).
 */
class TransferLog(private val file: File) {
    data class Entry(val handle: Int, val name: String, val size: Long, val uri: String)

    @Synchronized fun all(): List<Entry> = runCatching {
        if (!file.exists()) return emptyList()
        val a = JSONArray(file.readText())
        List(a.length()) { i -> a.getJSONObject(i).let { o -> Entry(o.getInt("h"), o.getString("n"), o.getLong("s"), o.getString("u")) } }
    }.getOrDefault(emptyList())

    @Synchronized fun add(e: Entry) = save(listOf(e) + all().filterNot { it.handle == e.handle || it.uri == e.uri })

    @Synchronized fun remove(handles: Collection<Int>) {
        if (handles.isEmpty()) return
        val keep = all().filterNot { it.handle in handles }
        save(keep)
    }

    private fun save(list: List<Entry>) = runCatching {
        val a = JSONArray()
        list.take(MAX).forEach { e -> a.put(JSONObject().put("h", e.handle).put("n", e.name).put("s", e.size).put("u", e.uri)) }
        file.writeText(a.toString())
    }

    private companion object { const val MAX = 2_000 }
}
