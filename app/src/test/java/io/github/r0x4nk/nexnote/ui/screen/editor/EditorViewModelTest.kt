package io.github.r0x4nk.nexnote.ui.screen.editor

import kotlinx.coroutines.CancellationException
import androidx.lifecycle.ViewModelStore

import io.github.r0x4nk.nexnote.data.db.entity.NoteEntity
import io.github.r0x4nk.nexnote.data.db.entity.TemplateEntity
import io.github.r0x4nk.nexnote.domain.model.Note
import io.github.r0x4nk.nexnote.domain.model.NoteLinkCandidate
import io.github.r0x4nk.nexnote.domain.model.VaultState
import io.github.r0x4nk.nexnote.domain.repository.MoveNoteToVaultResult
import io.github.r0x4nk.nexnote.domain.repository.DuplicateVaultNoteResult
import io.github.r0x4nk.nexnote.domain.repository.VaultNoteRepository
import io.github.r0x4nk.nexnote.domain.usecase.DecryptVaultImageBytesUseCase
import io.github.r0x4nk.nexnote.domain.usecase.GetVaultNoteByIdUseCase
import io.github.r0x4nk.nexnote.domain.usecase.ObserveVaultNoteLinkCandidatesUseCase
import io.github.r0x4nk.nexnote.domain.usecase.ObserveVaultStateUseCase
import io.github.r0x4nk.nexnote.domain.usecase.SaveVaultNoteUseCase
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class EditorViewModelTest : EditorViewModelTestBase() {

    @Test
    fun `pin change persists through subsequent content edits`() = runTest {
        val vm = viewModel()
        runCurrent()
        vm.onContentChange("Original")
        vm.togglePin()
        vm.flushPendingChanges()
        vm.onContentChange("Updated")
        vm.flushPendingChanges()
        val reloaded = viewModel(noteId = vm.uiState.value.noteId)
        advanceUntilIdle()
        assertTrue(reloaded.uiState.value.isPinned)
        assertEquals("Updated", reloaded.uiState.value.content)
    }

    @Test
    fun `duplicate flushes the latest editor content before copying`() = runTest {
        val vm = viewModel()
        runCurrent()
        vm.onContentChange("Just typed")
        var duplicatedId = 0L
        vm.duplicateCurrentNote { duplicatedId = it }
        advanceUntilIdle()
        assertTrue(duplicatedId > 0L)
        assertTrue(duplicatedId != vm.uiState.value.noteId)
        val duplicate = viewModel(noteId = duplicatedId)
        advanceUntilIdle()
        assertEquals("Just typed", duplicate.uiState.value.content)
    }

    @Test
    fun `pruning deletes stored files the note no longer references`() = runTest {
        val storage = FakeEditorNoteImageStorage()
        fakeNoteDao.addNote(
            NoteEntity(
                id = 1L,
                title = "Report",
                content = "[kept](images/keep.pdf)",
                imagePathsRaw = "images/keep.pdf\nimages/orphan.pdf"
            )
        )
        val vm = viewModel(noteId = 1L, imageStorage = storage)
        advanceUntilIdle()

        vm.pruneUnreferencedStoredFiles()
        advanceUntilIdle()

        assertEquals(listOf("images/orphan.pdf"), storage.deletedPaths)
        assertEquals("images/keep.pdf", fakeNoteDao.getNoteById(1L)?.imagePathsRaw)
    }

    @Test
    fun `pruning keeps stored files that are still referenced`() = runTest {
        val storage = FakeEditorNoteImageStorage()
        fakeNoteDao.addNote(
            NoteEntity(
                id = 1L,
                content = "![a](images/one.jpg) and [b](images/two.pdf)",
                imagePathsRaw = "images/one.jpg\nimages/two.pdf"
            )
        )
        val vm = viewModel(noteId = 1L, imageStorage = storage)
        advanceUntilIdle()

        vm.pruneUnreferencedStoredFiles()
        advanceUntilIdle()

        assertTrue(storage.deletedPaths.isEmpty())
    }

    @Test
    fun `new note has empty state and is not dirty`() = runTest {
        val vm = viewModel()
        runCurrent()
        val state = vm.uiState.value
        assertEquals("", state.title)
        assertEquals("", state.content)
        assertFalse(state.isDirty)
        assertFalse(state.isLoading)
        assertEquals(EditorViewModel.NO_ID, state.noteId)
    }

    @Test
    fun `new note opened with creation date keeps that date when saved`() = runTest {
        val initialCreationDate = 123_456L
        val vm = viewModel(creationDate = initialCreationDate)
        runCurrent()

        assertEquals(initialCreationDate, vm.uiState.value.creationDate)
        assertFalse(vm.uiState.value.isDirty)

        vm.onContentChange("Agenda note")
        vm.flushPendingChanges()
        advanceUntilIdle()

        val savedNote = fakeNoteDao.getNoteById(vm.uiState.value.noteId)
        assertEquals(initialCreationDate, savedNote?.creationDate)
    }

    @Test
    fun `loadNote populates state with note data`() = runTest {
        fakeNoteDao.addNote(NoteEntity(id = 42L, title = "Title", content = "Content"))
        val vm = viewModel(noteId = 42L)
        runCurrent()
        val state = vm.uiState.value
        assertEquals(42L, state.noteId)
        assertEquals("Title", state.title)
        assertEquals("Content", state.content)
        assertFalse(state.isDirty)
        assertFalse(state.isLoading)
        assertFalse(state.openedDirectlyInPreview)
    }

    @Test
    fun `loadNote keeps direct preview intent for warmup`() = runTest {
        fakeNoteDao.addNote(
            NoteEntity(
                id = 42L,
                title = "Title",
                content = "# Long note",
                isPreviewMode = true
            )
        )

        val vm = viewModel(noteId = 42L)
        runCurrent()

        val state = vm.uiState.value
        assertTrue(state.showPreview)
        assertTrue(state.openedDirectlyInPreview)
        assertFalse(state.isLoading)
    }

    @Test
    fun `preview task toggle updates content sync version and persisted note`() = runTest {
        fakeNoteDao.addNote(
            NoteEntity(
                id = 42L,
                title = "Checklist",
                content = "- [ ] Publish release",
                isPreviewMode = true
            )
        )
        val vm = viewModel(noteId = 42L)
        runCurrent()
        val initialContentVersion = vm.uiState.value.contentVersion

        vm.togglePreviewTaskListItem(markerOffset = 3)

        assertEquals("- [x] Publish release", vm.uiState.value.content)
        assertTrue(vm.uiState.value.isDirty)
        assertEquals(initialContentVersion + 1, vm.uiState.value.contentVersion)

        advanceTimeBy(1_501L)
        advanceUntilIdle()

        assertEquals("- [x] Publish release", fakeNoteDao.getNoteById(42L)?.content)
    }

    @Test
    fun `checklist move is one undoable change and saves the restored order after redo`() = runTest {
        val original = "- [ ] first\n- [x] second\n- [ ] third"
        val reordered = "- [x] second\n- [ ] third\n- [ ] first"
        fakeNoteDao.addNote(NoteEntity(id = 42L, title = "Checklist", content = original, isPreviewMode = true))
        val vm = viewModel(noteId = 42L)
        runCurrent()
        val version = vm.uiState.value.contentVersion

        assertTrue(vm.movePreviewListItem(original, from = 0, to = 2))
        assertEquals(reordered, vm.uiState.value.content)
        assertEquals(version + 1, vm.uiState.value.contentVersion)
        vm.undoContentChange()
        assertEquals(original, vm.uiState.value.content)
        assertFalse(vm.undoRedoState.value.canUndo)
        vm.redoContentChange()
        advanceUntilIdle()

        val saved = fakeNoteDao.getNoteById(42L)
        assertEquals(reordered, saved?.content)
        assertEquals("Checklist", saved?.title)
    }

    @Test
    fun `consecutive checklist moves can be undone individually`() = runTest {
        val original = "- [ ] first\n- [x] second\n- [ ] third"
        val afterFirstMove = "- [x] second\n- [ ] first\n- [ ] third"
        fakeNoteDao.addNote(NoteEntity(id = 42L, content = original, isPreviewMode = true))
        val vm = viewModel(noteId = 42L)
        runCurrent()

        assertTrue(vm.movePreviewListItem(original, from = 0, to = 1))
        assertTrue(vm.movePreviewListItem(afterFirstMove, from = 1, to = 2))
        vm.undoContentChange()
        assertEquals(afterFirstMove, vm.uiState.value.content)
        vm.undoContentChange()
        assertEquals(original, vm.uiState.value.content)
    }

    @Test
    fun `numbered list move saves an entire branch with positional numbers`() = runTest {
        val original = "1. First\n\t7. Child\n2. Second\n3. Third"
        val reordered = "1. Second\n2. Third\n3. First\n\t7. Child"
        fakeNoteDao.addNote(NoteEntity(id = 42L, content = original, isPreviewMode = true))
        val vm = viewModel(noteId = 42L)
        runCurrent()

        assertFalse(vm.movePreviewListItem(original, from = 1, to = 2))
        assertTrue(vm.movePreviewListItem(original, from = 0, to = 3))
        advanceUntilIdle()

        assertEquals(reordered, fakeNoteDao.getNoteById(42L)?.content)
        vm.undoContentChange()
        assertEquals(original, vm.uiState.value.content)
    }

    @Test
    fun `checklist move rejects a stale gesture mixed content and edit mode`() = runTest {
        val original = "- [ ] first\n- [x] second"
        val mixed = "$original\nA paragraph"
        fakeNoteDao.addNote(NoteEntity(id = 42L, content = original, isPreviewMode = true))
        val vm = viewModel(noteId = 42L)
        runCurrent()
        vm.onContentChange(mixed)
        val mixedState = vm.uiState.value

        assertFalse(vm.movePreviewListItem(original, from = 0, to = 1))
        assertFalse(vm.movePreviewListItem(mixed, from = 0, to = 1))
        assertEquals(mixedState, vm.uiState.value)

        vm.onContentChange(original)
        vm.togglePreview()
        assertFalse(vm.movePreviewListItem(original, from = 0, to = 1))
        assertEquals(original, vm.uiState.value.content)
    }

    @Test
    fun `vault checklist retries a failed save without applying the move twice`() = runTest {
        val original = "- [ ] first\n- [x] second"
        val reordered = "- [x] second\n- [ ] first"
        val vaultRepository = FakeEditorVaultNoteRepository()
        vaultRepository.addNote(Note(id = 77L, content = original, isInVault = true, isPreviewMode = true))
        val vm = viewModel(
            mode = EditorMode.VaultNote(77L),
            getVaultNoteById = GetVaultNoteByIdUseCase(vaultRepository),
            saveVaultNote = SaveVaultNoteUseCase(vaultRepository)
        )
        runCurrent()

        vaultRepository.failOnSave = true
        assertTrue(vm.movePreviewListItem(original, from = 0, to = 1))
        assertFalse(vm.flushPendingChanges())
        assertTrue(vm.uiState.value.isDirty)
        assertEquals(reordered, vm.uiState.value.content)
        assertTrue(vaultRepository.savedNotes.isEmpty())

        vaultRepository.failOnSave = false
        assertFalse(vm.movePreviewListItem(original, from = 0, to = 1))
        assertTrue(vm.flushPendingChanges())
        assertEquals(reordered, vaultRepository.savedNotes.single().content)
        assertTrue(vaultRepository.savedNotes.single().isInVault)
        assertNull(fakeNoteDao.getNoteById(77L))
    }

    @Test
    fun `noteLinkTargets excludes current note and normalizes blank titles`() = runTest {
        fakeNoteDao.addNote(NoteEntity(id = 42L, title = "Current"))
        fakeNoteDao.addNote(NoteEntity(id = 7L, title = "   "))
        fakeNoteDao.addNote(NoteEntity(id = 9L, title = "Private", isInVault = true))

        val vm = viewModel(noteId = 42L)
        val collectJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.noteLinkTargets.collect {}
        }
        advanceUntilIdle()

        assertEquals(listOf(NoteLinkTarget(id = 7L, title = "Untitled note")), vm.noteLinkTargets.value)
        collectJob.cancel()
    }

    @Test
    fun `vault noteLinkTargets uses only unlocked vault candidates`() = runTest {
        fakeNoteDao.addNote(NoteEntity(id = 5L, title = "Normal outside Vault"))
        val vaultRepository = FakeEditorVaultNoteRepository()
        vaultRepository.addNote(
            Note(
                id = 42L,
                title = "Current private",
                content = "Body",
                isInVault = true
            )
        )
        vaultRepository.addNote(
            Note(
                id = 7L,
                title = "Linked private",
                content = "Other body",
                isInVault = true
            )
        )

        val vm = viewModel(
            mode = EditorMode.VaultNote(42L),
            getVaultNoteById = GetVaultNoteByIdUseCase(vaultRepository),
            observeVaultNoteLinkCandidates =
                ObserveVaultNoteLinkCandidatesUseCase(vaultRepository)
        )
        val collectJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.noteLinkTargets.collect {}
        }
        advanceUntilIdle()

        assertEquals(listOf(NoteLinkTarget(id = 7L, title = "Linked private")), vm.noteLinkTargets.value)
        collectJob.cancel()
    }

    @Test
    fun `loadNote with unknown id sets errorMessage`() = runTest {
        val vm = viewModel(noteId = 999L)
        runCurrent()
        assertTrue(vm.uiState.value.errorMessage?.isNotBlank() == true)
    }

    @Test
    fun `vault note mode loads note through vault repository as editable vault content`() = runTest {
        val vaultRepository = FakeEditorVaultNoteRepository()
        vaultRepository.addNote(
            Note(
                id = 77L,
                title = "Private title",
                content = "Private body",
                isInVault = true
            )
        )

        val vm = viewModel(
            mode = EditorMode.VaultNote(77L),
            getVaultNoteById = GetVaultNoteByIdUseCase(vaultRepository)
        )
        runCurrent()

        val state = vm.uiState.value
        assertEquals(77L, state.noteId)
        assertEquals("Private title", state.title)
        assertEquals("Private body", state.content)
        assertTrue(state.isVaultNote)
        assertFalse(state.isReadOnly)
        assertFalse(state.isDirty)
        assertFalse(state.isLoading)
    }

    @Test
    fun `vault note mode saves edits through vault repository only`() = runTest {
        val vaultRepository = FakeEditorVaultNoteRepository()
        vaultRepository.addNote(
            Note(
                id = 77L,
                title = "Private title",
                content = "Private body",
                isInVault = true
            )
        )
        val vm = viewModel(
            mode = EditorMode.VaultNote(77L),
            getVaultNoteById = GetVaultNoteByIdUseCase(vaultRepository),
            saveVaultNote = SaveVaultNoteUseCase(vaultRepository)
        )
        runCurrent()

        vm.onTitleChange("Updated title")
        vm.onContentChange("Updated body")
        vm.onBackgroundColorChange(0x123456)
        vm.flushPendingChanges()
        advanceUntilIdle()

        val state = vm.uiState.value
        assertEquals("Updated title", state.title)
        assertEquals("Updated body", state.content)
        assertFalse(state.isDirty)
        assertEquals(0, fakeNoteDao.insertedCount)
        assertEquals(0, fakeNoteDao.updatedCount)
        assertEquals(1, vaultRepository.savedNotes.size)
        assertEquals("Updated title", vaultRepository.savedNotes.single().title)
        assertEquals("Updated body", vaultRepository.savedNotes.single().content)
        assertTrue(vaultRepository.savedNotes.single().isInVault)
    }

    @Test
    fun `vault editor tags are derived from decrypted content and update with edits`() = runTest {
        val vaultRepository = FakeEditorVaultNoteRepository()
        vaultRepository.addNote(
            Note(
                id = 77L,
                title = "#titleOnly",
                content = "Private #Alpha and #beta #alpha",
                isInVault = true
            )
        )
        val vm = viewModel(
            mode = EditorMode.VaultNote(77L),
            getVaultNoteById = GetVaultNoteByIdUseCase(vaultRepository)
        )
        val collectJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.tagsForCurrentNote.collect {}
        }
        advanceUntilIdle()

        assertEquals(listOf("alpha", "beta"), vm.tagsForCurrentNote.value.map { it.name })

        vm.onContentChange("Private #gamma")
        advanceUntilIdle()

        assertEquals(listOf("gamma"), vm.tagsForCurrentNote.value.map { it.name })
        collectJob.cancel()
    }

    @Test
    fun `vault editor clears derived tags when vault locks`() = runTest {
        val vaultRepository = FakeEditorVaultNoteRepository()
        val vaultStateRepository = FakeEditorVaultStateRepository(VaultState.UNLOCKED)
        vaultRepository.addNote(
            Note(
                id = 77L,
                title = "Private title",
                content = "Private #secret",
                isInVault = true
            )
        )
        val vm = viewModel(
            mode = EditorMode.VaultNote(77L),
            getVaultNoteById = GetVaultNoteByIdUseCase(vaultRepository),
            observeVaultState = ObserveVaultStateUseCase(vaultStateRepository)
        )
        val collectJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.tagsForCurrentNote.collect {}
        }
        advanceUntilIdle()

        assertEquals(listOf("secret"), vm.tagsForCurrentNote.value.map { it.name })

        vaultStateRepository.setState(VaultState.LOCKED)
        advanceUntilIdle()

        assertTrue(vm.tagsForCurrentNote.value.isEmpty())
        collectJob.cancel()
    }

    @Test
    fun `new vault note mode saves new content through vault repository only`() = runTest {
        val vaultRepository = FakeEditorVaultNoteRepository()
        val vm = viewModel(
            mode = EditorMode.NewVaultNote,
            saveVaultNote = SaveVaultNoteUseCase(vaultRepository)
        )
        runCurrent()

        assertTrue(vm.uiState.value.isVaultNote)
        assertFalse(vm.uiState.value.isLoading)

        vm.onTitleChange("Private draft")
        vm.onContentChange("Encrypted later by repository")
        vm.flushPendingChanges()
        advanceUntilIdle()

        val state = vm.uiState.value
        assertNotEquals(EditorViewModel.NO_ID, state.noteId)
        assertFalse(state.isDirty)
        assertEquals(0, fakeNoteDao.insertedCount)
        assertEquals(0, fakeNoteDao.updatedCount)
        assertEquals(1, vaultRepository.savedNotes.size)
        assertEquals("Private draft", vaultRepository.savedNotes.single().title)
        assertEquals("Encrypted later by repository", vaultRepository.savedNotes.single().content)
        assertTrue(vaultRepository.savedNotes.single().isInVault)
    }

    @Test
    fun `decryptVaultImageBytes returns null for normal notes regardless of use case`() = runTest {
        val recorder = RecordingDecryptVaultImageBytesRepository(returnedBytes = byteArrayOf(1, 2, 3))
        val vm = viewModel(
            decryptVaultImageBytes = DecryptVaultImageBytesUseCase(recorder)
        )
        runCurrent()

        val result = vm.decryptVaultImageBytes("images/note_1_img_1.jpg")

        assertNull(result)
        assertTrue(recorder.invocations.isEmpty())
    }

    @Test
    fun `decryptVaultImageBytes returns bytes from use case for unlocked vault note`() = runTest {
        val vaultRepository = FakeEditorVaultNoteRepository()
        vaultRepository.addNote(
            Note(
                id = 77L,
                title = "Private title",
                content = "Private body",
                imagePaths = listOf("images/note_77_img_1.jpg"),
                isInVault = true
            )
        )
        val recorder = RecordingDecryptVaultImageBytesRepository(returnedBytes = byteArrayOf(7, 8, 9))
        val vm = viewModel(
            mode = EditorMode.VaultNote(77L),
            getVaultNoteById = GetVaultNoteByIdUseCase(vaultRepository),
            decryptVaultImageBytes = DecryptVaultImageBytesUseCase(recorder)
        )
        runCurrent()

        val result = vm.decryptVaultImageBytes("images/note_77_img_1.jpg")

        assertNotNull(result)
        assertArrayEquals(byteArrayOf(7, 8, 9), result)
        assertEquals(listOf("images/note_77_img_1.jpg"), recorder.invocations)
    }

    @Test
    fun `decryptVaultImageBytes returns null when vault note is locked`() = runTest {
        val vaultRepository = FakeEditorVaultNoteRepository()
        val vaultStateRepository = FakeEditorVaultStateRepository(VaultState.UNLOCKED)
        vaultRepository.addNote(
            Note(
                id = 77L,
                title = "Private title",
                content = "Private body",
                imagePaths = listOf("images/note_77_img_1.jpg"),
                isInVault = true
            )
        )
        val recorder = RecordingDecryptVaultImageBytesRepository(returnedBytes = byteArrayOf(1))
        val vm = viewModel(
            mode = EditorMode.VaultNote(77L),
            getVaultNoteById = GetVaultNoteByIdUseCase(vaultRepository),
            observeVaultState = ObserveVaultStateUseCase(vaultStateRepository),
            decryptVaultImageBytes = DecryptVaultImageBytesUseCase(recorder)
        )
        runCurrent()
        vaultStateRepository.setState(VaultState.LOCKED)
        advanceUntilIdle()

        val result = vm.decryptVaultImageBytes("images/note_77_img_1.jpg")

        assertNull(result)
        assertTrue(recorder.invocations.isEmpty())
    }

    @Test
    fun `decryptVaultImageBytes returns null for path not referenced by current vault note`() = runTest {
        val vaultRepository = FakeEditorVaultNoteRepository()
        vaultRepository.addNote(
            Note(
                id = 77L,
                title = "Private title",
                content = "Private body",
                imagePaths = listOf("images/note_77_img_1.jpg"),
                isInVault = true
            )
        )
        val recorder = RecordingDecryptVaultImageBytesRepository(returnedBytes = byteArrayOf(1))
        val vm = viewModel(
            mode = EditorMode.VaultNote(77L),
            getVaultNoteById = GetVaultNoteByIdUseCase(vaultRepository),
            decryptVaultImageBytes = DecryptVaultImageBytesUseCase(recorder)
        )
        runCurrent()

        val result = vm.decryptVaultImageBytes("images/other_note_img_1.jpg")

        assertNull(result)
        assertTrue(recorder.invocations.isEmpty())
    }

    @Test
    fun `decryptVaultImageBytes returns null for blank path`() = runTest {
        val vaultRepository = FakeEditorVaultNoteRepository()
        vaultRepository.addNote(
            Note(
                id = 77L,
                title = "Private title",
                content = "Private body",
                imagePaths = listOf("images/note_77_img_1.jpg"),
                isInVault = true
            )
        )
        val recorder = RecordingDecryptVaultImageBytesRepository(returnedBytes = byteArrayOf(1))
        val vm = viewModel(
            mode = EditorMode.VaultNote(77L),
            getVaultNoteById = GetVaultNoteByIdUseCase(vaultRepository),
            decryptVaultImageBytes = DecryptVaultImageBytesUseCase(recorder)
        )
        runCurrent()

        val result = vm.decryptVaultImageBytes("   ")

        assertNull(result)
        assertTrue(recorder.invocations.isEmpty())
    }

    @Test
    fun `decryptVaultImageBytes swallows repository exceptions and returns null`() = runTest {
        val vaultRepository = FakeEditorVaultNoteRepository()
        vaultRepository.addNote(
            Note(
                id = 77L,
                title = "Private title",
                content = "Private body",
                imagePaths = listOf("images/note_77_img_1.jpg"),
                isInVault = true
            )
        )
        val recorder = RecordingDecryptVaultImageBytesRepository(
            returnedBytes = byteArrayOf(1),
            throwOnInvoke = true
        )
        val vm = viewModel(
            mode = EditorMode.VaultNote(77L),
            getVaultNoteById = GetVaultNoteByIdUseCase(vaultRepository),
            decryptVaultImageBytes = DecryptVaultImageBytesUseCase(recorder)
        )
        runCurrent()

        val result = vm.decryptVaultImageBytes("images/note_77_img_1.jpg")

        assertNull(result)
        assertEquals(1, recorder.invocations.size)
    }

    @Test
    fun `vault editor clears decrypted state when vault locks`() = runTest {
        val vaultRepository = FakeEditorVaultNoteRepository()
        val vaultStateRepository = FakeEditorVaultStateRepository(VaultState.UNLOCKED)
        vaultRepository.addNote(
            Note(
                id = 77L,
                title = "Private title",
                content = "Private body",
                isInVault = true
            )
        )
        val vm = viewModel(
            mode = EditorMode.VaultNote(77L),
            getVaultNoteById = GetVaultNoteByIdUseCase(vaultRepository),
            saveVaultNote = SaveVaultNoteUseCase(vaultRepository),
            observeVaultState = ObserveVaultStateUseCase(vaultStateRepository)
        )
        runCurrent()

        vm.onTitleChange("Unsaved private title")
        vm.onContentChange("Unsaved private body")
        vaultStateRepository.setState(VaultState.LOCKED)
        advanceUntilIdle()

        val state = vm.uiState.value
        assertTrue(state.isVaultNote)
        assertTrue(state.isVaultLocked)
        assertTrue(state.isReadOnly)
        assertFalse(state.isDirty)
        assertEquals("", state.title)
        assertEquals("", state.content)
        assertTrue(state.imagePaths.isEmpty())
        assertTrue(vaultRepository.savedNotes.isEmpty())
    }

    @Test
    fun `onTitleChange updates title and marks isDirty`() = runTest {
        val vm = viewModel()
        vm.onTitleChange("New title")
        assertEquals("New title", vm.uiState.value.title)
        assertTrue(vm.uiState.value.isDirty)
    }

    @Test
    fun `onContentChange updates content and marks isDirty`() = runTest {
        val vm = viewModel()
        vm.onContentChange("Note text")
        assertEquals("Note text", vm.uiState.value.content)
        assertTrue(vm.uiState.value.isDirty)
    }

    @Test
    fun `undo and redo restore text changes in order`() = runTest {
        val vm = viewModel()

        vm.onContentChange("First")
        advanceUndoHistoryDebounce()
        vm.onContentChange("Second")
        advanceUndoHistoryDebounce()

        vm.undoContentChange()
        assertEquals("First", vm.uiState.value.content)

        vm.undoContentChange()
        assertEquals("", vm.uiState.value.content)

        vm.redoContentChange()
        assertEquals("First", vm.uiState.value.content)

        vm.redoContentChange()
        assertEquals("Second", vm.uiState.value.content)
    }

    @Test
    fun `undo commits pending debounced text before restoring`() = runTest {
        val vm = viewModel()

        vm.onContentChange("a")
        vm.onContentChange("ab")
        vm.onContentChange("abc")

        assertTrue(vm.undoRedoState.value.canUndo)
        vm.undoContentChange()

        assertEquals("", vm.uiState.value.content)
        assertTrue(vm.undoRedoState.value.canRedo)
    }

    @Test
    fun `clearContent empties the body only and stays undoable`() = runTest {
        val vm = viewModel()
        vm.onTitleChange("Keep me")
        vm.onContentChange("Body text")
        advanceUndoHistoryDebounce()
        val versionBefore = vm.uiState.value.contentVersion

        vm.clearContent()

        assertEquals("", vm.uiState.value.content)
        assertEquals("Keep me", vm.uiState.value.title)
        assertTrue(vm.uiState.value.isDirty)
        assertEquals(versionBefore + 1, vm.uiState.value.contentVersion)
        assertTrue(vm.undoRedoState.value.canUndo)

        vm.undoContentChange()
        assertEquals("Body text", vm.uiState.value.content)
        assertEquals("Keep me", vm.uiState.value.title)
    }

    @Test
    fun `setAllTaskListItems checks every item and stays undoable`() = runTest {
        val vm = viewModel()
        vm.onContentChange("- [ ] one\n  - [ ] two")
        advanceUndoHistoryDebounce()
        val versionBefore = vm.uiState.value.contentVersion

        vm.setAllTaskListItems(checked = true)

        assertEquals("- [x] one\n  - [x] two", vm.uiState.value.content)
        assertTrue(vm.uiState.value.isDirty)
        assertEquals(versionBefore + 1, vm.uiState.value.contentVersion)
        assertTrue(vm.undoRedoState.value.canUndo)

        vm.undoContentChange()
        assertEquals("- [ ] one\n  - [ ] two", vm.uiState.value.content)
    }

    @Test
    fun `setAllTaskListItems is a no-op when no marker changes`() = runTest {
        val vm = viewModel()
        vm.onContentChange("plain text")
        advanceUndoHistoryDebounce()
        val versionBefore = vm.uiState.value.contentVersion

        vm.setAllTaskListItems(checked = true)

        assertEquals("plain text", vm.uiState.value.content)
        assertEquals(versionBefore, vm.uiState.value.contentVersion)
    }

    @Test
    fun `clearAllTags strips hashes preserving words and stays undoable`() = runTest {
        val vm = viewModel()
        vm.onContentChange("Meeting notes for #work with #team")
        advanceUndoHistoryDebounce()
        val versionBefore = vm.uiState.value.contentVersion

        vm.clearAllTags()

        assertEquals("Meeting notes for work with team", vm.uiState.value.content)
        assertTrue(vm.uiState.value.isDirty)
        assertEquals(versionBefore + 1, vm.uiState.value.contentVersion)
        assertTrue(vm.undoRedoState.value.canUndo)

        vm.undoContentChange()
        assertEquals("Meeting notes for #work with #team", vm.uiState.value.content)
    }

    @Test
    fun `new edit after undo clears redo stack`() = runTest {
        val vm = viewModel()

        vm.onContentChange("First")
        advanceUndoHistoryDebounce()
        vm.onContentChange("Second")
        advanceUndoHistoryDebounce()
        vm.undoContentChange()

        assertTrue(vm.undoRedoState.value.canRedo)
        vm.onContentChange("Replacement")

        assertFalse(vm.undoRedoState.value.canRedo)
    }

    @Test
    fun `clearContentHistory empties in-memory undo state`() = runTest {
        val vm = viewModel()

        vm.onContentChange("Draft")
        assertTrue(vm.undoRedoState.value.canUndo)

        vm.clearContentHistory()
        vm.undoContentChange()

        assertEquals("Draft", vm.uiState.value.content)
        assertFalse(vm.undoRedoState.value.canUndo)
        assertFalse(vm.undoRedoState.value.canRedo)
    }

    @Test
    fun `flushPendingChanges saves note when dirty and has content`() = runTest {
        val vm = viewModel()
        vm.onContentChange("Something important")
        vm.flushPendingChanges()
        advanceUntilIdle()
        assertEquals(1, fakeNoteDao.insertedCount)
        assertNotEquals(EditorViewModel.NO_ID, vm.uiState.value.noteId)
    }

    @Test
    fun `ViewModel clear enqueues owned final save`() = runTest {
        val vm = viewModel()
        val store = ViewModelStore()
        store.put("editor", vm)
        vm.onContentChange("Final content")

        store.clear()
        advanceUntilIdle()

        assertEquals(1, fakeNoteDao.insertedCount)
        assertEquals("Final content", fakeNoteDao.getNoteById(1L)?.content)
    }

    @Test
    fun `old final save completes before new editor save for same note`() = runTest {
        fakeNoteDao.addNote(
            NoteEntity(
                id = 1L,
                title = "Shared note",
                content = "Initial",
                creationDate = 1_000L,
                lastModifiedDate = 1_000L
            )
        )
        val oldVm = viewModel(noteId = 1L)
        val oldStore = ViewModelStore()
        oldStore.put("old", oldVm)
        runCurrent()
        oldVm.onContentChange("Old instance final")
        oldStore.clear()

        val newVm = viewModel(noteId = 1L)
        runCurrent()
        newVm.onContentChange("New instance final")
        newVm.flushPendingChanges()
        advanceUntilIdle()

        assertEquals("New instance final", fakeNoteDao.getNoteById(1L)?.content)
        assertEquals(2, fakeNoteDao.updatedCount)
    }

    @Test
    fun `flushPendingChanges propagates note save cancellation without ordinary error`() = runTest {
        fakeNoteDao.insertFailure = CancellationException("cancel note save")
        val vm = viewModel()
        vm.onContentChange("Pending content")

        var thrown: Throwable? = null
        try {
            vm.flushPendingChanges()
        } catch (error: Throwable) {
            thrown = error
        }

        assertTrue(thrown is CancellationException)
        assertNull(vm.uiState.value.errorMessage)
        assertTrue(vm.uiState.value.isDirty)
        assertFalse(vm.uiState.value.isSaving)
    }

    @Test
    fun `flushPendingChanges does not save empty note`() = runTest {
        val vm = viewModel()
        vm.flushPendingChanges()
        advanceUntilIdle()
        assertEquals(0, fakeNoteDao.insertedCount)
    }

    @Test
    fun `flushPendingChanges saves note created from template without user edits`() = runTest {
        fakeTemplateDao.addTemplate(
            TemplateEntity(id = 3L, name = "T", content = "Template content")
        )
        val vm = viewModel(templateId = 3L)
        runCurrent()
        vm.flushPendingChanges()
        advanceUntilIdle()
        assertEquals(
            "Flush must save a template-created note even without user edits",
            1,
            fakeNoteDao.insertedCount
        )
    }

    @Test
    fun `togglePreview opens preview without triggering a save`() = runTest {
        val vm = viewModel()
        assertFalse(vm.uiState.value.showPreview)
        vm.togglePreview()
        assertTrue(vm.uiState.value.showPreview)
        assertFalse(vm.uiState.value.openedDirectlyInPreview)
        assertEquals(0, fakeNoteDao.insertedCount)
    }

    @Test
    fun `togglePreview closes preview on second tap`() = runTest {
        val vm = viewModel()
        vm.togglePreview()
        assertTrue(vm.uiState.value.showPreview)
        vm.togglePreview()
        assertFalse(vm.uiState.value.showPreview)
    }

    @Test
    fun `togglePreview works on empty note`() = runTest {
        val vm = viewModel()
        assertEquals("", vm.uiState.value.content)
        vm.togglePreview()
        assertTrue("preview must open even on an empty note", vm.uiState.value.showPreview)
    }

    private fun kotlinx.coroutines.test.TestScope.advanceUndoHistoryDebounce() {
        advanceTimeBy(DEFAULT_UNDO_HISTORY_DEBOUNCE_MS)
        runCurrent()
    }
}

