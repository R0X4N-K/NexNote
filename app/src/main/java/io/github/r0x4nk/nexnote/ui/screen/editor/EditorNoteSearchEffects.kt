package io.github.r0x4nk.nexnote.ui.screen.editor

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

@Composable
internal fun EditorNoteSearchEffects(showPreview: Boolean, state: EditorScreenState) {
    val search = state.noteSearch
    if (!search.isActive) return

    LaunchedEffect(state) {
        runCatching { state.searchFocusRequester.requestFocus() }
    }
    val content = state.contentFieldValue.text
    LaunchedEffect(content, search.query) {
        if (!search.hasQuery) return@LaunchedEffect
        val matches = withContext(Dispatchers.Default) { search.findMatches(content) }
        val latest = state.noteSearch
        if (latest.isActive && latest.query == search.query && state.contentFieldValue.text == content) {
            state.noteSearch = latest.withMatches(matches)
        }
    }

    // Explicit navigation must also work when there is only one match.
    LaunchedEffect(search.navigationRequest) {
        if (showPreview || search.navigationRequest == 0) return@LaunchedEffect
        val range = search.currentMatch ?: return@LaunchedEffect
        val field = state.contentTextFieldState
        if (!field.text.contentEquals(content) || range.last >= field.text.length) return@LaunchedEffect
        state.contentFocusRequester.requestFocus()
        field.edit { selection = TextRange(range.first, range.last + 1) }
    }

    // Refreshing counts after a replacement must not scroll away from the caret.
    LaunchedEffect(showPreview, search.query, search.navigationRequest) {
        if (!search.hasQuery) return@LaunchedEffect
        val match = snapshotFlow { state.noteSearch.currentMatch }.first { it != null }
            ?: return@LaunchedEffect
        state.isNoteSearchScrolling[0] = true
        try {
            if (showPreview) {
                state.previewListState.scrollToSourceOffset(
                    sourceRanges = state.currentSourceRanges,
                    sourceOffset = match.first,
                    viewportFraction = CONTENT_SCROLL_ANCHOR_FRACTION,
                    animated = true
                )
            } else {
                state.scrollToEditorRange(match)
            }
        } finally {
            state.isNoteSearchScrolling[0] = false
        }
    }
}

/** Only the output transformation's trailing blank lines may differ from the buffer. */
internal fun TextLayoutResult.matchesEditorText(content: String): Boolean {
    val displayed = layoutInput.text.text
    return displayed == content ||
        (displayed.length == content.length + editorContentTrailingSpacerLines(true) &&
            displayed.startsWith(content) && (content.length until displayed.length).all { displayed[it] == '\n' })
}

/** Center the matching lines inside the field, excluding the fade and already padded toolbar. */
internal suspend fun EditorScreenState.scrollToEditorRange(range: IntRange) {
    // Let the field finish its own cursor relocation before positioning the result.
    withFrameNanos { }
    val layout = withTimeoutOrNull(500) {
        snapshotFlow { textLayoutResult }
            .first { it != null && it.matchesEditorText(contentFieldValue.text) }
    } ?: return
    if (range.isEmpty() || range.first < 0 || range.last >= contentFieldValue.text.length) return
    val scroll = contentScrollState
    val height = unobscuredViewportHeightPx(scroll.viewportSize, bottomFadeHeightPx)
    val top = layout.getCursorRect(range.first).top
    val bottom = layout.getCursorRect(range.last).bottom
    val target = (top - (height - (bottom - top)).coerceAtLeast(0f) / 2f).toInt()
    scroll.scrollTo(target.coerceIn(0, scroll.maxValue))
}
