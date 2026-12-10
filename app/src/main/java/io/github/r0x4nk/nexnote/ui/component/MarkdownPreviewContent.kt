package io.github.r0x4nk.nexnote.ui.component

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.r0x4nk.nexnote.util.referencedAttachments
import io.github.r0x4nk.nexnote.util.MarkdownBlock
import io.github.r0x4nk.nexnote.util.findMarkdownTaskListMarkerOffset

private const val PREVIEW_END_ANCHOR_KEY = "markdown_preview_end_anchor"
private const val PREVIEW_END_ANCHOR_CONTENT_TYPE = "preview_end_anchor"

/**
 * Renders the parsed markdown blocks inside a [LazyColumn].
 *
 * Only the blocks visible on screen are composed and measured, which keeps
 * scrolling smooth even for documents with hundreds of blocks. Each block
 * is keyed by its index so that Compose can efficiently diff items when the
 * content changes.
 */
@Composable
internal fun MarkdownPreviewContent(
    modifier: Modifier,
    lazyListState: LazyListState,
    state: MarkdownPreviewContentState,
    config: MarkdownPreviewContentConfig
) {
    MarkdownPreviewList(
        modifier = modifier,
        state = lazyListState,
        bottomPadding = config.contentBottomPadding
    ) {
        items(
            count = state.blocks.size,
            key = { index -> index }
        ) { index ->
            val block = state.blocks[index]
            val sourceRange = state.sourceRangeAt(index, config.markdown.length)
            RenderedMarkdownBlock(
                block       = block,
                sourceRange = sourceRange,
                state       = state,
                config      = config
            )
        }
    }
}

@Composable
internal fun MarkdownPreviewList(
    modifier: Modifier,
    state: LazyListState,
    bottomPadding: Dp,
    content: LazyListScope.() -> Unit
) {
    LazyColumn(
        modifier = modifier,
        state = state,
        contentPadding = PaddingValues(bottom = bottomPadding)
    ) {
        content()
        item(key = PREVIEW_END_ANCHOR_KEY, contentType = PREVIEW_END_ANCHOR_CONTENT_TYPE) {
            Spacer(Modifier.height(1.dp))
        }
    }
}

private fun MarkdownPreviewContentState.sourceRangeAt(
    index: Int,
    markdownLength: Int
): MarkdownSourceRange =
    sourceRanges.getOrElse(index) { MarkdownSourceRange(start = 0, end = markdownLength) }

@Composable
private fun RenderedMarkdownBlock(
    block: MarkdownBlock,
    sourceRange: MarkdownSourceRange,
    state: MarkdownPreviewContentState,
    config: MarkdownPreviewContentConfig
) {
    when (block) {
        is MarkdownBlock.TextBlock -> RenderMarkdownTextBlock(block, sourceRange, state, config)
        is MarkdownBlock.ImageBlock -> RenderMarkdownImageBlock(block, config)
        is MarkdownBlock.AttachmentBlock -> MarkdownAttachmentCard(
            attachment = block.attachment,
            fileProvider = config.imageFileProvider,
            isVault = config.vaultImageByteProvider != null
        )
        MarkdownBlock.HorizontalRuleBlock -> MarkdownHorizontalRule()
        is MarkdownBlock.BlockquoteBlock -> RenderMarkdownBlockquote(block, sourceRange, state, config)
        is MarkdownBlock.CodeBlock -> MarkdownCodeBlock(code = block.code)
        is MarkdownBlock.TableBlock -> MarkdownTableBlock(
            table           = block,
            style           = config.style,
            layoutMode      = config.tableLayoutMode,
            onNoteLinkClick = config.onNoteLinkClick
        )
    }
    if (block !is MarkdownBlock.AttachmentBlock) {
        block.referencedAttachments().forEach { attachment ->
            MarkdownAttachmentCard(attachment, config.imageFileProvider, config.vaultImageByteProvider != null)
        }
    }
}

@Composable
private fun RenderMarkdownTextBlock(
    block: MarkdownBlock.TextBlock,
    sourceRange: MarkdownSourceRange,
    state: MarkdownPreviewContentState,
    config: MarkdownPreviewContentConfig
) {
    MarkdownTextBlock(
        annotatedText        = block.annotatedString,
        style                = config.style,
        markdown             = config.markdown,
        sourceRange          = sourceRange,
        highlightRanges      = config.highlightRanges,
        activeHighlightRange = config.activeHighlightRange,
        highlightColor       = state.highlightColor,
        onNoteLinkClick      = config.onNoteLinkClick,
        onTaskListItemClick  = config.onTaskListItemClick?.let { onClick ->
            { lineIndex ->
                config.resolveTaskListMarkerOffset(sourceRange, lineIndex)?.let(onClick)
                Unit
            }
        }
    )
}

@Composable
private fun RenderMarkdownImageBlock(
    block: MarkdownBlock.ImageBlock,
    config: MarkdownPreviewContentConfig
) {
    MarkdownImageBlock(
        imageFileProvider      = config.imageFileProvider,
        relativePath           = block.path,
        altText                = block.altText,
        vaultImageByteProvider = config.vaultImageByteProvider
    )
}

@Composable
private fun MarkdownHorizontalRule() {
    HorizontalDivider(
        modifier  = Modifier.padding(vertical = 8.dp),
        thickness = 1.dp,
        color     = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.25f)
    )
}

@Composable
private fun RenderMarkdownBlockquote(
    block: MarkdownBlock.BlockquoteBlock,
    sourceRange: MarkdownSourceRange,
    state: MarkdownPreviewContentState,
    config: MarkdownPreviewContentConfig
) {
    MarkdownBlockquote(
        content              = block.content,
        style                = config.style,
        markdown             = config.markdown,
        sourceRange          = sourceRange,
        highlightRanges      = config.highlightRanges,
        activeHighlightRange = config.activeHighlightRange,
        highlightColor       = state.highlightColor,
        onNoteLinkClick      = config.onNoteLinkClick,
        onTaskListItemClick  = config.onTaskListItemClick?.let { onClick ->
            { lineIndex ->
                config.resolveTaskListMarkerOffset(sourceRange, lineIndex)?.let(onClick)
                Unit
            }
        }
    )
}

private fun MarkdownPreviewContentConfig.resolveTaskListMarkerOffset(
    sourceRange: MarkdownSourceRange,
    lineIndex: Int
): Int? =
    findMarkdownTaskListMarkerOffset(
        markdown = markdown,
        sourceStart = sourceRange.start,
        sourceEnd = sourceRange.end,
        lineIndex = lineIndex
    )
