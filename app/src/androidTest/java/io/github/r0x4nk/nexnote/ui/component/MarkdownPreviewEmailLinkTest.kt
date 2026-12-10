package io.github.r0x4nk.nexnote.ui.component

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.r0x4nk.nexnote.ui.theme.NexNoteTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MarkdownPreviewEmailLinkTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun tappingOnlyTheAddress_opensEmailComposerFromTextQuoteAndTable() {
        val context = EmailActivityContext()
        val address = "first.last+work@example.com"
        val quotedAddress = "quote@example.org"
        val tableAddress = "table@example.net"
        showPreview(
            """
            $address.

            > $quotedAddress

            | Contact |
            | --- |
            | $tableAddress |
            """.trimIndent(),
            context
        )

        tapCharacter("$address.", address.length)
        tapCharacter("$address.", address.lastIndex)
        tapCharacter(quotedAddress, 0)
        tapCharacter(tableAddress, 0)

        composeRule.runOnIdle {
            assertEquals(
                listOf(address, quotedAddress, tableAddress).map { "mailto:$it" },
                context.startedIntents.map { it.dataString }
            )
            context.startedIntents.forEach { intent ->
                assertEquals(Intent.ACTION_SENDTO, intent.action)
                assertNull(intent.extras)
            }
        }
    }

    @Test
    fun tappingAddressWithoutAnEmailApp_leavesPreviewOpen() {
        val address = "person@example.com"
        val context = EmailActivityContext(emailAppAvailable = false)
        showPreview(address, context)

        tapCharacter(address, 0)

        composeRule.onNodeWithText(address).assertIsDisplayed()
        composeRule.runOnIdle {
            assertEquals("mailto:$address", context.startedIntents.single().dataString)
        }
    }

    private fun showPreview(markdown: String, context: Context) {
        composeRule.setContent {
            NexNoteTheme {
                CompositionLocalProvider(LocalContext provides context) {
                    MarkdownPreview(markdown = markdown, lazyListState = rememberLazyListState())
                }
            }
        }
    }

    private fun tapCharacter(text: String, index: Int) {
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        val node = composeRule.onNodeWithText(text, substring = true)
        val layouts = mutableListOf<TextLayoutResult>()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val bounds = layouts.single().getBoundingBox(index)
        node.performTouchInput { click(bounds.center.copy(x = bounds.left + bounds.width * 0.75f)) }
    }

    private class EmailActivityContext(private val emailAppAvailable: Boolean = true) :
        ContextWrapper(InstrumentationRegistry.getInstrumentation().targetContext) {
        val startedIntents = mutableListOf<Intent>()

        override fun startActivity(intent: Intent) {
            startedIntents += intent
            if (!emailAppAvailable) throw ActivityNotFoundException()
        }
    }
}
