package dev.zremote.studio

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.apache.ftpserver.FtpServerFactory
import org.apache.ftpserver.listener.ListenerFactory
import org.apache.ftpserver.usermanager.PropertiesUserManagerFactory
import org.apache.ftpserver.usermanager.impl.BaseUser
import org.apache.ftpserver.usermanager.impl.WritePermission
import org.junit.jupiter.api.Assumptions.assumeTrue
import java.io.File
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class UploadTest {
    private val payload = ByteArray(3 * 1024 * 1024 + 17) { (it * 13).toByte() }

    private fun freePort() = ServerSocket(0).use { it.localPort }

    @Test
    fun `envoi FTP avec dossier cree, sans fichier partiel visible`() {
        val home = Files.createTempDirectory("ftp").toFile()
        val port = freePort()
        val users = PropertiesUserManagerFactory().createUserManager()
        users.save(BaseUser().apply { name = "studio"; password = "secret"; homeDirectory = home.path; authorities = listOf(WritePermission()) })
        val server = FtpServerFactory().apply {
            userManager = users
            addListener("default", ListenerFactory().apply { this.port = port; serverAddress = "127.0.0.1" }.createListener())
        }.createServer()
        server.start()
        try {
            runBlocking { FtpUploader("127.0.0.1", port, "studio", "secret", "clients/2026").upload("IMG_0001.nef") { payload.inputStream() } }
            val f = File(home, "clients/2026/IMG_0001.nef")
            assertContentEquals(payload, f.readBytes())
            assertEquals(listOf("IMG_0001.nef"), f.parentFile.list()!!.toList())
        } finally {
            server.stop()
        }
    }

    @Test
    fun `file d'envoi - nouvelles tentatives puis succes, echec definitif signale`() = runBlocking {
        val dir = Files.createTempDirectory("q").toFile().also { File(it, "a.jpg").writeBytes(payload) }
        var calls = 0
        val flaky = object : Uploader {
            override val label = "test"
            override suspend fun upload(name: String, input: () -> java.io.InputStream) {
                calls++
                input().use { it.readBytes() }
                if (calls < 3) throw java.io.IOException("serveur indisponible")
            }
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val q = UploadQueue(scope, flaky, FileStorage(dir), maxAttempts = 5, retryDelayMs = 10)
        q.enqueue("a.jpg")
        withTimeout(5_000) { q.items.first { it.single().state == UploadState.DONE } }
        assertEquals(3, calls)
        q.uploader = object : Uploader {
            override val label = "hs"
            override suspend fun upload(name: String, input: () -> java.io.InputStream) = throw java.io.IOException("hors service")
        }
        q.enqueue("a.jpg")
        val failed = withTimeout(5_000) { q.items.first { it.single().state == UploadState.FAILED } }.single()
        assertEquals(5, failed.attempts)
        scope.cancel()
    }

    /** Samba local (si installé) : partage invité sur le port 4455. */
    @Test
    fun `envoi SMB vers un partage Samba`() {
        val smbd = listOf("/usr/sbin/smbd", "/usr/bin/smbd").map(::File).firstOrNull { it.canExecute() }
        assumeTrue(smbd != null, "smbd absent : test SMB ignoré")
        val d = Files.createTempDirectory(File("/tmp").toPath(), "zsmb").toFile() // chemin court : sockets Unix de Samba
        listOf("run", "lock", "state", "cache", "private", "share", "ncalrpc").forEach { File(d, it).mkdirs() }
        val port = freePort()
        File(d, "smb.conf").writeText("""
            [global]
              server role = standalone server
              map to guest = Bad User
              guest account = root
              smb ports = $port
              bind interfaces only = yes
              interfaces = lo
              pid directory = $d/run
              lock directory = $d/lock
              state directory = $d/state
              cache directory = $d/cache
              private dir = $d/private
              ncalrpc dir = $d/ncalrpc
              log file = $d/log.smbd
              disable netbios = yes
              server min protocol = SMB2
            [photos]
              path = $d/share
              read only = no
              guest ok = yes
              force user = root
        """.trimIndent())
        // Session à part (setsid) : à l'arrêt, smbd signale tout son groupe de processus, qui ne doit pas être celui des tests ;
        // --no-process-group car smbd est déjà chef de session
        // Hors root (runner de CI), smbd est lancé via sudo non interactif ; ZREMOTE_TEST_SUDO=1 force ce chemin en local
        val root = ProcessBuilder("id", "-u").start().inputStream.bufferedReader().readText().trim() == "0"
        val sudo = if (root && System.getenv("ZREMOTE_TEST_SUDO") != "1") emptyList() else listOf("sudo", "-n")
        val cmd = sudo + listOf("setsid", "--wait", smbd!!.path, "--foreground", "--no-process-group", "-s", "$d/smb.conf")
        val proc = ProcessBuilder(cmd).redirectErrorStream(true)
            .redirectOutput(File(d, "out.log")).start()
        try {
            val deadline = System.currentTimeMillis() + 10_000
            while (runCatching { Socket("127.0.0.1", port).close() }.isFailure) {
                assertTrue(System.currentTimeMillis() < deadline && proc.isAlive, File(d, "out.log").readText())
                Thread.sleep(100)
            }
            runBlocking { SmbUploader("127.0.0.1", "photos", "Session/RAW", port = port).upload("IMG_0002.nef") { payload.inputStream() } }
            val f = File(d, "share/Session/RAW/IMG_0002.nef")
            assertContentEquals(payload, f.readBytes())
            assertEquals(listOf("IMG_0002.nef"), f.parentFile.list()!!.toList())
        } finally {
            // Toute la session créée par setsid : smbd et ses auxiliaires (notifyd, cleanupd)
            // Session de smbd, lue sur les seuls processus nommés « smbd » de cette configuration
            // (pas sudo ni setsid, dont la ligne de commande contient aussi le chemin de configuration).
            fun out(vararg c: String) = ProcessBuilder(*c).start().inputStream.bufferedReader().readText().trim()
            val mySid = out("ps", "-o", "sid=", "-p", ProcessHandle.current().pid().toString())
            val smbdPids = out("pgrep", "-x", "smbd").lines().filter { it.isNotBlank() }
                .filter { pid -> runCatching { File("/proc/${pid.trim()}/cmdline").readText().contains("$d/smb.conf") }.getOrDefault(false) }
            val sid = smbdPids.firstOrNull()?.let { out("ps", "-o", "sid=", "-p", it.trim()) }?.takeIf { it.isNotEmpty() && it != mySid }
            if (sid != null) {
                ProcessBuilder(sudo + listOf("pkill", "-TERM", "-s", sid)).start().waitFor()
                if (!proc.waitFor(5, java.util.concurrent.TimeUnit.SECONDS)) ProcessBuilder(sudo + listOf("pkill", "-KILL", "-s", sid)).start().waitFor()
                // Les auxiliaires s'arrêtent peu après smbd : on attend que la session soit vide
                val end = System.currentTimeMillis() + 5_000
                while (System.currentTimeMillis() < end && ProcessBuilder("pgrep", "-s", sid).start().waitFor() == 0) Thread.sleep(100)
            } else {
                // Garde-fou : jamais de signal à la session des tests ; arrêt ciblé des processus smbd
                smbdPids.forEach { ProcessBuilder(sudo + listOf("kill", "-TERM", it.trim())).start().waitFor() }
                proc.waitFor(5, java.util.concurrent.TimeUnit.SECONDS)
            }
            if (sudo.isEmpty()) d.deleteRecursively() else ProcessBuilder("sudo", "-n", "rm", "-rf", d.path).start().waitFor() // fichiers créés par root
        }
    }
}
