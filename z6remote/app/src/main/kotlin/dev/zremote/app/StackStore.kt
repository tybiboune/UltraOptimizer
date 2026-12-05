package dev.zremote.app

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Empilement de mises au point vu dans la galerie comme une seule photo : [lead] (première vue, qui porte la version
 * fusionnée), [members] (vues lisibles, dans l'ordre de prise) et [all] (toutes ses vues, RAW compris, masquées de la
 * grille sauf [lead]). [name] : nom du fichier de [lead], pour reconnaître la carte. [kind] : look de l'image calculée
 * ([FUSION], [HDR], [ND], [DEXP]).
 */
data class StackGroup(val lead: Int, val name: String, val members: List<Int>, val all: List<Int>, val kind: String = FUSION)

/** Empilements mémorisés (fichier JSON de l'appli), les plus récents en tête, 200 au plus. */
class StackStore(private val file: File) {
    fun load(): List<StackGroup> = runCatching {
        if (!file.exists()) return emptyList()
        val a = JSONArray(file.readText())
        List(a.length()) { i ->
            val o = a.getJSONObject(i)
            fun ints(k: String) = o.getJSONArray(k).let { j -> List(j.length()) { j.getInt(it) } }
            StackGroup(o.getInt("lead"), o.optString("name"), ints("members"), ints("all"), o.optString("kind", FUSION))
        }
    }.getOrDefault(emptyList())

    fun save(groups: List<StackGroup>) {
        val a = JSONArray()
        groups.take(MAX).forEach { g ->
            a.put(JSONObject().put("lead", g.lead).put("name", g.name).put("members", JSONArray(g.members)).put("all", JSONArray(g.all)).put("kind", g.kind))
        }
        val tmp = File(file.path + ".tmp")
        tmp.writeText(a.toString())
        tmp.renameTo(file)
    }

    companion object {
        private const val MAX = 200

        /**
         * Vue de la galerie : les vues d'un empilement autres que sa première sont masquées (quand la première est sur la
         * carte), et chaque première vue donne ses vues présentes.
         */
        fun group(handles: List<Int>?, groups: List<StackGroup>): Pair<List<Int>?, Map<Int, List<Int>>> {
            if (handles == null || groups.isEmpty()) return handles to emptyMap()
            val present = handles.toSet()
            val live = groups.filter { it.lead in present }
            val hidden = live.flatMap { g -> g.all.filter { it != g.lead } }.toSet()
            val stacks = live.associate { g -> g.lead to g.members.filter { it in present } }.filterValues { it.size >= 2 }
            return handles.filter { it !in hidden || it in stacks } to stacks
        }
    }
}
