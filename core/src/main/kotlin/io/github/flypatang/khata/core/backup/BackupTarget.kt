package io.github.flypatang.khata.core.backup

/**
 * A place that holds backup files: a WebDAV folder, or a folder on the device.
 * All calls block and must run off the main thread. All failures are [BackupTargetException].
 */
interface BackupTarget {
    /** Makes sure the destination folder exists, creating it if it can. */
    fun prepare()

    /** The plain file names (no path) of every file in the destination folder. */
    fun list(): List<String>

    /** Writes [bytes] as [name], replacing a file of that name. */
    fun upload(name: String, bytes: ByteArray)

    fun download(name: String): ByteArray

    /** Deleting a file that is already gone is not an error. */
    fun delete(name: String)

    /** The stored size of [name] in bytes, or null when the target cannot tell. */
    fun sizeOf(name: String): Long? = null
}

class BackupTargetException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** The file is not a Khata backup, is truncated, or is a version this build cannot read. */
class BackupFormatException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** The passphrase is wrong, or the file was tampered with. AES-GCM cannot tell which. */
class WrongPassphraseException : Exception("Wrong passphrase, or the backup file is damaged")
