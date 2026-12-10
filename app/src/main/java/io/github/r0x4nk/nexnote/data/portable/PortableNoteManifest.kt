package io.github.r0x4nk.nexnote.data.portable

import io.github.r0x4nk.nexnote.domain.model.Note
import java.io.InputStream
import java.io.OutputStream
import java.util.Properties

internal data class ImportedNoteFile(
    val path: String,
    val isImage: Boolean,
    val displayName: String = path.substringAfterLast('/')
)

internal data class ImportedNote(
    val note: Note,
    val files: List<ImportedNoteFile>
)

/** Versioned source notes stored alongside the human-readable export document. */
internal object PortableNoteManifest {
    const val PATH = "nexnote/manifest.properties"
    private const val VERSION = "1"

    fun notePath(number: Int): String = "nexnote/notes/$number.properties"

    fun writeIndex(output: OutputStream, noteCount: Int) {
        Properties().apply {
            setProperty("version", VERSION)
            setProperty("noteCount", noteCount.toString())
        }.store(output, null)
    }

    fun readCount(input: InputStream): Int {
        val fields = Properties().apply { load(input) }
        require(fields.getProperty("version") == VERSION) { "Unsupported NexNote archive version" }
        return fields.required("noteCount").toInt().also { require(it > 0) }
    }

    fun writeNote(output: OutputStream, source: ImportedNote) {
        val note = source.note
        require(!note.isInVault)
        Properties().apply {
            setProperty("title", note.title)
            setProperty("content", note.content)
            setProperty("markdown", note.isMarkdown.toString())
            setProperty("createdAt", note.creationDate.toString())
            setProperty("timezone", note.timezone)
            setProperty("pinned", note.isPinned.toString())
            setProperty("preview", note.isPreviewMode.toString())
            note.backgroundColor?.let { setProperty("color", it.toString()) }
            setProperty("images", source.files.filter { it.isImage }.joinToString("\n") { it.path })
            setProperty("attachments", source.files.filterNot { it.isImage }.joinToString("\n") { it.path })
        }.store(output, null)
    }

    fun readNote(input: InputStream): ImportedNote {
        val fields = Properties().apply { load(input) }
        val note = Note(
            title = fields.required("title"),
            content = fields.required("content"),
            isMarkdown = fields.required("markdown").toBooleanStrict(),
            creationDate = fields.required("createdAt").toLong(),
            timezone = fields.required("timezone"),
            isPinned = fields.required("pinned").toBooleanStrict(),
            isPreviewMode = fields.required("preview").toBooleanStrict(),
            backgroundColor = fields.getProperty("color")?.toInt()
        )
        return ImportedNote(
            note,
            fields.paths("images").map { ImportedNoteFile(it, isImage = true) } +
                fields.paths("attachments").map { ImportedNoteFile(it, isImage = false) }
        )
    }

    private fun Properties.required(key: String): String = requireNotNull(getProperty(key))
    private fun Properties.paths(key: String): List<String> =
        required(key).lineSequence().filter(String::isNotEmpty).toList()
}
