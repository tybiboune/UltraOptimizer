package dev.zremote.studio

import dev.zremote.camera.Tr
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** Métadonnées écrites dans chaque fichier (XMP intégré au JPEG, fichier .xmp à côté des RAW). */
data class StudioMeta(
    val creator: String = "",
    val copyright: String = "",
    val description: String = "",
    val keywords: List<String> = emptyList(),
    val rating: Int? = null,
) {
    val isEmpty get() = creator.isBlank() && copyright.isBlank() && description.isBlank() && keywords.isEmpty() && rating == null
}

/**
 * Modèle de nom : {session}, {n} ou {n:0000} (numéro dans la session), {name} (nom d'origine sans extension),
 * {date} (AAAAMMJJ), {time} (hhmmss). L'extension d'origine est conservée.
 */
object NamePattern {
    private val token = Regex("\\{(session|n|name|date|time)(?::(0+))?}")

    fun render(pattern: String, session: String, n: Int, original: String, at: LocalDateTime): String {
        val base = original.substringBeforeLast('.')
        val ext = original.substringAfterLast('.', "").lowercase()
        val name = token.replace(pattern) { m ->
            when (m.groupValues[1]) {
                "session" -> session
                "n" -> m.groupValues[2].takeIf { it.isNotEmpty() }?.let { n.toString().padStart(it.length, '0') } ?: n.toString()
                "name" -> base
                "date" -> at.format(DateTimeFormatter.BASIC_ISO_DATE)
                "time" -> at.format(DateTimeFormatter.ofPattern("HHmmss"))
                else -> m.value
            }
        }
        val safe = sanitize(name).ifEmpty { base }
        return if (ext.isEmpty()) safe else "$safe.$ext"
    }

    /** Caractères interdits dans les noms de fichiers (Windows, Android, SMB) remplacés par « _ ». */
    fun sanitize(s: String) = s.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").trim().trim('.')

    fun validate(pattern: String): String? = when {
        pattern.isBlank() -> Tr.t("studio.pattern_empty")
        !pattern.contains("{n") && !pattern.contains("{name}") -> Tr.t("studio.pattern_unique")
        else -> null
    }
}

/** Paquet XMP (Dublin Core + xmp:Rating), intégré aux JPEG ou écrit en fichier .xmp. */
object Xmp {
    private const val APP1_NS = "http://ns.adobe.com/xap/1.0/\u0000"

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    fun packet(meta: StudioMeta): String = buildString {
        append("<?xpacket begin=\"﻿\" id=\"W5M0MpCehiHzreSzNTczkc9d\"?>\n")
        append("<x:xmpmeta xmlns:x=\"adobe:ns:meta/\" x:xmptk=\"ZRemote\">\n")
        append("<rdf:RDF xmlns:rdf=\"http://www.w3.org/1999/02/22-rdf-syntax-ns#\">\n")
        append("<rdf:Description rdf:about=\"\" xmlns:dc=\"http://purl.org/dc/elements/1.1/\" xmlns:xmp=\"http://ns.adobe.com/xap/1.0/\"")
        meta.rating?.let { append(" xmp:Rating=\"${it.coerceIn(-1, 5)}\"") }
        append(">\n")
        if (meta.creator.isNotBlank()) append("<dc:creator><rdf:Seq><rdf:li>${esc(meta.creator)}</rdf:li></rdf:Seq></dc:creator>\n")
        if (meta.copyright.isNotBlank()) append("<dc:rights><rdf:Alt><rdf:li xml:lang=\"x-default\">${esc(meta.copyright)}</rdf:li></rdf:Alt></dc:rights>\n")
        if (meta.description.isNotBlank()) append("<dc:description><rdf:Alt><rdf:li xml:lang=\"x-default\">${esc(meta.description)}</rdf:li></rdf:Alt></dc:description>\n")
        if (meta.keywords.isNotEmpty()) append("<dc:subject><rdf:Bag>${meta.keywords.joinToString("") { "<rdf:li>${esc(it)}</rdf:li>" }}</rdf:Bag></dc:subject>\n")
        append("</rdf:Description>\n</rdf:RDF>\n</x:xmpmeta>\n<?xpacket end=\"w\"?>")
    }

    /**
     * Insère le XMP dans un JPEG (segment APP1), après les segments APP0/APP1 Exif existants ;
     * un XMP déjà présent est remplacé. Les données d'image ne sont pas modifiées.
     */
    fun injectJpeg(jpeg: ByteArray, xmp: String): ByteArray {
        require(jpeg.size >= 4 && jpeg[0] == 0xFF.toByte() && jpeg[1] == 0xD8.toByte()) { Tr.t("studio.jpeg_invalid") }
        val payload = (APP1_NS + xmp).toByteArray(Charsets.UTF_8)
        require(payload.size + 2 <= 0xFFFF) { Tr.t("studio.xmp_big") }
        val out = java.io.ByteArrayOutputStream(jpeg.size + payload.size + 4)
        out.write(jpeg, 0, 2)
        var i = 2
        var inserted = false
        fun insert() {
            out.write(0xFF); out.write(0xE1)
            val len = payload.size + 2
            out.write(len shr 8); out.write(len and 0xFF); out.write(payload)
            inserted = true
        }
        while (i + 4 <= jpeg.size && jpeg[i] == 0xFF.toByte()) {
            val m = jpeg[i + 1].toInt() and 0xFF
            if (m == 0xDA || m == 0xD9) break
            val len = ((jpeg[i + 2].toInt() and 0xFF) shl 8) or (jpeg[i + 3].toInt() and 0xFF)
            require(len >= 2 && i + 2 + len <= jpeg.size) { Tr.t("studio.jpeg_corrupt", m) }
            val isXmp = m == 0xE1 && len - 2 >= APP1_NS.length && String(jpeg, i + 4, APP1_NS.length, Charsets.ISO_8859_1) == APP1_NS
            val isAppHeader = m == 0xE0 || (m == 0xE1 && !isXmp)
            if (!isAppHeader && !isXmp && !inserted) insert()
            if (!isXmp) out.write(jpeg, i, len + 2)
            i += len + 2
        }
        if (!inserted) insert()
        out.write(jpeg, i, jpeg.size - i)
        return out.toByteArray()
    }

    /** XMP d'un JPEG (null si absent). */
    fun readJpeg(jpeg: ByteArray): String? {
        var i = 2
        while (i + 4 <= jpeg.size && jpeg[i] == 0xFF.toByte()) {
            val m = jpeg[i + 1].toInt() and 0xFF
            if (m == 0xDA) return null
            val len = ((jpeg[i + 2].toInt() and 0xFF) shl 8) or (jpeg[i + 3].toInt() and 0xFF)
            if (len < 2 || i + 2 + len > jpeg.size) return null // segment tronqué : pas de XMP exploitable
            if (m == 0xE1 && len - 2 > APP1_NS.length && String(jpeg, i + 4, APP1_NS.length, Charsets.ISO_8859_1) == APP1_NS) {
                return String(jpeg, i + 4 + APP1_NS.length, len - 2 - APP1_NS.length, Charsets.UTF_8)
            }
            i += len + 2
        }
        return null
    }
}
