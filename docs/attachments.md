# Attachments, imports, and export

## Adding a file to a note

Use the editor's paperclip to select one or more photos, or one or more files.
Confirm the selection to insert them at the cursor in the order returned by
Android. Each item occupies its own line. Undo and redo apply to the whole
selection. If an item cannot be copied, the group can be selected again.

NexNote copies the files into its private storage, so the note does not depend
on the originals remaining available.

Photos go through the image importer, which handles orientation and downsampling.
Documents, audio, archives, and other files chosen as attachments are copied
without changing their bytes. There is no app-imposed quota on document size or
attachment count, but copies and exports need free disk space. The image importer
applies a 25 MiB limit when copying unmodified image bytes;
images needing rotation or downsampling use a separate decode-and-reencode path.

A document appears as a card with its name, file type, and size. Tap it to open
a temporary copy in an installed viewer. NexNote does not contain a document or
audio player. Vault cards hide file size and cannot open files externally;
see [Vault and backup](vault-and-backup.md#adding-attachments).

Removing a link hides its card. For ordinary notes, NexNote keeps the file while
the editor's undo history can restore it. When that history is discarded, it
saves the updated file list before attempting to delete unused files. Vault,
template, and read-only editors do not use this pruning step. Permanently
deleting a note also deletes its owned files. Duplicates have independent copies.

## Opening text files and receiving shares

Choose **Open file from…** in Home's overflow menu to open Android's file picker.
Opening a supported text file with NexNote creates a new ordinary note with the
filename as its title. Text formats include Markdown, TXT, CSV/TSV, JSON, XML,
YAML, TOML, and other files that decode as text. UTF-8 and BOM-marked UTF-16 are
supported. The importer limits plain text to 2,000,003 bytes and 500,000 UTF-16
code units and rejects binary control characters other than tabs and line breaks.
Relative file references in an individual Markdown document are kept as written.
A standalone PDF is copied as an attachment in a new note.

Legacy NexNote exports import as one note per export document. Markdown in a
legacy ZIP regains its bundled images and document links. In legacy TXT and PDF
ZIPs, original files are attached to the imported note. PDF documents are also
retained as attachments. Files omitted by the original export cannot be restored.

ZIPs with a NexNote manifest restore individual notes with their original titles,
source text, creation dates, formatting mode, pin and color, and available media.
Imports create new ordinary notes and file copies, including when you deliberately
import a file again. The entire ZIP import is rolled back on failure. Archive
entries and their checksums are verified in a private staging directory before
the database write starts. Completed media move into note-owned paths during
the commit. An import can be cancelled while reading or preparing files.
NexNote reports unavailable files, insufficient space, and invalid archives
separately. After a restart, it clears interrupted staging and removes any
published files that the database does not own.

Android's Share action accepts plain text or one image, optionally with text.
The shared subject supplies the title. Each deliberate share creates a new
ordinary note. Multiple-item shares, HTML-only shares, and shared document
streams are not supported. To attach a document, use the paperclip in its note.

Shared text uses Markdown, like notes created in the editor and imported text
files. Starting with 1.0.5, note cards also render Markdown for notes previously
shared into 1.0.4; their stored text and modification dates are unchanged.

The two paths have different limits: shared text and its subject are each
checked against the byte limit above; the text-file character limit applies
to opened files, not to shared text.

## Exporting and printing

You can export selected notes as TXT, Markdown, or PDF, or print them.
**Include media** is enabled by default.

| Content and option | Shared output |
| --- | --- |
| Multiple notes | ZIP with the selected document format and individual note data |
| Single note with referenced media, media included | ZIP with the document, note data, and referenced files |
| Single note with no included media | Direct TXT, Markdown, or PDF file |
| Single TXT or Markdown export whose generated document exceeds the import limit | ZIP containing the selected document and the restorable note |

In a ZIP, Markdown links are rewritten to archive paths. Referenced photos and
documents are included when **Include media** is on. Files retained only for undo
are left out. A missing or encrypted referenced file makes the bundle fail.

With **Include media** off, TXT and Markdown show labels in place of media links.
PDF and printing keep embedded images and show document attachments as labels.
A printable document and the restorable note data serve different purposes:
the PDF can still display images when the separately restorable files are omitted.

Exports and files opened in another app use snapshots in the app cache. Files
older than 24 hours are cleaned up on a later launch or export; Android may
remove them sooner. Portable ZIPs restore exported ordinary notes. They exclude app settings, templates, trash, and Vault contents.

## Implementation notes

`NoteAttachmentStorage` stores documents under randomized paths in
`images/attachments/`. Original names are kept in Markdown link labels.
The existing `imagePaths` manifest owns both images and documents; use
`copyStoredNoteFile` when copying a stored file.

Document imports write a journal marker and a `.part` file, sync the completed data, and
publish it by atomic rename. Photo imports also record a marker before processing image data.
Recovery checks previous-session markers at startup
and after Vault unlock. It removes partial or unowned imports and preserves
referenced files. Unreadable Vault manifests defer cleanup. This covers new
photo and document imports, not every historical orphan or interrupted PIN change.

Document copies use streaming IO. TXT and Markdown exports render one note at a
time, including inside ZIPs. ZIP import needs space for the archive snapshot and
for the unpacked files that will belong to the notes. Preview cards read metadata.
Vault encryption uses the [version 2 file format](vault-file-streaming.md).
Note selection, rendering an individual note, and decoding images still use memory.

`ExternalImportViewModel` queues incoming imports and survives activity
recreation. `MainActivity` uses `singleTask` and `documentLaunchMode="never"`
to reuse its task through `onNewIntent`. Recreation must not import the launch
intent again or display an imported note through another note's editor state.

See [Running tests](testing.md) for the import, export, recovery, and Vault suites.
