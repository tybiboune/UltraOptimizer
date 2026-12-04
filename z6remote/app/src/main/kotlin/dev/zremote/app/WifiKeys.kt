package dev.zremote.app

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Clés Wi-Fi des boîtiers, retenues pour se reconnecter d'un appui (comme l'appli Nikon).
 * Chiffrées en AES-GCM par une clé du Keystore Android, qui ne quitte pas le téléphone :
 * jamais en clair sur le disque, illisibles ailleurs. Keystore indisponible : rien n'est retenu.
 */
class WifiKeys(context: Context) {
    private val prefs = context.getSharedPreferences("zremote_keys", 0)

    private fun secret(): SecretKey? = runCatching {
        val ks = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey) ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE).run {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build())
            generateKey()
        }
    }.getOrNull()

    fun has(ssid: String): Boolean = ssid.isNotBlank() && prefs.contains(ssid)

    fun get(ssid: String): String? = runCatching {
        val b = Base64.decode(prefs.getString(ssid, null) ?: return null, Base64.NO_WRAP)
        val c = Cipher.getInstance(TRANSFORM)
        c.init(Cipher.DECRYPT_MODE, secret() ?: return null, GCMParameterSpec(128, b, 0, IV))
        String(c.doFinal(b, IV, b.size - IV), Charsets.UTF_8)
    }.getOrNull()

    fun put(ssid: String, key: String) {
        val k = secret() ?: return
        runCatching {
            val c = Cipher.getInstance(TRANSFORM).apply { init(Cipher.ENCRYPT_MODE, k) }
            val out = c.iv + c.doFinal(key.toByteArray(Charsets.UTF_8))
            prefs.edit { putString(ssid, Base64.encodeToString(out, Base64.NO_WRAP)) }
        }
    }

    fun remove(ssid: String) = prefs.edit { remove(ssid) }

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val ALIAS = "zremote-wifi"
        const val TRANSFORM = "AES/GCM/NoPadding"
        const val IV = 12
    }
}
