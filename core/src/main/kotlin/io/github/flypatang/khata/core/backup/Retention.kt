package io.github.flypatang.khata.core.backup

/** The timestamp of a backup file name in epoch millis (UTC), or null when [name] is not one. */
fun BackupCodec.timestampOf(name: String): Long? = timestampOfName(name)

object Retention {
    /** Backups dated later than this past the clock are ignored by [selectForDeletion]. */
    private const val FUTURE_TOLERANCE_MILLIS = 24L * 60 * 60 * 1000

    /**
     * The backup files to delete so that only the [keep] newest remain. Names that are not
     * backup file names are never returned. keep < 1 is treated as 1.
     *
     * When [nowMillis] is given, a backup dated more than 24 h after it is ignored entirely: it is
     * never returned and does not count towards [keep], so a file with a wrong or far-future date
     * cannot push real backups out.
     */
    fun selectForDeletion(names: List<String>, keep: Int, nowMillis: Long? = null): List<String> {
        val keepCount = keep.coerceAtLeast(1)
        val latest = nowMillis?.let { it + FUTURE_TOLERANCE_MILLIS }
        // File names sort by time, so a reverse lexicographic sort is newest first.
        val backups = names.distinct()
            .filter { name ->
                val timestamp = BackupCodec.timestampOf(name)
                timestamp != null && (latest == null || timestamp <= latest)
            }
            .sortedDescending()
        return backups.drop(keepCount)
    }
}
