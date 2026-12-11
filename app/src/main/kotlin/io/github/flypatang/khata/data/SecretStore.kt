package io.github.flypatang.khata.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Values are AES-256-GCM encrypted with a non-exportable key in the Android Keystore and stored
 * as Base64(iv || ciphertext) in the private SharedPreferences file "khata_secrets".
 */
class SecretStore(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** Null when the name is absent or the value cannot be decrypted. */
    fun get(name: String): String? = try {
        val stored = prefs.getString(name, null) ?: return null
        val blob = Base64.getDecoder().decode(stored)
        if (blob.size <= IV_BYTES + TAG_BYTES / 8) return null
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(
            Cipher.DECRYPT_MODE,
            getOrCreateKey(),
            GCMParameterSpec(TAG_BYTES, blob.copyOfRange(0, IV_BYTES)),
        )
        String(cipher.doFinal(blob, IV_BYTES, blob.size - IV_BYTES), Charsets.UTF_8)
    } catch (e: Exception) {
        null
    }

    /** Null removes the value. Write failures propagate to the caller. */
    fun put(name: String, value: String?) {
        if (value == null) {
            prefs.edit().remove(name).apply()
            return
        }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey()) // the Keystore picks a random IV
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        prefs.edit()
            .putString(name, Base64.getEncoder().encodeToString(iv + ciphertext))
            .apply()
    }

    companion object {
        const val BACKUP_PASSPHRASE = "backup_passphrase"
        const val WEBDAV_PASSWORD = "webdav_password"

        private const val PREFS_NAME = "khata_secrets"
        private const val KEY_ALIAS = "khata_secrets"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val IV_BYTES = 12
        private const val TAG_BYTES = 128
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private val LOCK = Any()

        private fun getOrCreateKey(): SecretKey = synchronized(LOCK) {
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            (keyStore.getKey(KEY_ALIAS, null) as? SecretKey) ?: run {
                val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
                generator.init(
                    KeyGenParameterSpec.Builder(
                        KEY_ALIAS,
                        KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                    )
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .setKeySize(256)
                        .setRandomizedEncryptionRequired(true)
                        .build(),
                )
                generator.generateKey()
            }
        }
    }
}
