package io.github.nitesh000.codex.extract

import io.github.nitesh000.codex.model.ChapterText

/** A slice of one chapter that fits in the model's context. Paragraph numbers keep their chapter-wide values. */
public data class Chunk(
    val chapter: Int,
    val firstParagraph: Int,
    val paragraphs: List<String>,
) {
    val lastParagraph: Int get() = firstParagraph + paragraphs.size - 1
}

/**
 * Splits a chapter into chunks of at most [maxChars] characters along paragraph boundaries. A single paragraph
 * longer than the budget becomes its own chunk (truncated only by the model, never mid-sentence here).
 */
public object Chunker {
    public fun chunk(
        chapter: ChapterText,
        maxChars: Int,
    ): List<Chunk> {
        require(maxChars > 0)
        val out = ArrayList<Chunk>()
        var start = 0
        var size = 0
        val current = ArrayList<String>()
        chapter.paragraphs.forEachIndexed { i, p ->
            val cost = p.length + 8 // "[123] " prefix and newline
            if (current.isNotEmpty() && size + cost > maxChars) {
                out += Chunk(chapter.index, start, current.toList())
                current.clear()
                size = 0
                start = i
            }
            current += p
            size += cost
        }
        if (current.isNotEmpty()) out += Chunk(chapter.index, start, current.toList())
        return out
    }
}
