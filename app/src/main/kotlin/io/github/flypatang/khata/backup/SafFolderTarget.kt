package io.github.flypatang.khata.backup

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.documentfile.provider.DocumentFile
import io.github.flypatang.khata.core.backup.BackupCodec
import io.github.flypatang.khata.core.backup.BackupTarget
import io.github.flypatang.khata.core.backup.BackupTargetException
import java.io.ByteArrayOutputStream
import java.io.InputStream

/**
 * A SAF document tree as a [BackupTarget]. Files are written as application/octet-stream.
 *
 * Child listings use one provider query per call (see [children]) rather than one IPC per file.
 */
class SafFolderTarget(context: Context, private val treeUri: Uri) : BackupTarget {

    private val appContext = context.applicationContext
    private val resolver = appContext.contentResolver

    private class Child(val documentId: String, val name: String, val isDirectory: Boolean, val size: Long?)

    private fun root(): DocumentFile {
        val root = DocumentFile.fromTreeUri(appContext, treeUri)
        if (root == null || !root.exists() || !root.canWrite()) {
            throw BackupTargetException(NOT_ACCESSIBLE)
        }
        return root
    }

    private fun parentUri(): Uri =
        DocumentsContract.buildDocumentUriUsingTree(treeUri, DocumentsContract.getTreeDocumentId(treeUri))

    private fun documentUri(documentId: String): Uri =
        DocumentsContract.buildDocumentUriUsingTree(treeUri, documentId)

    /** Every child of the folder, from a single provider query. Throws when the provider gives no cursor. */
    private fun children(): List<Child> {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(
            treeUri,
            DocumentsContract.getTreeDocumentId(treeUri),
        )
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
        )
        val cursor = resolver.query(childrenUri, projection, null, null, null)
            ?: throw BackupTargetException(NOT_ACCESSIBLE)
        return cursor.use { c ->
            val idCol = c.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameCol = c.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeCol = c.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
            val sizeCol = c.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_SIZE)
            val out = ArrayList<Child>(c.count)
            while (c.moveToNext()) {
                val id = c.getString(idCol) ?: continue
                val name = c.getString(nameCol) ?: continue
                val isDirectory = c.getString(mimeCol) == DocumentsContract.Document.MIME_TYPE_DIR
                val size = if (c.isNull(sizeCol)) null else c.getLong(sizeCol)
                out += Child(id, name, isDirectory, size)
            }
            out
        }
    }

    /** The plain file (not folder) called [name], from [children]. */
    private fun List<Child>.file(name: String): Child? = firstOrNull { !it.isDirectory && it.name == name }

    /** The display name the provider reports for [uri], or null when it reports none. */
    private fun displayNameOf(uri: Uri): String? =
        resolver.query(uri, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getString(0) else null
        }

    /** Deletes [uri] and ignores any failure. Used only to clean up after a failed write. */
    private fun removeQuietly(uri: Uri) {
        try {
            DocumentsContract.deleteDocument(resolver, uri)
        } catch (e: Exception) {
            // Best effort: a leftover .part file is removed before the next upload.
        }
    }

    override fun prepare() {
        wrap("The backup folder could not be checked") { root() }
    }

    /** Plain file names. Leftover ".part" files are returned too; BackupCodec.isBackupFileName filters them. */
    override fun list(): List<String> = wrap("The backup folder could not be listed") {
        children().filter { !it.isDirectory }.map { it.name }
    }

    override fun upload(name: String, bytes: ByteArray) {
        wrap("Could not write $name to the backup folder") {
            val partName = "$name$PART_SUFFIX"
            val existing = children()

            // A leftover from an earlier failed upload is removed first, best effort.
            existing.file(partName)?.let { removeQuietly(documentUri(it.documentId)) }

            // 1. A new document under the part name. The old backup, if any, is left alone until the new
            //    content is fully written.
            val part = DocumentsContract.createDocument(resolver, parentUri(), MIME_TYPE, partName)
                ?: throw BackupTargetException("The provider refused to create $name")
            try {
                if (displayNameOf(part) != partName) {
                    throw BackupTargetException("The provider would not keep the name $partName")
                }

                // 2. Write the bytes.
                val stream = resolver.openOutputStream(part)
                    ?: throw BackupTargetException("Could not open $name for writing")
                stream.use { it.write(bytes) }

                // 3. Only now replace the old file of that name.
                existing.file(name)?.let { old ->
                    if (!DocumentsContract.deleteDocument(resolver, documentUri(old.documentId))) {
                        throw BackupTargetException("Could not replace the existing $name")
                    }
                }

                // 4. Give it the real name. Some providers return a different Uri, or null on a no-op.
                val renamed = DocumentsContract.renameDocument(resolver, part, name) ?: part
                if (displayNameOf(renamed) != name) {
                    removeQuietly(renamed)
                    throw BackupTargetException("The provider would not keep the name $name")
                }
            } catch (e: Exception) {
                removeQuietly(part)
                throw e
            }
            Unit
        }
    }

    override fun download(name: String): ByteArray = wrap("Could not read $name from the backup folder") {
        val file = children().file(name)
            ?: throw BackupTargetException("$name is not in the backup folder")
        val size = file.size
        if (size != null && size > BackupCodec.MAX_BACKUP_BYTES) {
            throw BackupTargetException("$name is too large to be a Khata backup")
        }
        val stream = resolver.openInputStream(documentUri(file.documentId))
            ?: throw BackupTargetException("Could not open $name for reading")
        stream.use { readCapped(it, name) }
    }

    /** Null when the file is missing or the provider reports no size (0 means unknown here). */
    override fun sizeOf(name: String): Long? = wrap("Could not read the size of $name") {
        children().file(name)?.size?.takeIf { it > 0 }
    }

    override fun delete(name: String) {
        wrap("Could not delete $name from the backup folder") {
            val file = children().file(name)
            if (file != null && !DocumentsContract.deleteDocument(resolver, documentUri(file.documentId))) {
                throw BackupTargetException("Could not delete $name from the backup folder")
            }
            Unit
        }
    }

    /** Reads at most [BackupCodec.MAX_BACKUP_BYTES] and stops as soon as the cap is passed. */
    private fun readCapped(input: InputStream, name: String): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(BUFFER_BYTES)
        var total = 0L
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            total += n
            if (total > BackupCodec.MAX_BACKUP_BYTES) {
                throw BackupTargetException("$name is too large to be a Khata backup")
            }
            out.write(buffer, 0, n)
        }
        return out.toByteArray()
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
        const val PART_SUFFIX = ".part"
        const val BUFFER_BYTES = 64 * 1024
        const val NOT_ACCESSIBLE = "The backup folder is no longer accessible. Choose it again."
    }
}
