package io.github.r0x4nk.nexnote.ui.screen.editor

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldBuffer
import androidx.compose.foundation.text.input.TextFieldDecorator
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.insert
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.rememberTextMeasurer
import io.github.r0x4nk.nexnote.R
import io.github.r0x4nk.nexnote.util.NexNoteDebugLog
import io.github.r0x4nk.nexnote.util.markdownListContinuationForLine
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.yield

@OptIn(ExperimentalFoundationApi::class)
private class EditorContentOutputTransformation(
    private val searchRanges: List<IntRange>,
    private val activeSearchRange: IntRange?,
    private val fallbackRange: IntRange?,
    private val searchColor: Color,
    private val activeSearchColor: Color,
    private val fallbackColor: Color,
    private val trailingSpacerLines: Int
) : OutputTransformation {
    override fun TextFieldBuffer.transformOutput() {
        searchRanges.forEach { range ->
            addHighlightStyle(range, length, searchColor)
        }
        activeSearchRange?.let { range ->
            addHighlightStyle(range, length, activeSearchColor)
        }
        if (searchRanges.isEmpty() && activeSearchRange == null) {
            fallbackRange?.let { range ->
                addHighlightStyle(range, length, fallbackColor)
            }
        }
        repeat(trailingSpacerLines.coerceAtLeast(0)) { append('\n') }
    }
}

@OptIn(ExperimentalFoundationApi::class)
private fun TextFieldBuffer.addHighlightStyle(
    range: IntRange,
    textLength: Int,
    color: Color
) {
    val safeStart = range.first.coerceIn(0, textLength)
    val safeEnd = (range.last + 1).coerceIn(safeStart, textLength)
    if (safeEnd > safeStart) {
        addStyle(SpanStyle(background = color), safeStart, safeEnd)
    }
}

