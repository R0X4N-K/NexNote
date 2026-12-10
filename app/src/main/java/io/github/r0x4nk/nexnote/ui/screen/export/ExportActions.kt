package io.github.r0x4nk.nexnote.ui.screen.export

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import io.github.r0x4nk.nexnote.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.launch

internal data class ExportActions(
    val onScopeSelect: (ExportScope) -> Unit,
    val onDateRangeSelect: (Long, Long) -> Unit,
    val onFormatSelect: (ExportFormat) -> Unit,
    val onIncludeMediaChange: (Boolean) -> Unit,
    val onExportClick: () -> Unit,
    val onCancelExport: () -> Unit
)

@Composable
internal fun rememberExportActions(
    uiState: ExportUiState,
    viewModel: ExportViewModel,
    context: Context,
    coroutineScope: CoroutineScope,
    exportManager: ExportManager
): ExportActions {
    val currentState by rememberUpdatedState(uiState)
    return remember(viewModel, context, coroutineScope, exportManager) {
        var activeExport: Job? = null
        ExportActions(
            onScopeSelect = viewModel::selectScope,
            onDateRangeSelect = viewModel::selectDateRange,
            onFormatSelect = viewModel::selectFormat,
            onIncludeMediaChange = viewModel::selectIncludeMedia,
            onExportClick = {
                if (activeExport?.isActive != true) activeExport = coroutineScope.launch {
                    exportCurrentSelection(
                        uiState = currentState,
                        viewModel = viewModel,
                        context = context,
                        exportManager = exportManager
                    )
                }
            },
            onCancelExport = { activeExport?.cancel() }
        )
    }
}

private suspend fun exportCurrentSelection(
    uiState: ExportUiState,
    viewModel: ExportViewModel,
    context: Context,
    exportManager: ExportManager
) {
    if (!viewModel.onExportStart()) return
    try {
        if (uiState.format == ExportFormat.PRINT) {
            exportManager.print(uiState.notes, uiState.includeMedia)
        } else {
            val intent = exportManager.buildShareIntent(uiState.notes, uiState.format, uiState.includeMedia,
                viewModel::onPackingMedia)
            coroutineContext.ensureActive()
            context.startActivity(
                Intent.createChooser(intent, context.getString(R.string.common_share))
            )
        }
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        viewModel.onExportError(context.getString(R.string.export_error_failed))
    } finally {
        viewModel.onExportComplete()
    }
}
