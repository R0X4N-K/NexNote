package io.github.r0x4nk.nexnote.util

import io.github.r0x4nk.nexnote.domain.model.NoteAttachment

/** Standard Markdown links remain usable after extracting an exported bundle. */
object AttachmentMarkdown {
    private val escaped = Regex("""\\([\\\[\]#*_`~|])""")
    private val labelPunctuation = Regex("""[\\\[\]#*_`~|]""")

    fun parse(line: String): NoteAttachment? {
        val link = PortableMediaLinks.standaloneLink(line.trim()) ?: return null
        if (!NoteAttachment.isAttachmentPath(link.destination)) return null
        if (link.destinationStart + link.destination.length != link.end - 1) return null
        return NoteAttachment(link.destination, escaped.replace(link.label) { it.groupValues[1] })
    }

    fun format(attachment: NoteAttachment): String {
        val label = attachment.displayName.replace(Regex("[\\p{Cc}\\p{Cf}]"), " ")
            .trim().take(200).ifBlank { "Attachment" }
        val name = labelPunctuation.replace(label) { "\\${it.value}" }
        require(NoteAttachment.isAttachmentPath(attachment.path))
        return "[$name](${attachment.path})"
    }
}
