package dev.zremote.ptp

/** Erreur de format d'un dataset PTP (trame tronquée ou incohérente). */
class PtpFormatException(message: String) : RuntimeException(message)

/** Écriture little-endian des types PTP (ISO 15740 §5.3). */
class PtpWriter(initialCapacity: Int = 64) {
    private var buf = ByteArray(initialCapacity)
    var size = 0
        private set

    private fun ensure(n: Int) {
        if (size + n > buf.size) buf = buf.copyOf(maxOf(buf.size * 2, size + n))
    }

    fun u8(v: Int) = apply { ensure(1); buf[size++] = v.toByte() }

    fun u16(v: Int) = apply {
        ensure(2)
        buf[size++] = v.toByte(); buf[size++] = (v ushr 8).toByte()
    }

    fun u32(v: Int) = apply {
        ensure(4)
        for (i in 0 until 4) buf[size++] = (v ushr (8 * i)).toByte()
    }

    fun u32(v: Long) = u32(v.toInt())

    fun u64(v: Long) = apply {
        ensure(8)
        for (i in 0 until 8) buf[size++] = (v ushr (8 * i)).toByte()
    }

    fun bytes(b: ByteArray) = apply { ensure(b.size); b.copyInto(buf, size); size += b.size }

    /** Chaîne PTP : u8 nombre de caractères (terminateur inclus) puis UTF-16LE. Vide = 0. */
    fun string(s: String?) = apply {
        if (s.isNullOrEmpty()) { u8(0); return@apply }
        require(s.length < 255) { "Chaîne PTP trop longue (${s.length})" }
        u8(s.length + 1)
        s.forEach { u16(it.code) }
        u16(0)
    }

    fun u16Array(values: List<Int>) = apply { u32(values.size); values.forEach { u16(it) } }

    fun toByteArray(): ByteArray = buf.copyOf(size)
}

/** Lecture little-endian des types PTP, avec contrôle des bornes. */
class PtpReader(private val data: ByteArray, start: Int = 0, private val limit: Int = data.size) {
    var pos = start
        private set

    val remaining: Int get() = limit - pos

    private fun need(n: Int) {
        if (n < 0 || pos + n > limit) throw PtpFormatException("Lecture de $n octets hors limite (pos=$pos, limite=$limit)")
    }

    fun u8(): Int { need(1); return data[pos++].toInt() and 0xFF }

    fun u16(): Int { need(2); val v = (data[pos].toInt() and 0xFF) or ((data[pos + 1].toInt() and 0xFF) shl 8); pos += 2; return v }

    /** Valeur brute sur 32 bits (bits conservés, signe ignoré). */
    fun u32(): Int {
        need(4)
        var v = 0
        for (i in 0 until 4) v = v or ((data[pos + i].toInt() and 0xFF) shl (8 * i))
        pos += 4
        return v
    }

    fun u32Unsigned(): Long = u32().toLong() and 0xFFFF_FFFFL

    fun u64(): Long {
        need(8)
        var v = 0L
        for (i in 0 until 8) v = v or ((data[pos + i].toLong() and 0xFF) shl (8 * i))
        pos += 8
        return v
    }

    fun bytes(n: Int): ByteArray { need(n); return data.copyOfRange(pos, pos + n).also { pos += n } }

    fun rest(): ByteArray = bytes(remaining)

    fun string(): String {
        val n = u8()
        if (n == 0) return ""
        val sb = StringBuilder(n)
        repeat(n) { val c = u16(); if (c != 0) sb.append(c.toChar()) }
        return sb.toString()
    }

    fun u16Array(): List<Int> {
        val n = u32Unsigned()
        if (n * 2 > remaining) throw PtpFormatException("Tableau u16 de $n éléments hors limite")
        return List(n.toInt()) { u16() }
    }
}
