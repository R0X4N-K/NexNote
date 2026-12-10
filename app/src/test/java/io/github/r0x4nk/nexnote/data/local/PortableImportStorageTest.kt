package io.github.r0x4nk.nexnote.data.local

import io.github.r0x4nk.nexnote.data.portable.ImportedNoteFile
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PortableImportStorageTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun `restart discards unpublished staging and removes only unowned published media`() = runTest {
        val root = folder.root
        val originalProcess = AttachmentImportJournal(root, "first")
        val media = ImportedNoteFile("attachments/1_test.pdf", isImage = false)
        val staging = PortableImportStorage(root, journal = originalProcess)
        val first = staging.stage(media, 2, { byteArrayOf(1, 2).inputStream() }) {}
        val second = staging.stage(media, 2, { byteArrayOf(3, 4).inputStream() }) {}
        val kept = staging.publish(1, media, first)
        val rolledBack = staging.publish(2, media, second)
        val previousStaging = File(root, "portable-imports/previous-process-1")
            .apply { mkdirs(); resolve("payload.part").writeBytes(byteArrayOf(5, 6)) }
        val current = staging.stage(media, 2, { byteArrayOf(7, 8).inputStream() }) {}

        PortableImportStorage.recoverInterrupted(root)
        AttachmentImportJournal(root, "restarted").recover { id ->
            if (id == 1L) setOf(kept) else emptySet()
        }

        assertArrayEquals(byteArrayOf(1, 2), root.resolve(kept).readBytes())
        assertFalse(root.resolve(rolledBack).exists())
        assertFalse(previousStaging.exists())
        assertTrue(current.exists())
    }

    @Test fun `declared payload cannot use unavailable space`() {
        val root = folder.root
        val port = PortableImportStorage(root, availableBytes = { 1L })
        try {
            assertThrows(ImportDiskFullException::class.java) {
                port.stage(ImportedNoteFile("attachments/1_document.pdf", false), 2,
                    { error("No stream should be opened without storage") }) {}
            }
        } finally {
            port.close(committed = false)
        }
        assertTrue(root.resolve("portable-imports").listFiles().isNullOrEmpty())
    }
}
