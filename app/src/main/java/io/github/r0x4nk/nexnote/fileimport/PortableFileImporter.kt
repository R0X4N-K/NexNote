package io.github.r0x4nk.nexnote.fileimport

import io.github.r0x4nk.nexnote.R
import io.github.r0x4nk.nexnote.data.local.ImportDiskFullException
import io.github.r0x4nk.nexnote.data.portable.ImportedNote
import io.github.r0x4nk.nexnote.data.portable.ImportedNoteFile
import io.github.r0x4nk.nexnote.data.portable.PortableNoteManifest
import io.github.r0x4nk.nexnote.data.repository.NoteImportRepository
import io.github.r0x4nk.nexnote.data.security.VaultEncryptedFile
import io.github.r0x4nk.nexnote.di.StringProvider
import io.github.r0x4nk.nexnote.domain.model.Note
import io.github.r0x4nk.nexnote.util.InputTooLargeException
import io.github.r0x4nk.nexnote.util.PortableMediaLinks
import io.github.r0x4nk.nexnote.util.copyBounded
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.util.UUID
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipFile
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive

/** Reads portable NexNote archives through a private, seekable snapshot of the selected file. */
internal class PortableFileImporter(
    private val cacheDir: File,
    private val repository: NoteImportRepository,
    private val strings: StringProvider,
    private val availableBytes: (File) -> Long = File::getUsableSpace
) {
    suspend fun importArchive(
        input: InputStream,
        now: Long,
        declaredSize: Long? = null,
        onPhase: (ImportPhase) -> Unit = {}
    ): ExternalFileImportResult {
        val caller = coroutineContext
        if (declaredSize != null && declaredSize > availableBytes(cacheDir)) throw ImportDiskFullException()
        val snapshot = File.createTempFile(sessionPrefix, ".zip", cacheDir)
        try {
            snapshot.outputStream().use { output ->
                copyBounded(input, output, Long.MAX_VALUE, caller::ensureActive)
            }
            onPhase(ImportPhase.Verifying)
            return ZipFile(snapshot).use { zip ->
                val archive = PortableArchive(zip, caller::ensureActive)
                val noteIds = if (archive.hasManifest) {
                    repository.importNotes(archive.noteCount, archive::readNote, archive::openFile, archive::fileSize) {
                        onPhase(ImportPhase.Saving)
                    }
                } else {
                    archive.validateLegacyLayout()
                    val note = readLegacyNote(archive, now)
                    repository.importNotes(1, { note }, archive::openFile, archive::fileSize) {
                        onPhase(ImportPhase.Saving)
                    }
                }
                noteIds.toImportResult()
            }
        } catch (_: ZipException) {
            return ExternalFileImportResult.Failed(strings.get(R.string.import_error_invalid_archive))
        } catch (_: IllegalArgumentException) {
            return ExternalFileImportResult.Failed(strings.get(R.string.import_error_invalid_archive))
        } finally {
            snapshot.delete()
        }
    }

    suspend fun importPdf(
        input: InputStream,
        name: String,
        now: Long,
        declaredSize: Long? = null,
        onPhase: (ImportPhase) -> Unit = {}
    ): ExternalFileImportResult {
        val base = name.substringAfterLast('/').substringAfterLast(':').ifBlank { "document.pdf" }
        val displayName = if (base.endsWith(".pdf", ignoreCase = true)) base else "$base.pdf"
        val file = ImportedNoteFile("document.pdf", isImage = false, displayName = displayName)
        val note = newNote(name, now)
        onPhase(ImportPhase.Verifying)
        return repository.importNotes(1, { ImportedNote(note, listOf(file)) }, { input }, { declaredSize }) {
            onPhase(ImportPhase.Saving)
        }.toImportResult()
    }

    private fun readLegacyNote(archive: PortableArchive, now: Long): ImportedNote {
        val document = archive.legacyDocument
        var note = newNote(document.name, now)
        val files = archive.attachments.toMutableList()
        if (document.name.endsWith(".pdf", ignoreCase = true)) {
            files.add(0, document.name)
        } else {
            val parsed = TextFileImportParser.parse(document.name, archive.readText(document), strings)
            if (parsed is TextFileImportParseResult.Rejected) throw RejectedImportException(parsed.message)
            note = note.copy(content = (parsed as TextFileImportParseResult.Parsed).file.content)
        }
        val images = PortableMediaLinks.images(note.content)
        return ImportedNote(note, files.map { path ->
            val displayName = if (path == document.name) path else path.substringAfter('/').substringAfter('_')
            ImportedNoteFile(path, path in images, displayName)
        })
    }

    private fun newNote(name: String, now: Long) = Note(
        title = TextFileImportParser.titleFromDisplayName(name, strings),
        creationDate = now,
        lastModifiedDate = now
    )

    private fun List<Long>.toImportResult(): ExternalFileImportResult =
        if (size == 1) ExternalFileImportResult.Imported(single())
        else ExternalFileImportResult.BatchImported(size)

    companion object {
        private const val SNAPSHOT_PREFIX = "note-import-"
        private val sessionPrefix = "$SNAPSHOT_PREFIX${UUID.randomUUID()}-"

        /** Startup cleanup skips snapshots created by imports in the current process. */
        fun cleanupInterruptedSnapshots(cacheDir: File) {
            cacheDir.listFiles()?.forEach { file ->
                if (file.name.startsWith(SNAPSHOT_PREFIX) && !file.name.startsWith(sessionPrefix) &&
                    file.name.endsWith(".zip")
                ) {
                    file.delete()
                }
            }
        }
    }
}

