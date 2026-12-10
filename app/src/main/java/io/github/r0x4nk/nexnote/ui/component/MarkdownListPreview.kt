package io.github.r0x4nk.nexnote.ui.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.LocalPinnableContainer
import androidx.compose.ui.layout.PinnableContainer
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import io.github.r0x4nk.nexnote.R
import io.github.r0x4nk.nexnote.ui.common.NoteMotion
import io.github.r0x4nk.nexnote.ui.theme.rememberContentMarkdownColors
import io.github.r0x4nk.nexnote.util.ReorderableMarkdownList
import io.github.r0x4nk.nexnote.util.MarkdownParser
import io.github.r0x4nk.nexnote.util.findMarkdownTaskListMarkerOffset

private val ListHandleWidth = 48.dp
private val ListRowMinHeight = 32.dp
private val ListScrollEdge = 56.dp
private val ListScrollSpeed = 560.dp
private val ListDropIndicatorHeight = 3.dp
internal const val LIST_DROP_INDICATOR_TAG = "list_drop_indicator"

private class SettlingListItem(val key: Int, val center: Float) {
    val displacement = Animatable(1f)
}

@Composable
internal fun MarkdownListPreview(
    markdown: String,
    reorderableList: ReorderableMarkdownList,
    listState: LazyListState,
    modifier: Modifier,
    bottomPadding: Dp,
    highlightRanges: List<IntRange>,
    activeHighlightRange: IntRange?,
    onNoteLinkClick: (Long) -> Unit,
    onTaskClick: (Int) -> Unit,
    onMove: (markdown: String, from: Int, to: Int) -> Boolean
) {
    val colors = rememberContentMarkdownColors()
    val highlightColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.9f)
    var rowKeys by remember(reorderableList.items.size) { mutableStateOf(reorderableList.items.indices.toList()) }
    val keys = remember(markdown) { rowKeys }
    val drag = remember(reorderableList, listState) { ListItemDragState(listState, keys, reorderableList) }
    var settling by remember { mutableStateOf<SettlingListItem?>(null) }
    val settlingItem = settling
    val settlingBranch = settlingItem?.let { item ->
        keys.indexOf(item.key).takeIf { it >= 0 }?.let(reorderableList::branch)
    }
    LaunchedEffect(settlingItem) {
        settlingItem ?: return@LaunchedEffect
        settlingItem.displacement.animateTo(
            targetValue = 0f,
            animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy)
        )
        settling = null
    }

    ListEdgeScroll(drag)
    val order = drag.order
    val numbers = remember(reorderableList, order) { reorderableList.numbersFor(order) }
    var listCoordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    Box(
        modifier.clipToBounds().onPlaced { listCoordinates = it },
        propagateMinConstraints = true
    ) {
        MarkdownPreviewList(Modifier, listState, bottomPadding) {
            items(count = order.size, key = { keys[order[it]] }) { index ->
                val sourceIndex = order[index]
                val key = keys[sourceIndex]
                val item = reorderableList.items[sourceIndex]
                val sourceRange = MarkdownSourceRange(item.start, item.end)
                val number = numbers.getOrNull(index)
                val text = remember(reorderableList, sourceIndex, number, colors) {
                    MarkdownParser.parse(reorderableList.itemMarkdown(sourceIndex, number), colors)
                }
                val isDragged = drag.isInActiveBranch(sourceIndex)
                val settlingForRow = settlingItem?.takeIf { settlingBranch?.contains(sourceIndex) == true }
                val raised = isDragged || settlingForRow != null
                val canMoveUp = reorderableList.adjacentSibling(sourceIndex, -1) != null
                val canMoveDown = reorderableList.adjacentSibling(sourceIndex, 1) != null
                val canMove = canMoveUp || canMoveDown
                val onDragStarted = { settling = null }
                val onDragEnded: (Boolean) -> Unit = { cancelled ->
                    if (drag.hasVerticalMovement) settling = SettlingListItem(key, drag.activeCenter())
                    if (cancelled) {
                        drag.cancel(key)
                    } else {
                        drag.drop(key) { from, to, newKeys ->
                            onMove(markdown, from, to).also { moved ->
                                if (moved) rowKeys = newKeys
                            }
                        }
                    }
                }
                Row(
                    modifier = Modifier
                        .zIndex(if (raised) 1f else 0f)
                        .animateItem(
                            fadeInSpec = null,
                            placementSpec = NoteMotion.itemPlacementSpring.takeUnless { raised },
                            fadeOutSpec = null
                        )
                        .onPlaced { coordinates ->
                            if (drag.activeKey == key) {
                                drag.onItemPlaced(key, coordinates.positionInParent().y + coordinates.size.height / 2f)
                            }
                        }
                        .graphicsLayer {
                            translationY = when {
                                isDragged -> drag.activeOffset(key)
                                settlingForRow != null ->
                                    drag.offsetFromCenter(settlingForRow.key, settlingForRow.center) *
                                        settlingForRow.displacement.value
                                else -> 0f
                            }
                        }
                        .fillMaxWidth()
                        .heightIn(min = ListRowMinHeight)
                        .background(
                            if (raised) MaterialTheme.colorScheme.surfaceContainer else MaterialTheme.colorScheme.surface
                        ),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.weight(1f).padding(vertical = 2.dp)) {
                        MarkdownTextBlock(
                            annotatedText = text,
                            style = MaterialTheme.typography.bodyLarge,
                            markdown = markdown,
                            sourceRange = sourceRange,
                            highlightRanges = highlightRanges,
                            activeHighlightRange = activeHighlightRange,
                            highlightColor = highlightColor,
                            onNoteLinkClick = onNoteLinkClick,
                            onTaskListItemClick = { lineIndex ->
                                findMarkdownTaskListMarkerOffset(markdown, item.start, item.end, lineIndex)
                                    ?.let(onTaskClick)
                            },
                            textModifier = if (canMove) {
                                Modifier.listItemDrag(drag, key, true, { listCoordinates }, onDragStarted, onDragEnded)
                            } else {
                                Modifier
                            }
                        )
                    }
                    if (canMove) {
                        ListReorderHandle(
                            label = text.text.trimStart().substringAfter(' ', "").trim(),
                            modifier = Modifier.listItemDrag(
                                drag, key, false, { listCoordinates }, onDragStarted, onDragEnded
                            ),
                            isDragged = isDragged,
                            canMoveUp = canMoveUp,
                            canMoveDown = canMoveDown,
                            onMoveBy = { direction ->
                                if (drag.activeKey != null) return@ListReorderHandle false
                                val target = reorderableList.adjacentSibling(sourceIndex, direction)
                                    ?: return@ListReorderHandle false
                                val moved = reorderableList.movedOrder(order, sourceIndex, target)
                                    ?: return@ListReorderHandle false
                                if (!onMove(markdown, sourceIndex, target)) return@ListReorderHandle false
                                rowKeys = moved.map(keys::get)
                                true
                            }
                        )
                    }
                }
            }
        }
        ListDropIndicator(drag, listState)
    }
}

