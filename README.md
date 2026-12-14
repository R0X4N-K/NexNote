# NexNote

[![Build](https://github.com/R0X4N-K/NexNote/actions/workflows/build.yml/badge.svg)](https://github.com/R0X4N-K/NexNote/actions/workflows/build.yml)
[![Release](https://img.shields.io/github/v/release/R0X4N-K/NexNote)](https://github.com/R0X4N-K/NexNote/releases/latest)
[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue.svg)](LICENSE)

NexNote is an Android app for keeping notes on your device. It works without an
account, a server, or an internet connection. It has no ads or analytics.

This README describes NexNote 1.2.0. See the
[changelog](CHANGELOG.md#110---2026-12-11) for the changes in this release.

## What you can do

- Write Markdown notes with a preview, checklists, tables, images, and file attachments.
- In preview, reorder a checklist, bulleted list, or numbered list by dragging a handle or pressing and holding the item text before dragging. A line marks the new insertion point, and holding the finger near an edge scrolls the list. The note body must contain only items of the same list type, with optional blank lines. Items move within their sibling group and carry their subitems with them. Each numbered group keeps its own sequence.
- The indent controls and the Tab key add two spaces per level. Existing literal tabs count as one level when viewing and reordering a list.
- Tap an email address in the Markdown preview to compose a message in your email app.
- Find notes with full-text search, tags, pin filters, and sorting.
- Browse notes in Calendar and Agenda, reuse templates, and view writing statistics.
- Select notes for bulk actions, or recover deleted notes from the trash.
- Keep selected notes and their files in a PIN-protected Vault.
- Open text files, Markdown and PDFs, or receive text and images from other apps.
- Add multiple photos or documents at once and restore notes from NexNote ZIP exports.
- Export to text, Markdown, or PDF; print notes or share document attachments in a ZIP.
- Choose light, dark, OLED, or system appearance, nine accent colors, Android
  device colors, and one of five typefaces, and adjust the text size.

NexNote requires Android 10 (API 29) or later. Device colors require Android 12.
Ordinary notes use Android's private app storage; Vault content has additional
PIN-based encryption. Automatic Android backup and device transfer are disabled.
Export anything you want to keep before uninstalling or changing devices.
See [Vault and backup](docs/vault-and-backup.md) for details.

## Math in Markdown preview

Use `$x_1^2$` inside a sentence or put `$$` around a standalone equation.
For example, the following block displays a fraction and a sum.

```markdown
$$
\frac{1}{n} \sum_{i=1}^{n} x_i
$$
```

The preview works offline. Swipe sideways on wide formulas. Code spans and
fenced code blocks stay literal. Editing and Markdown export keep the original
source. The preview supports math expressions up to 2,048 characters and
32 nested groups. Custom macro definitions and full LaTeX documents are
outside its scope.

## Build and test

You need a complete JDK 21 and the Android SDK platform 36.1. Android Studio can
install the SDK components requested by Gradle. See [JDK setup](docs/build-jdk.md)
if Gradle uses the wrong Java installation.

From the repository root:

```bash
./gradlew assembleDebug
./gradlew ci
```

On Windows PowerShell:

```powershell
.\gradlew.bat assembleDebug
.\gradlew.bat ci
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`.
The `ci` task runs local tests, compiles Android tests, checks lint, and builds
debug and release APKs. To run the Android tests, use a disposable emulator
and follow [Running tests](docs/testing.md).

`assembleRelease` creates an unsigned, optimized APK. It does not use signing
secrets or publish a release. Dependencies are locked and checked against
`gradle/verification-metadata.xml`; an offline build needs a populated cache.

## Project layout

The app uses Kotlin, Compose Material 3, Room, DataStore, Coroutines, and Flow
in one Android module.

| Path | Contents |
| --- | --- |
| `app/src/` | Application code, resources, and tests |
| `app/schemas/` | Room schemas used by migration tests |
| `gradle/libs.versions.toml` | Dependency and plugin versions |
| `.github/workflows/` | Build and signed-release workflows |
| `fastlane/metadata/android/` | Store descriptions, release notes, and artwork |
| `docs/` | User and contributor guides |
| `artwork/` | Logo sources and exports |

The release package is `io.github.r0x4nk.nexnote`; debug adds `.debug`.
The source version is `1.2.0` / code `39`, released from tag `v1.2.0`.

## Releases and F-Droid

The [release workflow](.github/workflows/release.yml) builds and signs a universal
APK when a `v*` tag is pushed. Read [Contributing](CONTRIBUTING.md#releases) before
creating a release tag: its version must match the build configuration.

[NexNote on F-Droid](https://f-droid.org/packages/io.github.r0x4nk.nexnote/)
uses [automatic tag checks](https://gitlab.com/fdroid/fdroiddata/-/blob/master/metadata/io.github.r0x4nk.nexnote.yml).
F-Droid rebuilds the app and compares it with the signed GitHub APK before publication.

The [asset inventory](docs/fdroid-asset-inventory.md) records the store screenshots.
See the [build guide](docs/fdroid-build-supply-chain.md),
[historical submission record](docs/fdroid-readiness.md), and
[signing certificate](signature/README.md).

## Documentation

- [Attachments, imports, and export](docs/attachments.md)
- [Vault and backup](docs/vault-and-backup.md)
- [Architecture](docs/architecture.md)
- [Colors and typography](docs/color-design-system.md)
- [Running tests](docs/testing.md)
- [Asset sources and licenses](docs/fdroid-asset-inventory.md)
- [Privacy](PRIVACY-POLICY.md) and [security reports](SECURITY.md)

Contributions are welcome; see [Contributing](CONTRIBUTING.md).
NexNote is licensed under [GPL-3.0-only](LICENSE). Third-party components and
fonts retain the licenses listed in [Third-party notices](THIRD_PARTY_NOTICES.md).
