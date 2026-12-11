package dev.zremote.sony

/** Réseau de l'appareil lu dans le QR code affiché par l'appareil (« Ctrl avec smartphone »). */
data class SonyWifi(val ssid: String, val password: String, val model: String?)

/**
 * QR code Wi-Fi d'un appareil Sony. Deux formes : la propre à Sony, `W01:S:<id>;P:<clé>;C:<modèle>;M:<MAC>;`, dont le
 * réseau s'appelle `DIRECT-<id>:<modèle>` (S peut aussi le donner en entier), et la forme Wi-Fi standard
 * `WIFI:T:WPA;S:<réseau>;P:<clé>;;`. Les champs sont séparés par `;`, `\` protège le caractère suivant.
 */
object SonyQr {
    fun parse(text: String): SonyWifi? {
        val t = text.trim()
        if (t.isEmpty() || t.length > 1024) return null
        return when {
            t.startsWith("W01:", ignoreCase = true) -> sony(fields(t.substring(4), colons = false))
            t.startsWith("WIFI:", ignoreCase = true) -> standard(fields(t.substring(5), colons = true))
            else -> null
        }
    }

    private fun sony(f: Map<String, String>): SonyWifi? {
        val s = f["S"]?.trim().orEmpty().ifEmpty { return null }
        val model = f["C"]?.trim()?.ifEmpty { null }
        val ssid = if (!s.startsWith("DIRECT-") && model != null) "DIRECT-$s:$model" else s
        return valid(ssid, f["P"] ?: return null, model ?: modelOf(ssid))
    }

    private fun standard(f: Map<String, String>): SonyWifi? {
        val type = f["T"]?.trim()?.uppercase()
        if (type == "NOPASS" || type == "WEP") return null
        val ssid = f["S"] ?: return null
        return valid(ssid, f["P"] ?: return null, modelOf(ssid))
    }

    private fun modelOf(ssid: String) = ssid.takeIf { it.startsWith("DIRECT-") }?.substringAfter(':', "")?.ifEmpty { null }

    private fun valid(ssid: String, password: String, model: String?): SonyWifi? {
        if (ssid.isEmpty() || ssid.toByteArray().size > 32 || ssid.any { it.code < 32 || it.code == 127 }) return null
        if (password.length !in 8..63 || password.any { it.code !in 32..126 }) return null
        return SonyWifi(ssid, password, model)
    }

    /** Champs `CLÉ:valeur` séparés par `;` ; la première occurrence d'une clé l'emporte. */
    private fun fields(body: String, colons: Boolean): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        val cur = StringBuilder()
        var key: String? = null
        fun end() {
            val k = key
            if (k != null && k.isNotEmpty()) out.putIfAbsent(k.trim().uppercase(), cur.toString())
            key = null; cur.clear()
        }
        var i = 0
        while (i < body.length) {
            val c = body[i]
            when {
                c == '\\' && i + 1 < body.length && (colons || body[i + 1] != ':') -> { cur.append(body[i + 1]); i++ }
                c == ';' -> end()
                c == ':' && key == null -> { key = cur.toString(); cur.clear() }
                else -> cur.append(c)
            }
            i++
        }
        end()
        return out
    }
}
