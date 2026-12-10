package io.github.r0x4nk.nexnote.util

import io.github.r0x4nk.nexnote.domain.model.NoteAttachment

/** Scans Markdown destinations without recursing over long labels or rewriting code. */
internal object PortableMediaLinks {
    data class Link(
        val start: Int,
        val end: Int,
        val label: String,
        val destination: String,
        val destinationStart: Int,
        val isImage: Boolean
    )

    fun standaloneLink(text: String): Link? {
        val link = if (text.startsWith('[')) text.readLink(0, image = false) else null
        return link?.takeIf { it.end == text.length }
    }

    fun images(text: String): Set<String> = buildSet {
        forEachLink(text) { if (it.isImage) add(it.destination) }
    }

    fun destinations(text: String): Set<String> = buildSet {
        forEachLink(text) { add(it.destination) }
    }

    fun hasMedia(text: String): Boolean {
        if ("](" !in text) return false
        forEachLink(text) { link ->
            if (link.isImage || NoteAttachment.isAttachmentPath(link.destination)) return true
        }
        return false
    }

    fun rewrite(text: String, paths: Map<String, String>): String {
        if (paths.isEmpty()) return text
        return replace(text) { link ->
            paths[link.destination]?.let { replacement ->
                text.substring(link.start, link.destinationStart) + replacement +
                    text.substring(link.destinationStart + link.destination.length, link.end)
            }
        }
    }

    fun replace(text: String, replacement: (Link) -> String?): String {
        var changed: StringBuilder? = null
        var copied = 0
        forEachLink(text) { link ->
            replacement(link)?.let { value ->
                val output = changed ?: StringBuilder(text.length).also { changed = it }
                output.append(text, copied, link.start).append(value)
                copied = link.end
            }
        }
        return changed?.append(text, copied, text.length)?.toString() ?: text
    }

    private inline fun forEachLink(text: String, consume: (Link) -> Unit) {
        var index = 0
        while (index < text.length) {
            val current = text[index]
            if (current == '`' || current == '~') {
                val end = text.endOfRun(index, current)
                index = when {
                    end - index >= 3 && text.hasFenceIndent(index) -> text.fenceEnd(end, current, end - index)
                    current == '`' -> text.inlineCodeEnd(end, end - index)
                    else -> end
                }
                continue
            }
            if (current == '\\' && text.getOrNull(index + 1)?.let { it in "\\[!`~" } == true) {
                index += 2
                continue
            }
            if (current == '[' || current == '!' && text.getOrNull(index + 1) == '[') {
                val link = text.readLink(index, current == '!')
                if (link != null) {
                    consume(link)
                    index = link.end
                    continue
                }
            }
            index++
        }
    }

    private fun String.readLink(start: Int, image: Boolean): Link? {
        val labelStart = start + if (image) 2 else 1
        var index = labelStart
        while (index < length) {
            when (this[index]) {
                ']' -> break
                '[', '\r', '\n' -> return null
                '\\' -> {
                    val escaped = getOrNull(index + 1) ?: return null
                    if (escaped == '\n' || escaped == '\r') return null
                    index++
                }
            }
            index++
        }
        val labelEnd = index
        if (getOrNull(index + 1) != '(') return null
        val pathStart = index + 2
        index = pathStart
        while (index < length && this[index] != ')' && this[index] != '(' && !this[index].isWhitespace()) index++
        if (index == pathStart) return null
        val pathEnd = index
        if (getOrNull(index) == ' ' || getOrNull(index) == '\t') {
            while (getOrNull(index) == ' ' || getOrNull(index) == '\t') index++
            if (getOrNull(index++) != '"') return null
            while (index < length && this[index] != '"' && this[index] != '\n' && this[index] != '\r') index++
            if (getOrNull(index++) != '"') return null
        }
        if (getOrNull(index) != ')') return null
        return Link(start, index + 1, substring(labelStart, labelEnd), substring(pathStart, pathEnd), pathStart, image)
    }

    private fun String.endOfRun(start: Int, marker: Char): Int {
        var index = start
        while (getOrNull(index) == marker) index++
        return index
    }

    private fun String.hasFenceIndent(index: Int): Boolean {
        var start = index
        while (start > 0 && index - start < 3 && (this[start - 1] == ' ' || this[start - 1] == '\t')) start--
        return start == 0 || this[start - 1] == '\n' || this[start - 1] == '\r'
    }

    private fun String.fenceEnd(opening: Int, marker: Char, width: Int): Int {
        var lineEnd = indexOf('\n', opening)
        while (lineEnd >= 0) {
            var start = lineEnd + 1
            while (start - lineEnd <= 3 && (getOrNull(start) == ' ' || getOrNull(start) == '\t')) start++
            val end = endOfRun(start, marker)
            lineEnd = indexOf('\n', end)
            val limit = if (lineEnd >= 0) lineEnd else length
            if (end - start >= width && (end until limit).all { this[it] in " \t\r" }) return limit
        }
        return length
    }

    private fun String.inlineCodeEnd(opening: Int, width: Int): Int {
        var index = opening
        while (index < length && this[index] != '\n' && this[index] != '\r') {
            if (this[index] != '`') {
                index++
                continue
            }
            val end = endOfRun(index, '`')
            if (end - index == width) return end
            index = end
        }
        return opening
    }
}
