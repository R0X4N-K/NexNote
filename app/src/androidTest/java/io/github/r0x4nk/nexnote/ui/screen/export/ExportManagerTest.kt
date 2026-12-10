package io.github.r0x4nk.nexnote.ui.screen.export

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.IntentCompat
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.r0x4nk.nexnote.domain.model.Note
import io.github.r0x4nk.nexnote.domain.model.NoteAttachment
import io.github.r0x4nk.nexnote.util.AttachmentMarkdown
import java.io.File
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ExportManagerTest {

    @Test
    fun vaultNotesAreRejectedBeforeCreatingAnyExportFile() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val cacheRoot = File(context.cacheDir, "vault-export-rejection-test").apply { mkdirs() }
        val cache = ExportCache(cacheRoot)
        val manager = ExportManager(context, { error("Vault images must not be read") }, cache)
        try {
            ExportFormat.entries.forEach { format ->
                try {
                    manager.buildShareIntent(listOf(Note(isInVault = true, content = "secret")), format)
                    org.junit.Assert.fail("Vault export must fail")
                } catch (_: IllegalArgumentException) { }
            }
            assertTrue(cache.directory.listFiles().isNullOrEmpty())
        } finally {
            cacheRoot.delete()
        }
    }
    @Test
    fun cancellingBeforeWritingMediaClearsThePartialZip() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val root = File(context.cacheDir, "exports/cancel-export-${System.nanoTime()}").apply { mkdirs() }
        val cache = ExportCache(root)
        val asset = NoteAttachment("images/attachments/note_7_abcd.bin", "Payload.bin")
        val source = File(root, "source.bin").apply { writeBytes(byteArrayOf(3, 0, 5)) }
        val manager = ExportManager(context, { source }, cache)
        val note = Note(title = "Export", content = AttachmentMarkdown.format(asset), imagePaths = listOf(asset.path))
        try {
            val export = launch {
                manager.buildShareIntent(listOf(note), ExportFormat.MD, onWritingFiles = { cancel() })
            }
            export.join()
            assertTrue(export.isCancelled)
            assertTrue(cache.directory.listFiles().isNullOrEmpty())
            assertEquals("application/zip", manager.buildShareIntent(listOf(note), ExportFormat.MD).type)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun shareIntentsUseUniqueUrisClipDataAndReadGrant() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val manager = ExportManager(
            context = context,
            imageFileProvider = { File("unused") }
        )
        val notes = listOf(Note(id = 1L, title = "Private note", content = "Body"))

        val first = manager.buildShareIntent(notes, ExportFormat.TXT)
        val second = manager.buildShareIntent(notes, ExportFormat.TXT)
        val firstUri = IntentCompat.getParcelableExtra(first, Intent.EXTRA_STREAM, Uri::class.java)
        val secondUri = IntentCompat.getParcelableExtra(second, Intent.EXTRA_STREAM, Uri::class.java)

        assertNotEquals(firstUri, secondUri)
        assertEquals(firstUri, first.clipData?.getItemAt(0)?.uri)
        assertTrue(first.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        val exported = requireNotNull(firstUri).let(context.contentResolver::openInputStream)
            ?.bufferedReader()
            ?.use { it.readText() }
            .orEmpty()
        assertTrue(exported.contains("Private note"))
        assertTrue(exported.contains("Body"))
    }
}
