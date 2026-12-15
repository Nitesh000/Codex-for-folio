package io.github.nitesh000.codex.model

import kotlinx.serialization.Serializable

/**
 * The text of one chapter, already split into paragraphs.
 *
 * The paragraph indices used here must be the same ones the reading app reports as the reader's position,
 * so both sides should split text the same way (see the `codex-epub` module for the EPUB rule).
 */
@Serializable
public data class ChapterText(
    val index: Int,
    val title: String? = null,
    val paragraphs: List<String>,
) {
    init {
        require(index >= 0) { "chapter index must be >= 0, was $index" }
    }

    /** Position of the last paragraph, or of paragraph 0 for an empty chapter. */
    public val lastPosition: Position get() = Position(index, (paragraphs.size - 1).coerceAtLeast(0))
}

/** Supplies chapters on demand, so a 2,000-chapter novel never has to sit in memory at once. */
public interface BookSource {
    /** Stable identifier for the book, used as the key in the [io.github.nitesh000.codex.store.CodexStore]. */
    public val bookId: String

    public suspend fun chapterCount(): Int

    public suspend fun chapter(index: Int): ChapterText

    /**
     * Index of the first chapter of the story itself. Front matter before it (title pages, and especially
     * "Characters" glossaries that list people the reader hasn't met yet) is never processed, because it would
     * leak later information into early positions. Defaults to 0.
     */
    public suspend fun firstStoryChapter(): Int = 0
}
