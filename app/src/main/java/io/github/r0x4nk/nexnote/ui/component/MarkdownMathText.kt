package io.github.r0x4nk.nexnote.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.sp
import com.hrm.latex.renderer.measure.LatexMeasurerState
import com.hrm.latex.renderer.measure.rememberLatexMeasurer
import com.hrm.latex.renderer.model.LatexConfig
import com.hrm.latex.renderer.model.LatexTheme
import io.github.r0x4nk.nexnote.util.DISPLAY_MATH_TAG
import io.github.r0x4nk.nexnote.util.MATH_TAG
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

// The renderer reuses mutable parser and layout caches. Serialize access off the UI thread.
private val mathDispatcher = Dispatchers.Default.limitedParallelism(1)
internal val LocalMathMeasurer = staticCompositionLocalOf<LatexMeasurerState?> { null }

/** Use BasicText's alternate text while measuring, or if the formula cannot be rendered. */
@Composable
internal fun MarkdownMathText(
    text: AnnotatedString,
    style: TextStyle,
    modifier: Modifier,
    onTextLayout: (TextLayoutResult) -> Unit
) {
    val display = remember(text) {
        text.getStringAnnotations(DISPLAY_MATH_TAG, 0, text.length).firstOrNull()?.item
    }
    val formulas = remember(text) {
        text.getStringAnnotations(MATH_TAG, 0, text.length).map { it.item }.distinct()
    }
    if (display == null && formulas.isEmpty()) {
        BasicText(text, modifier, style, onTextLayout = onTextLayout)
        return
    }

    val measurer = LocalMathMeasurer.current ?: rememberLatexMeasurer()
    val dark = isSystemInDarkTheme()
    val config = remember(style) {
        LatexConfig(
            fontSize = if (style.fontSize.isSpecified) style.fontSize else 16.sp,
            theme = LatexTheme.light(color = style.color)
        )
    }
    val contents by key(formulas, display, measurer, dark, config) {
        produceState<Map<String, InlineTextContent>>(emptyMap()) {
            value = withContext(mathDispatcher) {
                val result = mutableMapOf<String, InlineTextContent>()
                for (source in display?.let { listOf(it) } ?: formulas) {
                    ensureActive()
                    val formula = when {
                        display != null -> source
                        source.startsWith("$$") -> source.drop(2).dropLast(2)
                        else -> "\\textstyle " + source.drop(1).dropLast(1)
                    }
                    if (!formula.isSafeMath()) continue
                    val content = try {
                        measurer.inlineContent(formula, config, dark)
                    } catch (_: StackOverflowError) {
                        // Deep chains of unbraced TeX commands can also exhaust the parser stack.
                        null
                    }
                    if (content != null) result[source] = content
                }
                result
            }
        }
    }

    val equation = contents[display]
    when {
        equation != null && display != null -> Box(
            Modifier.fillMaxWidth().padding(vertical = 6.dp),
            contentAlignment = Alignment.Center
        ) {
            val highlight = text.spanStyles.lastOrNull()?.item?.background ?: Color.Transparent
            Box(
                Modifier.horizontalScroll(rememberScrollState())
                    .background(highlight)
                    .semantics { contentDescription = display }
            ) {
                equation.children(display)
            }
        }
        contents.isEmpty() -> BasicText(text, modifier, style, onTextLayout = onTextLayout)
        else -> BoxWithConstraints {
            val density = LocalDensity.current
            val fitted = remember(contents, maxWidth, density) {
                val limit = with(density) { maxWidth.toSp() }
                contents.mapValues { (_, content) ->
                    val slot = content.placeholder
                    if (slot.width <= limit) content else InlineTextContent(
                        Placeholder(limit, slot.height, slot.placeholderVerticalAlign)
                    ) { source ->
                        Box(Modifier.horizontalScroll(rememberScrollState())) { content.children(source) }
                    }
                }
            }
            BasicText(text, modifier, style, onTextLayout = onTextLayout, inlineContent = fitted)
        }
    }
}

// Imported notes may contain recursive macros or arbitrarily deep groups.
private val definitions = Regex("""\\(?:[egx]?def|let|(?:re)?newcommand|providecommand|(?:re)?newenvironment|csname)\b""")

internal fun String.isSafeMath(): Boolean {
    if (definitions.containsMatchIn(this)) return false
    var depth = 0
    var escaped = false
    for (char in this) {
        if (escaped) {
            escaped = false
            continue
        }
        when (char) {
            '\\' -> escaped = true
            '{' -> if (++depth > 32) return false
            '}' -> if (--depth < 0) return false
        }
    }
    return depth == 0 && !escaped
}
