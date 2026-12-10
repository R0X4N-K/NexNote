package io.github.r0x4nk.nexnote.ui.screen.editor

import io.github.r0x4nk.nexnote.R
import io.github.r0x4nk.nexnote.di.StringProvider
import io.github.r0x4nk.nexnote.domain.usecase.DeleteNoteImageUseCase
import io.github.r0x4nk.nexnote.util.runCatchingPreservingCancellation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal class EditorImageActions(
    private val uiState: MutableStateFlow<EditorUiState>,
    private val deleteNoteImage: DeleteNoteImageUseCase,
    private val saveDelegate: EditorSaveDelegate,
    private val recordContentHistoryChange: (EditorContentSnapshot, EditorContentSnapshot) -> Unit,
    private val scope: CoroutineScope,
    private val strings: StringProvider
) {
    private val imageRemoveError: String
        get() = strings.get(R.string.editor_error_remove_image)

    fun onRemoveImage(relativePath: String) {
        scope.launch {
            if (uiState.value.isVaultNote) {
                removeVaultImage(relativePath)
            } else {
                removeNormalImage(relativePath)
            }
        }
    }

    private suspend fun removeNormalImage(relativePath: String) {
        deleteNoteImage(relativePath)
        val before = uiState.value.toContentSnapshot()
        var after: EditorContentSnapshot? = null
        uiState.update { current ->
            current.withRemovedImage(relativePath).also { next ->
                after = next.toContentSnapshot()
            }
        }
        after?.let { recordContentHistoryChange(before, it) }
        saveAfterImageMutation()
    }

    private suspend fun removeVaultImage(relativePath: String) {
        val beforeState = uiState.value
        val before = beforeState.toContentSnapshot()
        var after: EditorContentSnapshot? = null
        uiState.update { current ->
            current.withRemovedImage(relativePath).also { next ->
                after = next.toContentSnapshot()
            }
        }
        val saved = saveAfterImageMutation()
        if (!saved) {
            rollbackFailedVaultImageRemoval(beforeState)
            return
        }
        runCatchingPreservingCancellation { deleteNoteImage(relativePath) }
        after?.let { recordContentHistoryChange(before, it) }
    }

    private fun rollbackFailedVaultImageRemoval(beforeState: EditorUiState) {
        uiState.update { current ->
            if (current.isVaultLocked) return@update current
            current.copy(
                content = beforeState.content,
                imagePaths = beforeState.imagePaths,
                isDirty = beforeState.isDirty,
                isSaving = false,
                errorMessage = imageRemoveError,
                contentVersion = current.contentVersion + 1,
                contentSelectionOffset = beforeState.contentSelectionOffset
            )
        }
    }

    private fun EditorUiState.withRemovedImage(relativePath: String): EditorUiState {
        val tagRegex = Regex("""!\[[^\]]*]\(${Regex.escape(relativePath)}\)\n?""")
        return copy(
            content = tagRegex.replace(content, ""),
            imagePaths = imagePaths - relativePath,
            isDirty = true,
            contentVersion = contentVersion + 1,
            contentSelectionOffset = null
        )
    }

    private suspend fun saveAfterImageMutation(): Boolean {
        if (uiState.value.isVaultNote) {
            return saveDelegate.flushPendingChanges()
        } else {
            saveDelegate.scheduleAutosave()
            return true
        }
    }
}
