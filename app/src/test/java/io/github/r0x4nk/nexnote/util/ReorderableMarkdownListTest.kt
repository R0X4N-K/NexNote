package io.github.r0x4nk.nexnote.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReorderableMarkdownListTest {
    @Test
    fun `move preserves task syntax inline formatting and whitespace slots`() {
        val body = "\r\n- [ ] **first**  \r\n \n  * [X] second\n+ [x] [third](https://example.com)\n"
        val checklist = requireNotNull(ReorderableMarkdownList.parse(body))
        val expected = "\r\n+ [x] [third](https://example.com)\r\n \n- [ ] **first**  \n  * [X] second\n"

        assertEquals(expected, checklist.move(fromIndex = 0, toIndex = 2))
        assertEquals(body, ReorderableMarkdownList.parse(expected)?.move(fromIndex = 1, toIndex = 0))
        assertEquals(
            listOf("- [ ] **first**  ", "  * [X] second", "+ [x] [third](https://example.com)"),
            checklist.items.map { body.substring(it.start, it.end) }
        )
    }

    @Test
    fun `checklist requires two tasks and rejects other content`() {
        val tasks = "- [ ] first\n- [x] second"
        listOf(
            "",
            "- [ ]",
            "# Heading\n$tasks",
            "$tasks\nPlain text",
            "$tasks\n- Ordinary bullet",
            "$tasks\n  continuation",
            "$tasks\n> - [ ] quoted",
            "$tasks\n```\n- [ ] example\n```",
            "$tasks\n| A | B |\n|---|---|",
            "$tasks\n![Photo](images/photo.jpg)",
            "$tasks\n- [ ] Add ![Photo](images/photo.jpg)",
            "$tasks\n- [ ] Read [Report](images/attachments/note_7_ab12.pdf)"
        ).forEach { body ->
            assertNull(body, ReorderableMarkdownList.parse(body))
        }
    }

    @Test
    fun `invalid indices and identical moves are no ops while duplicate slots can move`() {
        val body = "- [ ]\n- [ ]\n- [x] third"
        val checklist = requireNotNull(ReorderableMarkdownList.parse(body))

        assertNull(checklist.move(fromIndex = -1, toIndex = 1))
        assertNull(checklist.move(fromIndex = 0, toIndex = 3))
        assertNull(checklist.move(fromIndex = 0, toIndex = 0))
        assertNull(checklist.move(fromIndex = 0, toIndex = 1))
        assertEquals("- [ ]\n- [x] third\n- [ ]", checklist.move(fromIndex = 0, toIndex = 2))
    }

    @Test
    fun `bullet moves keep descendants and inline markdown with their parent`() {
        val body = "* **first**\r\n\r\n  + second\n- third"
        val list = requireNotNull(ReorderableMarkdownList.parse(body))

        assertEquals("- third\r\n\r\n* **first**\n  + second", list.move(0, 2))
    }

    @Test
    fun `flat numbered lists retain existing numbers in their slots`() {
        val body = "09.  **first**\r\n12. second\n103. third  "
        val list = requireNotNull(ReorderableMarkdownList.parse(body))

        assertEquals("09. third  \r\n12.  **first**\n103. second", list.move(2, 0))
        val numbers = list.numbersFor(listOf(1, 2, 0))
        assertEquals("103.  **first**", list.itemMarkdown(itemIndex = 0, number = numbers[2]))
    }

    @Test
    fun `nested numbered items use the numbers for their positions at each indentation`() {
        val body = "1. Parent\n  1. First child\n  2. Second child\n2. Sibling"
        val list = requireNotNull(ReorderableMarkdownList.parse(body))

        assertEquals("1. Sibling\n2. Parent\n  1. First child\n  2. Second child", list.move(3, 0))
        assertEquals("1. Parent\n  1. Second child\n  2. First child\n2. Sibling", list.move(2, 1))
    }

    @Test
    fun `a tab and two spaces give siblings the same numbering and preserve their prefixes`() {
        val body = "1. Parent\n\t4. First child\n  5. Second child\n2. Other parent\n  1. Other child"
        val list = requireNotNull(ReorderableMarkdownList.parse(body))

        assertEquals(
            "1. Parent\n  4. Second child\n\t5. First child\n2. Other parent\n  1. Other child",
            list.move(1, 2)
        )
        assertNull(list.move(1, 4))
        assertNull(list.move(1, 3))
    }

    @Test
    fun `only homogeneous lists with two items and no media can be reordered`() {
        listOf(
            "- Just one",
            "1. Just one",
            "- Bullet\n1. Number",
            "1. Number\n- [ ] Task",
            "- First\n- - -\n- Last",
            "* First\n* * *\n* Last",
            "- First\n## Heading\n- Last",
            "1. First\nA paragraph\n2. Last",
            "- First\n- Photo ![Caption](photo.jpg)",
            "1. First\n2. [Report](images/attachments/note_7_ab12.pdf)",
            "1. First\n![Photo](photo.jpg)\n2. Last"
        ).forEach { body ->
            assertNull(body, ReorderableMarkdownList.parse(body))
        }
    }
}
