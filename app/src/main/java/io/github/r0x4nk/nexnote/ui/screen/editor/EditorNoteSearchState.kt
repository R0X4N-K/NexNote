package io.github.r0x4nk.nexnote.ui.screen.editor

import androidx.compose.runtime.Immutable
import io.github.r0x4nk.nexnote.util.SearchUtils

/**
 * Keeps in-note search deterministic and independent from Compose rendering.
 */
@Immutable
internal data class NoteSearchState(
    val isActive: Boolean = false,
    val query: String = "",
    val matches: List<IntRange> = emptyList(),
    val currentIndex: Int = 0,
    val navigationRequest: Int = 0,
    private val awaitingResults: Boolean = false,
    private val pendingStep: Int = 0
) {
    val hasQuery: Boolean get() = query.isNotBlank()
    val hasMatches: Boolean get() = matches.isNotEmpty()
    val currentMatch: IntRange? get() = matches.getOrNull(currentIndex)
    val resultLabel: String
        get() = when {
            !hasQuery || awaitingResults -> ""
            !hasMatches -> "0/0"
            else -> "${currentIndex + 1}/${matches.size}"
        }

    fun open(): NoteSearchState = copy(isActive = true)

    fun close(): NoteSearchState = Empty

    fun updateQuery(newQuery: String): NoteSearchState =
        if (newQuery == query) this else NoteSearchState(
            isActive = isActive,
            query = newQuery,
            awaitingResults = newQuery.isNotBlank()
        )

    fun findMatches(content: String): List<IntRange> =
        if (isActive && hasQuery) SearchUtils.findRanges(content, query) else emptyList()

    fun withMatches(results: List<IntRange>): NoteSearchState {
        val refreshed = copy(
            matches = results,
            currentIndex = currentIndexFor(results),
            awaitingResults = false,
            pendingStep = 0
        )
        return if (pendingStep == 0) refreshed else refreshed.navigate(pendingStep)
    }

    fun next(): NoteSearchState = navigate(1)

    fun previous(): NoteSearchState = navigate(-1)

    private fun navigate(step: Int): NoteSearchState {
        // The IME may submit before the background search completes.
        if (awaitingResults) return copy(pendingStep = step)
        if (!hasMatches) return this
        return copy(
            currentIndex = (currentIndex + step + matches.size) % matches.size,
            navigationRequest = navigationRequest + 1
        )
    }

    private fun currentIndexFor(refreshedMatches: List<IntRange>): Int {
        if (refreshedMatches.isEmpty()) return 0

        val preservedRangeIndex = currentMatch?.let { range ->
            refreshedMatches.binarySearchBy(range.first) { it.first }
        } ?: -1
        return when {
            preservedRangeIndex >= 0 -> preservedRangeIndex
            currentIndex in refreshedMatches.indices -> currentIndex
            else -> refreshedMatches.lastIndex
        }
    }

    companion object {
        val Empty = NoteSearchState()
    }
}
