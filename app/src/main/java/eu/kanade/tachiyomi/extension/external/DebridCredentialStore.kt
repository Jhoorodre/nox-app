package eu.kanade.tachiyomi.extension.external

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Hardware-backed Android Keystore (AES-256-GCM) credential store for optional Debrid API keys.
 *
 * Security invariants:
 * - Zero plaintext API keys written to SharedPreferences, SQLite, files, logs, backups, or Nox Sync.
 * - Each provider key is encrypted under a fresh 12-byte GCM IV with provider id as AAD.
 * - Disconnected by default; deleting a provider wipes both ciphertext and cached metadata.
 */
interface DebridSecretVault {
    fun saveKey(provider: DebridProviderId, apiKey: String)
    fun loadKey(provider: DebridProviderId): String?
    fun deleteKey(provider: DebridProviderId)
    fun hasKey(provider: DebridProviderId): Boolean = !loadKey(provider).isNullOrBlank()
}

class InMemoryDebridSecretVault : DebridSecretVault {
    private val map = LinkedHashMap<DebridProviderId, String>()

    @Synchronized
    override fun saveKey(provider: DebridProviderId, apiKey: String) {
        val clean = apiKey.trim()
        require(clean.isNotEmpty()) { "API key must not be blank" }
        map[provider] = clean
    }

    @Synchronized
    override fun loadKey(provider: DebridProviderId): String? = map[provider]

    @Synchronized
    override fun deleteKey(provider: DebridProviderId) {
        map.remove(provider)
    }
}

class AndroidKeystoreDebridVault(context: Context) : DebridSecretVault {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @Synchronized
    override fun saveKey(provider: DebridProviderId, apiKey: String) {
        val clean = apiKey.trim()
        require(clean.isNotEmpty()) { "A chave de API não pode ficar vazia." }
        val secretKey = getOrCreateKey()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey)
        cipher.updateAAD(provider.id.toByteArray(StandardCharsets.UTF_8))
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(clean.toByteArray(StandardCharsets.UTF_8))
        val ivB64 = Base64.encodeToString(iv, Base64.NO_WRAP)
        val ctB64 = Base64.encodeToString(ciphertext, Base64.NO_WRAP)
        prefs.edit()
            .putString(prefKey(provider), "$ivB64:$ctB64")
            .putBoolean(enabledKey(provider), true)
            .apply()
    }

    @Synchronized
    override fun loadKey(provider: DebridProviderId): String? {
        val stored = prefs.getString(prefKey(provider), null) ?: return null
        val sep = stored.indexOf(':')
        if (sep <= 0) return null
        return runCatching {
            val iv = Base64.decode(stored.substring(0, sep), Base64.NO_WRAP)
            val ct = Base64.decode(stored.substring(sep + 1), Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.updateAAD(provider.id.toByteArray(StandardCharsets.UTF_8))
            String(cipher.doFinal(ct), StandardCharsets.UTF_8)
        }.getOrNull()
    }

    @Synchronized
    override fun deleteKey(provider: DebridProviderId) {
        prefs.edit()
            .remove(prefKey(provider))
            .remove(enabledKey(provider))
            .apply()
    }

    override fun hasKey(provider: DebridProviderId): Boolean =
        !prefs.getString(prefKey(provider), null).isNullOrBlank()

    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = ks.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        gen.init(spec)
        return gen.generateKey()
    }

    private fun prefKey(provider: DebridProviderId): String = "enc_key_${provider.id}"
    private fun enabledKey(provider: DebridProviderId): String = "configured_${provider.id}"

    companion object {
        const val PREFS_NAME = "nox_debrid_keystore_vault"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "project_nox_debrid_aes_gcm_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
    }
}
