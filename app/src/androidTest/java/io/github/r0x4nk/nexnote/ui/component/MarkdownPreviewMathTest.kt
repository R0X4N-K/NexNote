package io.github.r0x4nk.nexnote.ui.component

import android.graphics.Bitmap
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.r0x4nk.nexnote.ui.theme.NexNoteTheme
import io.github.r0x4nk.nexnote.util.MarkdownBlock
import io.github.r0x4nk.nexnote.util.MarkdownColors
import io.github.r0x4nk.nexnote.util.MarkdownParser
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MarkdownPreviewMathTest {
    @get:Rule val composeRule = createComposeRule()

    @Test
    fun previewLaysOutInlineMathAndDisplaysButKeepsInvalidInput() {
        val fraction = "\\frac{a_1}{b^2}"
        val markdown = "Set $\\mathbb{R}$ and \$x_1\$\n$$\n$fraction\n$$\n" +
            "> Root $\\sqrt{x}$\n| Sum |\n|---|\n| $\\sum_{i=1}^n i$ |\n$$\\frac{a$$"
        composeRule.setContent {
            NexNoteTheme {
                MarkdownPreview(markdown, rememberLazyListState())
            }
        }
        composeRule.waitUntil(10_000) {
            composeRule.onAllNodesWithContentDescription(fraction).fetchSemanticsNodes().isNotEmpty()
        }
        assertPlaceholders("Set", 2)
        assertPlaceholders("Root", 1)
        assertPlaceholders("sum_", 1)
        composeRule.onNodeWithText("$$\\frac{a$$").assertIsDisplayed()
    }

    @Test
    fun largeNoteRendersAfterScrollingAndChangingTheme() {
        val mode = mutableStateOf(0)
        val equation = "\\begin{aligned} f(x)&=x^2+1 \\\\ f(2)&=5 \\end{aligned}"
        val markdown = buildString {
            appendLine("# Algebra")
            appendLine("For \$x \\in \\mathbb{R}\$, take \$f(x) = x^2 + 1\$.")
            appendLine("$$")
            appendLine(equation)
            appendLine("$$")
            appendLine("$$\\sum_{i=1}^{n} i = \\frac{n(n+1)}{2}$$")
            repeat(1250) { appendLine("Row $it: \$a_{$it}\$ and \$b_{$it}\$") }
        }
        composeRule.setContent {
            NexNoteTheme(darkTheme = mode.value > 0, trueDark = mode.value == 2) {
                Surface(Modifier.fillMaxSize()) {
                    MarkdownPreview(markdown, rememberLazyListState(), Modifier.padding(16.dp))
                }
            }
        }
        val list = composeRule.onNode(hasScrollToIndexAction())
        for (theme in 0..2) {
            composeRule.runOnIdle { mode.value = theme }
            composeRule.waitUntil(10_000) {
                composeRule.onAllNodesWithContentDescription(equation).fetchSemanticsNodes().isNotEmpty()
            }
            assertPlaceholders("For ", 2)
            InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")?.let { dir ->
                File(dir, "math-$theme.png").outputStream().use {
                    composeRule.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)
                }
            }
            val blocks = MarkdownParser.parseBlocks(markdown, MarkdownColors.Unspecified)
            val target = blocks.indexOfFirst {
                it is MarkdownBlock.TextBlock && "Row 702:" in it.annotatedString.text
            }
            list.performScrollToIndex(target)
            assertPlaceholders("Row 702:", 1, atLeast = true)
            list.performScrollToIndex(0)
        }
    }

    @Test
    fun wideInlineAndDisplayEquationsCanScrollIndependently() {
        val formula = "a+b+".repeat(18) + "c"
        composeRule.setContent {
            NexNoteTheme {
                MarkdownPreview(
                    "Inline \$$formula\$\n$$" + formula + "$$",
                    rememberLazyListState(),
                    Modifier.width(180.dp)
                )
            }
        }
        assertPlaceholders("Inline", 1)
        val horizontal = SemanticsProperties.HorizontalScrollAxisRange
        val equations = composeRule.onAllNodes(SemanticsMatcher.keyIsDefined(horizontal), useUnmergedTree = true)
        composeRule.waitUntil(5_000) {
            val axes = equations.fetchSemanticsNodes().map { it.config[horizontal] }
            axes.size == 2 && axes.all { it.maxValue() > 0f }
        }
        equations[0].performSemanticsAction(SemanticsActions.ScrollBy) { it(60f, 0f) }
        composeRule.waitUntil(5_000) {
            val axes = equations.fetchSemanticsNodes().map { it.config[horizontal] }
            axes[0].value() > 0f && axes[1].value() == 0f
        }
    }

    private fun assertPlaceholders(label: String, count: Int, atLeast: Boolean = false) {
        composeRule.waitUntil(5_000) {
            val layouts = mutableListOf<TextLayoutResult>()
            composeRule.onNodeWithText(label, substring = true)
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            val rendered = layouts.single().placeholderRects.count { it != null && !it.isEmpty }
            if (atLeast) rendered >= count else rendered == count
        }
    }
}
