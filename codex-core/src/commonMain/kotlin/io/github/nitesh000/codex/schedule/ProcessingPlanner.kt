package io.github.nitesh000.codex.schedule

import io.github.nitesh000.codex.model.Position

/**
 * Decides which chapters to process next, so the model stays just ahead of the reader instead of processing a
 * whole book up front.
 *
 * Order: the chapter being read, then up to [lookahead] chapters after it, then (if [backfill]) earlier chapters
 * from the most recent backwards, so a reader who opens a book mid-way gets useful recent context first.
 */
public class ProcessingPlanner(
    public val lookahead: Int = 2,
) {
    init {
        require(lookahead >= 0)
    }

    public fun plan(
        reader: Position,
        chapterCount: Int,
        processed: Set<Int>,
        backfill: Boolean = true,
        firstChapter: Int = 0,
    ): List<Int> {
        if (chapterCount <= 0 || firstChapter >= chapterCount) return emptyList()
        val current = reader.chapter.coerceIn(firstChapter, chapterCount - 1)
        val ahead = (current..(current + lookahead).coerceAtMost(chapterCount - 1)).toList()
        val behind = if (backfill) (current - 1 downTo firstChapter).toList() else emptyList()
        return (ahead + behind).filter { it !in processed }
    }
}
