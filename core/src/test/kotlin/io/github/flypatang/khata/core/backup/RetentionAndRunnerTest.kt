package io.github.flypatang.khata.core.backup

import io.github.flypatang.khata.core.model.AccountRecord
import io.github.flypatang.khata.core.model.AccountType
import io.github.flypatang.khata.core.model.Snapshot
import org.junit.Test
import java.time.Instant
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RetentionTest {
    private val old1 = "khata-20261201-000000.khata"
    private val old2 = "khata-20261202-000000.khata"
    private val old3 = "khata-20261203-000000.khata"
    private val newest = "khata-20261204-000000.khata"
    private val now = Instant.parse("2026-12-11T19:30:00Z").toEpochMilli()

    @Test
    fun keepsTheNewestAndSelectsTheRest() {
        val names = listOf(old2, newest, old1, old3)
        assertEquals(listOf(old3, old2, old1).sorted(), Retention.selectForDeletion(names, 1).sorted())
        assertEquals(listOf(old1, old2).sorted(), Retention.selectForDeletion(names, 2).sorted())
    }

    @Test
    fun nothingSelectedWhenWithinKeep() {
        assertEquals(emptyList(), Retention.selectForDeletion(listOf(old1, newest), 14))
    }

    @Test
    fun foreignNamesAreNeverSelected() {
        val foreign = listOf(
            "notes.txt",
            "khata-20261201-000000.khata.part",
            "khata-2026-12-01.khata",
            "other-20261201-000000.khata",
            "khata-20261201-000000.json",
            "KHATA-20261201-000000.khata",
            "photo.jpg",
        )
        val selected = Retention.selectForDeletion(foreign + listOf(old1, old2, newest), 1)
        assertEquals(listOf(old1, old2), selected.sorted())
        for (name in foreign) assertTrue(name !in selected, "deleted foreign file $name")
    }

    @Test
    fun keepBelowOneActsAsOne() {
        assertEquals(listOf(old1, old2, old3), Retention.selectForDeletion(listOf(old1, old2, old3, newest), 0).sorted())
        assertEquals(3, Retention.selectForDeletion(listOf(old1, old2, old3, newest), -5).size)
    }

    @Test
    fun emptyListSelectsNothing() {
        assertEquals(emptyList(), Retention.selectForDeletion(emptyList(), 3))
    }

    @Test
    fun impossibleCalendarDatesAreNotBackupNames() {
        assertFalse(BackupCodec.isBackupFileName("khata-99999999-999999.khata"))
        assertFalse(BackupCodec.isBackupFileName("khata-20261301-000000.khata"))
        assertFalse(BackupCodec.isBackupFileName("khata-20260230-000000.khata"))
        assertFalse(BackupCodec.isBackupFileName("khata-20261201-240000.khata"))
        assertNull(BackupCodec.timestampOf("khata-99999999-999999.khata"))
        assertTrue(BackupCodec.isBackupFileName("khata-20261231-235959.khata"))
    }

    @Test
    fun timestampOfIsUtcEpochMillis() {
        assertEquals(now, BackupCodec.timestampOf("khata-20261211-193000.khata"))
        assertNull(BackupCodec.timestampOf("notes.txt"))
    }

    @Test
    fun farFutureBackupsNeitherDeletedNorCounted() {
        val future = "khata-99991231-235959.khata"
        // Without a clock the future name counts as the newest, which is the hazard the clock guards against.
        assertEquals(
            listOf(old1, old2).sorted(),
            Retention.selectForDeletion(listOf(old1, old2, future), 1).sorted(),
        )
        // With the clock, the future file is ignored: it is not deleted and does not count towards keep.
        val selected = Retention.selectForDeletion(listOf(old1, old2, old3, future), 2, now)
        assertEquals(listOf(old1).sorted(), selected.sorted())
        assertTrue(future !in selected)
        assertEquals(emptyList(), Retention.selectForDeletion(listOf(future), 1, now))
    }

    @Test
    fun backupWithinTwentyFourHoursOfTheClockStillCounts() {
        val soon = "khata-20261212-183000.khata" // 23 h after now
        val selected = Retention.selectForDeletion(listOf(old1, soon), 1, now)
        assertEquals(listOf(old1), selected)
    }
}

class BackupRunnerTest {
    private val passphrase = "pass".toCharArray()
    private val snapshot = Snapshot(
        exportedAt = 1L,
        accounts = listOf(AccountRecord(id = 1, name = "Cash", type = AccountType.CASH)),
    )
    private val now = Instant.parse("2026-12-11T19:30:00Z").toEpochMilli()
    private val newName = "khata-20261211-193000.khata"

    /** An in-memory BackupTarget. Hooks let a test make individual operations misbehave. */
    private class FakeTarget(
        val files: MutableMap<String, ByteArray> = mutableMapOf(),
        var dropUploads: Boolean = false,
        var failDeleteOf: Set<String> = emptySet(),
        var reportSizes: Boolean = true,
        var sizeLie: Long? = null,
    ) : BackupTarget {
        var prepared = 0
        val deletions = mutableListOf<String>()

        override fun prepare() {
            prepared++
        }

        override fun list(): List<String> = files.keys.toList()

        override fun upload(name: String, bytes: ByteArray) {
            if (!dropUploads) files[name] = bytes
        }

        override fun download(name: String): ByteArray =
            files[name] ?: throw BackupTargetException("missing $name")

        override fun delete(name: String) {
            if (name in failDeleteOf) throw BackupTargetException("refused to delete $name")
            deletions += name
            files.remove(name)
        }

        override fun sizeOf(name: String): Long? {
            if (!reportSizes) return null
            return sizeLie ?: files[name]?.size?.toLong()
        }
    }

