package io.github.r0x4nk.nexnote.ui.screen.editor

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.drawText
import androidx.compose.ui.unit.Constraints

/**
 * Compose's Android text canvas expands the vertical clip to Int.MAX_VALUE.
 * During a scroll, paint a window of complete paragraphs while the original
 * field continues to own layout, hit testing, input and accessibility.
 */
internal class EditorScrollDrawing(private val measurer: TextMeasurer) {
    var layout by mutableStateOf<TextLayoutResult?>(null, referentialEqualityPolicy())
    private var focused by mutableStateOf(false)

    private class Window(val layout: TextLayoutResult, val y: Float)
    private var visibleWindow by mutableStateOf<Window?>(null)

    val fieldModifier = Modifier.onFocusChanged { focused = it.isFocused }
        .drawWithContent {
            val window = visibleWindow
            if (window == null) drawContent()
            else clipRect { drawText(window.layout, topLeft = Offset(0f, window.y)) }
        }

    fun Modifier.drawScrollWindow(field: TextFieldState, scroll: ScrollState): Modifier =
        this.layout { measurable, constraints ->
            val child = measurable.measure(constraints)
            layout(child.width, child.height) {
                // Skipping drawContent alone still updates the field's hardware layer.
                // Keep the decorator placed so it continues to handle gestures and focus.
                val window = scrollWindow(field, scroll, child.height)
                visibleWindow = window
                if (window == null) child.place(0, 0)
            }
        }

    private fun scrollWindow(field: TextFieldState, scroll: ScrollState, height: Int): Window? {
        val full = layout
        if (full == null || !scroll.isScrollInProgress || height < 1 ||
            scroll.viewportSize != height || scroll.maxValue != full.size.height - height ||
            full.size.height < height * 6 || !field.selection.collapsed ||
            field.composition != null || full.layoutInput.text.length < field.text.length
        ) {
            return null
        }
        val top = scroll.value
        val bottom = top + height.toFloat()
        if (focused) {
            val cursor = full.getCursorRect(field.selection.end)
            if (cursor.bottom >= top && cursor.top <= bottom) {
                return null
            }
        }

        // Keep the measured slice stable until we cross a viewport boundary.
        val page = top / height * height
        val text = full.layoutInput.text
        val first = full.getLineForVerticalPosition((page - height.toFloat()).coerceAtLeast(0f))
        val last = full.getLineForVerticalPosition(page + 3f * height)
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
        val y = full.getLineBaseline(firstLine) - window.firstBaseline - top
        // A substituted font can change wrapping or line metrics in the slice.
        val visibleStart = full.getLineForVerticalPosition(top.toFloat())
        val visibleEnd = full.getLineForVerticalPosition(bottom)
        for (line in visibleStart..visibleEnd) {
            val local = line - firstLine
            if (local !in 0 until window.lineCount ||
                full.getLineStart(line) != start + window.getLineStart(local) ||
                full.getLineBaseline(line) - top != window.getLineBaseline(local) + y
            ) {
                return null
            }
        }
        return Window(window, y)
    }
}
