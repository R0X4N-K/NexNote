package io.github.r0x4nk.nexnote.util

import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.buildAnnotatedString

internal const val MATH_TAG = "NEXNOTE_MATH"
internal const val DISPLAY_MATH_TAG = "NEXNOTE_DISPLAY_MATH"
private const val MAX_FORMULA_LENGTH = 2048

/** Keep the source as alternate text so offsets, links and plain-text exports stay intact. */
internal fun AnnotatedString.Builder.appendMath(text: String, start: Int): Int? {
    val end = mathEnd(text, start) ?: return null
    val source = text.substring(start, end)
    pushStringAnnotation(MATH_TAG, source)
    appendInlineContent(source, source)
    pop()
    return end
}

internal fun mathEnd(text: String, start: Int): Int? {
    if (text[start] != '$' || text.getOrNull(start - 1) == '$') return null
    val width = if (text.startsWith("$$", start)) 2 else 1
    val content = start + width
    if (width == 1 && text.getOrNull(content)?.isWhitespace() != false) return null
    var index = content
    while (index < text.length && index - content <= MAX_FORMULA_LENGTH) {
        when (text[index]) {
            '\\' -> index += 2
            '$' -> {
                if (width == 2 && !text.startsWith("$$", index)) return null
                if (index == content || (width == 2 && text.substring(content, index).isBlank())) return null
                if (width == 1 && (text[index - 1].isWhitespace() ||
                        text.getOrNull(index + 1)?.isDigit() == true)) return null
                return index + width
            }
            else -> index++
        }
    }
    return null
}

internal fun displayMath(source: String): AnnotatedString = buildAnnotatedString {
    append(source)
    addStringAnnotation(DISPLAY_MATH_TAG, source.trim().drop(2).dropLast(2).trim(), 0, length)
}

/** Both block parsing and search navigation must split at exactly the same source lines. */
internal inline fun List<String>.visitMarkdownLines(
    inCodeFence: () -> Boolean,
    onLine: (Int, String) -> Unit,
    onDisplay: (Int, Int) -> Unit,
    flushText: () -> Unit
) {
    var index = 0
    var dollars = 0
    while (index < size) {
        val line = this[index]
        if (!inCodeFence() && '$' in line) {
            val end = displayEnd(index)
            if (end != null) {
                onDisplay(index, end)
                index = end + 1
                dollars = 0
                continue
            }
            dollars += line.count { it == '$' }
        }
        onLine(index, line)
        // Bound the number of inline canvases in a lazy item even in long lecture notes.
        if (dollars >= 24) {
            flushText()
            dollars = 0
        }
        index++
    }
}

private fun List<String>.displayEnd(start: Int): Int? {
    val first = this[start].trim()
    if (!first.startsWith("$$")) return null
    if (first.length > 2) return start.takeIf { mathEnd(first, 0) == first.length }
    var length = 0
    for (index in start + 1 until size) {
        val line = this[index]
        if (line.trim() == "$$") return index.takeIf { length > 0 }
        if (index > start + 1) length++
        length += line.length
        if (length > MAX_FORMULA_LENGTH || line.isBlank() || '$' in line ||
            MarkdownPatterns.CODE_FENCE_OPEN.matches(line)) return null
    }
    return null
}

/** Find Markdown punctuation without treating math operators as markup. */
internal fun String.indexOutsideMath(delimiter: String, from: Int): Int {
    val single = delimiter == "*" || delimiter == "_"
    var index = from
    while (index < length) {
        // Match inline token precedence so a literal dollar cannot open a formula.
        if (this[index] == '\\' && index + 1 < length && this[index + 1] in "\\$`") {
            index += 2
            continue
        }
        if (this[index] == '`') {
            val close = indexOf('`', index + 1)
            if (close >= 0) {
                index = close + 1
                continue
            }
        }
        if (this[index] == '$') {
            val end = mathEnd(this, index)
            if (end != null) {
                index = end
                continue
            }
        }
        if (this[index] == delimiter[0] && startsWith(delimiter, index) &&
            (!single || (getOrNull(index - 1) != delimiter[0] && getOrNull(index + 1) != delimiter[0]))
        ) return index
        index++
    }
    return -1
}
