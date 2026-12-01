package dev.zremote.studio

import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.security.bc.BCSecurityProvider
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.SmbConfig
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.share.DiskShare
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.apache.commons.net.ftp.FTP
import org.apache.commons.net.ftp.FTPClient
import org.apache.commons.net.ftp.FTPReply
import org.apache.commons.net.ftp.FTPSClient
import org.apache.commons.net.util.TrustManagerUtils
import javax.net.ssl.HttpsURLConnection
import java.io.IOException
import java.io.InputStream
import java.util.EnumSet
import java.util.concurrent.TimeUnit

/** Destination réseau des fichiers de session (serveur FTP, partage Windows/NAS). */
interface Uploader {
    val label: String
    suspend fun upload(name: String, input: () -> InputStream)
}

/** FTP ou FTPS explicite, mode passif, binaire ; dossier distant créé au besoin. */
class FtpUploader(
    private val host: String,
    private val port: Int = 21,
    private val user: String = "anonymous",
    private val password: String = "",
    private val directory: String = "",
    private val tls: Boolean = false,
) : Uploader {
    override val label = "ftp${if (tls) "s" else ""}://$host:$port/$directory"

    override suspend fun upload(name: String, input: () -> InputStream) = withContext(Dispatchers.IO) {
        val ftp = if (tls) FTPSClient(false).apply {
            // Certificat vérifié par le magasin du système, nom d'hôte contrôlé
            trustManager = TrustManagerUtils.getDefaultTrustManager(null)
            hostnameVerifier = HttpsURLConnection.getDefaultHostnameVerifier()
            isEndpointCheckingEnabled = true
        } else FTPClient()
        ftp.connectTimeout = 10_000
        ftp.setDataTimeout(java.time.Duration.ofSeconds(30))
        try {
            ftp.connect(host, port)
            if (!FTPReply.isPositiveCompletion(ftp.replyCode)) throw IOException("FTP refusé : ${ftp.replyString.trim()}")
            if (!ftp.login(user, password)) throw IOException("Identifiants FTP refusés")
            if (ftp is FTPSClient) { ftp.execPBSZ(0); ftp.execPROT("P") }
            ftp.enterLocalPassiveMode()
            ftp.setFileType(FTP.BINARY_FILE_TYPE)
            if (directory.isNotBlank()) {
                for (part in directory.trim('/').split('/')) {
                    if (!ftp.changeWorkingDirectory(part)) {
                        if (!ftp.makeDirectory(part) || !ftp.changeWorkingDirectory(part)) throw IOException("Dossier FTP inaccessible : $part")
                    }
                }
            }
            // Écriture sous un nom temporaire puis renommage : jamais de fichier partiel visible côté serveur
            val tmp = "$name.part"
            input().use { if (!ftp.storeFile(tmp, it)) throw IOException("Envoi FTP refusé : ${ftp.replyString.trim()}") }
            ftp.deleteFile(name)
            if (!ftp.rename(tmp, name)) throw IOException("Renommage FTP refusé : ${ftp.replyString.trim()}")
            ftp.logout()
            Unit
        } finally {
            runCatching { if (ftp.isConnected) ftp.disconnect() }
        }
    }
}

/** Partage SMB 2/3 (Windows, NAS, Samba). */
class SmbUploader(
    private val host: String,
    private val share: String,
    private val directory: String = "",
    private val user: String = "",
    private val password: String = "",
    private val domain: String = "",
    private val port: Int = 445,
) : Uploader {
    override val label = "smb://$host:$port/$share/$directory"
    // BouncyCastle : le JCE d'Android ne fournit pas MD4, requis par l'authentification NTLM
    private val config = SmbConfig.builder().withSecurityProvider(BCSecurityProvider())
        .withTimeout(30, TimeUnit.SECONDS).withSoTimeout(30, TimeUnit.SECONDS).build()

    override suspend fun upload(name: String, input: () -> InputStream) = withContext(Dispatchers.IO) {
        SMBClient(config).use { client ->
            client.connect(host, port).use { conn ->
                val auth = if (user.isBlank()) AuthenticationContext.guest() else AuthenticationContext(user, password.toCharArray(), domain)
                val session = conn.authenticate(auth)
                (session.connectShare(share) as DiskShare).use { disk ->
                    var path = ""
                    for (part in directory.trim('/', '\\').split('/', '\\').filter { it.isNotEmpty() }) {
                        path = if (path.isEmpty()) part else "$path\\$part"
                        if (!disk.folderExists(path)) disk.mkdir(path)
                    }
                    val target = if (path.isEmpty()) name else "$path\\$name"
                    val tmp = "$target.part"
                    disk.openFile(tmp, EnumSet.of(AccessMask.GENERIC_WRITE, AccessMask.DELETE), null, SMB2ShareAccess.ALL,
                        SMB2CreateDisposition.FILE_OVERWRITE_IF, null).use { f ->
                        f.outputStream.use { out -> input().use { it.copyTo(out, 1 shl 16) } }
                        f.rename(target, true)
                    }
                }
            }
        }
    }
}

enum class UploadState { QUEUED, SENDING, DONE, FAILED }

data class UploadItem(val name: String, val state: UploadState, val attempts: Int = 0, val error: String? = null)

/**
 * File d'envoi réseau, un fichier à la fois, nouvelles tentatives espacées (réseau du studio
 * instable, serveur redémarré). Les fichiers restent en local : rien n'est perdu en cas d'échec.
 */
class UploadQueue(
    scope: CoroutineScope,
    @Volatile var uploader: Uploader,
    private val storage: StudioStorage,
    private val maxAttempts: Int = 5,
    private val retryDelayMs: Long = 2_000,
) {
    private val _items = MutableStateFlow<List<UploadItem>>(emptyList())
    val items: StateFlow<List<UploadItem>> = _items.asStateFlow()
    private val queue = Channel<String>(Channel.UNLIMITED)

    init {
        scope.launch { for (name in queue) send(name) }
    }

    fun enqueue(name: String) {
        _items.update { l -> l.filterNot { it.name == name } + UploadItem(name, UploadState.QUEUED) }
        queue.trySend(name)
    }

    /** Remet en file les envois en échec (serveur revenu). */
    fun retryFailed() = _items.value.filter { it.state == UploadState.FAILED }.forEach { enqueue(it.name) }

    private fun set(name: String, f: (UploadItem) -> UploadItem) = _items.update { l -> l.map { if (it.name == name) f(it) else it } }

    private suspend fun send(name: String) {
        var attempt = 0
        while (true) {
            attempt++
            set(name) { it.copy(state = UploadState.SENDING, attempts = attempt) }
            try {
                uploader.upload(name) { storage.open(name) }
                set(name) { it.copy(state = UploadState.DONE, error = null) }
                return
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (t: Throwable) {
                if (attempt >= maxAttempts) { set(name) { it.copy(state = UploadState.FAILED, error = t.message ?: t.javaClass.simpleName) }; return }
                set(name) { it.copy(state = UploadState.QUEUED, error = t.message) }
                delay(retryDelayMs * attempt)
            }
        }
    }
}
