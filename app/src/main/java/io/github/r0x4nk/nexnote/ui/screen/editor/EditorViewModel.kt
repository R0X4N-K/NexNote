package io.github.r0x4nk.nexnote.ui.screen.editor

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.r0x4nk.nexnote.R
import io.github.r0x4nk.nexnote.di.StringProvider
import io.github.r0x4nk.nexnote.di.requireAppDependencies
import io.github.r0x4nk.nexnote.domain.model.NoteAttachment
import io.github.r0x4nk.nexnote.domain.model.Tag
import io.github.r0x4nk.nexnote.domain.model.ThemeMode
import io.github.r0x4nk.nexnote.domain.model.VaultState
import io.github.r0x4nk.nexnote.domain.usecase.CopyNoteAttachmentUseCase
import io.github.r0x4nk.nexnote.domain.usecase.CopyNoteImageToInternalUseCase
import io.github.r0x4nk.nexnote.domain.usecase.DecryptVaultImageBytesUseCase
import io.github.r0x4nk.nexnote.domain.usecase.DeleteNoteImageUseCase
import io.github.r0x4nk.nexnote.domain.usecase.DuplicateNoteUseCase
import io.github.r0x4nk.nexnote.domain.usecase.GetNoteByIdUseCase
import io.github.r0x4nk.nexnote.domain.usecase.GetNoteImageFileUseCase
import io.github.r0x4nk.nexnote.domain.usecase.GetTemplateByIdUseCase
import io.github.r0x4nk.nexnote.domain.usecase.GetVaultNoteByIdUseCase
import io.github.r0x4nk.nexnote.domain.usecase.IndexNoteTagsUseCase
import io.github.r0x4nk.nexnote.domain.usecase.MoveNoteToTrashUseCase
import io.github.r0x4nk.nexnote.domain.usecase.ObserveNoteLinkCandidatesUseCase
import io.github.r0x4nk.nexnote.domain.usecase.ObserveTagsForNoteUseCase
import io.github.r0x4nk.nexnote.domain.usecase.ObserveThemeModeUseCase
import io.github.r0x4nk.nexnote.domain.usecase.ObserveVaultNoteLinkCandidatesUseCase
import io.github.r0x4nk.nexnote.domain.usecase.ObserveVaultStateUseCase
import io.github.r0x4nk.nexnote.domain.usecase.SaveNoteUseCase
import io.github.r0x4nk.nexnote.domain.usecase.SaveTemplateUseCase
import io.github.r0x4nk.nexnote.domain.usecase.SaveVaultNoteUseCase
import io.github.r0x4nk.nexnote.domain.usecase.SetNotePreviewModeUseCase
import io.github.r0x4nk.nexnote.ui.common.NoteOperationRunner
import io.github.r0x4nk.nexnote.util.NexNoteDebugLog
import io.github.r0x4nk.nexnote.util.ReorderableMarkdownList
import io.github.r0x4nk.nexnote.util.TagParser
import io.github.r0x4nk.nexnote.util.runCatchingPreservingCancellation
import io.github.r0x4nk.nexnote.util.setAllMarkdownTaskListItems
import io.github.r0x4nk.nexnote.util.toggleMarkdownTaskListItem
import java.io.File
import java.io.InputStream
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ── ViewModel ─────────────────────────────────────────────────────────────────

