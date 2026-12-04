package dev.zremote.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL

/** Version publiée plus récente que celle installée. */
data class AvailableUpdate(val versionName: String, val versionCode: Int, val apkUrl: String, val pageUrl: String, val notes: String)

/**
 * Mise à jour par les « Releases » GitHub du dépôt : étiquette z6remote-v<version>, APK nommée
 * zremote-<version>-<code>.apk. Vérification à la demande uniquement (aucun contact automatique).
 */
object UpdateCheck {
    private val apkName = Regex("^zremote-(.+)-(\\d+)\\.apk$")

    /** Version la plus récente dans la réponse de l'API (liste des releases), ou null. */
    fun latest(json: String): AvailableUpdate? {
        val releases = JSONArray(json)
        var best: AvailableUpdate? = null
        for (i in 0 until releases.length()) {
            val r = releases.getJSONObject(i)
            if (r.optBoolean("draft") || !r.optString("tag_name").startsWith("z6remote-v")) continue
            val assets = r.optJSONArray("assets") ?: continue
            for (j in 0 until assets.length()) {
                val a = assets.getJSONObject(j)
                val m = apkName.matchEntire(a.optString("name")) ?: continue
                val u = AvailableUpdate(m.groupValues[1], m.groupValues[2].toInt(), a.optString("browser_download_url"),
                    r.optString("html_url"), r.optString("body").take(500))
                if (best == null || u.versionCode > best.versionCode) best = u
            }
        }
        return best
    }

    /** Interroge GitHub ; null si l'application est à jour. */
    suspend fun check(currentCode: Int, repo: String = BuildConfig.UPDATE_REPO): AvailableUpdate? = withContext(Dispatchers.IO) {
        val c = URL("https://api.github.com/repos/$repo/releases?per_page=20").openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 10_000; c.readTimeout = 10_000
            c.setRequestProperty("Accept", "application/vnd.github+json")
            c.setRequestProperty("User-Agent", "ZRemote")
            if (c.responseCode != 200) error("GitHub ${c.responseCode}")
            latest(c.inputStream.bufferedReader().readText())?.takeIf { it.versionCode > currentCode }
        } finally {
            c.disconnect()
        }
    }
}
