package io.github.r0x4nk.nexnote.ui.screen.editor

import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.FrameMetrics
import android.view.Window
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import io.github.r0x4nk.nexnote.domain.model.Tag
import io.github.r0x4nk.nexnote.ui.theme.NexNoteTheme
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Opt-in device benchmark. Use the platform frame clock, not the Compose test clock. */
class EditorFrameBenchmark {
    @Test
    fun focusedScrollAndTags() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val fixture = File(context.cacheDir, "editor-benchmark.md")
        assumeTrue(fixture.isFile)
        val source = fixture.readText()
        val arguments = InstrumentationRegistry.getArguments()
        val combined = arguments.getString("animateTagsDuringScroll") == "true"
        val finished = CountDownLatch(1)
        val worker = HandlerThread("frame-metrics").apply { start() }
        val frames = FrameSamples()
        val model = EditorUiState(noteId = 1L, content = source, showPreview = false)
        val tags = List(8) { Tag("tag$it", 1, 0, 0) }
        val actions = noOpEditorActions()
        try {
            ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    activity.window.addOnFrameMetricsAvailableListener(frames, Handler(worker.looper))
                    activity.setContent {
                        val state = rememberEditorScreenState(EditorMode.ExistingNote(1L))
                        val keyboard = LocalSoftwareKeyboardController.current
                        val ime = WindowInsets.ime
                        val density = LocalDensity.current
                        val visible by remember { derivedStateOf { ime.getBottom(density) > 0 } }
                        EditorKeyboardTagBarEffect(visible, state)
                        NexNoteTheme {
                            EditorScreenScaffold(
                                EditorScreenScaffoldContent(
                                    model, EditorUndoRedoState(), 1L, tags, null, Color.White,
                                    visible, { File("unused") }, null, emptyList(), state
                                ),
                                actions
                            )
                        }
                        LaunchedEffect(state) {
                            val offset = source.length / 2
                            state.setContentFieldValue(TextFieldValue(source, TextRange(offset)))
                            delay(1500)
                            state.contentFocusRequester.requestFocus()
                            withTimeout(10000) { snapshotFlow { visible }.first { it } }
                            delay(1500)
                            val scroll = state.contentScrollState
                            val y = state.textLayoutResult!!.getCursorRect(offset).top
                            Log.i(TAG, "length=${source.length} y=$y viewport=${scroll.viewportSize} ime=$visible")
                            repeat(3) { round ->
                                val height = scroll.viewportSize
                                scroll.scrollTo((y - height * 1.3f).toInt())
                                delay(350)
                                val mode = if (combined) "combined" else "cursor"
                                frames.measure("$mode-$round") {
                                    scroll.scroll(MutatePriority.UserInput) {
                                        repeat(96) { step ->
                                            withFrameNanos { }
                                            if (combined && step % 24 == 6) {
                                                state.tagsVisible = !state.tagsVisible
                                            }
                                            scrollBy(height * (if (step < 48) 1.6f else -1.6f) / 48)
                                        }
                                    }
                                }
                                if (combined) return@repeat
                                scroll.scrollTo((y - height * 0.5f).toInt())
                                delay(350)
                                frames.measure("tags-$round") {
                                    repeat(6) {
                                        state.tagsVisible = !state.tagsVisible
                                        delay(340)
                                    }
                                }
                                frames.measure("keyboard-$round") {
                                    keyboard?.hide()
                                    delay(800)
                                    state.contentFocusRequester.requestFocus()
                                    keyboard?.show()
                                    delay(800)
                                }
                            }
                            if (arguments.getString("checkGesture") == "true") {
                                check(visible && state.contentFocused)
                                Log.i(TAG, "Waiting for system Back gesture")
                                withTimeout(15000) { snapshotFlow { visible }.first { !it } }
                                withFrameNanos { }
                                withFrameNanos { }
                                check(!state.contentFocused)
                                check(state.contentTextFieldState.selection == TextRange(offset))
                                Log.i(TAG, "Back dismissed IME and caret, insertion point unchanged")
                            }
                            finished.countDown()
                        }
                    }
                }
                assertTrue(finished.await(150, TimeUnit.SECONDS))
                scenario.onActivity { it.window.removeOnFrameMetricsAvailableListener(frames) }
            }
        } finally {
            worker.quitSafely()
        }
    }

    private class FrameSamples : Window.OnFrameMetricsAvailableListener {
        private val durations = mutableListOf<Long>()
        private val uiTimes = mutableListOf<Long>()
        private var dropped = 0

        @Synchronized
        override fun onFrameMetricsAvailable(window: Window, metrics: FrameMetrics, lost: Int) {
            durations.add(metrics.getMetric(FrameMetrics.TOTAL_DURATION))
            uiTimes.add(
                metrics.getMetric(FrameMetrics.INPUT_HANDLING_DURATION) +
                    metrics.getMetric(FrameMetrics.ANIMATION_DURATION) +
                    metrics.getMetric(FrameMetrics.LAYOUT_MEASURE_DURATION) +
                    metrics.getMetric(FrameMetrics.DRAW_DURATION)
            )
            dropped += lost
        }

        suspend fun measure(label: String, action: suspend () -> Unit) {
            delay(100)
            synchronized(this) {
                durations.clear()
                uiTimes.clear()
                dropped = 0
            }
            val start = System.nanoTime()
            action()
            val elapsed = (System.nanoTime() - start) / 1_000_000
            delay(100)
            synchronized(this) {
                val sorted = durations.sorted()
                check(sorted.isNotEmpty())
                val ui = uiTimes.sorted()
                fun percentile(p: Double) = sorted[((sorted.size - 1) * p).toInt()] / 1_000_000.0
                Log.i(TAG, "$label ms=$elapsed n=${sorted.size} lost=$dropped " +
                    "p50=${percentile(.50)} p95=${percentile(.95)} max=${percentile(1.0)} " +
                    "ui95=${ui[((ui.size - 1) * .95).toInt()] / 1_000_000.0} " +
                    "over33=${sorted.count { it > 33_333_333 }}")
            }
        }
    }

    private companion object {
        const val TAG = "NexEditorFrames"
    }
}
