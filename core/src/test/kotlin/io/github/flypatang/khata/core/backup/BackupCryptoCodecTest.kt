package io.github.flypatang.khata.core.backup

import io.github.flypatang.khata.core.model.AccountRecord
import io.github.flypatang.khata.core.model.AccountType
import io.github.flypatang.khata.core.model.Snapshot
import io.github.flypatang.khata.core.model.TransactionRecord
import io.github.flypatang.khata.core.model.TxType
import org.junit.Test
import java.nio.ByteBuffer
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.util.zip.GZIPOutputStream
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class BackupCryptoTest {
    private val iterations = BackupCrypto.MIN_ITERATIONS
    private val plaintext = "hello khata backup".toByteArray(Charsets.UTF_8)
    private val passphrase = "correct horse".toCharArray()

    private fun blob(): ByteArray = BackupCrypto.encrypt(plaintext, passphrase, iterations)

    private fun ByteArray.withByte(index: Int, xor: Int): ByteArray =
        copyOf().also { it[index] = (it[index].toInt() xor xor).toByte() }

    private fun ByteArray.withInt(offset: Int, value: Int): ByteArray =
        copyOf().also { ByteBuffer.wrap(it).putInt(offset, value) }

    @Test
    fun roundTrip() {
        assertContentEquals(plaintext, BackupCrypto.decrypt(blob(), passphrase))
    }

    @Test
    fun outputHasHeaderAndTag() {
        val b = blob()
        assertEquals(40 + plaintext.size + 16, b.size)
        assertContentEquals("KHATA1\n".toByteArray(Charsets.US_ASCII), b.copyOfRange(0, 7))
        assertEquals(1, b[7].toInt())
        assertEquals(iterations, ByteBuffer.wrap(b, 8, 4).int)
    }

    @Test
    fun wrongPassphraseIsRejected() {
        assertFailsWith<WrongPassphraseException> {
            BackupCrypto.decrypt(blob(), "wrong horse".toCharArray())
        }
    }

    @Test
    fun flippedSaltByteIsWrongPassphrase() {
        assertFailsWith<WrongPassphraseException> {
            BackupCrypto.decrypt(blob().withByte(12, 0x01), passphrase)
        }
    }

    @Test
    fun flippedIterationByteIsWrongPassphrase() {
        // MIN_ITERATIONS ends in 0xA0; flipping its low bit gives 100001, still in range, so
        // PBKDF2 runs and the tag fails.
        assertFailsWith<WrongPassphraseException> {
            BackupCrypto.decrypt(blob().withByte(11, 0x01), passphrase)
        }
    }

    @Test
    fun flippedMagicByteIsFormatError() {
        assertFailsWith<BackupFormatException> {
            BackupCrypto.decrypt(blob().withByte(0, 0x20), passphrase)
        }
    }

    @Test
    fun flippedVersionByteIsFormatError() {
        assertFailsWith<BackupFormatException> {
            BackupCrypto.decrypt(blob().withByte(7, 0x01), passphrase)
        }
    }

    @Test
    fun flippedCiphertextByteIsWrongPassphrase() {
        val b = blob()
        assertFailsWith<WrongPassphraseException> {
            BackupCrypto.decrypt(b.withByte(40, 0x80), passphrase)
        }
    }

    @Test
    fun flippedTagByteIsWrongPassphrase() {
        val b = blob()
        assertFailsWith<WrongPassphraseException> {
            BackupCrypto.decrypt(b.withByte(b.size - 1, 0x01), passphrase)
        }
    }

    @Test
    fun truncatedBlobIsFormatError() {
        val b = blob()
        assertFailsWith<BackupFormatException> { BackupCrypto.decrypt(b.copyOf(39), passphrase) }
        assertFailsWith<BackupFormatException> { BackupCrypto.decrypt(b.copyOf(55), passphrase) }
        assertFailsWith<BackupFormatException> { BackupCrypto.decrypt(ByteArray(0), passphrase) }
    }

    @Test
    fun badMagicIsFormatError() {
        val notKhata = "PK\u0003\u0004".toByteArray(Charsets.US_ASCII) + blob().copyOfRange(4, blob().size)
        assertFailsWith<BackupFormatException> { BackupCrypto.decrypt(notKhata, passphrase) }
    }

    @Test
    fun futureFormatVersionIsFormatError() {
        assertFailsWith<BackupFormatException> {
            BackupCrypto.decrypt(blob().withByte(7, 0x03), passphrase)
        }
    }

    @Test
    fun iterationsBelowMinimumAreRefused() {
        val header = blob().withInt(8, BackupCrypto.MIN_ITERATIONS - 1)
        assertFailsWith<BackupFormatException> { BackupCrypto.decrypt(header, passphrase) }
    }

    @Test
    fun iterationsAboveMaximumAreRefused() {
        val header = blob().withInt(8, BackupCrypto.MAX_ITERATIONS + 1)
        assertFailsWith<BackupFormatException> { BackupCrypto.decrypt(header, passphrase) }
    }

    @Test
    fun negativeIterationsAreRefused() {
        assertFailsWith<BackupFormatException> {
            BackupCrypto.decrypt(blob().withInt(8, -1), passphrase)
        }
    }

    @Test
    fun encryptRefusesIterationsOutsideBounds() {
        assertFailsWith<IllegalArgumentException> {
            BackupCrypto.encrypt(plaintext, passphrase, BackupCrypto.MIN_ITERATIONS - 1)
        }
    }

    @Test
    fun twoEncryptionsOfTheSamePlaintextDiffer() {
        val a = blob()
        val b = blob()
        assertFalse(a.contentEquals(b))
        // Salt and nonce are both fresh, so the headers differ too.
        assertFalse(a.copyOfRange(12, 40).contentEquals(b.copyOfRange(12, 40)))
    }
}

