package io.github.r0x4nk.nexnote.data.local

import io.github.r0x4nk.nexnote.data.portable.ImportedNoteFile
import io.github.r0x4nk.nexnote.domain.model.NoteAttachment
import io.github.r0x4nk.nexnote.util.ImageFileManager
import io.github.r0x4nk.nexnote.util.copyStreaming
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

internal class ImportDiskFullException : IOException("Not enough space to import note files")

/** Stages verified payloads on the same filesystem as their final note-owned files. */
internal class PortableImportStorage(
    private val filesDir: File,
    private val availableBytes: (File) -> Long = File::getUsableSpace,
    private val journal: AttachmentImportJournal = AttachmentImportJournal(filesDir)
) {
    private val parent = File(filesDir, DIRECTORY)
    private var directory: File? = null
    private val published = mutableListOf<Pair<File, File>>()

    fun stage(
        file: ImportedNoteFile,
        declaredSize: Long?,
        open: () -> InputStream,
        checkCancellation: () -> Unit
    ): File {
        val root = directory ?: createDirectory().also { directory = it }
        if (declaredSize != null && declaredSize > availableBytes(root)) throw ImportDiskFullException()
        val target = File.createTempFile("payload-", ".part", root)
        open().use { input ->
            target.outputStream().use { output ->
                val length = copyStreaming(input, output, checkCancellation)
                if (file.isImage && length == 0L) throw IOException("Copied image is empty")
                output.fd.sync()
            }
        }
        return target
    }

    /** Publishes a complete file and records its potential owner before the atomic rename. */
    fun publish(noteId: Long, file: ImportedNoteFile, staged: File): String {
        ImageFileManager.ensureImageDir(filesDir)
        val path = if (file.isImage) nextImagePath(noteId) else {
            "${NoteAttachment.DIRECTORY}/note_${noteId}_${UUID.randomUUID()}." +
                NoteAttachment.safeExtension(file.displayName)
        }
        val destination = ImageFileManager.getImageFile(filesDir, path)
        val folder = requireNotNull(destination.parentFile)
        if (!folder.isDirectory && !folder.mkdirs() && !folder.isDirectory) throw IOException("Cannot create media directory")
        val marker = journal.begin(path)
        try {
            Files.move(staged.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE)
        } catch (error: Throwable) {
            marker.delete()
            throw error
        }
        published += destination to marker
        return path
    }

    fun close(committed: Boolean) {
        if (!committed) published.forEach { (file, marker) ->
            // Failed cleanup remains journalled for the next process.
            if (!file.exists() || file.delete()) marker.delete()
        }
        directory?.deleteRecursively()
    }

    private fun createDirectory(): File {
        if (!parent.isDirectory && !parent.mkdirs() && !parent.isDirectory) throw IOException("Cannot stage media")
        return Files.createTempDirectory(parent.toPath(), sessionPrefix).toFile()
    }

    private fun nextImagePath(noteId: Long): String {
        var timestamp = System.currentTimeMillis()
        while (true) {
            val path = ImageFileManager.buildRelativePath(noteId, timestamp++)
            if (!ImageFileManager.getImageFile(filesDir, path).exists()) return path
        }
    }

    companion object {
        private const val DIRECTORY = "portable-imports"
        private val sessionPrefix = "${UUID.randomUUID()}-"

        /** Previous processes can only leave private temporary files in this directory. */
        fun recoverInterrupted(filesDir: File) {
            File(filesDir, DIRECTORY).listFiles()?.forEach { directory ->
                if (!directory.name.startsWith(sessionPrefix)) directory.deleteRecursively()
            }
        }
    }
}