@Composable
internal fun TitleField(
    value: String,
    onValueChange: (String) -> Unit,
    onNext: () -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = stringResource(R.string.editor_title),
    readOnly: Boolean = false
) {
    var hasFocus by remember { mutableStateOf(false) }
    val isExpanded = EditorTitleFieldPolicy.isExpanded(
        hasFocus = hasFocus,
        readOnly = readOnly
    )

    // Mirrors the String overload's internal TextFieldValue so the caret can be
    // reset on focus loss. Without it, collapsing a multi-line title back to a
    // single line keeps the last horizontal scroll offset and shows the end of
    // the text instead of its beginning.
    var textFieldValueState by remember { mutableStateOf(TextFieldValue(text = value)) }
    val textFieldValue = textFieldValueState.copy(text = value)
    SideEffect {
        if (
            textFieldValue.selection != textFieldValueState.selection ||
                textFieldValue.composition != textFieldValueState.composition
        ) {
            textFieldValueState = textFieldValue
        }
    }
    var lastTextValue by remember(value) { mutableStateOf(value) }

    BasicTextField(
        value = textFieldValue,
        onValueChange = { newValue ->
            textFieldValueState = newValue
            val stringChanged = lastTextValue != newValue.text
            lastTextValue = newValue.text
            if (stringChanged && !readOnly) {
                onValueChange(EditorTitleFieldPolicy.normalizeInput(newValue.text))
            }
        },
        modifier = modifier.onFocusChanged { focusState ->
            val lostFocus = hasFocus && !focusState.isFocused
            hasFocus = focusState.isFocused
            if (lostFocus) {
                textFieldValueState = textFieldValueState.copy(selection = TextRange.Zero)
            }
        },
        readOnly = readOnly,
        singleLine = !isExpanded,
        maxLines = EditorTitleFieldPolicy.maxLines(isExpanded),
        textStyle = MaterialTheme.typography.titleLarge.copy(
            color = MaterialTheme.colorScheme.onSurface
        ),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
        keyboardActions = KeyboardActions(onNext = { onNext() }),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        decorationBox = { inner ->
            Box(contentAlignment = Alignment.TopStart) {
                if (value.isEmpty()) {
                    Text(
                        text = placeholder,
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                inner()
            }
        }
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ContentField(
    textFieldState: TextFieldState,
    scrollState: ScrollState,
    onContentEdited: () -> Unit,
    modifier: Modifier = Modifier,
    readOnly: Boolean = false,
    onSelectionChange: (TextRange) -> Unit = {},
    onLayoutResult: (TextLayoutResult) -> Unit = {},
    onIndent: () -> Unit = {},
    onOutdent: () -> Unit = {},
    highlightRange: IntRange? = null,
    searchRanges: List<IntRange> = emptyList(),
    activeSearchRange: IntRange? = null,
    trailingSpacerLines: Int = 0
) {
    val measurer = rememberTextMeasurer(cacheSize = 1)
    val drawing = remember(textFieldState, measurer) { EditorScrollDrawing(measurer) }
    val fallbackHighlightColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.9f)
    val searchHighlightColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.55f)
    val activeSearchHighlightColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.95f)
    val contentEditEvents = remember {
        MutableSharedFlow<Unit>(
            extraBufferCapacity = 64,
            onBufferOverflow = BufferOverflow.DROP_OLDEST
        )
    }
    val inputTransformation = remember(contentEditEvents) {
        EditorContentInputTransformation {
            contentEditEvents.tryEmit(Unit)
        }
    }
    val outputTransformation = remember(
        highlightRange,
        searchRanges,
        activeSearchRange,
        fallbackHighlightColor,
        searchHighlightColor,
        activeSearchHighlightColor,
        trailingSpacerLines
    ) {
        if (
            highlightRange != null ||
            searchRanges.isNotEmpty() ||
            activeSearchRange != null ||
            trailingSpacerLines > 0
        ) {
            EditorContentOutputTransformation(
                searchRanges = searchRanges,
                activeSearchRange = activeSearchRange,
                fallbackRange = highlightRange,
                searchColor = searchHighlightColor,
                activeSearchColor = activeSearchHighlightColor,
                fallbackColor = fallbackHighlightColor,
                trailingSpacerLines = trailingSpacerLines
            )
        } else {
            null
        }
    }

    LaunchedEffect(textFieldState, contentEditEvents) {
        contentEditEvents.conflate().collect {
            yield()
            onContentEdited()
        }
    }

    LaunchedEffect(textFieldState) {
        snapshotFlow { textFieldState.selection }
            .distinctUntilChanged()
            .collect { onSelectionChange(it) }
    }

    BasicTextField(
        state = textFieldState,
        modifier = modifier.then(drawing.fieldModifier).onPreviewKeyEvent { event ->
            handleEditorTabKey(event, onIndent = onIndent, onOutdent = onOutdent)
        },
        readOnly = readOnly,
        inputTransformation = inputTransformation,
        textStyle = MaterialTheme.typography.bodyLarge.copy(
            color = MaterialTheme.colorScheme.onSurface
        ),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        outputTransformation = outputTransformation,
        scrollState = scrollState,
        onTextLayout = { getResult ->
            val result = getResult()
            drawing.layout = result
            result?.let(onLayoutResult)
        },
        decorator = TextFieldDecorator { inner ->
            ContentFieldDecoration(
                isEmpty = textFieldState.text.isEmpty(),
                inner = inner,
                modifier = with(drawing) { Modifier.drawScrollWindow(textFieldState, scrollState) }
            )
        }
    )
}

/**
 * Intercepts the hardware Tab key so it indents the selected lines instead of
 * moving focus, matching desktop Markdown editors. Shift+Tab removes one level.
 *
 * Returns `true` when the event was consumed, so the focus system does not move
 * focus to the next field.
 */
private fun handleEditorTabKey(
    event: KeyEvent,
    onIndent: () -> Unit,
    onOutdent: () -> Unit
): Boolean {
    if (event.type != KeyEventType.KeyDown || event.key != Key.Tab) return false
    if (event.isShiftPressed) onOutdent() else onIndent()
    return true
}

@OptIn(ExperimentalFoundationApi::class)
private class EditorContentInputTransformation(
    private val onContentEdited: () -> Unit
) : InputTransformation {
    override fun TextFieldBuffer.transformInput() {
        if (changes.changeCount == 0) return

        if (length > MAX_CONTENT_LENGTH) {
            revertAllChanges()
            return
        }

        continueMarkdownListIfNeeded()

        if (length > MAX_CONTENT_LENGTH) {
            revertAllChanges()
            return
        }

        if (changes.changeCount > 0) {
            onContentEdited()
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
private fun TextFieldBuffer.continueMarkdownListIfNeeded() {
    if (changes.changeCount != 1) return

    val range = changes.getRange(0)
    val originalRange = changes.getOriginalRange(0)
    if (!originalRange.collapsed || range.max - range.min != 1) return

    val insertedAt = range.min
    if (insertedAt !in 0 until length || charAt(insertedAt) != '\n') return

    val cursorPos = insertedAt + 1
    if (!selection.collapsed || selection.end != cursorPos) return

    val insertion = markdownListContinuationForLine(lineBefore(insertedAt)) ?: return
    insert(cursorPos, insertion)
    selection = TextRange(cursorPos + insertion.length)
}

@OptIn(ExperimentalFoundationApi::class)
private fun TextFieldBuffer.lineBefore(offset: Int): String {
    val end = offset.coerceIn(0, length)
    var start = end
    while (start > 0 && charAt(start - 1) != '\n') {
        start--
    }

    return buildString(end - start) {
        for (index in start until end) {
            append(charAt(index))
        }
    }
}

/**
 * State-based text fields emit their current buffer as soon as observation
 * starts. When the editor attaches to an already loaded note, that first buffer
 * can still be the empty construction value. Drop only that stale empty value;
 * every real user change, including an intentional later clear, must flow
 * through to the ViewModel and persistence layer.
 */
internal fun Flow<TextFieldValue>.userTextFieldChanges(
    expectedText: () -> String
): Flow<TextFieldValue> {
    return flow {
        var isFirstSnapshot = true
        collect { value ->
            val expected = expectedText()
            val isStaleInitialSnapshot =
                isFirstSnapshot && value.text.isEmpty() && expected.isNotEmpty()
            NexNoteDebugLog.editor(
                event = "textFieldSnapshot",
                details = "first=$isFirstSnapshot staleInitial=$isStaleInitialSnapshot " +
                    "${NexNoteDebugLog.textSummary("value", value.text)} " +
                    NexNoteDebugLog.textSummary("expected", expected)
            )
            isFirstSnapshot = false
            if (!isStaleInitialSnapshot) emit(value)
        }
    }.distinctUntilChanged()
}

@Composable
private fun ContentFieldDecoration(
    isEmpty: Boolean,
    inner: @Composable () -> Unit,
    modifier: Modifier
) {
    Box(modifier, contentAlignment = Alignment.TopStart) {
        if (isEmpty) {
            Text(
                text = stringResource(R.string.editor_placeholder),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth()
            )
        }
        inner()
    }
}
