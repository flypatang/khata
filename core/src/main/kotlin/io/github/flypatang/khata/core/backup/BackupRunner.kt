package io.github.flypatang.khata.core.backup

import io.github.flypatang.khata.core.model.Snapshot

data class BackupOutcome(val fileName: String, val sizeBytes: Int, val deleted: List<String>)

object BackupRunner {
    /**
     * prepare, upload, confirm the name is in list(), then delete what Retention selects.
     * A failed delete of an old file does not fail the backup.
     * @throws BackupTargetException if the upload cannot be confirmed
     */
    fun run(
        target: BackupTarget,
        snapshot: Snapshot,
        passphrase: CharArray,
        keep: Int,
        nowMillis: Long,
        iterations: Int = BackupCrypto.DEFAULT_ITERATIONS,
    ): BackupOutcome {
        val bytes = BackupCodec.encode(snapshot, passphrase, iterations)
        val name = BackupCodec.fileName(nowMillis)

        target.prepare()
        target.upload(name, bytes)
        val names = target.list()
        if (name !in names) {
            throw BackupTargetException("Upload of $name could not be confirmed: it is not in the folder listing")
        }

        val deleted = mutableListOf<String>()
        // The file just uploaded is never a deletion candidate, even if clock skew makes it sort oldest.
        for (old in Retention.selectForDeletion(names, keep).filter { it != name }) {
            try {
                target.delete(old)
                deleted += old
            } catch (e: BackupTargetException) {
                // Old copies are cleaned up on the next run; this backup still succeeded.
            }
        }
        return BackupOutcome(fileName = name, sizeBytes = bytes.size, deleted = deleted)
    }
}
