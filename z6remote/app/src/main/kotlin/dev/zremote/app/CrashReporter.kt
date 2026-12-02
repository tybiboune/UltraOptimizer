package dev.zremote.app

import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.Properties

data class CrashStats(val sessions: Int, val crashes: Int) {
    /** Part des sessions sans plantage (%), 100 si aucune session. */
    val crashFreeRate: Double get() = if (sessions == 0) 100.0 else 100.0 * (sessions - crashes).coerceAtLeast(0) / sessions
}

/**
 * Rapports de plantage locaux : rien n'est envoyé automatiquement. L'utilisateur peut partager
 * un rapport (texte) depuis l'écran Diagnostic. Contenu : version, appareil, pile d'appels.
 */
class CrashReporter(private val dir: File, private val version: String, private val device: String, private val maxReports: Int = 10) {
    private val statsFile = File(dir, "stats.properties")

    init { dir.mkdirs() }

    @Synchronized
    private fun load() = Properties().apply { if (statsFile.exists()) statsFile.inputStream().use { load(it) } }

    @Synchronized
    private fun save(p: Properties) { statsFile.outputStream().use { p.store(it, null) } }

    val stats: CrashStats
        get() = load().let { CrashStats(it.getProperty("sessions", "0").toInt(), it.getProperty("crashes", "0").toInt()) }

    /** Une session = un démarrage de l'application. */
    @Synchronized
    fun onAppStart() = load().let { it.setProperty("sessions", (stats.sessions + 1).toString()); save(it) }

    fun install() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching { record(t.name, e) }
            previous?.uncaughtException(t, e)
        }
    }

    @Synchronized
    fun record(thread: String, e: Throwable, at: Date = Date()): File {
        load().let { it.setProperty("crashes", (stats.crashes + 1).toString()); save(it) }
        val stack = StringWriter().also { e.printStackTrace(PrintWriter(it)) }.toString()
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.ROOT).format(at)
        val f = File(dir, "crash-$stamp.txt")
        f.writeText(buildString {
            appendLine("ZRemote $version")
            appendLine("Device: $device")
            appendLine("Date: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(at)}")
            appendLine("Thread: $thread")
            appendLine()
            append(stack)
        })
        reports().drop(maxReports).forEach { it.delete() }
        return f
    }

    /** Rapports, du plus récent au plus ancien. */
    fun reports(): List<File> = dir.listFiles { f -> f.name.startsWith("crash-") }?.sortedByDescending { it.name } ?: emptyList()

    fun clear() = reports().forEach { it.delete() }

    private val ackFile = File(dir, "acknowledged")

    /** Un plantage survenu depuis le dernier affichage de l'écran de secours ? */
    fun hasUnacknowledgedCrash(): Boolean {
        val last = reports().firstOrNull() ?: return false
        return last.name > (if (ackFile.exists()) ackFile.readText() else "")
    }

    /** Le dernier rapport a été montré à l'utilisateur. */
    fun acknowledge() { reports().firstOrNull()?.let { ackFile.writeText(it.name) } }

    /** Texte à partager : statistiques et dernier rapport. */
    fun shareText(): String = buildString {
        val s = stats
        appendLine("ZRemote $version — $device")
        appendLine("Sessions: ${s.sessions}, crashes: ${s.crashes}, crash-free: ${String.format(Locale.ROOT, "%.2f", s.crashFreeRate)} %")
        reports().firstOrNull()?.let { appendLine(); append(it.readText()) }
    }
}
