package io.github.r0x4nk.nexnote.fileimport

import android.content.ContentResolver
import android.content.Intent
import android.database.sqlite.SQLiteFullException
import android.net.Uri
import android.provider.OpenableColumns
import android.system.ErrnoException
import android.system.OsConstants
import io.github.r0x4nk.nexnote.R
import io.github.r0x4nk.nexnote.data.local.ImportDiskFullException
import io.github.r0x4nk.nexnote.di.StringProvider
import io.github.r0x4nk.nexnote.data.security.VaultEncryptedFile
import io.github.r0x4nk.nexnote.domain.model.Note
import io.github.r0x4nk.nexnote.domain.usecase.IndexNoteTagsUseCase
import io.github.r0x4nk.nexnote.domain.usecase.SaveNoteUseCase
import io.github.r0x4nk.nexnote.util.NexNoteDebugLog
import io.github.r0x4nk.nexnote.util.InputTooLargeException
import io.github.r0x4nk.nexnote.util.copyBounded
import io.github.r0x4nk.nexnote.util.runCatchingPreservingCancellation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.ensureActive
import java.io.ByteArrayOutputStream
import java.io.FileNotFoundException
import java.io.IOException
import kotlin.coroutines.coroutineContext

internal class ExternalFileImporter(
    private val contentResolver: ContentResolver,
    private val saveNote: SaveNoteUseCase,
    private val indexNoteTags: IndexNoteTagsUseCase,
    private val strings: StringProvider,
    private val nowMillis: () -> Long = { System.currentTimeMillis() },
    private val portableImporter: PortableFileImporter? = null
) {
    suspend fun importFrom(
        intent: Intent?,
        onPhase: (ImportPhase) -> Unit = {}
    ): ExternalFileImportResult {
        if (!canHandle(intent)) return ExternalFileImportResult.Ignored
        return importDocument(requireNotNull(intent?.data), intent?.type, picked = false, onPhase = onPhase)
    }

    suspend fun openPickedDocument(
        uri: Uri,
        onPhase: (ImportPhase) -> Unit = {}
    ): ExternalFileImportResult =
        importDocument(uri, mimeType = null, picked = true, onPhase = onPhase)

    private suspend fun importDocument(
        uri: Uri,
        mimeType: String?,
        picked: Boolean,
        onPhase: (ImportPhase) -> Unit
    ): ExternalFileImportResult =
        withContext(Dispatchers.IO) {
            if (uri.scheme != ContentResolver.SCHEME_CONTENT) return@withContext ExternalFileImportResult.Ignored
            runCatchingPreservingCancellation {
                val name = queryDisplayName(uri) ?: Uri.decode(uri.lastPathSegment.orEmpty())
                val type = mimeType ?: contentResolver.getType(uri)
                val isArchive = name.endsWith(".zip", ignoreCase = true) ||
                    type in setOf("application/zip", "application/x-zip-compressed")
                val isPdf = name.endsWith(".pdf", ignoreCase = true) || type == "application/pdf"
                if (!picked && !isArchive && !isPdf && !ExternalTextFormat.isSupported(type, name)) {
                    return@runCatchingPreservingCancellation failed(R.string.import_error_unsupported_type)
                }
                val declaredSize = querySize(uri)
                val input = contentResolver.openInputStream(uri)?.buffered()
                    ?: return@runCatchingPreservingCancellation failed(R.string.import_error_file_unavailable)
                input.use {
                    val header = input.peekHeader()
                    val timestamp = nowMillis()
                    when {
                        VaultEncryptedFile.isEncoded(header) -> failed(R.string.import_error_unsupported_type)
                        header.isZip() && portableImporter != null ->
                            portableImporter.importArchive(input, timestamp, declaredSize, onPhase)
                        header.isPdf() && portableImporter != null ->
                            portableImporter.importPdf(input, name, timestamp, declaredSize, onPhase)
                        isArchive -> failed(R.string.import_error_invalid_archive)
                        isPdf -> failed(R.string.import_error_unsupported_type)
                        else -> {
                            if ((declaredSize ?: 0L) > TextFileImportParser.MAX_CONTENT_BYTES) {
                                throw InputTooLargeException("Text exceeds the import limit")
                            }
                            val output = ByteArrayOutputStream()
                            copyBounded(input, output, TextFileImportParser.MAX_CONTENT_BYTES.toLong(),
                                coroutineContext::ensureActive)
                            importText(name, output.toByteArray(), timestamp, onPhase)
                        }
                    }
                }
            }.getOrElse { error ->
                NexNoteDebugLog.persistence(
                    event = "externalFileImportFailed",
                    details = NexNoteDebugLog.throwableSummary(error)
                )
                when {
                    error.isOutOfSpace() -> failed(R.string.import_error_not_enough_space)
                    error is FileNotFoundException || error is SecurityException -> failed(R.string.import_error_file_unavailable)
                    error is InputTooLargeException -> failed(R.string.import_error_file_too_large)
                    error is RejectedImportException -> ExternalFileImportResult.Failed(error.message.orEmpty())
                    else -> failed(R.string.import_error_import_failed)
                }
            }
        }

    private suspend fun importText(
        name: String,
        bytes: ByteArray,
        createdAt: Long,
        onPhase: (ImportPhase) -> Unit
    ): ExternalFileImportResult {
        val importedFile = when (val parsed = TextFileImportParser.parse(name, bytes, strings)) {
            is TextFileImportParseResult.Parsed -> parsed.file
            is TextFileImportParseResult.Rejected -> return ExternalFileImportResult.Failed(parsed.message)
        }
        onPhase(ImportPhase.Saving)
        coroutineContext.ensureActive()
        val noteId = saveNote(
            Note(
                title = importedFile.title,
                content = importedFile.content,
                isMarkdown = true,
                creationDate = createdAt,
                lastModifiedDate = createdAt
            )
        )
        runCatchingPreservingCancellation {
            indexNoteTags(noteId, importedFile.content)
        }.onFailure { error ->
            NexNoteDebugLog.persistence(
                event = "externalFileImportTagIndexFailed",
                details = "noteId=$noteId ${NexNoteDebugLog.throwableSummary(error)}"
            )
        }
        return ExternalFileImportResult.Imported(noteId)
    }

    private fun Throwable.isOutOfSpace(): Boolean =
        generateSequence(this) { it.cause?.takeUnless { cause -> cause === it } }.any { cause ->
            cause is ImportDiskFullException || cause is SQLiteFullException ||
                cause is ErrnoException && cause.errno == OsConstants.ENOSPC ||
                cause is IOException && cause.message.orEmpty().let { message ->
                    "ENOSPC" in message || "No space left on device" in message
                }
        }

    private fun failed(resource: Int) = ExternalFileImportResult.Failed(strings.get(resource))

    private fun canHandle(intent: Intent?): Boolean {
        if (intent?.action != Intent.ACTION_VIEW) return false
        val scheme = intent.data?.scheme ?: return false
        return scheme == ContentResolver.SCHEME_CONTENT
    }

    private fun queryDisplayName(uri: Uri): String? =
        queryOpenableColumn(uri, OpenableColumns.DISPLAY_NAME)

    private fun querySize(uri: Uri): Long? =
        queryOpenableColumn(uri, OpenableColumns.SIZE)?.toLongOrNull()

    private fun queryOpenableColumn(uri: Uri, column: String): String? {
        if (uri.scheme != ContentResolver.SCHEME_CONTENT) return null

        return contentResolver.query(uri, arrayOf(column), null, null, null)
            ?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                val columnIndex = cursor.getColumnIndex(column)
                if (columnIndex < 0 || cursor.isNull(columnIndex)) {
                    null
                } else {
                    cursor.getString(columnIndex)
                }
            }
    }

    private fun ByteArray.isZip(): Boolean =
        size >= 4 && this[0] == 0x50.toByte() && this[1] == 0x4b.toByte() &&
            ((this[2] == 3.toByte() && this[3] == 4.toByte()) ||
                (this[2] == 5.toByte() && this[3] == 6.toByte()))

    private fun ByteArray.isPdf(): Boolean =
        size >= 5 && String(this, 0, 5, Charsets.US_ASCII) == "%PDF-"
}