class EditorViewModel internal constructor(
    private val copyNoteImageToInternal: CopyNoteImageToInternalUseCase,
    private val deleteNoteImage: DeleteNoteImageUseCase,
    private val getNoteImageFile: GetNoteImageFileUseCase,
    private val getNoteById: GetNoteByIdUseCase,
    private val getVaultNoteById: GetVaultNoteByIdUseCase,
    private val getTemplateById: GetTemplateByIdUseCase,
    private val saveNote: SaveNoteUseCase,
    private val saveTemplate: SaveTemplateUseCase,
    private val saveVaultNote: SaveVaultNoteUseCase,
    private val setNotePreviewMode: SetNotePreviewModeUseCase,
    observeNoteLinkCandidates: ObserveNoteLinkCandidatesUseCase,
    observeVaultNoteLinkCandidates: ObserveVaultNoteLinkCandidatesUseCase,
    private val observeTagsForNote: ObserveTagsForNoteUseCase,
    private val indexNoteTags: IndexNoteTagsUseCase,
    observeVaultState: ObserveVaultStateUseCase,
    observeThemeMode: ObserveThemeModeUseCase,
    private val decryptVaultImageBytesUseCase: DecryptVaultImageBytesUseCase,
    private val saveCoordinator: EditorSaveCoordinator,
    private val initialMode: EditorMode,
    undoHistoryDebounceMs: Long = DEFAULT_UNDO_HISTORY_DEBOUNCE_MS,
    undoHistoryMaxSnapshots: Int = DEFAULT_UNDO_HISTORY_MAX_SNAPSHOTS,
    copyNoteAttachment: CopyNoteAttachmentUseCase,
    private val duplicateNote: DuplicateNoteUseCase,
    private val moveNoteToTrash: MoveNoteToTrashUseCase,
    private val strings: StringProvider
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        EditorUiState(
            isLoading = initialMode.startsWithLoading,
            isVaultNote = initialMode.isVaultNote,
            isReadOnly = initialMode.isReadOnly
        )
    )
    val uiState: StateFlow<EditorUiState> = _uiState.asStateFlow()

    private val contentHistory = EditorUndoHistory(
        scope = viewModelScope,
        debounceMs = undoHistoryDebounceMs,
        maxStackSize = undoHistoryMaxSnapshots
    )
    internal val undoRedoState: StateFlow<EditorUndoRedoState> = contentHistory.state

    val themeMode: StateFlow<ThemeMode> = observeThemeMode().stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = ThemeMode.SYSTEM
    )

    private val tagNavigator = EditorTagNavigator(
        uiState = uiState,
        onError = { message -> _uiState.update { it.copy(errorMessage = message) } }
    )
    val selectedTagsInEditor: StateFlow<String?> = tagNavigator.selectedTagsInEditor
    val tagSearchEvent: SharedFlow<TagSearchState> = tagNavigator.tagSearchEvent

    /**
     * Tags associated with the current note, updated reactively via Room.
     * Emits an empty list until the note is saved for the first time (noteId = 0)
     * The repository dependency is mandatory; unsaved notes still emit empty.
     */
    val tagsForCurrentNote: StateFlow<List<Tag>> = buildTagsForCurrentNoteFlow(
        uiState = _uiState,
        observeTagsForNote = observeTagsForNote,
        scope = viewModelScope
    )
    internal val noteLinkTargets: StateFlow<List<NoteLinkTarget>> = buildNoteLinkTargetsFlow(
        uiState = _uiState,
        observeNoteLinkCandidates = observeNoteLinkCandidates,
        observeVaultNoteLinkCandidates = observeVaultNoteLinkCandidates,
        untitledLabel = strings.get(R.string.untitled_note),
        scope = viewModelScope
    )

    private val saveDelegate = EditorSaveDelegate(
        uiState = _uiState,
        saveNote = saveNote,
        saveTemplate = saveTemplate,
        saveVaultNote = saveVaultNote,
        indexNoteTags = indexNoteTags,
        scope = viewModelScope,
        saveCoordinator = saveCoordinator,
        autosaveDelayMs = AUTOSAVE_DELAY_MS,
        savesEnabled = !initialMode.isReadOnly,
        strings = strings
    )
    private val imageActions = EditorImageActions(
        uiState = _uiState,
        deleteNoteImage = deleteNoteImage,
        saveDelegate = saveDelegate,
        recordContentHistoryChange = ::recordImmediateContentHistoryChange,
        scope = viewModelScope,
        strings = strings
    )
    private val attachmentActions = EditorAttachmentActions(
        _uiState, copyNoteImageToInternal, copyNoteAttachment, deleteNoteImage, saveDelegate,
        ::recordImmediateContentHistoryChange, viewModelScope, strings
    )
    private val loadDelegate = EditorLoadDelegate(
        uiState = _uiState,
        getNoteById = getNoteById,
        getVaultNoteById = getVaultNoteById,
        getTemplateById = getTemplateById,
        scheduleAutosave = { scheduleAutosave() },
        resetContentHistory = ::resetContentHistory,
        strings = strings
    )

    internal val pendingAttachment = EditorPendingAttachment(
        currentState = { _uiState.value },
        persist = { saveDelegate.ensurePersisted() && saveDelegate.flushPendingChanges() },
        reloadVaultNote = { id, mayApply -> loadDelegate.loadVaultNote(id, mayApply) },
        onError = {
            _uiState.update {
                it.copy(errorMessage = strings.get(R.string.editor_error_resume_attachment))
            }
        },
        readVaultState = { observeVaultState().first() }
    )

    init {
        NexNoteDebugLog.viewModel(
            event = "init",
            details = initialMode.debugRouteSummary()
        )
        viewModelScope.launch {
            loadDelegate.loadInitial(initialMode)
        }
        if (initialMode.isVaultNote) {
            viewModelScope.launch {
                observeVaultState().collect { state ->
                    pendingAttachment.onVaultState(state)
                    if (state != VaultState.UNLOCKED) {
                        lockVaultEditor(state)
                    }
                }
            }
        }
    }

    // ── Field updates ─────────────────────────────────────────────────────────

    fun onTitleChange(value: String) {
        if (ignoreReadOnlyChange("onTitleChange")) return
        val redact = _uiState.value.redactContentForLogs
        NexNoteDebugLog.viewModel(
            event = "onTitleChange",
            details = "${NexNoteDebugLog.textSummary("newTitle", value, redact = redact)} " +
                uiState.value.debugViewModelSummary()
        )
        _uiState.update { it.copy(title = value, isDirty = true, errorMessage = null) }
        scheduleAutosave()
    }

    fun onContentChange(value: String, selectionOffset: Int? = null) {
        if (ignoreReadOnlyChange("onContentChange")) return
        val redact = _uiState.value.redactContentForLogs
        NexNoteDebugLog.viewModel(
            event = "onContentChangeReceived",
            details = "selection=$selectionOffset " +
                "${NexNoteDebugLog.textSummary("newContent", value, redact = redact)} " +
                uiState.value.debugViewModelSummary()
        )
        // Reject pastes or inputs that would exceed the safe layout limit.
        if (value.length > MAX_CONTENT_LENGTH) {
            NexNoteDebugLog.viewModel(
                event = "onContentChangeRejectedTooLong",
                details = "selection=$selectionOffset " +
                    NexNoteDebugLog.textSummary("newContent", value, redact = redact)
            )
            _uiState.update {
                it.copy(
                    errorMessage = strings.get(
                        R.string.editor_error_text_too_long,
                        MAX_CONTENT_LENGTH / 1_000
                    )
                )
            }
            return
        }

        val safeSelectionOffset = selectionOffset?.coerceIn(0, value.length)
        if (value == _uiState.value.content) {
            NexNoteDebugLog.viewModel(
                event = "onContentChangeSelectionOnly",
                details = "safeSelection=$safeSelectionOffset ${uiState.value.debugViewModelSummary()}"
            )
            contentHistory.updateCurrentSelection(safeSelectionOffset)
            return
        }

        applyContentChange(
            value = value,
            selectionOffset = safeSelectionOffset,
            synchronizeEditorContent = false
        )
        NexNoteDebugLog.viewModel(
            event = "onContentChangeApplied",
            details = "safeSelection=$safeSelectionOffset ${uiState.value.debugViewModelSummary()}"
        )
    }

    /**
     * Toggles a task-list marker selected from Markdown preview.
     *
     * The content version advances because this edit originates outside the
     * text field and must be synchronized before the user returns to Editing.
     */
    fun togglePreviewTaskListItem(markerOffset: Int) {
        if (ignoreReadOnlyChange("togglePreviewTaskListItem")) return
        val current = _uiState.value
        val updatedContent = toggleMarkdownTaskListItem(current.content, markerOffset) ?: return
        NexNoteDebugLog.viewModel(
            event = "togglePreviewTaskListItem",
            details = "markerOffset=$markerOffset ${current.debugViewModelSummary()}"
        )
        applyContentChange(
            value = updatedContent,
            selectionOffset = current.contentSelectionOffset,
            synchronizeEditorContent = true
        )
    }

    /**
     * Commits one undoable move between sibling branches. Indices are valid
     * only for the content the gesture started on.
     */
    internal fun movePreviewListItem(markdown: String, from: Int, to: Int): Boolean {
        val current = _uiState.value
        if (!current.canReorderList || !current.showPreview || current.content != markdown) return false
        val updatedContent = ReorderableMarkdownList.parse(current.content)?.move(from, to) ?: return false
        val snapshot = EditorContentSnapshot(updatedContent, current.contentSelectionOffset)
        recordImmediateContentHistoryChange(
            previous = EditorContentSnapshot(current.content, current.contentSelectionOffset),
            next = snapshot
        )
        applyHistorySnapshot(snapshot)
        return true
    }

    /**
     * Marks every task-list item in the note as checked or unchecked in one
     * undoable step.
     *
     * Only task markers change: indentation and blockquote prefixes are kept by
     * [setAllMarkdownTaskListItems]. The content version advances because the
     * edit originates outside the text field and must be synchronized before the
     * user returns to Editing. Unavailable for templates and read-only notes.
     */
    fun setAllTaskListItems(checked: Boolean) {
        if (ignoreReadOnlyChange("setAllTaskListItems")) return
        val current = _uiState.value
        if (current.isLoading || current.isTemplateMode) return
        val updatedContent = setAllMarkdownTaskListItems(current.content, checked)
        if (updatedContent == current.content) return
        NexNoteDebugLog.viewModel(
            event = "setAllTaskListItems",
            details = "checked=$checked ${current.debugViewModelSummary()}"
        )
        applyContentChange(
            value = updatedContent,
            selectionOffset = current.contentSelectionOffset?.coerceIn(0, updatedContent.length),
            synchronizeEditorContent = true
        )
    }

    private fun applyContentChange(
        value: String,
        selectionOffset: Int?,
        synchronizeEditorContent: Boolean
    ) {
        contentHistory.recordUserChange(
            EditorContentSnapshot(text = value, selectionOffset = selectionOffset)
        )
        _uiState.update { current ->
            current.copy(
                content = value,
                isDirty = true,
                errorMessage = null,
                contentSelectionOffset = selectionOffset,
                contentVersion = current.contentVersion + if (synchronizeEditorContent) 1 else 0
            )
        }
        scheduleAutosave()
    }

    fun onContentSelectionChange(selectionOffset: Int?) {
        val safeSelectionOffset = selectionOffset?.coerceIn(0, _uiState.value.content.length)
        contentHistory.updateCurrentSelection(safeSelectionOffset)
    }

    /**
     * Empties the note body in a single undoable step.
     *
     * Only the body is cleared: the title, tags, color and metadata stay
     * untouched. The change comes from outside the text field, so the content
     * version advances to push the empty value back into the editor. The
     * snapshot is recorded through [applyContentChange], so undo restores the
     * removed text. Unavailable for templates and for read-only (locked Vault)
     * notes.
     */
    fun clearContent() {
        if (ignoreReadOnlyChange("clearContent")) return
        val current = _uiState.value
        if (current.isLoading || current.isTemplateMode) return
        NexNoteDebugLog.viewModel(event = "clearContent", details = current.debugViewModelSummary())
        applyContentChange(
            value = "",
            selectionOffset = 0,
            synchronizeEditorContent = true
        )
    }

    fun undoContentChange() {
        if (ignoreReadOnlyChange("undoContentChange")) return
        NexNoteDebugLog.viewModel(event = "undoContentChange", details = uiState.value.debugViewModelSummary())
        contentHistory.undo()?.let(::applyHistorySnapshot)
    }

    fun redoContentChange() {
        if (ignoreReadOnlyChange("redoContentChange")) return
        NexNoteDebugLog.viewModel(event = "redoContentChange", details = uiState.value.debugViewModelSummary())
        contentHistory.redo()?.let(::applyHistorySnapshot)
    }

    fun clearContentHistory() {
        NexNoteDebugLog.viewModel(event = "clearContentHistory", details = uiState.value.debugViewModelSummary())
        contentHistory.clear()
    }

    /**
     * Releases stored files the note no longer references once its undo history
     * is about to be discarded.
     *
     * Payloads are retained while the editing session is open so undo/redo can
     * restore a removed link. Once the history is dropped they can no longer be
     * recovered, so the manifest and the physical payloads are pruned. The
     * pruned manifest is persisted *before* the files are deleted: a failed save
     * never leaves the note pointing at missing payloads.
     *
     * Only normal, unlocked, persisted notes participate. Vault manifests are
     * encrypted and template editing owns no stored files.
     */
    suspend fun pruneUnreferencedStoredFiles() {
        val current = _uiState.value
        if (!current.canPruneStoredFiles()) return
        val orphans = unreferencedStoredPaths(current.content, current.imagePaths)
        if (orphans.isEmpty()) return
        NexNoteDebugLog.viewModel(
            event = "pruneUnreferencedStoredFiles",
            details = "noteId=${current.noteId} orphanCount=${orphans.size}"
        )
        _uiState.update {
            it.copy(imagePaths = it.imagePaths - orphans.toSet(), isDirty = true)
        }
        if (!saveDelegate.flushPendingChanges()) return
        withContext(NonCancellable) {
            orphans.forEach { path ->
                runCatchingPreservingCancellation { deleteNoteImage(path) }
            }
        }
    }

    fun onCreationDateChange(newTimestamp: Long) {
        if (ignoreReadOnlyChange("onCreationDateChange")) return
        NexNoteDebugLog.viewModel(
            event = "onCreationDateChange",
            details = "newTimestamp=$newTimestamp ${uiState.value.debugViewModelSummary()}"
        )
        _uiState.update { it.copy(creationDate = newTimestamp, isDirty = true) }
        scheduleAutosave()
    }

    private val noteOperations = NoteOperationRunner(viewModelScope)
    val operationProgress = noteOperations.progress

    fun togglePin() {
        val current = _uiState.value
        if (current.isLoading || current.isTemplateMode || current.isReadOnly || current.isVaultLocked) return
        _uiState.update { it.copy(isPinned = !it.isPinned, isDirty = true) }
        scheduleAutosave()
    }

    fun trashCurrentNote(onTrashed: () -> Unit) {
        val current = _uiState.value
        if (current.isLoading || current.isTemplateMode || current.isVaultNote || current.isReadOnly || current.isImportingAttachment) return
        noteOperations.launch(strings.get(R.string.editor_progress_move_to_trash), onError = {
            _uiState.update {
                it.copy(errorMessage = strings.get(R.string.editor_error_move_to_trash))
            }
        }) {
            if (!saveDelegate.flushPendingChanges()) return@launch
            val id = _uiState.value.noteId
            if (id == NO_ID) return@launch
            moveNoteToTrash(id)
            onTrashed()
        }
    }

    fun duplicateCurrentNote(onDuplicated: (Long) -> Unit) {
        val current = _uiState.value
        if (current.isLoading || current.isTemplateMode || current.isVaultNote || current.isReadOnly) return
        noteOperations.launch(strings.get(R.string.editor_progress_duplicate), onError = {
            _uiState.update {
                it.copy(errorMessage = strings.get(R.string.editor_error_duplicate))
            }
        }) {
            if (!saveDelegate.flushPendingChanges()) return@launch
            val note = getNoteById(_uiState.value.noteId) ?: return@launch
            onDuplicated(duplicateNote(note))
        }
    }

    fun onBackgroundColorChange(color: Int?) {
        if (ignoreReadOnlyChange("onBackgroundColorChange")) return
        NexNoteDebugLog.viewModel(
            event = "onBackgroundColorChange",
            details = "color=$color ${uiState.value.debugViewModelSummary()}"
        )
        _uiState.update { it.copy(backgroundColor = color, isDirty = true) }
        scheduleAutosave()
    }

    fun clearError() {
        _uiState.update { it.copy(errorMessage = null) }
    }

    private fun lockVaultEditor(vaultState: VaultState) {
        val current = _uiState.value
        if (!current.isVaultNote || current.isVaultLocked) return

        NexNoteDebugLog.viewModel(
            event = "lockVaultEditor",
            details = "vaultState=$vaultState noteId=${current.noteId} dirty=${current.isDirty}"
        )
        saveDelegate.cancelPendingAutosave()
        contentHistory.clear()
        _uiState.update {
            it.copy(
                title = "",
                content = "",
                imagePaths = emptyList(),
                isVaultLocked = true,
                isReadOnly = true,
                isDirty = false,
                isSaving = false,
                errorMessage = strings.get(R.string.editor_vault_locked_title),
                showPreview = false,
                openedDirectlyInPreview = false,
                openedDirectlyInEdit = false,
                contentVersion = it.contentVersion + 1,
                contentSelectionOffset = null
            )
        }
    }

    private fun ignoreReadOnlyChange(event: String): Boolean {
        if (!_uiState.value.isReadOnly) return false
        NexNoteDebugLog.viewModel(
            event = event,
            details = "ignored=readOnlyVaultNote noteId=${_uiState.value.noteId}"
        )
        return true
    }

    fun onTagChipClick(tagName: String) {
        tagNavigator.onTagChipClick(tagName)
    }

    fun clearTagSelectionInEditor() {
        tagNavigator.clearSelection()
    }

    /**
     * Removes every tag from the note by stripping the '#' prefix from each
     * hashtag while preserving the words, matching the global tag-deletion
     * behaviour. The tag index refreshes on the autosave that follows the
     * content change. Records one undoable content edit. Unavailable for
     * templates and read-only notes.
     */
    fun clearAllTags() {
        if (ignoreReadOnlyChange("clearAllTags")) return
        val current = _uiState.value
        if (current.isLoading || current.isTemplateMode) return
        val updatedContent = TagParser.stripAllTagMarkers(current.content)
        if (updatedContent == current.content) return
        NexNoteDebugLog.viewModel(event = "clearAllTags", details = current.debugViewModelSummary())
        applyContentChange(
            value = updatedContent,
            selectionOffset = current.contentSelectionOffset?.coerceIn(0, updatedContent.length),
            synchronizeEditorContent = true
        )
    }

    // ── Images ────────────────────────────────────────────────────────────────

    /** Inserts the selected photos in picker order as one undoable edit. */
    fun onImagesPicked(openImages: List<() -> InputStream?>, insertionOffset: Int? = null) {
        attachmentActions.insertImages(openImages, insertionOffset)
    }

    fun onImagePicked(openImageInputStream: () -> InputStream?, insertionOffset: Int? = null) {
        onImagesPicked(listOf(openImageInputStream), insertionOffset)
    }

    /**
     * Removes an image from the note: deletes the physical file and strips its
     * Markdown tag from the content.
     */
    fun onRemoveImage(relativePath: String) {
        if (ignoreReadOnlyChange("onRemoveImage")) return
        imageActions.onRemoveImage(relativePath)
    }

    fun onAttachmentPicked(fileName: () -> String, openInputStream: () -> InputStream?, insertionOffset: Int?) {
        onDocumentsPicked(listOf(PickedDocument(fileName, openInputStream)), insertionOffset)
    }

    /** Inserts the selected documents in picker order as one undoable edit. */
    internal fun onDocumentsPicked(documents: List<PickedDocument>, insertionOffset: Int?) {
        attachmentActions.insertDocuments(documents, insertionOffset)
    }

    fun getImageFile(relativePath: String): File {
        if (NoteAttachment.isAttachmentPath(relativePath)) {
            require(relativePath in _uiState.value.imagePaths && !_uiState.value.isVaultLocked)
        }
        return getNoteImageFile(relativePath)
    }

    /**
     * Returns the decrypted bytes of a Vault image referenced by the current
     * note, or `null` when the note is not a Vault note, the Vault is locked,
     * the relative path is blank or not referenced by the current note, the
     * decryption use case is not wired, the file is missing on disk, or any
     * other recoverable failure occurs.
     *
     * The bytes are never logged, persisted in plaintext or returned outside
     * the unlocked Vault scope: this method is only invoked by the preview
     * pipeline while the editor is in an unlocked Vault state and is dropped
     * from the consumer as soon as the bitmap decode completes.
     */
    suspend fun decryptVaultImageBytes(relativePath: String): ByteArray? {
        val normalizedPath = relativePath.trim()
        if (normalizedPath.isBlank()) return null
        val current = _uiState.value
        if (!current.isVaultNote || current.isVaultLocked) return null
        if (normalizedPath !in current.imagePaths) return null
        return runCatchingPreservingCancellation {
            decryptVaultImageBytesUseCase(normalizedPath)
        }.getOrNull()
    }

    // ── Preview toggle ────────────────────────────────────────────────────────

    /**
     * Switches between edit mode and Markdown preview.
     *
     * The new mode is persisted immediately via a lightweight targeted update so
     * that the note reopens in the same view the user left it in. [lastModifiedDate]
     * is intentionally NOT touched — toggling the view is not a content edit.
     * For unsaved notes ([noteId] == [NO_ID]) the mode lives in memory only; it
     * will be persisted the first time the note is saved.
     */
    fun togglePreview() {
        val current = _uiState.value
        val newValue = !current.showPreview
        NexNoteDebugLog.viewModel(
            event = "togglePreview",
            details = "newValue=$newValue ${current.debugViewModelSummary()}"
        )
        _uiState.update {
            it.copy(
                showPreview = newValue,
                openedDirectlyInPreview = false,
                openedDirectlyInEdit = false,
                isDirty = if (current.isVaultNote) true else it.isDirty
            )
        }
        if (current.isReadOnly) return
        if (current.isVaultNote) {
            scheduleAutosave()
            return
        }
        if (!current.isTemplateMode && current.noteId != NO_ID) {
            viewModelScope.launch { setNotePreviewMode(current.noteId, newValue) }
        }
    }

    // ── Saving ────────────────────────────────────────────────────────────────

    /**
     * Explicit save triggered on back navigation.
     * Cancels any pending autosave before performing an immediate save.
     */
    suspend fun flushPendingChanges(): Boolean {
        NexNoteDebugLog.viewModel(event = "flushPendingChanges", details = uiState.value.debugViewModelSummary())
        return saveDelegate.flushPendingChanges()
    }

    private fun scheduleAutosave() {
        if (_uiState.value.isReadOnly) return
        saveDelegate.scheduleAutosave()
    }

    private fun resetContentHistory(content: String, selectionOffset: Int?) {
        NexNoteDebugLog.viewModel(
            event = "resetContentHistory",
            details = "selection=$selectionOffset " +
                NexNoteDebugLog.textSummary(
                    "content",
                    content,
                    redact = _uiState.value.redactContentForLogs
                )
        )
        contentHistory.reset(
            EditorContentSnapshot(text = content, selectionOffset = selectionOffset)
        )
    }

    private fun recordImmediateContentHistoryChange(
        previous: EditorContentSnapshot,
        next: EditorContentSnapshot
    ) {
        if (_uiState.value.isReadOnly) return
        contentHistory.recordImmediateChange(previous, next)
    }

    private fun applyHistorySnapshot(snapshot: EditorContentSnapshot) {
        if (ignoreReadOnlyChange("applyHistorySnapshot")) return
        NexNoteDebugLog.viewModel(
            event = "applyHistorySnapshot",
            details = "selection=${snapshot.selectionOffset} " +
                NexNoteDebugLog.textSummary(
                    "snapshot",
                    snapshot.text,
                    redact = _uiState.value.redactContentForLogs
                )
        )
        _uiState.update { current ->
            current.copy(
                content = snapshot.text,
                isDirty = true,
                errorMessage = null,
                contentVersion = current.contentVersion + 1,
                contentSelectionOffset = snapshot.selectionOffset?.coerceIn(0, snapshot.text.length)
            )
        }
        scheduleAutosave()
    }

    /**
     * Defensive fallback: enqueue a final write in the application-owned FIFO
     * if explicit navigation flushing did not already clean the editor state.
     */
    override fun onCleared() {
        NexNoteDebugLog.viewModel(event = "onCleared", details = uiState.value.debugViewModelSummary())
        pendingAttachment.cancel()
        saveDelegate.enqueueFinalSave()
        contentHistory.clear()
        super.onCleared()
    }

    // ── Factory ───────────────────────────────────────────────────────────────

    companion object {
        /** Sentinel value: note/template not yet persisted in the database. */
        const val NO_ID = EditorMode.NO_ID

        /**
         * editTemplateId sentinel: open the editor to create a brand-new
         * template (title = name, content = body, saved to templateRepository).
         */
        const val NEW_TEMPLATE_ID = EditorMode.NEW_TEMPLATE_ID

        private const val AUTOSAVE_DELAY_MS = 1_500L

        fun factory(
            mode: EditorMode
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = requireAppDependencies()
                val useCases = app.useCases
                EditorViewModel(
                    copyNoteImageToInternal = useCases.images.copyNoteImageToInternal,
                    copyNoteAttachment = useCases.attachments.copyNoteAttachment,
                    duplicateNote = useCases.notes.duplicateNote,
                    moveNoteToTrash = useCases.notes.moveNoteToTrash,
                    deleteNoteImage      = useCases.images.deleteNoteImage,
                    getNoteImageFile     = useCases.images.getNoteImageFile,
                    getNoteById           = useCases.notes.getNoteById,
                    getVaultNoteById      = useCases.vault.getVaultNoteById,
                    getTemplateById       = useCases.templates.getTemplateById,
                    saveNote              = useCases.notes.saveNote,
                    saveTemplate          = useCases.templates.saveTemplate,
                    saveVaultNote         = useCases.vault.saveVaultNote,
                    setNotePreviewMode    = useCases.notes.setNotePreviewMode,
                    observeNoteLinkCandidates = useCases.notes.observeNoteLinkCandidates,
                    observeVaultNoteLinkCandidates =
                        useCases.vault.observeVaultNoteLinkCandidates,
                    observeTagsForNote    = useCases.tags.observeTagsForNote,
                    indexNoteTags         = useCases.tags.indexNoteTags,
                    observeVaultState     = useCases.vault.observeVaultState,
                    observeThemeMode      = useCases.preferences.observeThemeMode,
                    decryptVaultImageBytesUseCase = useCases.vault.decryptVaultImageBytes,
                    saveCoordinator        = app.editorSaveCoordinator,
                    initialMode           = mode,
                    strings               = app.strings
                )
            }
        }
    }
}

private fun EditorUiState.debugViewModelSummary(): String {
    return "noteId=$noteId templateId=$templateId templateMode=$isTemplateMode " +
        "loading=$isLoading dirty=$isDirty saving=$isSaving " +
        "vault=$isVaultNote readOnly=$isReadOnly " +
        "preview=$showPreview openedDirectlyInPreview=$openedDirectlyInPreview " +
        "openedDirectlyInEdit=$openedDirectlyInEdit " +
        "contentVersion=$contentVersion selection=$contentSelectionOffset " +
        "${NexNoteDebugLog.textSummary("title", title, redact = redactContentForLogs)} " +
        NexNoteDebugLog.textSummary("content", content, redact = redactContentForLogs)
}

private fun EditorUiState.canPruneStoredFiles(): Boolean =
    !isLoading &&
        !isTemplateMode &&
        !isReadOnly &&
        !isVaultNote &&
        !isVaultLocked &&
        noteId != EditorViewModel.NO_ID &&
        imagePaths.isNotEmpty()
