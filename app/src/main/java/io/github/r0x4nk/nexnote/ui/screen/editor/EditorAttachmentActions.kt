package io.github.r0x4nk.nexnote.ui.screen.editor

import io.github.r0x4nk.nexnote.R
import io.github.r0x4nk.nexnote.di.StringProvider
import io.github.r0x4nk.nexnote.domain.model.NoteAttachment
import io.github.r0x4nk.nexnote.domain.usecase.CopyNoteImageToInternalUseCase
import io.github.r0x4nk.nexnote.domain.usecase.CopyNoteAttachmentUseCase
import io.github.r0x4nk.nexnote.domain.usecase.DeleteNoteImageUseCase
import io.github.r0x4nk.nexnote.util.AttachmentMarkdown
import io.github.r0x4nk.nexnote.util.insertStandaloneMarkdownBlock
import io.github.r0x4nk.nexnote.util.runCatchingPreservingCancellation
import java.io.InputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Provider metadata and contents are read only when the editor accepts the selection. */
internal class PickedDocument(val fileName: () -> String, val openInputStream: () -> InputStream?)

internal class EditorAttachmentActions(
    private val uiState: MutableStateFlow<EditorUiState>,
    private val copyImage: CopyNoteImageToInternalUseCase,
    private val copyAttachment: CopyNoteAttachmentUseCase,
    private val deleteFile: DeleteNoteImageUseCase,
    private val saveDelegate: EditorSaveDelegate,
    private val recordHistory: (EditorContentSnapshot, EditorContentSnapshot) -> Unit,
    private val scope: CoroutineScope,
    private val strings: StringProvider
) {
    private val importMutex = Mutex()

    fun insertImages(images: List<() -> InputStream?>, offset: Int?) {
        val alt = strings.get(R.string.markdown_image_alt_placeholder)
        importSelection(
            images, offset,
            copyError = R.string.editor_error_insert_image,
            format = { "![$alt](${it.path})" }
        ) { id, open ->
            // The image processor is synchronous on its IO dispatcher. Take ownership of
            // the returned path before observing cancellation, so it can always be cleaned up.
            withContext(NonCancellable) { NoteAttachment(copyImage(id, open), alt) }
        }
    }

    fun insertDocuments(documents: List<PickedDocument>, offset: Int?) {
        importSelection(
            documents, offset,
            copyError = R.string.editor_error_attach_file,
            saveError = R.string.editor_error_save_attachment,
            format = AttachmentMarkdown::format
        ) { id, document ->
            val name = withContext(Dispatchers.IO) { document.fileName() }
            if (!canInsert(id)) return@importSelection null
            NoteAttachment(copyAttachment(id, name, document.openInputStream), name)
        }
    }

    private fun <T> importSelection(
        sources: List<T>,
        offset: Int?,
        copyError: Int,
        saveError: Int = copyError,
        format: (NoteAttachment) -> String,
        copy: suspend (Long, T) -> NoteAttachment?
    ) {
        if (sources.isEmpty() || !canInsert()) return
        scope.launch {
            importMutex.withLock {
                if (!canInsert() || !saveDelegate.ensurePersisted()) return@withLock
                val id = uiState.value.noteId
                val copied = mutableListOf<NoteAttachment>()
                var linked = false
                var errorMessage = copyError
                uiState.update { it.copy(isImportingAttachment = true) }
                try {
                    for (source in sources) {
                        if (!canInsert(id)) return@withLock
                        copied += copy(id, source) ?: return@withLock
                        currentCoroutineContext().ensureActive()
                    }
                    if (!canInsert(id)) return@withLock
                    val block = copied.joinToString("\n", transform = format)
                    val paths = copied.map { it.path }
                    val insert = { state: EditorUiState -> state.insertFiles(block, paths, offset) }
                    errorMessage = saveError
                    withContext(NonCancellable) {
                        if (uiState.value.isVaultNote) {
                            linked = saveDelegate.saveVaultInsertion(id, insert, recordHistory)
                        } else {
                            val before = uiState.value.toContentSnapshot()
                            uiState.update(insert)
                            linked = true // Keep the files for a normal note's existing save retry.
                            recordHistory(before, uiState.value.toContentSnapshot())
                            saveDelegate.flushPendingChanges()
                        }
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    if (canInsert()) uiState.update { it.copy(errorMessage = strings.get(errorMessage)) }
                } finally {
                    if (!linked) withContext(NonCancellable) {
                        copied.forEach { file -> runCatchingPreservingCancellation { deleteFile(file.path) } }
                    }
                    uiState.update { it.copy(isImportingAttachment = false) }
                }
            }
        }
    }

    private fun EditorUiState.insertFiles(block: String, paths: List<String>, offset: Int?): EditorUiState {
        val insertion = insertStandaloneMarkdownBlock(content, block, offset ?: content.length)
        return copy(
            content = insertion.text,
            imagePaths = imagePaths + paths,
            isDirty = true,
            contentVersion = contentVersion + 1,
            contentSelectionOffset = insertion.cursorOffset
        )
    }

    private fun canInsert(noteId: Long? = null): Boolean = uiState.value.let {
        (noteId == null || it.noteId == noteId) &&
            !it.isTemplateMode && !it.isReadOnly && !it.isVaultLocked && !it.isLoading
    }
}
