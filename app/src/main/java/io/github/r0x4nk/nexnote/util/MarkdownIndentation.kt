package io.github.r0x4nk.nexnote.util

internal const val MARKDOWN_INDENT_WIDTH = 2
internal val MarkdownIndent = " ".repeat(MARKDOWN_INDENT_WIDTH)

internal val Char.markdownIndentWidth: Int
    get() = when (this) {
        ' ' -> 1
        '\t' -> MARKDOWN_INDENT_WIDTH
        else -> 0
    }

/** Counts complete NexNote indentation levels without changing the source whitespace. */
internal fun String.markdownIndentLevel(): Int {
    var columns = 0
    for (character in this) {
        val width = character.markdownIndentWidth
        if (width == 0) break
        columns += width
    }
    return columns / MARKDOWN_INDENT_WIDTH
}
