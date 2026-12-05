package dev.zremote.ptpip

import java.io.ByteArrayOutputStream

/**
 * mDNS minimal pour `_ptp._tcp.local` : les Nikon Z y annoncent leur service PTP/IP et l'état d'appairage du profil
 * (TXT `apps=PAIR` : appairage requis ; `apps=$DSC` : appairé), d'après libgphoto2 #1314.
 * Requête envoyée depuis un port quelconque : réponse « legacy unicast » vers ce port (RFC 6762 §6.7).
 */
object Mdns {
    const val PTP_SERVICE = "_ptp._tcp.local"
    const val ADDRESS = "224.0.0.251"
    const val PORT = 5353

    data class Service(
        val instance: String,
        val host: String? = null,
        val ip: String? = null,
        val port: Int? = null,
        val txt: Map<String, String> = emptyMap(),
    ) {
        /** Vrai : appairage requis ; faux : appairé ; null : inconnu. */
        val needsPairing: Boolean? get() = txt["apps"]?.let { it.contains("PAIR", ignoreCase = true) }
        override fun toString() = "$instance ${ip ?: host ?: "?"}:${port ?: "?"} " + txt.entries.joinToString(" ") { "${it.key}=${it.value}" }
    }

    fun query(name: String = PTP_SERVICE, id: Int = 0): ByteArray {
        val o = ByteArrayOutputStream()
        fun u16(v: Int) { o.write(v shr 8 and 0xFF); o.write(v and 0xFF) }
        u16(id); u16(0); u16(1); u16(0); u16(0); u16(0)
        name.split('.').filter { it.isNotEmpty() }.forEach { l -> val b = l.toByteArray(); o.write(b.size); o.write(b) }
        o.write(0); u16(12); u16(1) // PTR, IN
        return o.toByteArray()
    }

    private class Rr(val name: String, val type: Int, val start: Int, val len: Int)

    /** Services `_ptp._tcp` d'une réponse ; liste vide si le paquet est illisible. */
    fun parse(p: ByteArray): List<Service> = runCatching { parseOrThrow(p) }.getOrDefault(emptyList())

    private fun parseOrThrow(p: ByteArray): List<Service> {
        fun u8(i: Int) = p[i].toInt() and 0xFF
        fun u16(i: Int) = (u8(i) shl 8) or u8(i + 1)
        /** Nom DNS (pointeurs de compression compris) ; rend le nom et la position après lui. */
        fun name(at: Int): Pair<String, Int> {
            val labels = mutableListOf<String>(); var i = at; var end = -1; var hops = 0
            while (true) {
                val l = u8(i)
                when {
                    l == 0 -> { if (end < 0) end = i + 1; break }
                    l and 0xC0 == 0xC0 -> { if (end < 0) end = i + 2; i = ((l and 0x3F) shl 8) or u8(i + 1); require(++hops < 32) }
                    else -> { labels += String(p, i + 1, l, Charsets.UTF_8); i += 1 + l }
                }
            }
            return labels.joinToString(".") to end
        }
        val qd = u16(4); val total = u16(6) + u16(8) + u16(10)
        var i = 12
        repeat(qd) { i = name(i).second + 4 }
        val rrs = (0 until total).map {
            val (n, e) = name(i); val len = u16(e + 8)
            Rr(n.lowercase(), u16(e), e + 10, len).also { i = e + 10 + len; require(i <= p.size) }
        }
        val instances = rrs.filter { it.type == 12 && it.name == PTP_SERVICE.lowercase() }.map { name(it.start).first }
        return instances.map { inst ->
            val key = inst.lowercase()
            val srv = rrs.firstOrNull { it.type == 33 && it.name == key }
            val host = srv?.let { name(it.start + 6).first }
            val a = host?.let { h -> rrs.firstOrNull { it.type == 1 && it.name == h.lowercase() && it.len == 4 } }
            val txt = rrs.firstOrNull { it.type == 16 && it.name == key }?.let { r ->
                buildMap {
                    var j = r.start
                    while (j < r.start + r.len) {
                        val l = u8(j); val s = String(p, j + 1, l, Charsets.UTF_8); j += 1 + l
                        if (s.isNotEmpty()) put(s.substringBefore('='), s.substringAfter('=', ""))
                    }
                }
            }.orEmpty()
            Service(inst.removeSuffix("." + PTP_SERVICE), host, a?.let { (0..3).joinToString(".") { k -> u8(it.start + k).toString() } }, srv?.let { u16(it.start + 4) }, txt)
        }
    }
}
