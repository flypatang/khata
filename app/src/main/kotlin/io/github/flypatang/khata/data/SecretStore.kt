package io.github.flypatang.khata.data

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.IOException
import java.security.GeneralSecurityException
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
        if (blob.size < IV_BYTES + TAG_BYTES / 8) return null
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

    /**
     * Null removes the value. Write failures propagate to the caller.
     * Blocks until the write is committed to disk, so call it off the main thread.
     */
    fun put(name: String, value: String?) {
        if (value == null) {
            save(prefs.edit().remove(name))
            return
        }
        val blob = try {
            encrypt(value)
        } catch (e: GeneralSecurityException) {
            // The Keystore key is missing or unusable. Old values can no longer be decrypted,
            // so start over with a fresh key and retry exactly once.
            resetKeyAndWipeValues()
            encrypt(value)
        }
        save(prefs.edit().putString(name, Base64.getEncoder().encodeToString(blob)))
    }

    /** Returns iv || ciphertext. */
    private fun encrypt(value: String): ByteArray {
        val key = loadKey() ?: throw GeneralSecurityException("Keystore key is missing")
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key) // the Keystore picks a random IV
        return cipher.iv + cipher.doFinal(value.toByteArray(Charsets.UTF_8))
    }

    private fun resetKeyAndWipeValues() {
        synchronized(LOCK) {
            keyStore().deleteEntry(KEY_ALIAS)
            save(prefs.edit().clear())
            generateKey()
        }
    }

    private fun save(editor: SharedPreferences.Editor) {
        if (!editor.commit()) throw IOException("Could not save the secret")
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

        private fun keyStore(): KeyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

        /** Null when the key is absent or the Keystore returns no key. */
        private fun loadKey(): SecretKey? = synchronized(LOCK) {
            keyStore().getKey(KEY_ALIAS, null) as? SecretKey
        }

        private fun getOrCreateKey(): SecretKey = synchronized(LOCK) {
            loadKey() ?: generateKey()
        }

        /** Must be called while holding LOCK. */
        private fun generateKey(): SecretKey {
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
            return generator.generateKey()
        }
    }
}