/**
 * Test-only [VaultNoteRepository] that records every call to
 * [decryptVaultImageBytes] and returns a configured payload.
 *
 * The fake intentionally exposes only the surface required for the
 * decryptVaultImageBytes tests; all other operations are unimplemented and
 * throw to surface accidental usage from unrelated tests.
 */
private class RecordingDecryptVaultImageBytesRepository(
    private val returnedBytes: ByteArray,
    private val throwOnInvoke: Boolean = false
) : VaultNoteRepository {
    val invocations = mutableListOf<String>()
    override val vaultNotes: Flow<List<Note>> = MutableStateFlow(emptyList())
    override val vaultTrashedNotes: Flow<List<Note>> = MutableStateFlow(emptyList())
    override val vaultNoteLinkCandidates: Flow<List<NoteLinkCandidate>> =
        MutableStateFlow(emptyList())
    override suspend fun getVaultNoteById(id: Long): Note? = null

    override suspend fun saveVaultNote(note: Note): Long {
        throw UnsupportedOperationException("Not needed for decryptVaultImageBytes tests")
    }

    override suspend fun duplicateVaultNote(id: Long): DuplicateVaultNoteResult =
        DuplicateVaultNoteResult.NotFound

    override suspend fun moveNormalNoteToVault(id: Long): MoveNoteToVaultResult {
        throw UnsupportedOperationException("Not needed for decryptVaultImageBytes tests")
    }

    override suspend fun removeNoteFromVault(id: Long): Boolean {
        throw UnsupportedOperationException("Not needed for decryptVaultImageBytes tests")
    }

    override suspend fun moveVaultNoteToTrash(id: Long): Boolean {
        throw UnsupportedOperationException("Not needed for decryptVaultImageBytes tests")
    }

    override suspend fun restoreVaultNoteFromTrash(id: Long): Boolean {
        throw UnsupportedOperationException("Not needed for decryptVaultImageBytes tests")
    }

    override suspend fun deleteVaultNotePermanently(id: Long): Boolean {
        throw UnsupportedOperationException("Not needed for decryptVaultImageBytes tests")
    }

    override suspend fun decryptVaultImageBytes(relativePath: String): ByteArray? {
        invocations += relativePath
        if (throwOnInvoke) throw RuntimeException("decrypt failure")
        return returnedBytes
    }
}
