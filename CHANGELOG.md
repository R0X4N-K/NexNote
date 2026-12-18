# Changelog

All notable changes to NexNote will be documented in this file.

The format follows Keep a Changelog, and this project uses semantic versioning.

## [Unreleased]

## [1.2.1] - 2026-12-18

### Fixed

- Keep in-note search focused while typing. Next, Previous and the keyboard search action select the match in the editor.
- Position search results and tags above the bottom fade and restore the reading position when returning from preview.
- Keep long notes scrolling smoothly past the caret while the tag bar opens or closes.
- Dismiss the editing caret with the keyboard while keeping the insertion point.
- Reduce work when highlighting matches in long notes, cycling through tags and opening the keyboard.

## [1.2.0] - 2026-12-14

### Added

- Markdown preview renders inline and display LaTeX math offline, including formulas in tables and quotes.

### Fixed

- Reduce stuttering when scrolling long, multi-paragraph notes in edit mode.
- Preserve table columns and emphasis around literal dollar signs next to math.
- Accept multiline formulas at the documented 2,048-character limit.

## [1.1.0] - 2026-12-11

### Added

- Drag to reorder checklists, bullets and numbered lists in preview. Subitems move with their parent.
- Open text files, Markdown, PDFs and NexNote ZIP exports from Home.
- Restore individual notes and their files from new multi-note exports.
- Add several photos or files at once.
- Tap an email address in preview to write a message.

### Fixed

- Make long text exports readable on import and use less memory for large Markdown bundles.
- Check files before restoring notes and clean up interrupted imports.

## [1.0.5] - 2026-09-18

### Fixed

- Render Markdown consistently in note cards, including text shared into 1.0.4.
- Save newly shared text as Markdown, matching the editor and text-file imports.

### Changed

- Refresh store screenshots with the current interface and synthetic example notes.

## [1.0.4] - 2026-09-18

### Added

- Attach documents, audio, and other files; share them with notes in portable ZIP bundles.
- Receive plain text and images shared from other apps.
- Choose Android device colors and the System, Inter, Lora, Fira Code, or JetBrains Mono typeface.
- Browse Calendar and Agenda in separate tabs, with search and collapsible day groups.
- Change a note's creation date from Home, Agenda, Tags, or Vault.
- Check or uncheck all checklist items and remove all tags from the editor menu.
- Indent and outdent lines with Tab/Shift+Tab or the editor toolbar.
- Preview the three note-card styles in Settings.

### Changed

- Refresh cards, menus, dialogs, and colors across light, dark, OLED, and device themes.
- Show date, tags, and files in detailed note cards; use a localized placeholder for untitled notes.
- Render Markdown in template previews.
- Group selection actions consistently and make Move to Vault available from Agenda and Tags.
- Keep duplication and pin actions in note lists instead of repeating them in the editor menu.
- Add an Include media option to control bundled files. TXT and Markdown can omit media; PDF and printing retain embedded images.
- Stream new Vault files during encryption, copying, and PIN changes. Document attachments have no app-imposed size quota.
- Release unused ordinary-note files after editor undo history is discarded.
- Expand localized text and accessibility labels across the interface.
- Shorten the Vault pull-to-unlock gesture and add haptic feedback.

### Fixed

- Roll back failed duplication and preserve independent ownership of copied files.
- Avoid repeated text scanning when duplicating long notes with many tags.
- Reuse the app task for incoming shares and open each imported note in the correct editor.
- Resume pending Vault attachment imports after unlocking.
- Persist PIN attempt limits and retry file cleanup after deleting all ordinary notes.
- Read fresh database snapshots for export.
- Prevent note swipes from interfering with Calendar/Agenda navigation.
- Improve large-text layouts, system-bar contrast, and Vault reset dialog stability.

## [1.0.3] - 2026-08-31

### Changed

- Enabled R8 code minification and resource shrinking for release builds.
- Returned to a single universal release APK after reducing its size by more than 90%.

## [1.0.2] - 2026-08-24

### Added

- Added an About section in Settings with a direct link to the NexNote source code.

### Changed

- Added architecture-specific release APKs and ordered version codes for F-Droid.

### Fixed

- Corrected the editor's bottom fade so content extends naturally into it without overlapping editing controls.

## [1.0.1] - 2026-08-23

### Changed

- Pinned release signing to Android Build Tools 34 for F-Droid reproducible-build verification.
- Preserved 16 KiB native-library alignment checks before signing.

## [1.0.0] - 2026-08-22

### Added

- Local-first Markdown notes with tags, agenda, reusable templates, trash, and export.
- Full-text search with scope, pinned-state, sorting, and bounded result controls.
- On-device writing statistics, activity history, streaks, and tag insights.
- An encrypted Vault for selected notes and their images.
- Bulk selection and data-management actions, including deleting all stored notes.
- Debug-only large-dataset generation and performance validation tools.
- Database migrations through schema version 9 without destructive fallback.
- F-Droid metadata, original project artwork, dependency verification, and GPL-3.0-only licensing.
