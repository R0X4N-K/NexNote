package io.github.r0x4nk.nexnote.ui.screen.editor

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.dp
import io.github.r0x4nk.nexnote.ui.theme.NexNoteTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class EditorScrollRenderingTest {
    @get:Rule val rule = createComposeRule()

    @Test
    fun focusedCursorDoesNotForceFullNoteDrawingDuringScroll() {
        val field = TextFieldState("Line of text\n".repeat(9000), TextRange(20))
        val scroll = ScrollState(0)
        lateinit var scope: CoroutineScope
        lateinit var view: View
        rule.setContent {
            view = LocalView.current
            scope = rememberCoroutineScope()
            NexNoteTheme {
                ContentField(
                    field, scroll, onContentEdited = {},
                    modifier = Modifier.size(300.dp, 400.dp).testTag("content"),
                    trailingSpacerLines = 5
                )
            }
        }
        val node = rule.onNodeWithTag("content")
        node.performTouchInput { click() }
        node.assertIsFocused()
        val job = rule.runOnIdle {
            scope.launch {
                scroll.scroll {
                    scrollBy(15f)
                    awaitCancellation()
                }
            }
        }
        rule.runOnIdle {
            val canvas = CountingCanvas(Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888))
            view.draw(canvas)
            job.cancel()
            assertTrue("Characters drawn: ${canvas.characters}", canvas.characters in 1..10000)
        }
        node.assertIsFocused()
        node.performTextInput("X")
        rule.runOnIdle { assertTrue(field.text.contains("X")) }
    }

    @Test
    fun closingKeyboardRemovesCaretWithoutMovingInsertionPoint() {
        val visible = mutableStateOf(false)
        lateinit var state: EditorScreenState
        rule.setContent {
            state = rememberEditorScreenState(EditorMode.ExistingNote(1L))
            EditorKeyboardTagBarEffect(visible.value, state)
            NexNoteTheme {
                ContentField(
                    state.contentTextFieldState, state.contentScrollState, onContentEdited = {},
                    modifier = Modifier.size(300.dp, 400.dp).testTag("content")
                        .editorContentFocus(state)
                )
            }
        }
        val node = rule.onNodeWithTag("content")
        node.performTouchInput { click() }
        node.performTextInput("text")
        rule.runOnIdle { visible.value = true }
        node.assertIsFocused()
        rule.runOnIdle { visible.value = false }
        node.assertIsNotFocused()
        rule.runOnIdle { assertEquals(TextRange(4), state.contentTextFieldState.selection) }
    }

    @Test
    fun toolbarMenuAndActiveSelectionPreserveFocusWhenImeHides() {
        val visible = mutableStateOf(false)
        lateinit var state: EditorScreenState
        rule.setContent {
            state = rememberEditorScreenState(EditorMode.ExistingNote(1L))
            EditorKeyboardTagBarEffect(visible.value, state)
            NexNoteTheme {
                ContentField(
                    state.contentTextFieldState, state.contentScrollState, onContentEdited = {},
                    modifier = Modifier.size(300.dp, 400.dp).testTag("content").editorContentFocus(state)
                )
            }
        }
        val node = rule.onNodeWithTag("content")
        node.performTouchInput { click() }
        node.performTextInput("text")
        rule.runOnIdle {
            visible.value = true
            state.showHeadingMenu = true
        }
        rule.runOnIdle { visible.value = false }
        node.assertIsFocused()
        rule.runOnIdle {
            visible.value = true
            state.showHeadingMenu = false
            state.contentTextFieldState.edit { selection = TextRange(1, 3) }
        }
        rule.runOnIdle { visible.value = false }
        node.assertIsFocused()
        rule.runOnIdle { assertEquals(TextRange(1, 3), state.contentTextFieldState.selection) }
    }

    @Test
    fun manyMatchesChangeVisibleHighlightsWithoutReplacingTextLayout() {
        val source = "word ".repeat(20000)
        val field = TextFieldState(source, TextRange.Zero)
        val scroll = ScrollState(0)
        val ranges = mutableStateOf(emptyList<IntRange>())
        lateinit var layout: TextLayoutResult
        rule.setContent {
            NexNoteTheme {
                ContentField(
                    field, scroll, onContentEdited = { error("Unexpected edit") },
                    modifier = Modifier.size(300.dp, 400.dp).testTag("content"),
                    trailingSpacerLines = 5,
                    searchRanges = ranges.value,
                    activeSearchRange = ranges.value.firstOrNull(),
                    onLayoutResult = { layout = it }
                )
            }
        }
        val node = rule.onNodeWithTag("content")
        val before = node.captureToImage().asAndroidBitmap()
        val original = rule.runOnIdle {
            ranges.value = List(20000) { (it * 5)..(it * 5 + 3) }
            layout
        }
        val highlighted = node.captureToImage().asAndroidBitmap()
        assertTrue(!before.sameAs(highlighted))
        rule.runOnIdle {
            assertSame(original, layout)
            assertEquals(source, field.text.toString())
            ranges.value = emptyList()
        }
        assertTrue(before.sameAs(node.captureToImage().asAndroidBitmap()))
    }

    @Test
    fun scrollingLongNoteDrawsOnlyNearbyTextAndMatchesStationaryField() {
        val source = List(1788) { "Row $it " + "algebra ".repeat(14) }.joinToString("\n")
        val field = TextFieldState(source)
        val scroll = ScrollState(0)
        lateinit var view: View
        lateinit var scope: CoroutineScope
        rule.setContent {
            view = LocalView.current
            scope = rememberCoroutineScope()
            NexNoteTheme {
                ContentField(
                    field, scroll, onContentEdited = { error("Unexpected edit") },
                    modifier = Modifier.size(300.dp, 400.dp).testTag("content"),
                    trailingSpacerLines = 5,
                    searchRanges = listOf(0..5, source.lastIndex - 10..source.lastIndex)
                )
            }
        }
        for (fraction in listOf(0f, 0.5f, 1f, 0.25f)) {
            val selecting = fraction == 0.25f
            val job = rule.runOnIdle {
                if (selecting) field.edit { selection = TextRange(0, length / 2) }
                scope.launch {
                    scroll.scroll {
                        scrollBy(scroll.maxValue * fraction - scroll.value)
                        awaitCancellation()
                    }
                }
            }
            val node = rule.onNodeWithTag("content")
            val hardware = node.captureToImage().asAndroidBitmap()
            val moving = rule.runOnIdle {
                assertTrue(scroll.isScrollInProgress)
                val image = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
                val canvas = CountingCanvas(image)
                view.draw(canvas)
                if (!selecting) {
                    assertTrue("At $fraction characters drawn: ${canvas.characters}", canvas.characters in 1..10000)
                }
                job.cancel()
                image
            }
            assertTrue("Hardware mismatch at $fraction", hardware.sameAs(node.captureToImage().asAndroidBitmap()))
            rule.runOnIdle {
                val still = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
                view.draw(Canvas(still))
                assertTrue("Mismatch at $fraction", moving.sameAs(still))
                assertEquals(source, field.text.toString())
            }
        }
    }

    @Test
    fun swipeThenTapEditsTheVisibleLineAndKeepsFocus() {
        val source = List(1800) { "Line $it" }.joinToString("\n")
        val field = TextFieldState(source, TextRange.Zero)
        val scroll = ScrollState(0)
        rule.setContent {
            NexNoteTheme {
                ContentField(
                    field, scroll, onContentEdited = {},
                    modifier = Modifier.size(300.dp, 400.dp).testTag("content")
                )
            }
        }
        val node = rule.onNodeWithTag("content")
        node.performTouchInput { click() }
        node.assertIsFocused()
        node.performTouchInput { swipeUp() }
        rule.waitForIdle()
        node.assertIsFocused()
        node.performTouchInput { click() }
        val offset = rule.runOnIdle {
            assertTrue(scroll.value > 0)
            field.selection.start.also { assertTrue(it > source.indexOf("Line 10")) }
        }
        node.performTextInput("X")
        rule.runOnIdle {
            assertEquals(source.take(offset) + "X" + source.drop(offset), field.text.toString())
        }
    }

    private class CountingCanvas(bitmap: Bitmap) : Canvas(bitmap) {
        var characters = 0

        override fun drawTextRun(
            text: CharSequence, start: Int, end: Int, contextStart: Int, contextEnd: Int,
            x: Float, y: Float, isRtl: Boolean, paint: Paint
        ) {
            characters += end - start
            super.drawTextRun(text, start, end, contextStart, contextEnd, x, y, isRtl, paint)
        }

        override fun drawText(text: CharArray, index: Int, count: Int, x: Float, y: Float, paint: Paint) {
            characters += count
            super.drawText(text, index, count, x, y, paint)
        }

        override fun drawText(text: CharSequence, start: Int, end: Int, x: Float, y: Float, paint: Paint) {
            characters += end - start
            super.drawText(text, start, end, x, y, paint)
        }

        override fun drawText(text: String, start: Int, end: Int, x: Float, y: Float, paint: Paint) {
            characters += end - start
            super.drawText(text, start, end, x, y, paint)
        }

        override fun drawTextRun(
            text: CharArray, index: Int, count: Int, contextIndex: Int, contextCount: Int,
            x: Float, y: Float, isRtl: Boolean, paint: Paint
        ) {
            characters += count
            super.drawTextRun(text, index, count, contextIndex, contextCount, x, y, isRtl, paint)
        }
    }
}
