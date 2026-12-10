package io.github.r0x4nk.nexnote.ui.screen.editor

import io.github.r0x4nk.nexnote.domain.model.Note
import io.github.r0x4nk.nexnote.domain.repository.NoteAttachmentStorage
import io.github.r0x4nk.nexnote.domain.repository.NoteImageStorage
import io.github.r0x4nk.nexnote.domain.usecase.GetVaultNoteByIdUseCase
import io.github.r0x4nk.nexnote.domain.usecase.SaveVaultNoteUseCase
import java.io.InputStream
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class EditorViewModelAttachmentTest : EditorViewModelTestBase() {
    @Test fun `document selection inserts all cards at cursor and undo redo acts on whole group`() = runTest {
        val storage = FakeAttachmentStorage()
        val vm = viewModel(imageStorage = storage)
        vm.onContentChange("beforeafter")
        val documents = listOf("two.pdf", "one.txt").map { name ->
            PickedDocument({ name }, { name.byteInputStream() })
        }
        vm.onDocumentsPicked(documents, 6)
        val state = vm.uiState.first { it.imagePaths.size == 2 && !it.isImportingAttachment }
        val (first, second) = state.imagePaths
        val expected = "before\n[two.pdf]($first)\n[one.txt]($second)\nafter"
        assertNotEquals(first, second)
        assertEquals(expected, state.content)
        assertEquals(expected.indexOf("after"), state.contentSelectionOffset)
        assertEquals(expected, fakeNoteDao.getNoteById(state.noteId)!!.content)

        vm.undoContentChange()
        assertEquals("beforeafter", vm.uiState.value.content)
        vm.redoContentChange()
        assertEquals(expected, vm.uiState.value.content)
        assertTrue(storage.deleted.isEmpty())
    }

    @Test fun `failed second document cleans up first and retry inserts each file once`() = runTest {
        val storage = FakeAttachmentStorage()
        val vm = viewModel(imageStorage = storage)
        var fail = true
        val documents = listOf(
            PickedDocument({ "first.pdf" }, { "1".byteInputStream() }),
            PickedDocument({ "second.txt" }, { if (fail) error("Provider failed") else "2".byteInputStream() })
        )
        vm.onContentChange("Existing")
        vm.onDocumentsPicked(documents, 0)
        val failed = vm.uiState.first { it.errorMessage != null && !it.isImportingAttachment }
        assertEquals("Existing", failed.content)
        assertTrue(failed.imagePaths.isEmpty())
        assertEquals(listOf(storage.path), storage.deleted)

        fail = false
        vm.onDocumentsPicked(documents, 0)
        val saved = vm.uiState.first { it.imagePaths.size == 2 && !it.isImportingAttachment }
        assertNull(saved.errorMessage)
        assertEquals(2, saved.imagePaths.distinct().size)
        assertTrue(saved.content.endsWith("\nExisting"))
    }

    @Test fun `normal save failure keeps the group for a save retry without copying again`() = runTest {
        val storage = FakeAttachmentStorage()
        val vm = viewModel(imageStorage = storage)
        fakeNoteDao.failOnUpdate = true
        val documents = listOf("a.pdf", "b.txt").map { name ->
            PickedDocument({ name }, { name.byteInputStream() })
        }
        vm.onDocumentsPicked(documents, 0)
        val failed = vm.uiState.first { it.errorMessage != null && !it.isImportingAttachment }
        assertTrue(failed.isDirty)
        assertEquals(2, failed.imagePaths.size)
        assertTrue(storage.deleted.isEmpty())
        fakeNoteDao.failOnUpdate = false
        assertTrue(vm.flushPendingChanges())
        val saved = fakeNoteDao.getNoteById(failed.noteId)!!
        assertEquals(failed.content, saved.content)
        assertEquals(failed.imagePaths, saved.imagePathsRaw.lines())
        assertEquals(2, storage.owners.size)
    }

    @Test fun `empty picker results leave a new note untouched`() = runTest {
        val vm = viewModel()
        vm.onImagesPicked(emptyList())
        vm.onDocumentsPicked(emptyList(), 0)
        advanceUntilIdle()
        assertEquals(0, fakeNoteDao.insertedCount)
        assertTrue(vm.uiState.value.imagePaths.isEmpty())
    }

    @Test fun `attachment as first edit persists immediately and undo redo retains payload`() = runTest {
        val storage = FakeAttachmentStorage()
        val vm = viewModel(imageStorage = storage)
        runCurrent()
        vm.onAttachmentPicked({ "Report.pdf" }, { "pdf".byteInputStream() }, 0)
        vm.uiState.first { it.imagePaths.isNotEmpty() && !it.isDirty }
        advanceUntilIdle()
        val content = vm.uiState.value.content
        assertTrue(content.contains("[Report.pdf]"))
        assertEquals(listOf(1L), storage.owners)
        vm.undoContentChange()
        advanceUntilIdle()
        assertEquals("", vm.uiState.value.content)
        assertTrue(storage.deleted.isEmpty())
        vm.redoContentChange()
        advanceUntilIdle()
        assertEquals(content, vm.uiState.value.content)
        assertEquals(listOf(storage.path), vm.uiState.value.imagePaths)
    }

    @Test fun `vault save failure removes imported payload and preserves existing content`() = runTest {
        val storage = FakeAttachmentStorage()
        val vault = FakeEditorVaultNoteRepository().apply {
            addNote(Note(id = 42, content = "Existing", isInVault = true))
            failOnSave = true
        }
        val vm = viewModel(mode = EditorMode.VaultNote(42), imageStorage = storage,
            getVaultNoteById = GetVaultNoteByIdUseCase(vault), saveVaultNote = SaveVaultNoteUseCase(vault))
        runCurrent()
        val documents = listOf("Report.pdf", "Other.txt").map { name ->
            PickedDocument({ name }, { name.byteInputStream() })
        }
        vm.onDocumentsPicked(documents, 8)
        vm.uiState.first { it.errorMessage == "Could not save attachment" }
        advanceUntilIdle()
        assertEquals("Existing", vm.uiState.value.content)
        assertTrue(vm.uiState.value.imagePaths.isEmpty())
        assertEquals(listOf("images/attachments/note_42_1.pdf", "images/attachments/note_42_2.txt"), storage.deleted)
    }

    @Test fun `typing during slow import is preserved`() = runTest {
        val storage = FakeAttachmentStorage().apply { gate = CompletableDeferred() }
        val vm = viewModel(imageStorage = storage)
        runCurrent()
        vm.onAttachmentPicked({ "Report.pdf" }, { "pdf".byteInputStream() }, 0)
        storage.started.await()
        vm.onContentChange("Typed while importing")
        storage.gate!!.complete(Unit)
        vm.uiState.first { it.imagePaths.isNotEmpty() && !it.isDirty }
        assertTrue(vm.uiState.value.content.contains("Typed while importing"))
    }

    @Test fun `template mode refuses attachments without opening provider`() = runTest {
        val storage = FakeAttachmentStorage()
        val vm = viewModel(editTemplateId = EditorViewModel.NEW_TEMPLATE_ID, imageStorage = storage)
        runCurrent()
        vm.onAttachmentPicked({ error("Must not query provider") }, { error("Must not read provider") }, 0)
        advanceUntilIdle()
        assertTrue(storage.owners.isEmpty())
    }
}

private class FakeAttachmentStorage : NoteImageStorage by FakeEditorNoteImageStorage(), NoteAttachmentStorage {
    val path = "images/attachments/note_1_1.pdf"
    val owners = mutableListOf<Long>()
    val deleted = mutableListOf<String>()
    val started = CompletableDeferred<Unit>()
    var gate: CompletableDeferred<Unit>? = null
    override suspend fun copyAttachmentToInternal(noteId: Long, fileName: String, openInputStream: () -> InputStream?): String {
        owners += noteId
        started.complete(Unit)
        gate?.await()
        openInputStream()?.use { it.readBytes() }
        return "images/attachments/note_${noteId}_${owners.size}.${fileName.substringAfterLast('.')}"
    }
    override suspend fun deleteImage(relativePath: String): Boolean { deleted += relativePath; return true }
}
