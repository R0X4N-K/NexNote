package io.github.r0x4nk.nexnote.ui.component

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownMathTextTest {
    @Test
    fun rejectsDefinitionsAndExcessiveNestingButRespectsEscapes() {
        assertTrue("\\{x_1, x_2\\}".isSafeMath())
        assertTrue("\\frac{a}{b}".isSafeMath())
        assertFalse("\\frac{a".isSafeMath())
        assertFalse("a}".isSafeMath())
        assertFalse("\\newcommand{\\a}{\\a}".isSafeMath())
        assertFalse("\\def\\a{\\a}".isSafeMath())
        assertFalse(("{".repeat(33) + "x" + "}".repeat(33)).isSafeMath())
    }
}
