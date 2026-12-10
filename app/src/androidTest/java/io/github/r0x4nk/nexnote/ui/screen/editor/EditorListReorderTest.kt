package io.github.r0x4nk.nexnote.ui.screen.editor

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.navigation.compose.rememberNavController
import io.github.r0x4nk.nexnote.R
import io.github.r0x4nk.nexnote.ui.component.LIST_DROP_INDICATOR_TAG
import io.github.r0x4nk.nexnote.ui.component.MarkdownListPreview
import io.github.r0x4nk.nexnote.ui.theme.NexNoteTheme
import io.github.r0x4nk.nexnote.util.ReorderableMarkdownList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import kotlin.math.abs

class EditorListReorderTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun singleLineChecklistItemsUseCompactRows() {
        openEditor()
        editThenPreview("- [ ] First\n- [x] Second")

        val first = handle("First").getUnclippedBoundsInRoot()
        val second = handle("Second").getUnclippedBoundsInRoot()
        assertTrue(second.top - first.top <= 36.dp)
    }

    @Test
    fun handlesDisappearWithTextOrOneTaskAndReturnWithChecklist() {
        openEditor()
        editThenPreview("- [ ] First")
        handle("First").assertDoesNotExist()

        editThenPreview("- [ ] First\n\t- [ ] Child")
        handle("First").assertDoesNotExist()
        handle("Child").assertDoesNotExist()
        rule.onNodeWithText("    ☐ Child").assertIsDisplayed()

        editThenPreview("- [ ] First\n- [x] Second")
        handle("First").assertIsDisplayed()
        handle("Second").assertIsDisplayed()

        editThenPreview("- [ ] First\nA paragraph\n- [x] Second")
        handle("First").assertDoesNotExist()
        handle("Second").assertDoesNotExist()

        editThenPreview("- [ ] First\n- [x] Second")
        handle("First").assertIsDisplayed()
        handle("Second").assertIsDisplayed()
    }

    @Test
    fun dragMovesBothWaysAndUpdatesTheMarkdownEditor() {
        openEditor()
        editThenPreview("- [ ] First\n- [x] Second\n- [ ] Third")

        dragPast("First", "Third")
        assertBefore("Third", "First")
        selectMode(R.string.editor_mode_editing)
        rule.onNodeWithText("- [x] Second\n- [ ] Third\n- [ ] First").assertIsDisplayed()

        selectMode(R.string.editor_mode_preview)
        dragPast("First", "Second")
        assertBefore("First", "Second")
        selectMode(R.string.editor_mode_editing)
        rule.onNodeWithText("- [ ] First\n- [x] Second\n- [ ] Third").assertIsDisplayed()
    }

    @Test
    fun cancelledDragRestoresOrderAndAccessibilityActionMovesAnItem() {
        openEditor()
        editThenPreview("- [ ] First\n- [x] Second\n- [ ] Third")

        dragPast("First", "Third", cancelled = true)
        assertBefore("First", "Second")
        assertBefore("Second", "Third")

        val actions = handle("First").fetchSemanticsNode().config[SemanticsActions.CustomActions]
        rule.runOnIdle {
            assertEquals(listOf(rule.activity.getString(R.string.list_item_move_down)), actions.map { it.label })
            assertTrue(actions.single().action())
        }
        assertBefore("Second", "First")

        rule.onNodeWithContentDescription("First").performClick()
        rule.onNodeWithText("☑ First").assertIsDisplayed()
        selectMode(R.string.editor_mode_editing)
        rule.onNodeWithText("- [x] Second\n- [x] First\n- [ ] Third").assertIsDisplayed()
    }

    @Test
    fun longPressOnChecklistTextDragsButOnlyAShortTapChecksTheItem() {
        openEditor()
        editThenPreview("- [ ] First\n- [x] Second\n- [ ] Third")

        rule.onNodeWithText("☐ First").performTouchInput { longClick() }
        rule.onNodeWithText("☐ First").assertIsDisplayed()

        dragPast("First", "Third", text = "☐ First")
        assertBefore("Third", "First")
        rule.onNodeWithText("☐ First").performTouchInput { click() }
        rule.onNodeWithText("☑ First").assertIsDisplayed()
        selectMode(R.string.editor_mode_editing)
        rule.onNodeWithText("- [x] Second\n- [ ] Third\n- [x] First").assertIsDisplayed()
    }

    @Test
    fun bulletListSupportsDragByTextAndHidesHandlesForMixedContent() {
        openEditor()
        editThenPreview("- First\n+ Second\n* Third")

        dragPast("First", "Third", text = "• First")
        assertBefore("Third", "First")
        selectMode(R.string.editor_mode_editing)
        rule.onNodeWithText("+ Second\n* Third\n- First").assertIsDisplayed()

        editThenPreview("- First\n1. Numbered\n- Third")
        handle("First").assertDoesNotExist()
        handle("Numbered").assertDoesNotExist()

        editThenPreview("- First\n- Second\n![Photo](photo.jpg)")
        handle("First").assertDoesNotExist()
        handle("Second").assertDoesNotExist()
    }

    @Test
    fun numberedListSupportsHandleDragAndRendersTheNewNumbering() {
        openEditor()
        editThenPreview("1. First\n2. Second\n3. Third")

        dragPast("Third", "First")
        rule.onNodeWithText("1. Third").assertIsDisplayed()
        rule.onNodeWithText("2. First").assertIsDisplayed()
        rule.onNodeWithText("3. Second").assertIsDisplayed()
        selectMode(R.string.editor_mode_editing)
        rule.onNodeWithText("1. Third\n2. First\n3. Second").assertIsDisplayed()
    }

    @Test
    fun nestedNumberedItemsUpdateTheirNumbersInPreviewAndMarkdown() {
        openEditor()
        editThenPreview("1. Parent\n\t1. First child\n  2. Second child\n2. Sibling")
        rule.onNodeWithText("    1. First child").assertIsDisplayed()

        dragPast("Second child", "First child")
        rule.onNodeWithText("    1. Second child").assertIsDisplayed()
        rule.onNodeWithText("    2. First child").assertIsDisplayed()

        selectMode(R.string.editor_mode_editing)
        rule.onNodeWithText("1. Parent\n  1. Second child\n\t2. First child\n2. Sibling").assertIsDisplayed()
    }

    @Test
    fun draggingAParentCarriesItsChildrenAndLeavesEachSublistNumberingIntact() {
        openEditor()
        editThenPreview("1. First parent\n\t4. First child\n2. Second parent\n  7. Second child")
        handle("First child").assertDoesNotExist()
        handle("Second child").assertDoesNotExist()

        dragPast("First parent", "Second parent", toText = "    7. Second child")
        assertBefore("Second parent", "First parent")
        selectMode(R.string.editor_mode_editing)
        rule.onNodeWithText("1. Second parent\n  7. Second child\n2. First parent\n\t4. First child")
            .assertIsDisplayed()
    }

    @Test
    fun draggingAChildPastAnotherParentKeepsItsOwnSiblingGroup() {
        openEditor()
        val original = "- A\n\t- First child\n  - Second child\n- B\n\t- Third child\n  - Fourth child"
        editThenPreview(original)
        val actions = handle("Second child").fetchSemanticsNode().config[SemanticsActions.CustomActions]
        assertEquals(listOf(rule.activity.getString(R.string.list_item_move_up)), actions.map { it.label })

        dragPast("Second child", "Third child")

        selectMode(R.string.editor_mode_editing)
        rule.onNodeWithText(original).assertIsDisplayed()
    }

    @Test
    fun tappingAnInlineLinkStillOpensItInAReorderableList() {
        val opened = mutableListOf<String>()
        openEditor { opened += it }
        editThenPreview("- [Example](https://example.com)\n- Second")

        val link = rule.onNodeWithText("• Example")
        link.performTouchInput { longClick() }
        rule.runOnIdle { assertTrue(opened.isEmpty()) }

        link.performTouchInput { click() }
        rule.runOnIdle { assertEquals(listOf("https://example.com"), opened) }
    }

    @Test
    fun edgeScrollRequiresDraggingAndMovesBeyondInitiallyVisibleItems() {
        val original = (1..25).joinToString("\n") { "- [ ] Item $it" }
        val (body, listState) = openScrollableList(original)

        val viewport = rule.onNodeWithTag("checklist")
        val bounds = viewport.fetchSemanticsNode().boundsInRoot
        val grip = handle("Item 1").fetchSemanticsNode().boundsInRoot
        val start = grip.center - bounds.topLeft
        rule.mainClock.autoAdvance = false
        try {
            rule.onNodeWithText("☐ Item 7").performTouchInput {
                down(center)
                advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
                moveTo(center)
            }
            rule.mainClock.advanceTimeBy(600)
            rule.runOnUiThread {
                assertEquals(0, listState.firstVisibleItemIndex)
                assertEquals(original, body.value)
            }
            viewport.performTouchInput { up() }

            viewport.performTouchInput {
                down(start)
                moveTo(Offset(start.x, bottom - grip.height / 3))
            }
            rule.mainClock.advanceTimeBy(900)
            rule.runOnUiThread {
                assertTrue(listState.firstVisibleItemIndex > 0)
                assertEquals(original, body.value)
            }
            viewport.performTouchInput { up() }
        } finally {
            rule.mainClock.autoAdvance = true
        }
        rule.runOnIdle {
            assertTrue(body.value.lines().indexOf("- [ ] Item 1") > 4)
        }
    }

    @Test
    fun tallItemOnlyScrollsWhenTheFingerReachesAnEdge() {
        val longText = "long item ".repeat(120).trimEnd()
        val original = "- $longText\n- Last"
        val (body, listState) = openScrollableList(original)
        val viewport = rule.onNodeWithTag("checklist")
        rule.runOnIdle {
            val layout = listState.layoutInfo
            assertTrue(layout.visibleItemsInfo.first().size > 2 * layout.viewportSize.height)
        }

        rule.mainClock.autoAdvance = false
        try {
            viewport.performTouchInput {
                val point = Offset(center.x / 2f, center.y)
                down(point)
                advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
                moveTo(point)
                moveTo(point.copy(y = point.y + 12.dp.toPx()))
            }
            rule.mainClock.advanceTimeBy(600)
            rule.runOnUiThread { assertEquals(0, listState.firstVisibleItemScrollOffset) }

            viewport.performTouchInput { moveTo(Offset(center.x / 2f, bottom + 4.dp.toPx())) }
            rule.mainClock.advanceTimeBy(5000)
            rule.runOnUiThread {
                assertTrue("The edge scroll should reach the next row", listState.layoutInfo.visibleItemsInfo.any {
                    it.index == 1
                })
            }
            viewport.performTouchInput { up() }
        } finally {
            rule.mainClock.autoAdvance = true
        }
        rule.runOnIdle { assertEquals("- Last\n- $longText", body.value) }
    }

    @Test
    fun dragScrollsPastAnOffscreenBranchAndMovesItAsOne() {
        val children = (1..15).joinToString("\n") { "\t$it. Child $it" }
        val original = "1. Parent\n$children\n2. Sibling\n  1. Other child"
        val (body, listState) = openScrollableList(original)
        val viewport = rule.onNodeWithTag("checklist")
        val bounds = viewport.fetchSemanticsNode().boundsInRoot
        val grip = handle("Parent").fetchSemanticsNode().boundsInRoot
        val start = grip.center - bounds.topLeft

        rule.mainClock.autoAdvance = false
        try {
            viewport.performTouchInput {
                down(start)
                moveTo(Offset(start.x, bottom + grip.height / 2))
            }
            rule.mainClock.advanceTimeBy(1900)
            rule.runOnUiThread {
                assertTrue(listState.firstVisibleItemIndex > 0)
                assertEquals(original, body.value)
            }
            viewport.performTouchInput { up() }
        } finally {
            rule.mainClock.autoAdvance = true
        }
        rule.runOnIdle {
            assertEquals("1. Sibling\n  1. Other child\n2. Parent\n$children", body.value)
        }
    }

    @Test
    fun indicatorShowsTheInsertionPointOutsideSiblingBranchesUntilDropOrCancel() {
        val original = "- First\n  - First child\n- Second\n  - Second child\n- Last"
        val reordered = "- Second\n  - Second child\n- First\n  - First child\n- Last"
        val (body, listState) = openScrollableList(original)
        val viewport = rule.onNodeWithTag("checklist")
        val viewportTop = viewport.fetchSemanticsNode().boundsInRoot.top
        val indicator = rule.onNodeWithTag(LIST_DROP_INDICATOR_TAG)

        fun rowY(index: Int): Float = rule.runOnIdle {
            viewportTop + listState.layoutInfo.visibleItemsInfo.single { it.index == index }.offset
        }

        fun dragFromHandleTo(label: String, y: Float) {
            val origin = handle(label).fetchSemanticsNode().boundsInRoot
            handle(label).performTouchInput {
                down(center)
                moveTo(center.copy(y = center.y + y - origin.center.y))
            }
            rule.mainClock.advanceTimeBy(250)
        }

        rule.mainClock.autoAdvance = false
        try {
            dragFromHandleTo("First", rowY(3) - 2f)
            indicator.assertDoesNotExist()
            viewport.performTouchInput { cancel() }
            rule.mainClock.advanceTimeBy(600)

            dragFromHandleTo("First", rowY(4) - 2f)
            indicator.assertIsDisplayed()
            assertTrue(abs(indicator.fetchSemanticsNode().boundsInRoot.center.y - rowY(2)) <= 2f)
            rule.runOnIdle { assertEquals(original, body.value) }
            viewport.performTouchInput { cancel() }
            rule.mainClock.advanceTimeBy(600)
            indicator.assertDoesNotExist()
            rule.runOnIdle { assertEquals(original, body.value) }

            dragFromHandleTo("Second", rowY(0) + 4f)
            indicator.assertIsDisplayed()
            assertTrue(abs(indicator.fetchSemanticsNode().boundsInRoot.top - rowY(0)) <= 2f)
            viewport.performTouchInput { up() }
        } finally {
            rule.mainClock.autoAdvance = true
        }
        indicator.assertDoesNotExist()
        rule.runOnIdle { assertEquals(reordered, body.value) }
    }

    private fun openScrollableList(original: String): Pair<MutableState<String>, LazyListState> {
        val body = mutableStateOf(original)
        lateinit var listState: LazyListState
        rule.setContent {
            NexNoteTheme {
                val markdown = body.value
                val reorderableList = remember(markdown) { requireNotNull(ReorderableMarkdownList.parse(markdown)) }
                listState = rememberLazyListState()
                MarkdownListPreview(
                    markdown = markdown,
                    reorderableList = reorderableList,
                    listState = listState,
                    modifier = Modifier.size(240.dp).testTag("checklist"),
                    bottomPadding = 0.dp,
                    highlightRanges = emptyList(),
                    activeHighlightRange = null,
                    onNoteLinkClick = {},
                    onTaskClick = {},
                    onMove = { _, from, to ->
                        body.value = requireNotNull(reorderableList.move(from, to))
                        true
                    }
                )
            }
        }
        rule.waitForIdle()
        return body to listState
    }

    private fun openEditor(onUri: ((String) -> Unit)? = null) {
        val mode = EditorMode.NewNote()
        rule.setContent {
            NexNoteTheme {
                val uriHandler = onUri?.let {
                    object : UriHandler {
                        override fun openUri(uri: String) = it(uri)
                    }
                } ?: LocalUriHandler.current
                CompositionLocalProvider(LocalUriHandler provides uriHandler) {
                    EditorScreen(mode = mode, navController = rememberNavController())
                }
            }
        }
    }

    private fun editThenPreview(body: String) {
        selectMode(R.string.editor_mode_editing)
        rule.onNodeWithTag(EDITOR_CONTENT_FIELD_TAG).performTextReplacement(body)
        selectMode(R.string.editor_mode_preview)
    }

    private fun selectMode(modeLabel: Int) {
        rule.onNodeWithContentDescription(rule.activity.getString(modeLabel)).performClick()
    }

    private fun handle(label: String): SemanticsNodeInteraction =
        rule.onNodeWithContentDescription(rule.activity.getString(R.string.list_item_reorder, label))

    private fun assertBefore(first: String, second: String) {
        val firstY = handle(first).fetchSemanticsNode().boundsInRoot.center.y
        val secondY = handle(second).fetchSemanticsNode().boundsInRoot.center.y
        assertTrue("Expected $first above $second", firstY < secondY)
    }

    private fun dragPast(
        from: String,
        to: String,
        cancelled: Boolean = false,
        text: String? = null,
        toText: String? = null
    ) {
        val fromNode = if (text == null) handle(from) else rule.onNodeWithText(text)
        val origin = fromNode.fetchSemanticsNode().boundsInRoot
        val destination = (toText?.let { rule.onNodeWithText(it) } ?: handle(to)).fetchSemanticsNode().boundsInRoot
        val distance = destination.center.y - origin.center.y
        val pastCenter = maxOf(origin.height, destination.height) * if (distance > 0) 0.45f else -0.45f
        fromNode.performTouchInput {
            down(center)
            if (text != null) {
                advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
                moveTo(center)
            }
            moveTo(center + Offset(x = 0f, y = distance + pastCenter))
            if (cancelled) cancel() else up()
        }
    }
}
