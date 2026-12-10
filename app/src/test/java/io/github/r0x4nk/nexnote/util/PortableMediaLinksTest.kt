package io.github.r0x4nk.nexnote.util

import org.junit.Assert.assertEquals
import org.junit.Test

class PortableMediaLinksTest {
    @Test fun `very long labels preserve text and rewrite only the destination`() {
        val label = "a".repeat(200_000)
        val reference = "[$label](attachments/1_test.pdf)"
        assertEquals(
            "[$label](images/attachments/note_1_abcd.pdf)",
            PortableMediaLinks.rewrite(reference, mapOf("attachments/1_test.pdf" to "images/attachments/note_1_abcd.pdf"))
        )
    }

    @Test fun `quoted titles escaped labels and code preserve the original source`() {
        val link = "[report\\]](old.pdf \"Title\")"
        val image = "![photo](old.jpg)"
        val code = "`$link`\r\n\r\n~~~markdown\r\n$image\r\n~~~\r\n"
        val text = "$code$link\r\n$image"
        assertEquals(setOf("old.jpg"), PortableMediaLinks.images(text))
        assertEquals(setOf("old.pdf", "old.jpg"), PortableMediaLinks.destinations(text))
        assertEquals(
            code + link.replace("old.pdf", "new.pdf") + "\r\n" + image.replace("old.jpg", "new.jpg"),
            PortableMediaLinks.rewrite(text, mapOf("old.pdf" to "new.pdf", "old.jpg" to "new.jpg"))
        )
    }
}
