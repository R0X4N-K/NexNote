package io.github.r0x4nk.nexnote.fileimport

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.r0x4nk.nexnote.NexNoteApp
import io.github.r0x4nk.nexnote.R
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

/** Keeps pending imports and navigation alive across activity recreation. */
internal class ExternalImportViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as NexNoteApp
    private val useCases = app.useCases
    private val strings = app.strings
    private val fileImporter = ExternalFileImporter(
        application.contentResolver,
        useCases.notes.saveNote,
        useCases.tags.indexNoteTags,
        strings,
        portableImporter = PortableFileImporter(
            application.cacheDir, app.noteImportRepository, strings
        )
    )
    private val shareImporter = ExternalShareImporter(
        application.contentResolver,
        useCases.notes.saveNote,
        useCases.tags.indexNoteTags,
        useCases.images.copyNoteImageToInternal,
        useCases.images.deleteNoteImage,
        useCases.notes.moveNoteToTrash,
        useCases.notes.deleteNotePermanently,
        strings
    )
    private sealed interface Request {
        data class FromIntent(val intent: Intent) : Request
        data class FromPicker(val uri: Uri) : Request
    }

    private val requests = Channel<Request>(Channel.UNLIMITED)
    private val notifications = Channel<String>(Channel.BUFFERED)
    private val phase = MutableStateFlow<ImportPhase?>(null)
    private var activeImport: Job? = null
    private val pendingOpen = MutableStateFlow<ExternalFileOpenRequest?>(null)
    val openRequest = pendingOpen.asStateFlow()
    val messages = notifications.receiveAsFlow()
    val importPhase = phase.asStateFlow()
    private var nextRequestId = 0L

    init {
        viewModelScope.launch {
            for (request in requests) {
                val onPhase: (ImportPhase) -> Unit = { phase.value = it }
                val operation = async(start = CoroutineStart.LAZY) {
                    when (request) {
                        is Request.FromPicker -> fileImporter.openPickedDocument(request.uri, onPhase)
                        is Request.FromIntent -> if (request.intent.action == Intent.ACTION_SEND) {
                            phase.value = ImportPhase.Saving
                            shareImporter.importFrom(request.intent)
                        } else {
                            fileImporter.importFrom(request.intent, onPhase)
                        }
                    }
                }
                activeImport = operation
                phase.value = ImportPhase.Opening
                val result = try {
                    operation.await()
                } catch (_: CancellationException) {
                    ensureActive()
                    ExternalFileImportResult.Ignored
                } finally {
                    activeImport = null
                    phase.value = null
                }
                when (result) {
                    ExternalFileImportResult.Ignored -> Unit
                    is ExternalFileImportResult.Failed -> notifications.send(result.message)
                    is ExternalFileImportResult.BatchImported -> notifications.send(
                        application.resources.getQuantityString(
                            R.plurals.import_notes_success, result.noteCount, result.noteCount
                        )
                    )
                    is ExternalFileImportResult.Imported -> {
                        pendingOpen.value = ExternalFileOpenRequest(++nextRequestId, result.noteId)
                    }
                }
            }
        }
    }

    fun cancelImport() {
        if (phase.value == ImportPhase.Opening || phase.value == ImportPhase.Verifying) {
            activeImport?.cancel()
        }
    }

    fun openDocument(uri: Uri) {
        requests.trySend(Request.FromPicker(uri))
    }

    fun accept(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND || intent?.action == Intent.ACTION_VIEW) {
            requests.trySend(Request.FromIntent(Intent(intent)))
        }
    }

    fun consumeOpenRequest(requestId: Long) {
        if (pendingOpen.value?.requestId == requestId) pendingOpen.value = null
    }
}
