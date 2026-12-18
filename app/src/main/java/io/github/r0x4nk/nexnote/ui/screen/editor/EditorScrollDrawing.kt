package io.github.r0x4nk.nexnote.ui.screen.editor

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.drawText
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.collectLatest

/**
 * Compose's Android text canvas expands the vertical clip to Int.MAX_VALUE.
 * During scrolls and resizes, paint a window of complete paragraphs while the original
 * field continues to own layout, hit testing, input and accessibility.
 */
internal class EditorScrollDrawing(
    private val measurer: TextMeasurer,
    private val cursorColor: Color
) {
    private var fullLayout by mutableStateOf<TextLayoutResult?>(null, referentialEqualityPolicy())
    var layout: TextLayoutResult?
        get() = fullLayout
        set(value) {
            if (value !== fullLayout) slice = null
            fullLayout = value
        }
    private var focused by mutableStateOf(false)

    private class Window(val layout: TextLayoutResult, val y: Float, val cursor: Rect?)
    private class Slice(
        val layout: TextLayoutResult,
        val firstLine: Int,
        val start: Int,
        val origin: Float,
        val top: Int,
        val bottom: Int
    )

    private var slice: Slice? = null
    private var measuredHeight by mutableIntStateOf(0)
    private var settledHeight by mutableIntStateOf(0)

    // Wait for two consecutive frames at the same height before restoring the
    // native field. Its placement updates scroll bounds and brings the caret into view.
    suspend fun observeViewport() {
        snapshotFlow { measuredHeight }.collectLatest { height ->
            withFrameNanos { }
            withFrameNanos { }
            settledHeight = height
        }
    }

    private var visibleWindow by mutableStateOf<Window?>(null)

    // Highlight changes must not invalidate the field's full text layout. The
    // matcher emits equal-length ranges in source order, including overlaps.
    fun Modifier.drawHighlights(
        scroll: ScrollState,
        ranges: List<IntRange>,
        active: IntRange?,
        fallback: IntRange?,
        searchColor: Color,
        activeColor: Color,
        fallbackColor: Color
    ): Modifier {
        if (ranges.isEmpty() && active == null && fallback == null) return this
        return drawBehind {
            val full = layout ?: return@drawBehind
            val top = scroll.value.toFloat()
            val start = full.getLineStart(full.getLineForVerticalPosition(top))
            val end = full.getLineEnd(full.getLineForVerticalPosition(top + size.height))
            clipRect {
                translate(top = -top) {
                    fun highlight(range: IntRange, color: Color) {
                        val from = maxOf(start, range.first)
                        val until = minOf(end, range.last + 1)
                        if (from < until) drawPath(full.getPathForRange(from, until), color)
                    }
                    val index = ranges.binarySearch { it.last.compareTo(start) }
                    var next = if (index < 0) -index - 1 else index
                    while (next < ranges.size && ranges[next].first < end) {
                        highlight(ranges[next++], searchColor)
                    }
                    if (active != null) highlight(active, activeColor)
                    else if (ranges.isEmpty() && fallback != null) highlight(fallback, fallbackColor)
                }
            }
        }
    }

    val fieldModifier = Modifier.onFocusChanged { focused = it.isFocused }
        .drawWithContent {
            val window = visibleWindow
            if (window == null) drawContent()
            else clipRect {
                drawText(window.layout, topLeft = Offset(0f, window.y))
                window.cursor?.let { cursor ->
                    val width = 2.dp.toPx().toInt().coerceAtLeast(1).toFloat()
                    val left = if (layoutDirection == LayoutDirection.Ltr) cursor.left else cursor.right - width
                    val x = left.coerceIn(0f, (size.width - width).coerceAtLeast(0f))
                    drawRect(cursorColor, Offset(x, cursor.top), Size(width, cursor.height))
                }
            }
        }

    fun Modifier.drawScrollWindow(field: TextFieldState, scroll: ScrollState): Modifier =
        this.layout { measurable, constraints ->
            val child = measurable.measure(constraints)
            layout(child.width, child.height) {
                // Skipping drawContent alone still updates the field's hardware layer.
                // Keep the decorator placed so it continues to handle gestures and focus.
                measuredHeight = child.height
                val window = scrollWindow(field, scroll, child.height)
                visibleWindow = window
                if (window == null) child.place(0, 0)
            }
        }

    private fun scrollWindow(field: TextFieldState, scroll: ScrollState, height: Int): Window? {
        val full = layout
        val resizing = height != settledHeight && height != scroll.viewportSize
        if (full == null || (!scroll.isScrollInProgress && !resizing) || height < 1 ||
            scroll.viewportSize <= 0 || scroll.maxValue != full.size.height - scroll.viewportSize ||
            full.size.height < height * 6 || !field.selection.collapsed ||
            field.composition != null || full.layoutInput.text.length < field.text.length
        ) {
            return null
        }
        val top = scroll.value
        val bottom = top + height.toFloat()
        val cursor = if (focused) {
            full.getCursorRect(field.selection.end).translate(0f, -top.toFloat())
        } else null

        val current = slice?.takeIf { top >= it.top && bottom <= it.bottom }
            ?: measureSlice(full, top, height)?.also { slice = it }
        if (current == null) return null
        val window = current.layout
        val y = current.origin - top
        // A substituted font can change wrapping or line metrics in the slice.
        val visibleStart = full.getLineForVerticalPosition(top.toFloat())
        val visibleEnd = full.getLineForVerticalPosition(bottom)
        for (line in visibleStart..visibleEnd) {
            val local = line - current.firstLine
            if (local !in 0 until window.lineCount ||
                full.getLineStart(line) != current.start + window.getLineStart(local) ||
                full.getLineBaseline(line) - top != window.getLineBaseline(local) + y
            ) {
                return null
            }
        }
        return Window(window, y, cursor)
    }

    // Keep an extra viewport on either side. A tag animation or a small
    // direction change can reuse the same paragraphs without copying text.
    private fun measureSlice(full: TextLayoutResult, top: Int, height: Int): Slice? {
        val from = (top - height).coerceAtLeast(0)
        val to = top + height * 2
        val text = full.layoutInput.text
        val first = full.getLineForVerticalPosition(from.toFloat())
        val last = full.getLineForVerticalPosition(to.toFloat())
        val start = text.text.lastIndexOf('\n', full.getLineStart(first) - 1) + 1
        val end = text.text.indexOf('\n', full.getLineStart(last)).let {
            if (it < 0) text.length else it
        }
        // A single paragraph may span the entire document.
        if (start == 0 && end == text.length) {
            return null
        }
        val window = measurer.measure(
            text = text.subSequence(start, end),
            style = full.layoutInput.style,
            constraints = Constraints.fixedWidth(full.size.width)
        )
        val firstLine = full.getLineForOffset(start)
        val origin = full.getLineBaseline(firstLine) - window.firstBaseline
        return Slice(window, firstLine, start, origin, from, to)
    }
}
