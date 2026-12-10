package io.github.r0x4nk.nexnote.ui.screen.editor

import androidx.compose.runtime.Immutable
import java.util.TimeZone

data class TagSearchState(
    val tagName: String,
    val charOffset: Int,
    val occurrenceIndex: Int,
    val totalOccurrences: Int
)

@Immutable
data class EditorUiState(
    val noteId: Long = EditorViewModel.NO_ID,
    val templateId: Long = EditorViewModel.NO_ID,
    val isTemplateMode: Boolean = false,
    val isLoading: Boolean = false,
    val title: String = "",
    val content: String = "",
    val showPreview: Boolean = false,
    val openedDirectlyInPreview: Boolean = false,
    val openedDirectlyInEdit: Boolean = false,
    val creationDate: Long = System.currentTimeMillis(),
    val lastModifiedDate: Long? = null,
    val timezone: String = TimeZone.getDefault().id,
    val isPinned: Boolean = false,
    val imagePaths: List<String> = emptyList(),
    val backgroundColor: Int? = null,
    val isVaultNote: Boolean = false,
    val isVaultLocked: Boolean = false,
    val isReadOnly: Boolean = false,
    val isDirty: Boolean = false,
    val isSaving: Boolean = false,
    val isImportingAttachment: Boolean = false,
    val errorMessage: String? = null,
    val contentVersion: Int = 0,
    val contentSelectionOffset: Int? = null
)

internal val EditorUiState.redactContentForLogs: Boolean
    get() = isVaultNote || isReadOnly

internal val EditorUiState.canReorderList: Boolean
    get() = !isReadOnly && !isLoading && !isVaultLocked && !isTemplateMode && !isImportingAttachment
