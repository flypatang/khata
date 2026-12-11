package io.github.flypatang.khata.core.backup

import io.github.flypatang.khata.core.model.Snapshot

data class BackupOutcome(val fileName: String, val sizeBytes: Int, val deleted: List<String>)

object BackupRunner {
    /**
     * prepare, upload, confirm the name is in list() and that its stored size matches (when the
     * target reports one), then delete what Retention selects. A failed delete of an old file does
     * not fail the backup.
     * @throws BackupTargetException if the upload cannot be confirmed or the stored size is wrong;
     *   nothing is deleted in that case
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
        val storedSize = target.sizeOf(name)
        if (storedSize != null && storedSize != bytes.size.toLong()) {
            throw BackupTargetException("The stored backup has the wrong size; older backups were kept")
        }

        val deleted = mutableListOf<String>()
        // The file just uploaded is never a deletion candidate, even if clock skew makes it sort oldest.
        for (old in Retention.selectForDeletion(names, keep, nowMillis).filter { it != name }) {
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