class BackupCodecTest {
    private val iterations = BackupCrypto.MIN_ITERATIONS
    private val passphrase = "pass phrase".toCharArray()

    private val snapshot = Snapshot(
        exportedAt = 1_765_000_000_000L,
        appVersion = "1.0",
        accounts = listOf(AccountRecord(id = 1, name = "Cash ₹", type = AccountType.CASH, openingBalanceMinor = 5_000)),
        transactions = listOf(
            TransactionRecord(
                id = 7, type = TxType.EXPENSE, amountMinor = 12_345, accountId = 1,
                dateEpochDay = 20_000, payee = "Chai, \"Corner\"", note = "line\nbreak",
            ),
        ),
    )

    @Test
    fun encodeDecodeRoundTrip() {
        val blob = BackupCodec.encode(snapshot, passphrase, iterations)
        assertEquals(snapshot, BackupCodec.decode(blob, passphrase))
    }

    @Test
    fun wrongPassphraseSurfacesFromDecode() {
        val blob = BackupCodec.encode(snapshot, passphrase, iterations)
        assertFailsWith<WrongPassphraseException> {
            BackupCodec.decode(blob, "nope".toCharArray())
        }
    }

    @Test
    fun futureSchemaVersionIsRejected() {
        val future = snapshot.copy(schemaVersion = Snapshot.CURRENT_SCHEMA_VERSION + 1)
        val blob = BackupCodec.encode(future, passphrase, iterations)
        assertFailsWith<BackupFormatException> { BackupCodec.decode(blob, passphrase) }
    }

    @Test
    fun notGzipIsFormatError() {
        val blob = BackupCrypto.encrypt("plain text, not gzip".toByteArray(), passphrase, iterations)
        assertFailsWith<BackupFormatException> { BackupCodec.decode(blob, passphrase) }
    }

    @Test
    fun malformedJsonIsFormatError() {
        val gz = ByteArrayOutputStream().also { out ->
            GZIPOutputStream(out).use { it.write("{\"exportedAt\": ".toByteArray()) }
        }.toByteArray()
        val blob = BackupCrypto.encrypt(gz, passphrase, iterations)
        assertFailsWith<BackupFormatException> { BackupCodec.decode(blob, passphrase) }
    }

    @Test
    fun jsonMissingRequiredFieldIsFormatError() {
        val gz = ByteArrayOutputStream().also { out ->
            GZIPOutputStream(out).use { it.write("{\"accounts\": []}".toByteArray()) }
        }.toByteArray()
        val blob = BackupCrypto.encrypt(gz, passphrase, iterations)
        assertFailsWith<BackupFormatException> { BackupCodec.decode(blob, passphrase) }
    }

    @Test
    fun unknownKeysAreIgnored() {
        val json = """{"exportedAt": 5, "futureField": {"x": 1}, "accounts": []}"""
        val gz = ByteArrayOutputStream().also { out ->
            GZIPOutputStream(out).use { it.write(json.toByteArray()) }
        }.toByteArray()
        val decoded = BackupCodec.decode(BackupCrypto.encrypt(gz, passphrase, iterations), passphrase)
        assertEquals(5L, decoded.exportedAt)
    }

    @Test
    fun fileNameIsUtcAndSortable() {
        val millis = Instant.parse("2026-12-11T19:30:00Z").toEpochMilli()
        assertEquals("khata-20261211-193000.khata", BackupCodec.fileName(millis))
        assertEquals("khata-19700101-000000.khata", BackupCodec.fileName(0L))
        assertTrue(BackupCodec.fileName(millis) < BackupCodec.fileName(millis + 1_000))
    }

    @Test
    fun isBackupFileNameAcceptsOnlyTheExactShape() {
        assertTrue(BackupCodec.isBackupFileName("khata-20261211-193000.khata"))
        assertFalse(BackupCodec.isBackupFileName("khata-20261211-193000.khata.part"))
        assertFalse(BackupCodec.isBackupFileName("khata-20261211-193000.khata\n"))
        assertFalse(BackupCodec.isBackupFileName("khata-2026121-193000.khata"))
        assertFalse(BackupCodec.isBackupFileName("khata-20261211-193000.json"))
        assertFalse(BackupCodec.isBackupFileName("KHATA-20261211-193000.khata"))
        assertFalse(BackupCodec.isBackupFileName("backup-20261211-193000.khata"))
        assertFalse(BackupCodec.isBackupFileName("x/khata-20261211-193000.khata"))
        assertFalse(BackupCodec.isBackupFileName(""))
    }
}
