package dev.zremote.sony

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.URL

/** Services annoncés par la description de l'appareil : nom (camera, system, avContent) → URL de base (`…/sony`). */
data class SonyDevice(val name: String, val services: Map<String, String>) {
    val camera: String? get() = services["camera"]
}

/** Découverte : SSDP puis description UPnP (`X-ScalarWebAPI_ActionList_URL`). */
object SonyDiscovery {
    const val ST = "urn:schemas-sony-com:service:ScalarWebAPI:1"
    /** Adresse et port usuels d'un appareil Sony en point d'accès Wi-Fi, repli si SSDP ne répond pas. */
    const val DEFAULT_DD = "http://192.168.122.1:64321/dd.xml"
    const val DEFAULT_BASE = "http://192.168.122.1:8080/sony"

    fun searchRequest(): String = "M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\nMX: 2\r\nST: $ST\r\n\r\n"

    /** URL de la description (en-tête LOCATION) d'une réponse SSDP, sinon null. */
    fun location(response: String): String? =
        response.lineSequence().firstOrNull { it.startsWith("LOCATION:", ignoreCase = true) }?.substringAfter(':')?.trim()?.takeIf { it.isNotEmpty() }

    /** Description UPnP : nom amical et services (X-ScalarWebAPI_ServiceType + ActionList_URL). */
    fun parseDescription(xml: String): SonyDevice? {
        val name = Regex("<friendlyName>([^<]*)</friendlyName>").find(xml)?.groupValues?.get(1)?.trim().orEmpty()
        val services = Regex("<av:X_ScalarWebAPI_Service>(.*?)</av:X_ScalarWebAPI_Service>", RegexOption.DOT_MATCHES_ALL).findAll(xml).mapNotNull { m ->
            val type = Regex("<av:X_ScalarWebAPI_ServiceType>([^<]*)<").find(m.value)?.groupValues?.get(1)?.trim()
            val url = Regex("<av:X_ScalarWebAPI_ActionList_URL>([^<]*)<").find(m.value)?.groupValues?.get(1)?.trim()
            if (type != null && url != null) type to url.trimEnd('/') else null
        }.toMap()
        return if (services.isEmpty()) null else SonyDevice(name, services)
    }

    suspend fun fetchDescription(url: String, timeoutMs: Int = 4000, open: (URL) -> java.net.URLConnection = { it.openConnection() }): SonyDevice? = withContext(Dispatchers.IO) {
        try {
            val c = open(URL(url)) as HttpURLConnection
            try { c.connectTimeout = timeoutMs; c.readTimeout = timeoutMs; parseDescription(c.inputStream.use { it.readBytes().decodeToString() }) } finally { c.disconnect() }
        } catch (_: java.io.IOException) { null }
    }

    /** SSDP (2 s), repli sur l'adresse usuelle ; null si aucun appareil Sony ne répond. */
    suspend fun find(timeoutMs: Int = 2500): SonyDevice? = withContext(Dispatchers.IO) {
        val loc = try {
            DatagramSocket().use { s ->
                s.soTimeout = timeoutMs
                val req = searchRequest().toByteArray()
                s.send(DatagramPacket(req, req.size, InetAddress.getByName("239.255.255.250"), 1900))
                val buf = ByteArray(2048)
                val p = DatagramPacket(buf, buf.size)
                s.receive(p)
                location(String(p.data, 0, p.length))
            }
        } catch (_: SocketTimeoutException) { null } catch (_: java.io.IOException) { null }
        fetchDescription(loc ?: DEFAULT_DD)
    }
}
