package io.github.r0x4nk.nexnote.ui.component

import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.r0x4nk.nexnote.util.ReorderableMarkdownList

internal class ListItemDragState(
    private val listState: LazyListState,
    private val keys: List<Int>,
    private val list: ReorderableMarkdownList
) {
    private val originalOrder = keys.indices.toList()
    var order by mutableStateOf(originalOrder)
        private set
    private var activeSource by mutableIntStateOf(-1)
    var hasVerticalMovement by mutableStateOf(false)
        private set
    private var pointerY by mutableFloatStateOf(0f)
    private var grabOffset by mutableFloatStateOf(0f)
    private var placedCenter by mutableFloatStateOf(0f)

    val activeKey: Int?
        get() = keys.getOrNull(activeSource)

    val canAutoScroll: Boolean
        get() = activeSource >= 0 && hasVerticalMovement

    fun isInActiveBranch(sourceIndex: Int): Boolean =
        activeSource >= 0 && sourceIndex in list.branch(activeSource)

    /** Starts dragging [key] with the finger at [touchY] in viewport coordinates. */
    fun start(key: Int, touchY: Float): Boolean {
        if (activeSource >= 0) return false
        val item = visibleItem(key) ?: return false
        val source = order.getOrNull(item.index)?.takeIf { keys[it] == key } ?: return false
        if (list.adjacentSibling(source, -1) == null && list.adjacentSibling(source, 1) == null) return false
        pointerY = touchY
        grabOffset = touchY - item.center
        placedCenter = item.center
        hasVerticalMovement = false
        activeSource = source
        return true
    }

    /** The pinned handle can still be placed after it leaves the visible items. */
    fun onItemPlaced(key: Int, center: Float) {
        if (activeKey == key) placedCenter = center
    }

    fun moveTo(touchY: Float) {
        if (touchY == pointerY) return
        hasVerticalMovement = true
        pointerY = touchY
        updateTarget()
    }

    /**
     * Rechecks the drop target after scrolling exposes new rows. Scrolling here
     * belongs to the handle's gesture, which is already consuming vertical input.
     */
    fun autoScroll(edge: Float, maxStep: Float) {
        val layout = listState.layoutInfo
        val start = layout.viewportStartOffset
        val end = layout.viewportEndOffset - layout.afterContentPadding
        val edgeSize = edge.coerceAtMost((end - start) / 2f)
        if (edgeSize <= 0f) return

        val speed = when {
            pointerY < start + edgeSize -> (pointerY - start - edgeSize) / edgeSize
            pointerY > end - edgeSize -> (pointerY - end + edgeSize) / edgeSize
            else -> 0f
        }
        if (speed != 0f) listState.dispatchRawDelta(speed.coerceIn(-1f, 1f) * maxStep)
        updateTarget()
    }

    private fun clampedPointer(): Float {
        val layout = listState.layoutInfo
        return pointerY.coerceIn(layout.viewportStartOffset.toFloat(), layout.viewportEndOffset.toFloat())
    }

    fun activeCenter(): Float = clampedPointer() - grabOffset

    /** The visible leading edge of the slot the dragged branch will occupy. */
    fun dropIndicatorOffset(): Int? {
        if (activeSource < 0) return null
        val position = order.indexOf(activeSource)
        if (position == activeSource) return null
        val layout = listState.layoutInfo
        val boundary = layout.visibleItemsInfo.firstNotNullOfOrNull { row ->
            when {
                row.index == position && row.key == activeKey -> row.offset
                row.index == position - 1 && row.key == keys[order[row.index]] -> row.offset + row.size
                else -> null
            }
        }
        return boundary?.takeIf { it in layout.viewportStartOffset..layout.viewportEndOffset }
    }

    fun offsetFromCenter(key: Int, center: Float): Float =
        visibleItem(key)?.let { center - it.center } ?: 0f

    fun activeOffset(key: Int): Float {
        val root = activeKey ?: return 0f
        val visibleCenter = visibleItem(root)?.center
        return when {
            visibleCenter != null -> activeCenter() - visibleCenter
            key == root -> activeCenter() - placedCenter
            else -> 0f
        }
    }

    fun drop(key: Int, commit: (from: Int, to: Int, order: List<Int>) -> Boolean) {
        if (activeKey != key) return
        val from = activeSource
        val position = order.indexOf(from)
        // The neighboring branch identifies the original sibling crossed by this move.
        val target = when {
            position > from -> list.siblingContaining(from, order[position - 1])
            position < from -> order.getOrNull(position + list.branch(from).count())
            else -> null
        }
        if (position != from && (target == null || !commit(from, target, order.map(keys::get)))) {
            order = originalOrder
        }
        activeSource = -1
    }

    fun cancel(key: Int) {
        if (activeKey != key) return
        order = originalOrder
        activeSource = -1
    }

    private fun updateTarget() {
        val key = activeKey ?: return
        val dragged = visibleItem(key)
        val current = dragged?.index ?: order.indexOf(activeSource)
        // A pointer event can arrive before LazyColumn has applied the last move.
        if (order.getOrNull(current)?.let(keys::get) != key) return

        val touchY = clampedPointer()
        val layout = listState.layoutInfo
        // LazyColumn can report retained rows outside the viewport during placement animations.
        val visible = layout.visibleItemsInfo.filter { row ->
            row.offset < layout.viewportEndOffset && row.offset + row.size > layout.viewportStartOffset
        }
        val boundary = visible.lastOrNull {
            it.index > current && it.center <= touchY && isSiblingBoundary(it, movingDown = true)
        } ?: visible.firstOrNull {
            it.index < current && it.center >= touchY && isSiblingBoundary(it, movingDown = false)
        } ?: return
        val sibling = list.siblingContaining(activeSource, order[boundary.index]) ?: return
        val target = order.indexOf(sibling)
        val moved = list.movedOrder(order, current, target) ?: return

        val firstVisible = listState.firstVisibleItemIndex
        val affectedEnd = if (target > current) boundary.index + 1 else current + list.branch(activeSource).count()
        if (firstVisible in minOf(current, target) until affectedEnd) {
            // Keep the viewport at the same slot instead of following its old key.
            listState.requestScrollToItem(firstVisible, listState.firstVisibleItemScrollOffset)
        }
        order = moved
    }

    private fun isSiblingBoundary(row: LazyListItemInfo, movingDown: Boolean): Boolean {
        val source = order.getOrNull(row.index) ?: return false
        if (keys[source] != row.key) return false
        val sibling = list.siblingContaining(activeSource, source) ?: return false
        // A drop slot lies outside a sibling's entire branch.
        return source == if (movingDown) list.branch(sibling).last else sibling
    }

    private fun visibleItem(key: Int): LazyListItemInfo? =
        listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }

    private val LazyListItemInfo.center: Float
        get() = offset + size / 2f
}