    @Test
    fun uploadsEncryptedBackupAndKeepsNewest() {
        val target = FakeTarget(
            files = mutableMapOf(
                "khata-20261201-000000.khata" to ByteArray(1),
                "khata-20261202-000000.khata" to ByteArray(1),
                "khata-20261203-000000.khata" to ByteArray(1),
                "readme.txt" to ByteArray(1),
            ),
        )
        val outcome = BackupRunner.run(target, snapshot, passphrase, keep = 2, nowMillis = now,
            iterations = BackupCrypto.MIN_ITERATIONS)

        assertEquals(newName, outcome.fileName)
        assertEquals(1, target.prepared)
        assertEquals(listOf("khata-20261201-000000.khata", "khata-20261202-000000.khata"), outcome.deleted.sorted())
        assertEquals(outcome.sizeBytes, target.files.getValue(newName).size)
        assertEquals(
            setOf(newName, "khata-20261203-000000.khata", "readme.txt"),
            target.files.keys,
        )
        assertEquals(snapshot, BackupCodec.decode(target.files.getValue(newName), passphrase))
    }

    @Test
    fun deleteFailureDoesNotFailTheRun() {
        val stuck = "khata-20261201-000000.khata"
        val target = FakeTarget(
            files = mutableMapOf(stuck to ByteArray(1), "khata-20261202-000000.khata" to ByteArray(1)),
            failDeleteOf = setOf(stuck),
        )
        val outcome = BackupRunner.run(target, snapshot, passphrase, keep = 1, nowMillis = now,
            iterations = BackupCrypto.MIN_ITERATIONS)

        assertEquals(listOf("khata-20261202-000000.khata"), outcome.deleted)
        assertTrue(stuck in target.files)
        assertTrue(newName in target.files)
    }

    @Test
    fun uploadNotVisibleInListingIsAnError() {
        val target = FakeTarget(dropUploads = true)
        assertFailsWith<BackupTargetException> {
            BackupRunner.run(target, snapshot, passphrase, keep = 5, nowMillis = now,
                iterations = BackupCrypto.MIN_ITERATIONS)
        }
    }

    @Test
    fun sizeMismatchFailsBeforeAnyDeletion() {
        val old1 = "khata-20261201-000000.khata"
        val old2 = "khata-20261202-000000.khata"
        val target = FakeTarget(
            files = mutableMapOf(old1 to ByteArray(1), old2 to ByteArray(1)),
            sizeLie = 1L,
        )
        val e = assertFailsWith<BackupTargetException> {
            BackupRunner.run(target, snapshot, passphrase, keep = 1, nowMillis = now,
                iterations = BackupCrypto.MIN_ITERATIONS)
        }
        assertTrue(e.message!!.contains("wrong size"), e.message)
        assertEquals(emptyList(), target.deletions)
        assertTrue(old1 in target.files && old2 in target.files)
    }

    @Test
    fun unknownSizeProceeds() {
        val old1 = "khata-20261201-000000.khata"
        val target = FakeTarget(files = mutableMapOf(old1 to ByteArray(1)), reportSizes = false)
        val outcome = BackupRunner.run(target, snapshot, passphrase, keep = 1, nowMillis = now,
            iterations = BackupCrypto.MIN_ITERATIONS)
        assertEquals(listOf(old1), outcome.deleted)
        assertEquals(setOf(newName), target.files.keys)
    }

    @Test
    fun newestUploadIsNeverDeletedEvenIfItSortsOldest() {
        // Clock skew: an existing backup has a later timestamp than the one just made.
        val future = "khata-20991231-235959.khata"
        val target = FakeTarget(files = mutableMapOf(future to ByteArray(1)))
        val outcome = BackupRunner.run(target, snapshot, passphrase, keep = 1, nowMillis = now,
            iterations = BackupCrypto.MIN_ITERATIONS)
        assertTrue(newName in target.files)
        assertEquals(emptyList(), outcome.deleted)
    }

    @Test
    fun farFutureFileDoesNotPushRealBackupsOut() {
        val real = "khata-20261201-000000.khata"
        val future = "khata-99991231-235959.khata"
        val target = FakeTarget(files = mutableMapOf(real to ByteArray(1), future to ByteArray(1)))
        val outcome = BackupRunner.run(target, snapshot, passphrase, keep = 2, nowMillis = now,
            iterations = BackupCrypto.MIN_ITERATIONS)
        assertEquals(emptyList(), outcome.deleted)
        assertTrue(real in target.files && future in target.files && newName in target.files)
    }

    @Test
    fun keepZeroStillKeepsTheNewBackup() {
        val target = FakeTarget(files = mutableMapOf("khata-20261201-000000.khata" to ByteArray(1)))
        BackupRunner.run(target, snapshot, passphrase, keep = 0, nowMillis = now,
            iterations = BackupCrypto.MIN_ITERATIONS)
        assertEquals(setOf(newName), target.files.keys)
    }

    @Test
    fun downloadedBytesDecryptWithPassphrase() {
        val target = FakeTarget()
        BackupRunner.run(target, snapshot, passphrase, keep = 3, nowMillis = now,
            iterations = BackupCrypto.MIN_ITERATIONS)
        assertContentEquals(target.download(newName), target.files.getValue(newName))
    }
}