internal class RejectedImportException(message: String) : Exception(message)

private class PortableArchive(
    private val zip: ZipFile,
    private val checkCancellation: () -> Unit
) {
    private val entries = buildMap {
        for (entry in zip.entries()) {
            checkCancellation()
            val name = entry.name
            require(name.isNotEmpty() && name.none { it.isISOControl() || it == '\\' })
            val segments = name.removeSuffix("/").split('/')
            require(segments.none { it.isEmpty() || it == "." || it == ".." })
            require(put(name, entry) == null) { "Duplicate ZIP entry" }
        }
    }
    val hasManifest: Boolean get() = PortableNoteManifest.PATH in entries
    val attachments: List<String> get() = entries.keys.filter(attachmentPath::matches)
    val legacyDocument: ZipEntry get() = entries.values.singleOrNull { entry ->
        '/' !in entry.name && entry.name.substringAfterLast('.', "").lowercase() in documentExtensions
    } ?: throw ZipException("Missing or ambiguous export document")

    val noteCount: Int get() = readEntryBytes(PortableNoteManifest.PATH, MAX_INDEX_BYTES)
        .inputStream().use(PortableNoteManifest::readCount).also { count ->
            require(count <= entries.size - 1)
            require(entries.keys.count { it.startsWith("nexnote/notes/") && !it.endsWith('/') } == count)
        }

    fun validateLegacyLayout() {
        val document = legacyDocument
        require(entries.keys.all { it == document.name || it == "attachments/" || attachmentPath.matches(it) })
    }

    fun readNote(number: Int): ImportedNote {
        val path = PortableNoteManifest.notePath(number)
        val source = readEntryBytes(path, MAX_NOTE_BYTES).inputStream().use(PortableNoteManifest::readNote)
        if (source.files.isEmpty()) return source
        val destinations = PortableMediaLinks.destinations(source.note.content)
        val images = PortableMediaLinks.images(source.note.content)
        val uniquePaths = mutableSetOf<String>()
        require(source.files.all { file ->
            attachmentPath.matches(file.path) && file.path in entries && file.path in destinations &&
                (!file.isImage || file.path in images) && uniquePaths.add(file.path)
        })
        return source
    }

    fun readText(entry: ZipEntry): ByteArray =
        readEntryBytes(entry.name, TextFileImportParser.MAX_CONTENT_BYTES)

    fun fileSize(file: ImportedNoteFile): Long? = entries[file.path]?.size?.takeIf { it >= 0L }

    fun openFile(file: ImportedNoteFile): InputStream {
        val input = verifiedStream(file.path).buffered()
        try {
            if (VaultEncryptedFile.isEncoded(input.peekHeader())) {
                throw ZipException("Encrypted NexNote file")
            }
            return input
        } catch (error: Throwable) {
            input.close()
            throw error
        }
    }

    private fun readEntryBytes(path: String, maxBytes: Int): ByteArray {
        val entry = entries[path] ?: throw ZipException("Missing export entry")
        if (entry.size > maxBytes) throw InputTooLargeException("Export text exceeds the import limit")
        val output = ByteArrayOutputStream()
        verifiedStream(path).use { copyBounded(it, output, maxBytes.toLong(), checkCancellation) }
        return output.toByteArray()
    }

    private fun verifiedStream(path: String): InputStream {
        val entry = entries[path] ?: throw ZipException("Missing export entry")
        require(!entry.isDirectory && entry.size >= 0L && entry.crc >= 0L)
        val source = zip.getInputStream(entry) ?: throw ZipException("Cannot read export entry")
        return object : FilterInputStream(source) {
            private val crc = CRC32()
            private var size = 0L
            private val singleByte = ByteArray(1)

            override fun read(): Int =
                if (read(singleByte, 0, 1) == -1) -1 else singleByte[0].toInt() and 0xff

            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                checkCancellation()
                val count = source.read(buffer, offset, length)
                if (count < 0) {
                    if (size != entry.size || crc.value != entry.crc) throw ZipException("Corrupt export entry")
                } else {
                    if (count > entry.size - size) throw ZipException("Incorrect export entry size")
                    size += count
                    crc.update(buffer, offset, count)
                }
                return count
            }
        }
    }

    companion object {
        private const val MAX_INDEX_BYTES = 4096
        private const val MAX_NOTE_BYTES = 4 * 1024 * 1024
        private val documentExtensions = setOf("txt", "md", "pdf")
        private val attachmentPath = Regex("""attachments/[1-9][0-9]*_[\p{L}\p{N}._-]+""")
    }
}

internal fun BufferedInputStream.peekHeader(): ByteArray {
    val size = 64
    mark(size)
    val bytes = ByteArray(size)
    var count = 0
    while (count < size) {
        val read = read(bytes, count, size - count)
        if (read == -1) break
        count += read
    }
    reset()
    return bytes.copyOf(count)
}
