package io.github.r0x4nk.nexnote.data.local

import io.github.r0x4nk.nexnote.util.InputTooLargeException
import io.github.r0x4nk.nexnote.util.copyBounded
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream

class InternalNoteImageStorageTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    /**
     * Plain byte-copy processor that avoids Android framework classes
     * ([android.graphics.BitmapFactory], [androidx.exifinterface.media.ExifInterface])
     * which are unavailable in JVM unit tests.
     */
    private val rawCopyProcessor: ((() -> InputStream?), File) -> Unit = { provider, dest ->
        val stream = provider() ?: throw IOException("Image input stream is unavailable")
        stream.use { input -> dest.outputStream().use { output -> input.copyTo(output) } }
    }

    @Test
    fun `copyImageToInternal writes stream to generated relative path`() = runTest {
        val storage = InternalNoteImageStorage(
            filesDir = tempFolder.root,
            currentTimeMillis = { 123L },
            processImage = rawCopyProcessor
        )

        val relativePath = storage.copyImageToInternal(noteId = 42L) {
            ByteArrayInputStream("image bytes".toByteArray())
        }

        val file = storage.getImageFile(relativePath)
        assertEquals("images/note_42_img_123.jpg", relativePath)
        assertTrue(file.exists())
        assertEquals("image bytes", file.readText())
    }

    @Test
    fun `restart preserves linked photos and removes an interrupted selection`() = runTest {
        val storage = InternalNoteImageStorage(tempFolder.root, { 123L }, rawCopyProcessor)
        val paths = List(3) { storage.copyImageToInternal(42L) { "photo".byteInputStream() } }
        val recovery = AttachmentImportJournal(tempFolder.root, "next-process")
        recovery.recover { null }
        assertTrue(paths.all { storage.getImageFile(it).isFile })
        recovery.recover { setOf(paths.first()) }
        assertEquals("photo", storage.getImageFile(paths.first()).readText())
        assertTrue(paths.drop(1).none { storage.getImageFile(it).exists() })
    }

    @Test
    fun `copyImageToInternal avoids overwriting an image created in the same millisecond`() = runTest {
        val storage = InternalNoteImageStorage(
            filesDir = tempFolder.root,
            currentTimeMillis = { 123L },
            processImage = rawCopyProcessor
        )
        storage.getImageFile("images/note_42_img_123.jpg").parentFile?.mkdirs()
        storage.getImageFile("images/note_42_img_123.jpg").writeText("existing")

        val relativePath = storage.copyImageToInternal(noteId = 42L) {
            ByteArrayInputStream("new image".toByteArray())
        }

        assertEquals("images/note_42_img_124.jpg", relativePath)
        assertEquals("existing", storage.getImageFile("images/note_42_img_123.jpg").readText())
        assertEquals("new image", storage.getImageFile(relativePath).readText())
    }

    @Test
    fun `copyImageToInternal fails when stream is null`() = runTest {
        val storage = InternalNoteImageStorage(
            filesDir = tempFolder.root,
            currentTimeMillis = { 456L },
            processImage = rawCopyProcessor
        )

        val result = runCatching {
            storage.copyImageToInternal(noteId = 7L) { null }
        }

        assertTrue(result.exceptionOrNull() is IOException)
        assertFalse(storage.getImageFile("images/note_7_img_456.jpg").exists())
    }

    @Test
    fun `copyImageToInternal removes empty destination on empty stream`() = runTest {
        val storage = InternalNoteImageStorage(
            filesDir = tempFolder.root,
            currentTimeMillis = { 789L },
            processImage = rawCopyProcessor
        )

        val result = runCatching {
            storage.copyImageToInternal(noteId = 8L) {
                ByteArrayInputStream(ByteArray(0))
            }
        }

        assertTrue(result.exceptionOrNull() is IOException)
        assertFalse(storage.getImageFile("images/note_8_img_789.jpg").exists())
    }

    @Test
    fun `copyImageToInternal removes partial destination after byte limit failure`() = runTest {
        val boundedProcessor: ((() -> InputStream?), File) -> Unit = { provider, destination ->
            val input = provider() ?: throw IOException("Image input stream is unavailable")
            input.use {
                destination.outputStream().use { output -> copyBounded(it, output, 8L) }
            }
        }
        val storage = InternalNoteImageStorage(
            filesDir = tempFolder.root,
            currentTimeMillis = { 790L },
            processImage = boundedProcessor
        )

        val result = runCatching {
            storage.copyImageToInternal(noteId = 8L) {
                ByteArrayInputStream(ByteArray(9))
            }
        }

        assertTrue(result.exceptionOrNull() is InputTooLargeException)
        assertFalse(storage.getImageFile("images/note_8_img_790.jpg").exists())
    }

    @Test
    fun `deleteImage removes only requested image`() = runTest {
        val storage = InternalNoteImageStorage(
            filesDir = tempFolder.root,
            currentTimeMillis = { 1L },
            processImage = rawCopyProcessor
        )
        val keepPath = "images/note_1_img_100.jpg"
        val deletePath = "images/note_1_img_200.jpg"
        storage.getImageFile(keepPath).parentFile?.mkdirs()
        storage.getImageFile(keepPath).writeText("keep")
        storage.getImageFile(deletePath).writeText("delete")

        val result = storage.deleteImage(deletePath)

        assertTrue(result)
        assertTrue(storage.getImageFile(keepPath).exists())
        assertFalse(storage.getImageFile(deletePath).exists())
    }
}
