package io.github.r0x4nk.nexnote.util

internal class ReorderableMarkdownList private constructor(
    private val markdown: String,
    val items: List<Item>
) {
    data class Item(val start: Int, val end: Int, val number: IntRange?, val indent: Int)

    private val originalOrder = items.indices.toList()
    private val parents = IntArray(items.size)
    private val branchEnds = IntArray(items.size) { items.size }
    private val siblingGroups = IntArray(items.size)
    private val previousSiblings = IntArray(items.size) { -1 }
    private val nextSiblings = IntArray(items.size) { -1 }

    init {
        val ancestors = ArrayDeque<Int>()
        val lastSibling = mutableMapOf<Pair<Int, Int>, Int>()
        items.forEachIndexed { index, item ->
            while (ancestors.lastOrNull()?.let { items[it].indent >= item.indent } == true) {
                branchEnds[ancestors.removeLast()] = index
            }
            val parent = ancestors.lastOrNull() ?: -1
            parents[index] = parent
            val previous = lastSibling.put(parent to item.indent, index)
            siblingGroups[index] = previous?.let { siblingGroups[it] } ?: index
            if (previous != null) {
                previousSiblings[index] = previous
                nextSiblings[previous] = index
            }
            ancestors.addLast(index)
        }
    }

    private val numbersByGroup = if (items.first().number == null) {
        emptyMap()
    } else {
        items.indices.groupBy({ siblingGroups[it] }, { requireNotNull(items[it].number) })
    }

    /** The source indices of the item and all its descendants. */
    fun branch(index: Int): IntRange = index until branchEnds[index]

    fun adjacentSibling(index: Int, direction: Int): Int? =
        (if (direction < 0) previousSiblings[index] else nextSiblings[index]).takeIf { it >= 0 }

    /** Returns the sibling of [sourceIndex] that contains [itemIndex], if any. */
    fun siblingContaining(sourceIndex: Int, itemIndex: Int): Int? {
        var index = itemIndex
        while (index >= 0 && siblingGroups[index] != siblingGroups[sourceIndex]) {
            index = parents[index]
        }
        return index.takeIf { it >= 0 && it != sourceIndex }
    }

    /**
     * Returns the source range of the number for each item in [order], preserving
     * the original number sequence of each sibling group. Unnumbered lists return no ranges.
     */
    fun numbersFor(order: List<Int>): List<IntRange> {
        if (numbersByGroup.isEmpty()) return emptyList()
        if (numbersByGroup.size == 1) return numbersByGroup.values.single()
        val remainingNumbers = numbersByGroup.mapValues { (_, numbers) -> numbers.iterator() }
        return order.map { index -> remainingNumbers.getValue(siblingGroups[index]).next() }
    }

    /** Returns the Markdown for an item with its destination [number], if numbered. */
    fun itemMarkdown(itemIndex: Int, number: IntRange?): String =
        buildString { appendItem(items[itemIndex], number) }

    /**
     * Moves a branch before or after a sibling within the current flattened [order].
     * Both positions refer to the first row of their respective branches.
     */
    fun movedOrder(order: List<Int>, from: Int, to: Int): List<Int>? {
        val source = order.getOrNull(from) ?: return null
        val sibling = order.getOrNull(to) ?: return null
        if (source == sibling || siblingGroups[source] != siblingGroups[sibling]) return null

        val size = branchEnds[source] - source
        val destination = if (from < to) to + branchEnds[sibling] - sibling - size else to
        val moved = order.subList(from, from + size)
        return order.toMutableList().apply {
            subList(from, from + size).clear()
            addAll(destination, moved)
        }
    }

    /**
     * Moves the item and its descendants across a sibling and preserves whitespace
     * and line endings between the slots. Returns null for a move to a different group.
     */
    fun move(fromIndex: Int, toIndex: Int): String? {
        val order = movedOrder(originalOrder, fromIndex, toIndex) ?: return null
        val numbers = numbersFor(order)
        return buildString(markdown.length) {
            var start = 0
            for (index in minOf(fromIndex, toIndex) until maxOf(branchEnds[fromIndex], branchEnds[toIndex])) {
                val slot = items[index]
                append(markdown, start, slot.start)
                appendItem(items[order[index]], numbers.getOrNull(index))
                start = slot.end
            }
            append(markdown, start, markdown.length)
        }.takeUnless { it == markdown }
    }

    private fun StringBuilder.appendItem(item: Item, slotNumber: IntRange?) {
        val sourceNumber = item.number
        if (sourceNumber != null && slotNumber != null) {
            append(markdown, item.start, sourceNumber.first)
            append(markdown, slotNumber.first, slotNumber.last + 1)
            append(markdown, sourceNumber.last + 1, item.end)
        } else {
            append(markdown, item.start, item.end)
        }
    }

    private enum class Kind { Checklist, Bulleted, Numbered }

    companion object {
        /** Returns at least two items of the same kind if they make up the whole body apart from blank lines. */
        fun parse(markdown: String): ReorderableMarkdownList? {
            val items = mutableListOf<Item>()
            var listKind: Kind? = null
            var start = 0
            for (line in markdown.splitToSequence('\n')) {
                val content = line.removeSuffix("\r")
                if (content.isNotBlank()) {
                    if ('\r' in content || PortableMediaLinks.hasMedia(content)) return null
                    val number = MarkdownPatterns.ORDERED_LIST.find(content)?.groups?.get(2)?.range
                    val kind = content.listItemKind(number) ?: return null
                    if (listKind != null && listKind != kind) return null
                    listKind = kind
                    items += Item(
                        start = start,
                        end = start + content.length,
                        number = number?.let { (start + it.first)..(start + it.last) },
                        indent = content.markdownIndentLevel()
                    )
                }
                start += line.length + 1
            }
            return if (items.size >= 2) ReorderableMarkdownList(markdown, items) else null
        }

        private fun String.listItemKind(number: IntRange?): Kind? = when {
            number != null -> Kind.Numbered
            MarkdownPatterns.CHECKBOX_UNCHECKED.containsMatchIn(this) ||
                MarkdownPatterns.CHECKBOX_CHECKED.containsMatchIn(this) -> Kind.Checklist
            MarkdownPatterns.BULLET_LINE.containsMatchIn(this) &&
                !MarkdownPatterns.HORIZONTAL_RULE.matches(this) -> Kind.Bulleted
            else -> null
        }
    }
}
