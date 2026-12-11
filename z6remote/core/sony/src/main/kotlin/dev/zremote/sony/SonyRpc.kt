package dev.zremote.sony

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.net.HttpURLConnection
import java.net.URL

/** Erreur renvoyée par l'appareil (`error: [code, message]`) ou panne de transport (code -1). */
class SonyException(val code: Int, message: String) : Exception("$message ($code)")

/** Appel JSON-RPC de la Camera Remote API Sony : [service] « camera », « system »… sous l'URL de base annoncée par l'appareil. */
fun interface SonyRpc {
    suspend fun call(service: String, method: String, params: JsonArray, version: String): JsonArray
}

suspend fun SonyRpc.call(method: String, vararg params: JsonElement, service: String = "camera", version: String = "1.0"): JsonArray =
    call(service, method, JsonArray(params.toList()), version)

/** HTTP : POST `{base}/{service}` avec `{"method","params","id","version"}`. */
class SonyHttp(private val base: String, private val timeoutMs: Int = 10_000, private val open: (URL) -> java.net.URLConnection = { it.openConnection() }) : SonyRpc {
    private var id = 0
    override suspend fun call(service: String, method: String, params: JsonArray, version: String): JsonArray = withContext(Dispatchers.IO) {
        val body = buildJsonObject {
            put("method", method); put("params", params); put("id", ++id); put("version", version)
        }.toString()
        val text = try {
            val c = open(URL("${base.trimEnd('/')}/$service")) as HttpURLConnection
            try {
                // Vue au retardateur, pose longue, fin de vidéo : l'appareil ne répond qu'après
                c.connectTimeout = timeoutMs; c.readTimeout = if (method in SLOW) maxOf(timeoutMs, 45_000) else timeoutMs
                c.requestMethod = "POST"; c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toByteArray()) }
                (if (c.responseCode in 200..299) c.inputStream else c.errorStream ?: c.inputStream).use { it.readBytes().decodeToString() }
            } finally { c.disconnect() }
        } catch (e: java.io.IOException) {
            throw SonyException(-1, e.message ?: "liaison perdue")
        }
        parseResponse(text)
    }

    companion object {
        private val SLOW = setOf("actTakePicture", "awaitTakePicture", "stopMovieRec")

        /** `{"result":[…]}` → le tableau ; `{"error":[code,"texte"]}` → [SonyException]. */
        fun parseResponse(text: String): JsonArray {
            val o = try { Json.parseToJsonElement(text).jsonObject } catch (e: Exception) { throw SonyException(-1, "réponse illisible") }
            o["error"]?.let { e ->
                val a = e as? JsonArray
                throw SonyException(a?.getOrNull(0)?.jsonPrimitive?.intOrNull ?: -1, a?.getOrNull(1)?.jsonPrimitive?.contentOrNull ?: "erreur")
            }
            return (o["result"] ?: o["results"]) as? JsonArray ?: JsonArray(emptyList())
        }
    }
}

internal fun str(v: String) = JsonPrimitive(v)
internal fun JsonElement?.text(): String? = (this as? JsonPrimitive)?.contentOrNull
internal fun JsonElement?.obj(): JsonObject? = this as? JsonObject
internal fun JsonElement?.list(): List<JsonElement> = (this as? JsonArray) ?: emptyList()
internal fun JsonElement?.strings(): List<String> = list().mapNotNull { it.text() }
internal fun JsonElement?.int(): Int? = (this as? JsonPrimitive)?.intOrNull
