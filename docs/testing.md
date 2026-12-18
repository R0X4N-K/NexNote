# Running tests

Set up a [complete JDK 21](build-jdk.md) and the Android SDK before running the
Gradle wrapper. From the repository root:

```bash
./gradlew ci
```

On Windows, use `.\gradlew.bat ci`. This task runs local unit tests, compiles
Android tests, runs debug and release lint, builds both APK variants, and
verifies the AAPT2 artifacts used on supported build hosts. It does not run tests
on an Android device. GitHub Actions runs this task and additionally checks that
the release APK has an R8 mapping file and is smaller than 15 MiB.

## Android tests

Use a disposable emulator or test device without personal NexNote data. Tests
create notes and exercise deletion, Vault reset, and PIN changes in the debug
app (`io.github.r0x4nk.nexnote.debug`). With only the intended device connected:

```bash
./gradlew :app:connectedDebugAndroidTest
```

A focused run can select a test class:

```bash
./gradlew :app:connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=io.github.r0x4nk.nexnote.fileimport.ExternalIntentTaskReuseTest
```

`ExternalIntentTaskReuseTest` uses a separate sender activity and provider to
check URI permissions and reuse of the app task. `EditorVaultAttachmentPickerTest`
uses Android's document picker to check multi-selection, locking, unlocking, and
pending imports. `EditorPhotoSelectionTest` delivers a multi-URI photo result
through the editor's activity result contract and checks both stored images.
These fixtures belong to the test APK, not the release app.

## Useful regression suites

| Area | Tests |
| --- | --- |
| Schema upgrades and search | `NexNoteDatabaseMigrationTest`, `NoteRepositoryTest` |
| Fresh export snapshots | `NoteRepositorySnapshotTest` |
| File import and recovery | `InternalNoteAttachmentStorageTest`, `AttachmentImportJournalTest` |
| Encryption and PIN throttling | `VaultFileStreamsTest`, `VaultImageFileStorageTest`, `VaultPinAttemptLimiterTest` |
| Deferred deletion and undo retention | `PendingImageCleanupTest`, `EditorFileRetentionTest` |
| ZIP and media export options | `AttachmentBundleExporterTest`, `ExportMediaPolicyTest` |
| Accessibility | `RadialMenuAccessibilityTest`, `MarkdownTaskAccessibilityTest` |
| In-note search, selection and bottom fade | `NoteSearchStateTest`, `EditorBottomFadeRenderingTest`, `EditorTagNavigatorTest` |
| Long notes and wide formulas | `EditorScrollRenderingTest`, `MarkdownPreviewMathTest` |
| Colors and card metadata | `ColorContrastTest`, `NoteCardMetadataTest` |
| Shared Markdown and legacy card previews | `ExternalShareImporterTest`, `NoteCardMarkdownRegressionTest` |

For example, run the encryption unit tests with:

```bash
./gradlew :app:testDebugUnitTest --tests '*VaultFileStreamsTest'
```

To check streaming with a small heap, save this Gradle init script outside the
tracked project files and pass its path with `--init-script`:

```groovy
allprojects {
    tasks.withType(Test).configureEach { maxHeapSize = '64m' }
}
```

For example, after saving it as `/tmp/nexnote-small-heap.gradle` on Linux:

```bash
./gradlew :app:testDebugUnitTest --tests '*VaultFileStreamsTest' \
  --tests '*VaultImageFileStorageTest' --init-script /tmp/nexnote-small-heap.gradle
```

On Windows, use `.\gradlew.bat`, the path where you saved the script, and one
command line instead of the Bash line continuation.

The large-file case checks streaming beyond the test process's heap size;
it does not measure the memory or frame rate of the whole Android app.

## Import and export load

`PortableArchiveLoadTest` restores 1,000 mixed notes and tests a large opaque
attachment by comparing SHA-256 digests. Its default attachment size is 32 MiB.
Use a disposable emulator with room for the original, exported archive, archive
snapshot and restored copy for the 1 GiB run:

```bash
./gradlew :app:connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=io.github.r0x4nk.nexnote.fileimport.PortableArchiveLoadTest \
  -Pandroid.testInstrumentationRunnerArguments.nexNoteLoadMiB=1024
```

Look for `NexNoteArchiveLoad` in the device logs attached to the test results.
Compare elapsed time, sampled process PSS, extra disk use and main-thread
heartbeat gaps on the same emulator. The heartbeat detects scheduling stalls
during the operation. Screen rendering and actual device performance vary with
the emulator profile and the selected files.

## Editor frame benchmark

Use a disposable emulator with a software keyboard. The opt-in
`EditorFrameBenchmark` reads a UTF-8 Markdown fixture from the debug app's
private cache. Keep the fixture out of the repository and APK. With only the
test emulator connected, run the following from the project root on Linux.

```bash
./gradlew :app:installDebug :app:installDebugAndroidTest
adb shell settings put secure show_ime_with_hard_keyboard 1
adb shell 'run-as io.github.r0x4nk.nexnote.debug sh -c "cat > cache/editor-benchmark.md"' < "$NOTE_FILE"
adb shell am instrument -w -e class io.github.r0x4nk.nexnote.ui.screen.editor.EditorFrameBenchmark \
  io.github.r0x4nk.nexnote.debug.test/androidx.test.runner.AndroidJUnitRunner
adb logcat -d -s NexEditorFrames:I
```

Set `NOTE_FILE` to a large multi-paragraph note. Discard the emulator after
testing. The benchmark uses the editor scaffold with eight test tags and the
platform frame clock. It runs three rounds of 96 scroll steps across a focused
caret, six tag bar transitions and a keyboard hide/show cycle. Add
`-e animateTagsDuringScroll true` before `-e class` for four panel transitions
during each scroll instead. On gesture navigation devices add
`-e checkGesture true` and swipe Back when the log requests it.

Compare identical devices, graphics backends, builds and fixtures. Times are
in milliseconds. `p50`, `p95` and `max` summarize Android FrameMetrics total
duration. `ui95` covers input handling, animation, layout and drawing.
`over33` counts frames above 33.33 ms and `lost` counts dropped metric reports.
Scroll throughput is 96 steps divided by elapsed seconds. The keyboard and
tag tests include pauses, so their elapsed times do not measure throughput.

## Reviewing results

Gradle writes reports beneath `app/build/reports/` and machine-readable results
beneath `app/build/test-results/` and `app/build/outputs/androidTest-results/`.
They are generated files and should not be committed. Record the tested commit,
commands, device/API, and any failures in the pull request.

For UI changes, also check light, dark, OLED, and device colors; larger text;
TalkBack labels and focus; and editor typing, undo, save, and reopen.
`ThemeGalleryTest` can generate palette images for visual review. Automated
semantics and contrast checks do not replace that review.
