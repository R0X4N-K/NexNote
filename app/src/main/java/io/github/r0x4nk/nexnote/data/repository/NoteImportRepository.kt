package io.github.r0x4nk.nexnote.data.repository

import androidx.room.withTransaction
import io.github.r0x4nk.nexnote.data.db.NexNoteDatabase
import io.github.r0x4nk.nexnote.data.local.InternalNoteImageStorage
import io.github.r0x4nk.nexnote.domain.model.NOTE_TEXT_CHAR_LIMIT
import io.github.r0x4nk.nexnote.util.InputTooLargeException
import io.github.r0x4nk.nexnote.data.portable.ImportedNote
import io.github.r0x4nk.nexnote.data.portable.ImportedNoteFile
import io.github.r0x4nk.nexnote.domain.model.NoteAttachment
import io.github.r0x4nk.nexnote.domain.repository.NoteRepository
import io.github.r0x4nk.nexnote.domain.repository.TagRepository
import io.github.r0x4nk.nexnote.util.AttachmentMarkdown
import io.github.r0x4nk.nexnote.util.PortableMediaLinks
import java.io.InputStream
import kotlinx.coroutines.Dispatchers
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Commits all imported notes together. File journal recovery removes unowned copies after process death. */
internal class NoteImportRepository(
    private val database: NexNoteDatabase,
    private val notes: NoteRepository,
    private val tags: TagRepository,
    private val storage: InternalNoteImageStorage
) {
    /** Verifies and copies media before taking the database writer, then publishes one atomic batch. */
    suspend fun importNotes(
        count: Int,
        readNote: (Int) -> ImportedNote,
        openFile: (ImportedNoteFile) -> InputStream,
        fileSize: (ImportedNoteFile) -> Long? = { null },
        beforeCommit: () -> Unit = {}
    ): List<Long> = withContext(Dispatchers.IO) {
        val caller = coroutineContext
        val staging = storage.stagePortableImport()
        var committed = false
        try {
            val stagedNotes = (1..count).map { number ->
                caller.ensureActive()
                val (note, files) = readNote(number)
                require(note.id == 0L && !note.isDeleted && !note.isInVault)
                requireEditableContent(note.content)
                files.associateWith { file ->
                    staging.stage(file, fileSize(file), { openFile(file) }, caller::ensureActive)
                }
            }
            caller.ensureActive()
            beforeCommit()
            caller.ensureActive()
            // Cancellation before this point rolls back the staging directory. From here the
            // commit and its cleanup must agree even if the caller goes away.
            withContext(NonCancellable) {
                val ids = database.withTransaction {
                    stagedNotes.mapIndexed { index, files ->
                        // Only the payload descriptors are retained across staging.
                        val note = readNote(index + 1).note
                        if (files.isEmpty()) {
                            notes.saveNote(note).also { tags.indexNoteTags(it, note.content) }
                        } else {
                            val noteId = notes.saveNote(note.copy(content = ""))
                            val paths = files.mapValues { (file, staged) -> staging.publish(noteId, file, staged) }
                            val content = rewriteMedia(note.content, paths)
                            requireEditableContent(content)
                            notes.saveNote(note.copy(id = noteId, content = content, imagePaths = paths.values.toList()))
                            tags.indexNoteTags(noteId, content)
                            noteId
                        }
                    }
                }
                committed = true
                ids
            }
        } finally {
            staging.close(committed)
        }
    }

    private fun requireEditableContent(content: String) {
        if (content.length > NOTE_TEXT_CHAR_LIMIT) throw InputTooLargeException("Restored note exceeds the editor limit")
    }

    private fun rewriteMedia(content: String, paths: Map<ImportedNoteFile, String>): String {
        val destinations = PortableMediaLinks.destinations(content)
        val rewritten = PortableMediaLinks.rewrite(content, paths.mapKeys { (source, _) -> source.path })
        val unlinked = paths.filterKeys { it.path !in destinations }
        if (unlinked.isEmpty()) return rewritten
        return buildString {
            append(rewritten)
            unlinked.forEach { (source, target) ->
                if (isNotEmpty()) append("\n\n")
                append(AttachmentMarkdown.format(NoteAttachment(target, source.displayName)))
            }
        }
    }
}