@Composable
private fun BoxScope.ListDropIndicator(drag: ListItemDragState, listState: LazyListState) {
    val indicatorOffset = drag.dropIndicatorOffset() ?: return
    Box(Modifier.matchParentSize()) {
        Box(
            Modifier
                .offset {
                    val height = ListDropIndicatorHeight.roundToPx()
                    val maxTop = (listState.layoutInfo.viewportSize.height - height).coerceAtLeast(0)
                    IntOffset(0, (indicatorOffset - height / 2).coerceIn(0, maxTop))
                }
                .fillMaxWidth()
                .height(ListDropIndicatorHeight)
                .background(MaterialTheme.colorScheme.primary)
                .testTag(LIST_DROP_INDICATOR_TAG)
        )
    }
}

@Composable
private fun ListReorderHandle(
    label: String,
    modifier: Modifier,
    isDragged: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onMoveBy: (Int) -> Boolean
) {
    val itemLabel = label.ifEmpty { stringResource(R.string.list_item_unnamed) }
    val description = stringResource(R.string.list_item_reorder, itemLabel)
    val moveUp = stringResource(R.string.list_item_move_up)
    val moveDown = stringResource(R.string.list_item_move_down)
    Box(
        modifier = modifier
            .width(ListHandleWidth)
            .heightIn(min = ListRowMinHeight)
            .onKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                when (event.key) {
                    Key.DirectionUp -> canMoveUp && onMoveBy(-1)
                    Key.DirectionDown -> canMoveDown && onMoveBy(1)
                    else -> false
                }
            }
            .focusable()
            .semantics {
                contentDescription = description
                customActions = buildList {
                    if (canMoveUp) add(CustomAccessibilityAction(moveUp) { onMoveBy(-1) })
                    if (canMoveDown) add(CustomAccessibilityAction(moveDown) { onMoveBy(1) })
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = Icons.Rounded.DragHandle,
            contentDescription = null,
            tint = if (isDragged) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun Modifier.listItemDrag(
    drag: ListItemDragState,
    key: Int,
    longPress: Boolean,
    listCoordinates: () -> LayoutCoordinates?,
    onDragStarted: () -> Unit,
    onDragEnded: (cancelled: Boolean) -> Unit
): Modifier {
    val pinnable = LocalPinnableContainer.current
    val start by rememberUpdatedState(onDragStarted)
    val end by rememberUpdatedState(onDragEnded)
    var coordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val viewportCoordinates by rememberUpdatedState(listCoordinates)
    return onPlaced { coordinates = it }.pointerInput(drag, key, pinnable, longPress) {
        var pin: PinnableContainer.PinnedHandle? = null
        var ownsDrag = false

        fun touchY(position: Offset): Float? {
            val source = coordinates?.takeIf { it.isAttached } ?: return null
            val viewport = viewportCoordinates()?.takeIf { it.isAttached } ?: return null
            return viewport.localPositionOf(source, position).y
        }

        fun begin(position: Offset) {
            val y = touchY(position) ?: return
            ownsDrag = drag.start(key, y)
            if (ownsDrag) {
                pin = pinnable?.pin()
                start()
            }
        }

        fun move(position: Offset) {
            if (ownsDrag) touchY(position)?.let(drag::moveTo)
        }

        fun finish(cancelled: Boolean) {
            if (ownsDrag) end(cancelled)
            pin?.release()
            pin = null
            ownsDrag = false
        }

        try {
            if (longPress) {
                detectDragGesturesAfterLongPress(
                    onDragStart = ::begin,
                    onDragEnd = { finish(false) },
                    onDragCancel = { finish(true) },
                    onDrag = { change, _ -> move(change.position) }
                )
            } else {
                var passedSlop = false
                detectVerticalDragGestures(
                    onDragStart = { passedSlop = false },
                    onDragEnd = { finish(false) },
                    onDragCancel = { finish(true) },
                    onVerticalDrag = { change, amount ->
                        if (!passedSlop) {
                            // The first callback reports the motion beyond touch slop.
                            begin(change.position - Offset(0f, amount))
                            passedSlop = true
                        }
                        move(change.position)
                    }
                )
            }
        } finally {
            pin?.release()
            if (ownsDrag) drag.cancel(key)
        }
    }
}

@Composable
private fun ListEdgeScroll(drag: ListItemDragState) {
    val density = LocalDensity.current
    val canAutoScroll = drag.canAutoScroll
    LaunchedEffect(drag, canAutoScroll, density) {
        if (!canAutoScroll) return@LaunchedEffect
        val edge = with(density) { ListScrollEdge.toPx() }
        val speed = with(density) { ListScrollSpeed.toPx() }
        var previousFrame = withFrameNanos { it }
        while (drag.canAutoScroll) {
            val frame = withFrameNanos { it }
            val seconds = ((frame - previousFrame) / 1_000_000_000f).coerceIn(0f, 0.05f)
            previousFrame = frame
            if (drag.canAutoScroll) drag.autoScroll(edge, speed * seconds)
        }
    }
}
