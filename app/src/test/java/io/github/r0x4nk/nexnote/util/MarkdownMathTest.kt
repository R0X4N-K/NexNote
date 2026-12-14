package io.github.r0x4nk.nexnote.util

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontStyle
import io.github.r0x4nk.nexnote.ui.component.buildMarkdownBlockSourceRanges
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownMathTest {
    private fun blocks(source: String) = MarkdownParser.parseBlocks(source, MarkdownColors.Unspecified)
    private fun AnnotatedString.formulas() = getStringAnnotations(MATH_TAG, 0, length).map { it.item }

    @Test
    fun literalDollarsDoNotHideColumnSeparatorsOrEmphasis() {
        for (literal in listOf("\\$5", "`$`")) {
            val row = parseTableRow("|$literal|\$x\$|", MarkdownColors.Unspecified)
            assertEquals(2, row.size)
            assertEquals(listOf("\$x\$"), row.last().formulas())
            val text = MarkdownParser.parse("*$literal* \$x\$", MarkdownColors.Unspecified)
            assertEquals(1, text.spanStyles.count { it.item.fontStyle == FontStyle.Italic })
        }
    }

    @Test
    fun displayLimitCountsOnlyLineBreaksInsideTheExpression() {
        val expression = "x".repeat(1023) + "\n" + "y".repeat(1024)
        fun displays(body: String): List<String> {
            val block = blocks("$$\n$body\n$$").single() as MarkdownBlock.TextBlock
            return block.annotatedString.run { getStringAnnotations(DISPLAY_MATH_TAG, 0, length).map { it.item } }
        }
        assertEquals(listOf(expression), displays(expression))
        assertTrue(displays(expression + "z").isEmpty())
    }

    @Test
    fun mathIsOpaqueInsideEmphasisAndTables() {
        val formula = "\$x_1 + x_2\$"
        val text = MarkdownParser.parse("_See $formula here_", MarkdownColors.Unspecified)
        assertEquals(listOf(formula), text.formulas())
        assertEquals("See $formula here", text.text)
        val table = blocks("| Value | Set |\n|---|---|\n| $formula | $|x|$ |").single() as MarkdownBlock.TableBlock
        assertEquals(2, table.rows.single().size)
        assertEquals(listOf("$|x|$"), table.rows.single().last().formulas())
    }

    @Test
    fun codeCurrencyEscapesAndUnclosedDelimitersStayLiteral() {
        val input = "`\$x\$` \\$5 and $10 or $20, \$ spaced \$, \$open"
        val text = MarkdownParser.parse(input, MarkdownColors.Unspecified)
        assertTrue(text.formulas().isEmpty())
        assertEquals("\$x\$ $5 and $10 or $20, \$ spaced \$, \$open", text.text)
        val code = blocks("```\n$$\n\\frac{1}{2}\n$$\n```").single()
        assertTrue(code is MarkdownBlock.CodeBlock)
        assertEquals(1, blocks("$$\nopen\nnext").size)
    }

    @Test
    fun displaysPreserveLineBreaksAndSourceRanges() {
        val math = "$$\n\\begin{aligned}\na &= b \\\\\nc &= d\n\\end{aligned}\n$$"
        val input = "intro\n$math\n$$\\sum_{i=1}^n i$$\n- [ ] done"
        val blocks = blocks(input)
        val ranges = buildMarkdownBlockSourceRanges(input)
        assertEquals(4, blocks.size)
        assertEquals(blocks.size, ranges.size)
        blocks.forEachIndexed { index, block ->
            val text = (block as MarkdownBlock.TextBlock).annotatedString
            val range = ranges[index]
            if (index in 1..2) {
                assertEquals(input.substring(range.start, range.end), text.text)
                assertEquals(1, text.getStringAnnotations(DISPLAY_MATH_TAG, 0, text.length).size)
            }
        }
        assertEquals(input.indexOf("- [ ]"), ranges.last().start)
    }

    @Test
    fun largeMathNotesAreSplitForLazyRendering() {
        val input = List(2500) { "\$x_1\$" }.joinToString("\n")
        val blocks = blocks(input)
        assertTrue(blocks.size > 100)
        assertEquals(blocks.size, buildMarkdownBlockSourceRanges(input).size)
        assertEquals(input, MarkdownPlainText.fromMarkdown(input))
    }
}
