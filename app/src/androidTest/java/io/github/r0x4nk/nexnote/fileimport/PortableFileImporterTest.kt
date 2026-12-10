package io.github.r0x4nk.nexnote.fileimport

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.core.content.IntentCompat
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.r0x4nk.nexnote.R
import io.github.r0x4nk.nexnote.data.db.NexNoteDatabase
import io.github.r0x4nk.nexnote.data.local.InternalNoteImageStorage
import io.github.r0x4nk.nexnote.data.repository.NoteImportRepository
import io.github.r0x4nk.nexnote.data.repository.NoteRepositoryImpl
import io.github.r0x4nk.nexnote.data.repository.TagRepositoryImpl
import io.github.r0x4nk.nexnote.data.repository.VaultNoteRepositoryImpl
import io.github.r0x4nk.nexnote.data.repository.VaultUnlockedKeyProvider
import io.github.r0x4nk.nexnote.data.security.VaultEncryptedFile
import io.github.r0x4nk.nexnote.di.StringProvider
import io.github.r0x4nk.nexnote.domain.model.Note
import io.github.r0x4nk.nexnote.domain.model.NoteAttachment
import io.github.r0x4nk.nexnote.domain.repository.MoveNoteToVaultResult
import io.github.r0x4nk.nexnote.domain.usecase.IndexNoteTagsUseCase
import io.github.r0x4nk.nexnote.domain.usecase.SaveNoteUseCase
import io.github.r0x4nk.nexnote.ui.screen.export.ExportCache
import io.github.r0x4nk.nexnote.ui.screen.export.ExportFormat
import io.github.r0x4nk.nexnote.ui.screen.export.ExportManager
import io.github.r0x4nk.nexnote.util.AttachmentMarkdown
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec
import io.github.r0x4nk.nexnote.data.portable.ImportedNote
import io.github.r0x4nk.nexnote.data.portable.ImportedNoteFile
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PortableFileImporterTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val root = File(context.cacheDir, "exports/${UUID.randomUUID()}").apply { mkdirs() }
    private val filesDir = File(root, "store")
    private val storage = InternalNoteImageStorage(filesDir)
    private val database = Room.inMemoryDatabaseBuilder(context, NexNoteDatabase::class.java).build()
    private val notes = NoteRepositoryImpl(
        dao = database.noteDao(),
        imageStorage = storage,
        database = database,
        statisticsDao = database.noteStatisticsDao()
    )
    private val tags = TagRepositoryImpl(database, database.tagDao(), database.noteContentPatchDao())
    private val strings = StringProvider { id, args -> context.getString(id, *args) }
    private val repository = NoteImportRepository(database, notes, tags, storage)
    private val importer = ExternalFileImporter(
        context.contentResolver, SaveNoteUseCase(notes), IndexNoteTagsUseCase(tags), strings,
        portableImporter = PortableFileImporter(root, repository, strings)
    )

    @After fun close() {
        database.close()
        root.deleteRecursively()
    }

    @Test fun allShareFormatsRestoreSeparateNotesAndByteExactMedia() = runTest {
        val attachmentPath = "images/attachments/note_41_abcd.bin"
        val imagePath = "images/note_41_img_1.jpg"
        val attachment = NoteAttachment(attachmentPath, "Contratto (finale) [2].bin")
        val binary = byteArrayOf(0, 1, 7, -1)
        val image = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
        val photo = ByteArrayOutputStream().use { output ->
            image.compress(Bitmap.CompressFormat.PNG, 100, output)
            image.recycle()
            output.toByteArray()
        }
        val payloads = mapOf(
            attachmentPath to File(root, "payload.bin").apply { writeBytes(binary) },
            imagePath to File(root, "photo.png").apply { writeBytes(photo) }
        )
        val prefix = "#tag\n\n---\n\n`![Example]($imagePath)`\n\n"
        val body = prefix + "![Photo]($imagePath)\n\n" + AttachmentMarkdown.format(attachment) + "\n"
        val first = Note(
            id = 41L, title = "Prima 🎵", content = body, imagePaths = listOf(attachmentPath, imagePath),
            creationDate = 1_234L, timezone = "Europe/Rome", isPinned = true,
            backgroundColor = 0xffaa3377.toInt(), isPreviewMode = true
        )
        val second = Note(id = 42L, title = "", content = "  Plain text\n---\n", isMarkdown = false)
        val existing = notes.saveNote(Note(title = "Existing", content = "personal note"))
        val alreadyImported = mutableSetOf<String>()
        val manager = ExportManager(context, payloads::getValue)

        for (format in listOf(ExportFormat.MD, ExportFormat.TXT, ExportFormat.PDF)) {
            val outbound = manager.buildShareIntent(listOf(first, second), format)
            val uri = requireNotNull(IntentCompat.getParcelableExtra(outbound, Intent.EXTRA_STREAM, Uri::class.java))
            assertEquals(ExternalFileImportResult.BatchImported(2), importer.openPickedDocument(uri))
            val restored = notes.allNotes.first().filter { it.title == first.title }.first {
                it.imagePaths.none(alreadyImported::contains)
            }
            val restoredImage = restored.imagePaths.single { !NoteAttachment.isAttachmentPath(it) }
            val restoredAttachment = restored.imagePaths.single(NoteAttachment::isAttachmentPath)
            alreadyImported += restored.imagePaths
            assertEquals(
                prefix + "![Photo]($restoredImage)\n\n" +
                    AttachmentMarkdown.format(attachment.copy(path = restoredAttachment)) + "\n",
                restored.content
            )
            assertArrayEquals(photo, storage.getImageFile(restoredImage).readBytes())
            assertArrayEquals(binary, storage.getImageFile(restoredAttachment).readBytes())
            assertEquals(first.creationDate, restored.creationDate)
            assertEquals(first.timezone, restored.timezone)
            assertEquals(first.backgroundColor, restored.backgroundColor)
            assertTrue(restored.isPreviewMode)
            assertTrue(restored.isPinned)
            assertFalse(restored.isInVault)
            assertEquals(listOf("tag"), tags.getTagsForNote(restored.id).first().map { it.name })
            val plain = notes.allNotes.first().first { it.title.isEmpty() }
            assertEquals(second.content, plain.content)
            assertFalse(plain.isMarkdown)
        }
        assertEquals(7, notes.allNotes.first().size)
        assertEquals("personal note", notes.getNoteById(existing)?.content)
    }

    @Test fun singleNoteAtTheEditorLimitStillRoundTripsInBothTextFormats() = runTest {
        val source = Note(title = "At the text limit", content = "x".repeat(500_000), isMarkdown = false)
        val manager = ExportManager(context, { error("No media") })
        for (format in listOf(ExportFormat.MD, ExportFormat.TXT)) {
            val outbound = manager.buildShareIntent(listOf(source), format)
            val uri = requireNotNull(IntentCompat.getParcelableExtra(outbound, Intent.EXTRA_STREAM, Uri::class.java))
            val result = importer.openPickedDocument(uri)
            assertTrue("Round trip failed for $format: $result", result is ExternalFileImportResult.Imported)
            assertEquals("application/zip", outbound.type)
            val restored = notes.getNoteById((result as ExternalFileImportResult.Imported).noteId)
            assertEquals(source.title, restored?.title)
            assertEquals(source.content, restored?.content)
            assertEquals(false, restored?.isMarkdown)
        }
    }

    @Test fun multiNoteExportWithoutMediaStillRestoresSeparateNotes() = runTest {
        val path = "images/attachments/note_7_abcd.bin"
        val source = Note(title = "Source", content = "Text\n" + AttachmentMarkdown.format(NoteAttachment(path, "Audio")),
            imagePaths = listOf(path))
        val manager = ExportManager(context, { error("Excluded media must not be read") })
        val outbound = manager.buildShareIntent(listOf(source, Note(title = "Second")), ExportFormat.MD, includeMedia = false)
        val uri = requireNotNull(IntentCompat.getParcelableExtra(outbound, Intent.EXTRA_STREAM, Uri::class.java))
        assertEquals(ExternalFileImportResult.BatchImported(2), importer.openPickedDocument(uri))
        val restored = notes.allNotes.first().single { it.title == source.title }
        assertEquals("Text\nAudio", restored.content)
        assertTrue(restored.imagePaths.isEmpty())
    }

    @Test fun legacyMarkdownKeepsWholeDocumentAndLinksOwnedFiles() = runTest {
        val original = "# Title\n\n---\n\n[Report](attachments/1_report.bin)"
        val archive = archive("legacy.zip", "legacy.md" to original.toByteArray(),
            "attachments/1_report.bin" to byteArrayOf(3, 0, -4))
        val result = importer.importFrom(Intent(Intent.ACTION_VIEW).setDataAndType(uri(archive), "application/zip"))
            as ExternalFileImportResult.Imported
        val note = requireNotNull(notes.getNoteById(result.noteId))
        val path = note.imagePaths.single()
        assertEquals("legacy", note.title)
        assertEquals(original.replace("attachments/1_report.bin", path), note.content)
        assertArrayEquals(byteArrayOf(3, 0, -4), storage.getImageFile(path).readBytes())
    }

    @Test fun legacyTxtAndPdfKeepOpaquePayloadsAndPdfItself() = runTest {
        val pdf = "%PDF-1.7\n".toByteArray()
        val payload = byteArrayOf(8, 0, -9)
        val pdfFile = File(root, "old.pdf").apply { writeBytes(pdf) }
        val plainPdf = importer.openPickedDocument(uri(pdfFile)) as ExternalFileImportResult.Imported
        assertArrayEquals(pdf, storage.getImageFile(notes.getNoteById(plainPdf.noteId)!!.imagePaths.single()).readBytes())
        for ((extension, document) in listOf("txt" to "Line\n\n---\n\nLine 2".toByteArray(), "pdf" to pdf)) {
            val zip = archive("old-$extension.zip", "old.$extension" to document, "attachments/1_audio.bin" to payload)
            val result = importer.openPickedDocument(uri(zip)) as ExternalFileImportResult.Imported
            val note = requireNotNull(notes.getNoteById(result.noteId))
            assertEquals(if (extension == "pdf") 2 else 1, note.imagePaths.size)
            assertArrayEquals(payload, storage.getImageFile(note.imagePaths.last()).readBytes())
            if (extension == "txt") assertTrue(note.content.startsWith(String(document)))
            else assertArrayEquals(pdf, storage.getImageFile(note.imagePaths.first()).readBytes())
        }
    }

    @Test fun encryptedPayloadRollsBackFilesAndNotesAndAllowsRetry() = runTest {
        val existing = notes.saveNote(Note(title = "Existing", content = "keep"))
        val document = "legacy.md" to "Document".toByteArray()
        val first = "attachments/1_first.bin" to byteArrayOf(0, -1, 2)
        val secondPath = "attachments/2_second.bin"
        val rejected = archive("retry.zip", document, first,
            secondPath to "nexnote-vault-file:2:tink-aes256-gcm-hkdf-64k:secret".toByteArray())

        assertEquals(ExternalFileImportResult.Failed(context.getString(R.string.import_error_invalid_archive)),
            importer.openPickedDocument(uri(rejected)))
        assertEquals(listOf(existing), notes.allNotes.first().map { it.id })
        assertTrue(storageFiles().isEmpty())
        assertTrue(root.listFiles().orEmpty().none { it.name.startsWith("note-import-") })

        val accepted = archive("retry.zip", document, first, secondPath to byteArrayOf(4, 5))
        val result = importer.openPickedDocument(uri(accepted)) as ExternalFileImportResult.Imported
        assertEquals(2, notes.getNoteById(result.noteId)?.imagePaths?.size)
        assertEquals(2, storageFiles().size)
    }

    @Test fun traversalAndTruncatedArchivesCreateNoNotes() = runTest {
        val traversal = archive("traversal.zip", "note.md" to "Hello".toByteArray(),
            "../escaped.bin" to byteArrayOf(0))
        val truncated = File(root, "truncated.zip").apply { writeBytes(traversal.readBytes().dropLast(30).toByteArray()) }
        for (file in listOf(traversal, truncated)) {
            assertEquals(ExternalFileImportResult.Failed(context.getString(R.string.import_error_invalid_archive)),
                importer.openPickedDocument(uri(file)))
        }
        assertTrue(notes.allNotes.first().isEmpty())
        assertTrue(storageFiles().isEmpty())
    }

    @Test fun anotherNoteCanBeSavedWhileTheImportIsReadingMedia() = runBlocking {
        val asset = ImportedNoteFile("attachments/1_item.bin", false)
        val opened = CompletableDeferred<Unit>()
        val proceed = CountDownLatch(1)
        val importing = launch {
            repository.importNotes(1, { ImportedNote(Note(title = "Import"), listOf(asset)) }, {
                opened.complete(Unit)
                check(proceed.await(10, TimeUnit.SECONDS)) { "Another note could not be saved during media staging" }
                byteArrayOf(9).inputStream()
            })
        }
        try {
            withTimeout(5_000) {
                opened.await()
                notes.saveNote(Note(title = "Concurrent edit", content = "kept"))
            }
        } finally {
            proceed.countDown()
        }
        importing.join()
        assertEquals(setOf("Import", "Concurrent edit"), notes.allNotes.first().map { it.title }.toSet())
    }

    @Test fun cancelledCommitAndShortReadBothLeaveNoNotesAndCanBeRetried() = runBlocking {
        val asset = ImportedNoteFile("attachments/1_item.bin", false)
        val draft = ImportedNote(Note(title = "Retry"), listOf(asset))
        val failed = runCatching {
            repository.importNotes(1, { draft }, { error("Provider disconnected") })
        }
        assertTrue(failed.isFailure)
        val cancelled = launch {
            repository.importNotes(1, { draft }, { byteArrayOf(9).inputStream() }, beforeCommit = { cancel() })
        }
        cancelled.join()
        assertTrue(cancelled.isCancelled)
        assertTrue(notes.allNotes.first().isEmpty())
        assertTrue(storageFiles().isEmpty())
        assertTrue(File(filesDir, "portable-imports").listFiles().isNullOrEmpty())

        val id = repository.importNotes(1, { draft }, { byteArrayOf(8).inputStream() }).single()
        val path = requireNotNull(notes.getNoteById(id)).imagePaths.single()
        assertArrayEquals(byteArrayOf(8), storage.getImageFile(path).readBytes())
    }

    @Test fun failureAfterPublishingMediaRollsBackNotesAndOwnedFiles() = runBlocking {
        val asset = ImportedNoteFile("attachments/1_item.bin", false)
        val first = ImportedNote(Note(title = "First"), listOf(asset))
        val second = ImportedNote(Note(title = "Second"), emptyList())
        var secondReads = 0
        val error = runCatching {
            repository.importNotes(2, { number ->
                when {
                    number == 1 -> first
                    ++secondReads == 1 -> second
                    else -> throw java.io.IOException("Interrupted before database commit")
                }
            }, { byteArrayOf(9).inputStream() })
        }
        assertTrue(error.exceptionOrNull() is java.io.IOException)
        assertTrue(notes.allNotes.first().isEmpty())
        assertTrue(storageFiles().isEmpty())
        assertTrue(File(filesDir, "portable-imports").listFiles().isNullOrEmpty())

        val ids = repository.importNotes(2, { if (it == 1) first else second }, { byteArrayOf(8).inputStream() })
        assertEquals(2, ids.size)
        val path = requireNotNull(notes.getNoteById(ids.first())).imagePaths.single()
        assertArrayEquals(byteArrayOf(8), storage.getImageFile(path).readBytes())
    }

    @Test fun legacyLinkWithAVeryLongLabelRestoresTheWholeLabel() = runTest {
        val label = "a".repeat(12_000)
        val document = "long.md" to "[$label](attachments/1_payload.bin)".toByteArray()
        val zip = archive("long-label.zip", document, "attachments/1_payload.bin" to byteArrayOf(1, 2, 3))
        val imported = importer.openPickedDocument(uri(zip)) as ExternalFileImportResult.Imported
        val note = requireNotNull(notes.getNoteById(imported.noteId))
        val path = note.imagePaths.single()
        assertEquals("[$label]($path)", note.content)
        assertEquals(label, AttachmentMarkdown.parse(note.content)?.displayName)
    }

    @Test fun insufficientSpaceDoesNotCreateNotesAndHasItsOwnError() = runTest {
        val archive = archive("space.zip", "legacy.md" to "Body".toByteArray(),
            "attachments/1_payload.bin" to byteArrayOf(5))
        val constrainedImporter = ExternalFileImporter(
            context.contentResolver, SaveNoteUseCase(notes), IndexNoteTagsUseCase(tags), strings,
            portableImporter = PortableFileImporter(root, repository, strings, availableBytes = { 0L })
        )
        assertEquals(ExternalFileImportResult.Failed(context.getString(R.string.import_error_not_enough_space)),
            constrainedImporter.openPickedDocument(uri(archive)))
        assertTrue(notes.allNotes.first().isEmpty())
        assertTrue(storageFiles().isEmpty())
    }

    @Test fun crcFailureDuringMediaStagingRollsBackTheWholeArchive() = runTest {
        val signature = "synthetic-crc-payload-876432".toByteArray()
        val zipFile = File(root, "bad-crc.zip")
        ZipOutputStream(zipFile.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("note.md"))
            zip.write("Test content".toByteArray())
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("attachments/1_good.bin"))
            zip.write(byteArrayOf(1, 2))
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("attachments/2_corrupt.bin").apply {
                method = ZipEntry.STORED
                size = signature.size.toLong()
                crc = CRC32().apply { update(signature) }.value
            })
            zip.write(signature)
            zip.closeEntry()
        }
        val corrupted = zipFile.readBytes()
        val start = corrupted.indices.first { it + signature.size <= corrupted.size &&
            signature.indices.all { offset -> corrupted[it + offset] == signature[offset] } }
        corrupted[start] = 0
        zipFile.writeBytes(corrupted)
        assertEquals(ExternalFileImportResult.Failed(context.getString(R.string.import_error_invalid_archive)),
            importer.openPickedDocument(uri(zipFile)))
        assertTrue(notes.allNotes.first().isEmpty())
        assertTrue(storageFiles().isEmpty())
    }

    @Test fun vaultMediaStayEncryptedAndExcludedUntilExplicitlyMovedOut() = runTest {
        val marker = "Private vault fixture 9b712c"
        val payload = byteArrayOf(7, 0, -31, 45)
        val zip = archive("vault-source.zip",
            "secret.md" to "$marker\n\n[Media](attachments/1_file.mp4)".toByteArray(),
            "attachments/1_file.mp4" to payload)
        val privateId = (importer.openPickedDocument(uri(zip)) as ExternalFileImportResult.Imported).noteId
        val path = requireNotNull(notes.getNoteById(privateId)).imagePaths.single()
        val key = SecretKeySpec(ByteArray(32) { 47 }, "AES")
        val keyProvider = object : VaultUnlockedKeyProvider {
            override val unlockedVaultKey = MutableStateFlow<SecretKey?>(key)
            override suspend fun <T> withUnlockedVaultKey(block: suspend (SecretKey) -> T): T? =
                unlockedVaultKey.value?.let { block(it) }
        }
        val vault = VaultNoteRepositoryImpl(database, database.noteDao(), database.tagDao(), keyProvider, storage)
        assertEquals(MoveNoteToVaultResult.Success, vault.moveNormalNoteToVault(privateId))
        val encrypted = storage.getImageFile(path).readBytes()
        assertTrue(VaultEncryptedFile.isEncoded(encrypted))
        assertFalse(encrypted.contentEquals(payload))

        notes.saveNote(Note(title = "Visible", content = "Normal"))
        notes.saveNote(Note(title = "Also visible", content = "Second"))
        val cache = ExportCache(root)
        val exporter = ExportManager(context, storage::getImageFile, cache)
        for (state in listOf<SecretKey?>(null, key)) {
            keyProvider.unlockedVaultKey.value = state
            val ordinary = notes.allNotes.first()
            assertEquals(2, ordinary.size)
            val exported = exporter.buildShareIntent(ordinary, ExportFormat.MD)
            val uri = requireNotNull(IntentCompat.getParcelableExtra(exported, Intent.EXTRA_STREAM, Uri::class.java))
            ZipInputStream(context.contentResolver.openInputStream(uri)).use { archive ->
                while (true) {
                    val entry = archive.nextEntry ?: break
                    assertFalse(entry.name.contains("secret"))
                    assertFalse(archive.readBytes().toString(Charsets.UTF_8).contains(marker))
                }
            }
            assertArrayEquals(encrypted, storage.getImageFile(path).readBytes())
        }

        val before = cache.directory.list().orEmpty().toSet()
        val privateNote = requireNotNull(vault.getVaultNoteById(privateId))
        val rejection = runCatching { exporter.buildShareIntent(listOf(privateNote), ExportFormat.MD) }
        assertTrue(rejection.exceptionOrNull() is IllegalArgumentException)
        assertEquals(before, cache.directory.list().orEmpty().toSet())
        assertTrue(vault.removeNoteFromVault(privateId))
        assertArrayEquals(payload, storage.getImageFile(path).readBytes())

        val outbound = exporter.buildShareIntent(listOf(requireNotNull(notes.getNoteById(privateId))), ExportFormat.PDF)
        val outgoing = requireNotNull(IntentCompat.getParcelableExtra(outbound, Intent.EXTRA_STREAM, Uri::class.java))
        val restored = importer.openPickedDocument(outgoing) as ExternalFileImportResult.Imported
        val restoredNote = requireNotNull(notes.getNoteById(restored.noteId))
        assertTrue(restoredNote.content.contains(marker))
        assertNotEquals(path, restoredNote.imagePaths.single())
        assertArrayEquals(payload, storage.getImageFile(restoredNote.imagePaths.single()).readBytes())
    }

    @Test fun pickerReadsValidTextWithAnUnknownExtension() = runTest {
        val source = File(root, "settings.custom").apply { writeText("language=italiano") }
        val result = importer.openPickedDocument(uri(source)) as ExternalFileImportResult.Imported
        assertEquals("language=italiano", notes.getNoteById(result.noteId)?.content)
    }

    private fun storageFiles() = File(filesDir, "images").walkTopDown().filter(File::isFile).toList()

    private fun uri(file: File): Uri =
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)

    private fun archive(name: String, vararg entries: Pair<String, ByteArray>): File =
        File(root, name).also { file ->
            ZipOutputStream(file.outputStream()).use { zip ->
                entries.forEach { (path, data) ->
                    zip.putNextEntry(ZipEntry(path))
                    zip.write(data)
                    zip.closeEntry()
                }
            }
        }
}
