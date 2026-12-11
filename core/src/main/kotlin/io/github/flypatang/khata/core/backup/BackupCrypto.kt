package io.github.flypatang.khata.core.backup

import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Passphrase-based encryption of backup files. Format version 1, all integers big-endian:
 *
 * | Offset | Size | Field                                   |
 * |--------|------|-----------------------------------------|
 * | 0      | 7    | Magic `KHATA1\n`                        |
 * | 7      | 1    | Format version (1)                      |
 * | 8      | 4    | PBKDF2 iteration count                  |
 * | 12     | 16   | Salt                                    |
 * | 28     | 12   | AES-GCM nonce                           |
 * | 40     | rest | AES-256-GCM ciphertext + 16-byte tag    |
 *
 * The key is PBKDF2-HMAC-SHA256(passphrase as UTF-8, salt, iterations) -> 32 bytes. The 40 header
 * bytes are the GCM additional authenticated data. Only JCA classes are used.
 */
object BackupCrypto {
    const val DEFAULT_ITERATIONS = 600_000
    const val MIN_ITERATIONS = 100_000      // decrypt refuses less: guards against a downgraded header
    const val MAX_ITERATIONS = 10_000_000   // decrypt refuses more: guards against a DoS header

    private const val FORMAT_VERSION: Byte = 1
    private val MAGIC = "KHATA1\n".toByteArray(Charsets.US_ASCII)
    private const val VERSION_OFFSET = 7
    private const val ITERATIONS_OFFSET = 8
    private const val SALT_OFFSET = 12
    private const val NONCE_OFFSET = 28
    private const val HEADER_SIZE = 40
    private const val SALT_SIZE = 16
    private const val NONCE_SIZE = 12
    private const val TAG_BITS = 128
    private const val TAG_BYTES = 16
    private const val KEY_BITS = 256

    /**
     * @throws IllegalArgumentException if [iterations] is outside [MIN_ITERATIONS, MAX_ITERATIONS]
     */
    fun encrypt(
        plaintext: ByteArray,
        passphrase: CharArray,
        iterations: Int = DEFAULT_ITERATIONS,
        random: SecureRandom = SecureRandom(),
    ): ByteArray {
        require(iterations in MIN_ITERATIONS..MAX_ITERATIONS) { "iterations out of range: $iterations" }
        val salt = ByteArray(SALT_SIZE).also { random.nextBytes(it) }
        val nonce = ByteArray(NONCE_SIZE).also { random.nextBytes(it) }

        val header = ByteBuffer.allocate(HEADER_SIZE)
            .put(MAGIC)
            .put(FORMAT_VERSION)
            .putInt(iterations)
            .put(salt)
            .put(nonce)
            .array()

        val key = deriveKey(passphrase, salt, iterations)
        try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, aesKey(key), GCMParameterSpec(TAG_BITS, nonce))
            cipher.updateAAD(header)
            val ciphertext = cipher.doFinal(plaintext)
            return header + ciphertext
        } finally {
            key.fill(0)
        }
    }

    /**
     * @throws BackupFormatException bad magic, version, length or iteration count
     * @throws WrongPassphraseException the GCM tag does not verify
     */
    fun decrypt(blob: ByteArray, passphrase: CharArray): ByteArray {
        if (blob.size < HEADER_SIZE + TAG_BYTES) {
            throw BackupFormatException("Backup file is too short")
        }
        for (i in MAGIC.indices) {
            if (blob[i] != MAGIC[i]) throw BackupFormatException("Not a Khata backup file")
        }
        if (blob[VERSION_OFFSET] != FORMAT_VERSION) {
            throw BackupFormatException("Unsupported backup format version ${blob[VERSION_OFFSET]}")
        }
        val iterations = ByteBuffer.wrap(blob, ITERATIONS_OFFSET, 4).int
        if (iterations < MIN_ITERATIONS || iterations > MAX_ITERATIONS) {
            throw BackupFormatException("Backup iteration count $iterations is outside the allowed range")
        }

        val header = blob.copyOfRange(0, HEADER_SIZE)
        val salt = blob.copyOfRange(SALT_OFFSET, SALT_OFFSET + SALT_SIZE)
        val nonce = blob.copyOfRange(NONCE_OFFSET, NONCE_OFFSET + NONCE_SIZE)
        val ciphertext = blob.copyOfRange(HEADER_SIZE, blob.size)

        val key = deriveKey(passphrase, salt, iterations)
        try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, aesKey(key), GCMParameterSpec(TAG_BITS, nonce))
            cipher.updateAAD(header)
            return cipher.doFinal(ciphertext)
        } catch (e: AEADBadTagException) {
            throw WrongPassphraseException()
        } catch (e: GeneralSecurityException) {
            throw BackupFormatException("Could not decrypt the backup", e)
        } finally {
            key.fill(0)
        }
    }

    private const val TRANSFORMATION = "AES/GCM/NoPadding"

    /** Returns the raw 32 key bytes. The caller zeroes them after use. */
    private fun deriveKey(passphrase: CharArray, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(passphrase, salt, iterations, KEY_BITS)
        try {
            val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            val key = factory.generateSecret(spec).encoded
            check(key.size == KEY_BITS / 8) { "unexpected PBKDF2 output length" }
            return key
        } finally {
            spec.clearPassword()
        }
    }

    private fun aesKey(raw: ByteArray): SecretKeySpec = SecretKeySpec(raw, "AES")
}
