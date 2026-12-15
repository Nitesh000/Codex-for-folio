package io.github.nitesh000.codex.model

import kotlinx.serialization.Serializable

/**
 * A location in a book: a zero-based [chapter] index and a zero-based [paragraph] index inside it.
 *
 * Every fact and every name Codex knows is tagged with the position where it was revealed. The reader's
 * position is expressed the same way, and the single spoiler rule of Codex is:
 *
 * > something is visible to the reader if and only if its position is `<=` the reader's position.
 *
 * That gives "everything from chapters `0..N-1`, plus the current chapter up to the paragraph reached".
 */
@Serializable
public data class Position(
    val chapter: Int,
    val paragraph: Int,
) : Comparable<Position> {
    init {
        require(chapter >= 0) { "chapter must be >= 0, was $chapter" }
        require(paragraph >= 0) { "paragraph must be >= 0, was $paragraph" }
    }

    override fun compareTo(other: Position): Int =
        if (chapter != other.chapter) chapter.compareTo(other.chapter) else paragraph.compareTo(other.paragraph)

    /** True when something revealed at this position may be shown to a reader at [reader]. */
    public fun isVisibleAt(reader: Position): Boolean = this <= reader

    override fun toString(): String = "$chapter:$paragraph"

    public companion object {
        /** The very start of the book. */
        public val START: Position = Position(0, 0)

        /** A position past every paragraph of [chapter]: the reader has finished that chapter. */
        public fun endOf(chapter: Int): Position = Position(chapter, Int.MAX_VALUE)

        /** Parses the `"chapter:paragraph"` form produced by [toString]. */
        public fun parse(text: String): Position {
            val parts = text.trim().split(':')
            require(parts.size == 2) { "expected chapter:paragraph, was '$text'" }
            return Position(parts[0].trim().toInt(), parts[1].trim().toInt())
        }
    }
}
