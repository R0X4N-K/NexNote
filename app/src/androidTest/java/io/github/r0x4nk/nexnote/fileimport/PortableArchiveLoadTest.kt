package io.github.r0x4nk.nexnote.fileimport

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Debug
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.core.content.IntentCompat
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.r0x4nk.nexnote.data.db.NexNoteDatabase
import io.github.r0x4nk.nexnote.data.local.InternalNoteImageStorage
import io.github.r0x4nk.nexnote.data.repository.NoteImportRepository
import io.github.r0x4nk.nexnote.data.repository.NoteRepositoryImpl
import io.github.r0x4nk.nexnote.data.repository.TagRepositoryImpl
import io.github.r0x4nk.nexnote.di.StringProvider
import io.github.r0x4nk.nexnote.domain.model.Note
import io.github.r0x4nk.nexnote.domain.model.NoteAttachment
import io.github.r0x4nk.nexnote.domain.usecase.IndexNoteTagsUseCase
import io.github.r0x4nk.nexnote.domain.usecase.SaveNoteUseCase
import io.github.r0x4nk.nexnote.ui.screen.export.ExportCache
import io.github.r0x4nk.nexnote.ui.screen.export.ExportFormat
import io.github.r0x4nk.nexnote.ui.screen.export.ExportManager
import io.github.r0x4nk.nexnote.util.AttachmentMarkdown
import java.io.File
import java.security.DigestInputStream
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.util.Random
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PortableArchiveLoadTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val root = File(context.cacheDir, "exports/load-${UUID.randomUUID()}").apply { mkdirs() }
    private val database = Room.databaseBuilder(context, NexNoteDatabase::class.java, "load-${UUID.randomUUID()}")
        .build()
    private val storage = InternalNoteImageStorage(File(root, "store"))
    private val notes = NoteRepositoryImpl(
        dao = database.noteDao(),
        imageStorage = storage,
        database = database,
        statisticsDao = database.noteStatisticsDao()
    )
    private val tags = TagRepositoryImpl(database, database.tagDao(), database.noteContentPatchDao())
    private val strings = StringProvider { id, args -> context.getString(id, *args) }
    private val importer = ExternalFileImporter(
        context.contentResolver, SaveNoteUseCase(notes), IndexNoteTagsUseCase(tags), strings,
        portableImporter = PortableFileImporter(root, NoteImportRepository(database, notes, tags, storage), strings)
    )

    @After fun close() {
        val name = database.openHelper.databaseName
        database.close()
        if (name != null) context.deleteDatabase(name)
        root.deleteRecursively()
    }

    @Test fun thousandMixedNotesAndMediaRoundTrip() = runBlocking {
        val path = "images/attachments/note_1_abcd.mp4"
        val payload = File(root, "video.mp4")
        val expected = generate(payload, 16L * 1024 * 1024)
        val asset = AttachmentMarkdown.format(NoteAttachment(path, "Video.mp4"))
        val source = List(1_000) { index ->
            Note(
                title = "Note $index",
                content = when {
                    index < 8 -> "x".repeat(490_000) + "\n\n"
                    index % 20 == 0 -> "Body #tag\n\n$asset"
                    else -> ("## Heading\n\n- [ ] Check ☀\n\n---\n\n```\ncode\n```\n\n").repeat(60)
                },
                isMarkdown = index % 2 == 0,
                imagePaths = if (index >= 8 && index % 20 == 0) listOf(path) else emptyList()
            )
        }
        // Each restore owns its own copy, even when source notes share a ZIP entry.
        val manager = ExportManager(context, { payload }, ExportCache(root))
        val outbound = measure("1000-md-export") { manager.buildShareIntent(source, ExportFormat.MD) }
        assertEquals(ExternalFileImportResult.BatchImported(1_000), measure("1000-md-import") {
            importer.openPickedDocument(sharedUri(outbound))
        })
        val restored = notes.allNotes.first().associateBy(Note::title)
        assertEquals(1_000, restored.size)
        val storedPaths = HashSet<String>()
        source.forEach { original ->
            val copy = restored.getValue(original.title)
            assertEquals(original.isMarkdown, copy.isMarkdown)
            if (original.imagePaths.isEmpty()) assertEquals(original.content, copy.content)
            else {
                val storedPath = copy.imagePaths.single()
                assertTrue(storedPaths.add(storedPath))
                assertEquals(original.content.replace(path, storedPath), copy.content)
                assertEquals(payload.length(), storage.getImageFile(storedPath).length())
            }
        }
        assertArrayEquals(expected, hash(storage.getImageFile(storedPaths.first())))
    }

    @Test fun largeOpaqueMediaRoundTripsWithTheSameDigest() = runBlocking {
        val path = "images/attachments/note_1_abcd.mp4"
        val payload = File(root, "large.mp4")
        val mib = InstrumentationRegistry.getArguments().getString("nexNoteLoadMiB")?.toLong() ?: 32L
        val length = mib * 1024 * 1024
        val expected = generate(payload, length)
        val source = Note(title = "Video", content = AttachmentMarkdown.format(NoteAttachment(path, "Video.mp4")),
            imagePaths = listOf(path))
        val manager = ExportManager(context, { payload }, ExportCache(root))
        val outbound = measure("${mib}MiB-export") { manager.buildShareIntent(listOf(source), ExportFormat.MD) }
        val result = measure("${mib}MiB-import") { importer.openPickedDocument(sharedUri(outbound)) }
        assertTrue("Import failed: $result", result is ExternalFileImportResult.Imported)
        val restored = requireNotNull(notes.getNoteById((result as ExternalFileImportResult.Imported).noteId))
        val file = storage.getImageFile(restored.imagePaths.single())
        assertEquals(length, file.length())
        assertArrayEquals(expected, hash(file))
    }

    private fun sharedUri(outbound: Intent): Uri =
        requireNotNull(IntentCompat.getParcelableExtra(outbound, Intent.EXTRA_STREAM, Uri::class.java))

    private fun generate(file: File, length: Long): ByteArray {
        val random = Random(15485)
        val digest = MessageDigest.getInstance("SHA-256")
        DigestOutputStream(file.outputStream().buffered(), digest).use { output ->
            val buffer = ByteArray(64 * 1024)
            var remaining = length
            while (remaining > 0) {
                random.nextBytes(buffer)
                val count = minOf(remaining, buffer.size.toLong()).toInt()
                output.write(buffer, 0, count)
                remaining -= count
            }
        }
        return digest.digest()
    }

    private fun hash(file: File): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        DigestInputStream(file.inputStream().buffered(), digest).use { input ->
            val buffer = ByteArray(64 * 1024)
            while (input.read(buffer) != -1) Unit
        }
        return digest.digest()
    }

    private suspend fun <T> measure(label: String, action: suspend () -> T): T {
        val start = SystemClock.elapsedRealtime()
        val free = root.usableSpace
        val peakDisk = AtomicLong()
        val peakPss = AtomicLong()
        val longestMainGap = AtomicLong()
        val handler = Handler(Looper.getMainLooper())
        val heartbeat = object : Runnable {
            private var previous = start
            override fun run() {
                val now = SystemClock.elapsedRealtime()
                longestMainGap.accumulateAndGet(now - previous, ::maxOf)
                previous = now
                handler.postDelayed(this, 50)
            }
        }
        val sampler = Thread {
            val mem = Debug.MemoryInfo()
            try {
                while (!Thread.currentThread().isInterrupted) {
                    Debug.getMemoryInfo(mem)
                    peakPss.accumulateAndGet(mem.totalPss.toLong(), ::maxOf)
                    peakDisk.accumulateAndGet(free - root.usableSpace, ::maxOf)
                    Thread.sleep(100)
                }
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
        handler.post(heartbeat)
        sampler.start()
        try {
            return action()
        } finally {
            val elapsed = SystemClock.elapsedRealtime() - start
            sampler.interrupt()
            sampler.join()
            handler.removeCallbacks(heartbeat)
            Log.i("NexNoteArchiveLoad", "$label elapsedMs=$elapsed peakPssKiB=${peakPss.get()} " +
                "peakExtraBytes=${maxOf(peakDisk.get(), free - root.usableSpace)} mainGapMs=${longestMainGap.get()}")
        }
    }
}
