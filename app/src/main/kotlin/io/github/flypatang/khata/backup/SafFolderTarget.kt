package io.github.flypatang.khata.backup

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import io.github.flypatang.khata.core.backup.BackupTarget
import io.github.flypatang.khata.core.backup.BackupTargetException

/** A SAF document tree as a [BackupTarget]. Files are written as application/octet-stream. */
class SafFolderTarget(context: Context, private val treeUri: Uri) : BackupTarget {

    private val resolver = context.applicationContext.contentResolver
    private val appContext = context.applicationContext

    private fun root(): DocumentFile {
        val root = DocumentFile.fromTreeUri(appContext, treeUri)
        if (root == null || !root.exists() || !root.canWrite()) {
            throw BackupTargetException(NOT_ACCESSIBLE)
        }
        return root
    }

    override fun prepare() {
        wrap("The backup folder could not be checked") { root() }
    }

    override fun list(): List<String> = wrap("The backup folder could not be listed") {
        root().listFiles().filter { it.isFile }.mapNotNull { it.name }
    }

    override fun upload(name: String, bytes: ByteArray) = wrap("Could not write $name to the backup folder") {
        val root = root()
        root.findFile(name)?.delete()
        val file = root.createFile(MIME_TYPE, name)
            ?: throw BackupTargetException("The provider refused to create $name")
        if (file.name != name && !file.renameTo(name)) {
            file.delete()
            throw BackupTargetException("The provider would not keep the name $name")
        }
        val stream = resolver.openOutputStream(file.uri)
            ?: throw BackupTargetException("Could not open $name for writing")
        stream.use { it.write(bytes) }
    }

    override fun download(name: String): ByteArray = wrap("Could not read $name from the backup folder") {
        val file = root().findFile(name)
            ?: throw BackupTargetException("$name is not in the backup folder")
        val stream = resolver.openInputStream(file.uri)
            ?: throw BackupTargetException("Could not open $name for reading")
        stream.use { it.readBytes() }
    }

    /** Null when the file is missing or the provider reports no size (0 means unknown here). */
    override fun sizeOf(name: String): Long? = wrap("Could not read the size of $name") {
        root().findFile(name)?.length()?.takeIf { it > 0 }
    }

    override fun delete(name: String) = wrap("Could not delete $name from the backup folder") {
        root().findFile(name)?.delete()
        Unit
    }

    /** Every failure, including SecurityException from the provider, becomes a BackupTargetException. */
    private inline fun <T> wrap(message: String, block: () -> T): T = try {
        block()
    } catch (e: BackupTargetException) {
        throw e
    } catch (e: Exception) {
        throw BackupTargetException(if (e is SecurityException) NOT_ACCESSIBLE else message, e)
    }

    private companion object {
        const val MIME_TYPE = "application/octet-stream"
        const val NOT_ACCESSIBLE = "The backup folder is no longer accessible. Choose it again."
    }
}
