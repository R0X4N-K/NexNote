package io.github.r0x4nk.nexnote.ui.screen.editor

import android.content.ContentValues
import android.provider.MediaStore
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.r0x4nk.nexnote.NexNoteApp
import io.github.r0x4nk.nexnote.R
import io.github.r0x4nk.nexnote.domain.model.Note
import io.github.r0x4nk.nexnote.domain.model.VaultState
import io.github.r0x4nk.nexnote.domain.model.VaultAutoLockTimeout
import io.github.r0x4nk.nexnote.ui.navigation.VaultAutoLockOnStopEffect
import io.github.r0x4nk.nexnote.ui.navigation.VaultAutoLockOnResumeEffect
import io.github.r0x4nk.nexnote.ui.theme.NexNoteTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Uses Android's real DocumentsUI and ActivityResult callback, not an injected URI. */
@RunWith(AndroidJUnit4::class)
class EditorVaultAttachmentPickerTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun documentPickerRequiresReauthenticationWithBackgroundLock() = exercisePicker(true)
    @Test fun documentPickerRequiresReauthenticationWithResumeTimeoutOnly() = exercisePicker(false)

    @Test fun cancelAfterSelectionKeepsVaultLockedAndDiscardsAttachment() = exercisePicker(true, cancel = true)

    private fun exercisePicker(lockOnStop: Boolean, cancel: Boolean = false) {
        val app = ApplicationProvider.getApplicationContext<NexNoteApp>()
        val pin = "135790"
        val id = runBlocking {
            if (app.vaultRepository.state.first() == VaultState.NOT_CONFIGURED) {
                app.vaultRepository.configurePin(pin.toCharArray())
            }
            assertTrue(app.vaultRepository.unlockWithPin(pin.toCharArray()))
            app.vaultNoteRepository.saveVaultNote(Note(content = "Private original", isInVault = true))
        }
        val prefix = "vault-picker-${System.nanoTime()}"
        val names = if (lockOnStop && !cancel) listOf("$prefix-a.txt", "$prefix-b.txt") else listOf("$prefix.txt")
        val resolver = app.contentResolver
        val uris = names.map { name ->
            resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
            })!!.also { uri ->
                resolver.openOutputStream(uri)!!.use { it.write(name.toByteArray()) }
            }
        }
        val lockCalls = java.util.concurrent.atomic.AtomicInteger()
        lateinit var editor: EditorViewModel
        rule.setContent {
            NexNoteTheme {
                val vaultState by app.vaultRepository.state.collectAsStateWithLifecycle(VaultState.LOCKED)
                VaultAutoLockOnStopEffect(vaultState, lockOnStop) { lockCalls.incrementAndGet(); app.vaultRepository.lock() }
                VaultAutoLockOnResumeEffect(vaultState, VaultAutoLockTimeout.IMMEDIATELY) { lockCalls.incrementAndGet(); app.vaultRepository.lock() }
                editor = viewModel(factory = EditorViewModel.factory(EditorMode.VaultNote(id)))
                val state = rememberEditorScreenState(EditorMode.VaultNote(id))
                val launch = rememberLaunchAttachmentPicker(LocalContext.current, state, editor)
                EditorAttachmentResumeEffect(editor)
                Button(onClick = launch) { Text("Choose test attachment") }
            }
        }
        try {
            rule.waitUntil(10_000) { !editor.uiState.value.isLoading }
            rule.runOnIdle { editor.onContentChange("Saved before opening picker") }
            rule.onNodeWithText("Choose test attachment").performClick()
            rule.onNodeWithText(app.getString(R.string.attachment_document)).performClick()
            // A warm DocumentsUI can return before ON_STOP if clicked immediately.
            // Exercise an actual background interval, as when a person browses files.
            rule.waitUntil(10_000) {
                rule.activity.lifecycle.currentState == androidx.lifecycle.Lifecycle.State.CREATED
            }
            val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
            val downloads: (AccessibilityNodeInfo) -> Boolean = {
                it.contentDescription?.toString() == "Files in Downloads" || it.text?.toString() == "Files in Downloads"
            }
            if (findSystemNode(automation.rootInActiveWindow, downloads) == null) {
                clickSystemNode { it.contentDescription?.toString() == "Show roots" }
                clickSystemNode { it.text?.toString() == "Downloads" }
                // Recent and Downloads can both list the new files. Wait for navigation to
                // finish so replacing Recent's list cannot discard an in-progress selection.
                rule.waitUntil(10_000) { findSystemNode(automation.rootInActiveWindow, downloads) != null }
            }
            if (names.size == 1) {
                // DocumentsUI opens the focused document directly when Enter is pressed.
                clickSystemNode(openWithEnter = true) { it.text?.toString() == names.single() }
            } else {
                clickSystemNode(longPress = true) { it.text?.toString() == names.first() }
                clickSystemNode { it.text?.toString() == names.last() }
                clickSystemNode {
                    it.viewIdResourceName?.endsWith(":id/action_menu_select") == true ||
                        it.contentDescription?.toString() == "Select"
                }
            }
            try {
                rule.waitUntil(10_000) { editor.pendingAttachment.hasResult.value }
            } catch (error: Throwable) {
                throw AssertionError("Pending result missing: locks=${lockCalls.get()}, " +
                    "repo=${runBlocking { app.vaultRepository.state.first() }}, " +
                    "editorLocked=${editor.uiState.value.isVaultLocked}, " +
                    "images=${editor.uiState.value.imagePaths.size}, " +
                    "error=${editor.uiState.value.errorMessage}, lifecycle=${rule.activity.lifecycle.currentState}", error)
            }
            rule.waitUntil(10_000) { editor.uiState.value.isVaultLocked }
            assertEquals(VaultState.LOCKED, runBlocking { app.vaultRepository.state.first() })
            assertEquals("", editor.uiState.value.content)
            assertTrue(editor.uiState.value.imagePaths.isEmpty())
            if (cancel) {
                rule.onNodeWithText("Cancel attachment").performClick()
                rule.waitUntil(5_000) { !editor.pendingAttachment.hasResult.value }
                assertEquals(VaultState.LOCKED, runBlocking { app.vaultRepository.state.first() })
                assertTrue(editor.uiState.value.imagePaths.isEmpty())
                return
            }
            rule.onNodeWithText("PIN").performTextInput("000000")
            rule.onNodeWithText("Unlock", useUnmergedTree = true).performClick()
            rule.waitUntil(10_000) {
                rule.onAllNodes(androidx.compose.ui.test.hasText("Wrong PIN.")).fetchSemanticsNodes().isNotEmpty()
            }
            assertTrue(editor.pendingAttachment.hasResult.value)
            assertTrue(editor.uiState.value.imagePaths.isEmpty())
            rule.onNodeWithText("PIN").performTextInput(pin)
            rule.onNodeWithText("Unlock", useUnmergedTree = true).performClick()
            rule.waitUntil(15_000) { editor.uiState.value.imagePaths.size == names.size && !editor.uiState.value.isDirty }
            assertTrue(editor.uiState.value.content.contains("Saved before opening picker"))
            names.forEach { assertTrue(editor.uiState.value.content.contains(it)) }
            val saved = runBlocking { app.vaultNoteRepository.getVaultNoteById(id) }!!
            assertEquals(names.size, saved.imagePaths.size)
            val payloads = saved.imagePaths.map { path ->
                val bytes = runBlocking { app.vaultNoteRepository.decryptVaultImageBytes(path) }!!
                assertFalse(java.io.File(app.filesDir, path).readText().contains(prefix))
                bytes.decodeToString()
            }
            assertEquals(names.toSet(), payloads.toSet())
            assertFalse(editor.pendingAttachment.hasResult.value)
        } finally {
            uris.forEach { resolver.delete(it, null, null) }
            app.vaultRepository.lock()
        }
    }

    private fun findSystemNode(
        node: AccessibilityNodeInfo?,
        matches: (AccessibilityNodeInfo) -> Boolean
    ): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.isVisibleToUser && matches(node)) return node
        for (i in 0 until node.childCount) findSystemNode(node.getChild(i), matches)?.let { return it }
        return null
    }

    private fun clickSystemNode(
        longPress: Boolean = false,
        openWithEnter: Boolean = false,
        matches: (AccessibilityNodeInfo) -> Boolean
    ) {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        automation.waitForIdle(500, 5_000)
        val deadline = System.currentTimeMillis() + 15_000
        while (System.currentTimeMillis() < deadline) {
            val node = findSystemNode(automation.rootInActiveWindow, matches)
            if (node != null && node.isVisibleToUser && node.isEnabled) {
                if (openWithEnter) {
                    var focus: AccessibilityNodeInfo? = node
                    while (focus != null && !focus.isFocusable) focus = focus.parent
                    if (focus?.performAction(AccessibilityNodeInfo.ACTION_FOCUS) == true) {
                        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_ENTER)
                        automation.waitForIdle(500, 5_000)
                        if (findSystemNode(automation.rootInActiveWindow, matches) == null) return
                    }
                }
                val action = if (longPress) AccessibilityNodeInfo.ACTION_LONG_CLICK
                    else AccessibilityNodeInfo.ACTION_CLICK
                var target: AccessibilityNodeInfo? = node
                while (target != null) {
                    if (target.actionList.any { it.id == action } && target.performAction(action)) {
                        automation.waitForIdle(500, 5_000)
                        return
                    }
                    target = target.parent
                }
                val bounds = android.graphics.Rect()
                node.getBoundsInScreen(bounds)
                val time = android.os.SystemClock.uptimeMillis()
                val down = android.view.MotionEvent.obtain(time, time, android.view.MotionEvent.ACTION_DOWN,
                    bounds.exactCenterX(), bounds.exactCenterY(), 0)
                val duration = if (longPress) android.view.ViewConfiguration.getLongPressTimeout() + 200L else 60L
                val up = android.view.MotionEvent.obtain(time, time + duration, android.view.MotionEvent.ACTION_UP,
                    bounds.exactCenterX(), bounds.exactCenterY(), 0)
                try {
                    down.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
                    up.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
                    check(automation.injectInputEvent(down, true))
                    Thread.sleep(duration)
                    check(automation.injectInputEvent(up, true))
                } finally {
                    down.recycle()
                    up.recycle()
                }
                automation.waitForIdle(500, 5_000)
                return
            }
            Thread.sleep(100)
        }
        error("Picker control was not available in Android DocumentsUI")
    }
}
