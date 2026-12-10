package io.github.r0x4nk.nexnote.util

internal object MarkdownPatterns {
    val STANDALONE_IMAGE_LINE = Regex("""^\s*!\[([^\]]*?)]\((\S+?)(?:\s+"[^"]*")?\)\s*$""")
    val HORIZONTAL_RULE = Regex("""^\s*([-*_])\s*(?:\1\s*){2,}$""")
    val CODE_FENCE_OPEN = Regex("""^(\s*)(```+|~~~+)(.*)$""")
    val CODE_FENCE_CLOSE = Regex("""^(\s*)(```+|~~~+)\s*$""")
    val TABLE_LINE = Regex("""^\s*\|.+\|\s*$""")
    val TABLE_SEPARATOR_LINE = Regex("""^\s*\|(\s*:?-+:?\s*\|)+\s*$""")
    val CHECKBOX_UNCHECKED = Regex("""^(\s*)[*\-+]\s+\[ ]\s*""")
    val CHECKBOX_CHECKED = Regex("""^(\s*)[*\-+]\s+\[[xX]]\s*""")
    val BULLET_LINE = Regex("""^(\s*)([*\-+])\s+""")
    val ORDERED_LIST = Regex("""^(\s*)(\d+)\.\s+""")

    // Keep sentence punctuation outside the link and reject matches inside a longer address.
    val EMAIL_ADDRESS = Regex(
        """(?<![\p{L}\p{M}\p{N}._%+@/\\-])""" +
            """(?=[a-z0-9._%+-]{1,64}@)[a-z0-9_%+-]+(?:\.[a-z0-9_%+-]+)*@""" +
            """(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.){1,126}[a-z]{2,63}""" +
            """(?![\p{L}\p{M}\p{N}_%+@/-]|\.+[\p{L}\p{M}\p{N}_%+@/-])""",
        RegexOption.IGNORE_CASE
    )
}
