package io.github.r0x4nk.nexnote.fileimport

import io.github.r0x4nk.nexnote.domain.model.NOTE_TEXT_CHAR_LIMIT

import io.github.r0x4nk.nexnote.R
import io.github.r0x4nk.nexnote.di.StringProvider
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.charset.Charset

internal data class ImportedTextFile(
    val title: String,
    val content: String
)

internal sealed interface TextFileImportParseResult {
    data class Parsed(val file: ImportedTextFile) : TextFileImportParseResult
    data class Rejected(val message: String) : TextFileImportParseResult
}

internal object TextFileImportParser {
    const val MAX_CONTENT_CHARS = NOTE_TEXT_CHAR_LIMIT
    private const val UTF8_BOM_BYTE_COUNT = 3
    const val MAX_CONTENT_BYTES = MAX_CONTENT_CHARS * 4 + UTF8_BOM_BYTE_COUNT

    private const val MAX_TITLE_CHARS = 160
    private const val BOM = "\uFEFF"

    fun parse(
        displayName: String?,
        bytes: ByteArray,
        strings: StringProvider
    ): TextFileImportParseResult {
        val content = decodeText(bytes)
            ?: return TextFileImportParseResult.Rejected(
                strings.get(R.string.import_error_unsupported_encoding)
            )

        if (content.length > MAX_CONTENT_CHARS) {
            return TextFileImportParseResult.Rejected(
                strings.get(R.string.import_error_file_too_large)
            )
        }
        if (!content.hasOnlyTextControlCharacters()) {
            return TextFileImportParseResult.Rejected(
                strings.get(R.string.import_error_not_text)
            )
        }

        return TextFileImportParseResult.Parsed(
            ImportedTextFile(
                title = titleFromDisplayName(displayName, strings),
                content = content
            )
        )
    }

    fun titleFromDisplayName(displayName: String?, strings: StringProvider): String {
        val normalized = displayName
            ?.substringAfterLast('/')
            ?.substringAfterLast(':')
            ?.trim()
            .orEmpty()

        val withoutExtension = normalized.removeFinalExtension()
        return withoutExtension
            .ifBlank { strings.get(R.string.imported_note_title) }
            .take(MAX_TITLE_CHARS)
    }

    private fun decodeText(bytes: ByteArray): String? {
        val charset: Charset = when {
            bytes.startsWithBom(0xff, 0xfe) -> Charsets.UTF_16LE
            bytes.startsWithBom(0xfe, 0xff) -> Charsets.UTF_16BE
            else -> Charsets.UTF_8
        }
        return try {
            charset
                .newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
                .removePrefix(BOM)
        } catch (_: CharacterCodingException) {
            null
        }
    }

    private fun ByteArray.startsWithBom(first: Int, second: Int): Boolean =
        size >= 2 && this[0] == first.toByte() && this[1] == second.toByte()

    private fun String.hasOnlyTextControlCharacters(): Boolean =
        all { char ->
            !char.isISOControl() || char == '\n' || char == '\r' || char == '\t'
        }

    private fun String.removeFinalExtension(): String {
        val extensionSeparator = lastIndexOf('.')
        if (extensionSeparator <= 0) return this

        return substring(0, extensionSeparator).ifBlank { this }
    }
}
