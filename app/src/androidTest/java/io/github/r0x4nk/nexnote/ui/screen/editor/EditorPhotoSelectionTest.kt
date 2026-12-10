package io.github.r0x4nk.nexnote.ui.screen.editor

import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.app.ActivityOptionsCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.r0x4nk.nexnote.R
import io.github.r0x4nk.nexnote.ui.theme.NexNoteTheme
import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class EditorPhotoSelectionTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun multiplePhotoResultImportsBothImagesInReturnedOrder() {
        val activity = rule.activity
        val photos = listOf(Color.GREEN, Color.BLUE).map { color ->
            File.createTempFile("photo", ".png", activity.cacheDir).also { file ->
                val bitmap = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
                bitmap.eraseColor(color)
                file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                bitmap.recycle()
            }
        }
        // Deliver Android's multi-URI result through the same contract used by the editor.
        val registry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>,
                                         input: I, options: ActivityOptionsCompat?) {
                assertTrue(contract is ActivityResultContracts.PickMultipleVisualMedia)
                val result = ClipData.newRawUri("photos", Uri.fromFile(photos.first()))
                result.addItem(ClipData.Item(Uri.fromFile(photos.last())))
                dispatchResult(requestCode, Activity.RESULT_OK, Intent().apply { clipData = result })
            }
        }
        val owner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = registry
        }
        lateinit var editor: EditorViewModel
        try {
            rule.setContent {
                CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                    NexNoteTheme {
                        val mode = EditorMode.NewNote()
                        editor = viewModel(factory = EditorViewModel.factory(mode))
                        val launch = rememberLaunchAttachmentPicker(LocalContext.current, rememberEditorScreenState(mode), editor)
                        EditorAttachmentResumeEffect(editor)
                        Button(onClick = launch) { Text("Choose photos") }
                    }
                }
            }
            rule.onNodeWithText("Choose photos").performClick()
            rule.onNodeWithText(activity.getString(R.string.attachment_photo)).performClick()
            rule.waitUntil(10_000) { editor.uiState.value.imagePaths.size == 2 && !editor.uiState.value.isDirty }
            val state = editor.uiState.value
            val lines = state.content.trimEnd().lines()
            assertEquals(2, lines.size)
            state.imagePaths.forEachIndexed { index, path ->
                assertTrue(lines[index].endsWith("]($path)"))
                assertArrayEquals(photos[index].readBytes(), File(activity.filesDir, path).readBytes())
            }
        } finally {
            photos.forEach { it.delete() }
        }
    }
}
