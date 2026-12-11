package io.github.flypatang.khata.core.backup

object Retention {
    /**
     * The backup files to delete so that only the [keep] newest remain. Names that are not
     * backup file names are never returned. keep < 1 is treated as 1.
     */
    fun selectForDeletion(names: List<String>, keep: Int): List<String> {
        val keepCount = keep.coerceAtLeast(1)
        // File names sort by time, so a reverse lexicographic sort is newest first.
        val backups = names.filter { BackupCodec.isBackupFileName(it) }.distinct()
            .sortedDescending()
        return backups.drop(keepCount)
    }
}
