package io.github.r0x4nk.nexnote.ui.screen.export

import io.github.r0x4nk.nexnote.domain.model.Note
import io.github.r0x4nk.nexnote.util.DateUtils
import io.github.r0x4nk.nexnote.util.MarkdownPlainText

internal object ExportNoteFormatter {

    fun toPlainText(notes: List<Note>): String = buildString {
        write(notes, this, markdown = false)
    }

    fun toMarkdown(notes: List<Note>): String = buildString {
        write(notes, this, markdown = true)
    }

    /** Writes one note at a time, keeping the document separator and existing header formatting. */
    fun write(
        notes: List<Note>,
        output: Appendable,
        markdown: Boolean,
        checkCancellation: () -> Unit = {},
        rewrite: (Int, String) -> String = { _, content -> content }
    ) {
        notes.forEachIndexed { index, note ->
            checkCancellation()
            if (index > 0) output.append(NOTE_SEPARATOR)
            output.append(format(note, markdown, if (markdown) rewrite(index, note.content) else note.content))
        }
    }

    fun format(note: Note, markdown: Boolean, content: String = note.content): String = buildString {
        if (markdown) {
            if (note.title.isNotBlank()) {
                appendLine("# ${note.title}")
                appendLine()
            }
            appendLine("_${DateUtils.formatDateTime(note.creationDate)}_")
            appendLine()
            append(content)
        } else {
            appendPlainHeader(note)
            appendRenderedBody(note)
        }
    }.trimEnd()

    private fun StringBuilder.appendPlainHeader(note: Note) {
        if (note.title.isNotBlank()) {
            appendLine(note.title)
            appendLine()
        }
        appendLine(DateUtils.formatDateTime(note.creationDate))
        appendLine()
    }

    private fun StringBuilder.appendRenderedBody(note: Note) {
        val body = if (note.isMarkdown) {
            MarkdownPlainText.fromMarkdown(note.content)
        } else {
            note.content
        }
        append(body)
    }

    private const val NOTE_SEPARATOR = "\n\n---\n\n"
}
