package io.github.r0x4nk.nexnote.ui.screen.export

import io.github.r0x4nk.nexnote.data.portable.ImportedNote
import io.github.r0x4nk.nexnote.data.portable.ImportedNoteFile
import io.github.r0x4nk.nexnote.data.portable.PortableNoteManifest
import io.github.r0x4nk.nexnote.data.security.VaultEncryptedFile
import io.github.r0x4nk.nexnote.domain.model.Note
import io.github.r0x4nk.nexnote.domain.model.NoteAttachment
import io.github.r0x4nk.nexnote.util.referencedAttachments
import io.github.r0x4nk.nexnote.util.MarkdownBlock
import io.github.r0x4nk.nexnote.util.MarkdownColors
import io.github.r0x4nk.nexnote.util.MarkdownParser
import io.github.r0x4nk.nexnote.util.copyBounded
import io.github.r0x4nk.nexnote.util.PortableMediaLinks
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Portable bundles contain only live Markdown references, not files retained solely for undo. */
internal object AttachmentBundleExporter {
    private fun referencedFiles(note: Note): List<NoteAttachment> {
        if (note.imagePaths.isEmpty()) return emptyList()
        return MarkdownParser.parseBlocks(note.content, MarkdownColors.Unspecified).flatMap { block ->
            if (block is MarkdownBlock.ImageBlock) {
                listOf(NoteAttachment(block.path, block.path.substringAfterLast('/')))
            } else block.referencedAttachments()
        }.let { references ->
            val owned = note.imagePaths.toHashSet()
            references.filter { it.path in owned }
        }.distinctBy { it.path }
    }

    fun needsBundle(notes: List<Note>): Boolean = notes.any { referencedFiles(it).isNotEmpty() }

    fun write(
        destination: File,
        documentName: String,
        notes: List<Note>,
        fileProvider: (String) -> File,
        checkCancellation: () -> Unit = {},
        onWritingFiles: () -> Unit = {},
        writeDocument: (OutputStream, (Int, String) -> String) -> Unit
    ) {
        require(notes.none { it.isInVault }) { "Vault notes cannot be exported" }
        val filesByNote = notes.map { note ->
            checkCancellation()
            referencedFiles(note)
        }
        val files = filesByNote.flatten().distinctBy { it.path }
        val pathMap = files.mapIndexed { index, attachment ->
            attachment.path to "attachments/${index + 1}_${attachment.exportFileName()}"
        }.toMap()
        val pathsByNote = filesByNote.map { references ->
            references.associate { it.path to pathMap.getValue(it.path) }
        }
        try {
            ZipOutputStream(destination.outputStream().buffered()).use { zip ->
                zip.putNextEntry(ZipEntry(documentName))
                writeDocument(zip) { index, text -> PortableMediaLinks.rewrite(text, pathsByNote[index]) }
                zip.closeEntry()
                zip.putNextEntry(ZipEntry(PortableNoteManifest.PATH))
                PortableNoteManifest.writeIndex(zip, notes.size)
                zip.closeEntry()
                notes.forEachIndexed { index, note ->
                    checkCancellation()
                    val references = filesByNote[index]
                    val notePaths = pathsByNote[index]
                    val contents = note.copy(content = PortableMediaLinks.rewrite(note.content, notePaths))
                    val assets = references.map { file ->
                        ImportedNoteFile(notePaths.getValue(file.path), !NoteAttachment.isAttachmentPath(file.path))
                    }
                    zip.putNextEntry(ZipEntry(PortableNoteManifest.notePath(index + 1)))
                    PortableNoteManifest.writeNote(zip, ImportedNote(contents, assets))
                    zip.closeEntry()
                }
                if (files.isNotEmpty()) onWritingFiles()
                files.forEach { attachment ->
                    checkCancellation()
                    val source = fileProvider(attachment.path)
                    source.inputStream().buffered().use { input ->
                        input.mark(64)
                        val header = ByteArray(64)
                        val count = input.read(header)
                        if (count > 0 && VaultEncryptedFile.isEncoded(header.copyOf(count))) {
                            throw IOException("Encrypted files cannot be exported")
                        }
                        input.reset()
                        zip.setLevel(if (attachment.extension in compressedFileTypes) Deflater.NO_COMPRESSION else Deflater.BEST_SPEED)
                        zip.putNextEntry(ZipEntry(pathMap.getValue(attachment.path)))
                        copyBounded(input, zip,
                            if (NoteAttachment.isAttachmentPath(attachment.path)) Long.MAX_VALUE else 64L * 1024 * 1024,
                            checkCancellation)
                        zip.closeEntry()
                    }
                }
            }
        } catch (error: Throwable) {
            destination.delete()
            throw error
        }
    }

    private fun NoteAttachment.exportFileName(): String {
        val suffix = ".$extension"
        val sanitized = displayName.replace(Regex("[^\\p{L}\\p{N}._-]"), "_").trim('.')
        val stem = if (sanitized.endsWith(suffix, ignoreCase = true)) sanitized.dropLast(suffix.length) else sanitized
        return stem.ifBlank { "attachment" }.take(120 - suffix.length) + suffix
    }

    private val compressedFileTypes = setOf("zip", "7z", "gz", "pdf", "jpg", "jpeg", "png", "webp", "mp3", "mp4", "ogg", "m4a", "mkv", "webm")
}
