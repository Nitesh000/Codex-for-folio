package io.github.nitesh000.codex.schedule

import io.github.nitesh000.codex.model.Position

/**
 * Decides which chapters to process next, so the model stays just ahead of the reader instead of processing a
 * whole book up front.
 *
 * With [backfill], every chapter from the start up to [lookahead] chapters past the reader, in story order: an
 * entry is only as good as the chapters before it, and names learned early help match the later ones. Without
 * it, only the chapter being read and the [lookahead] after it.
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
        val last = (current + lookahead).coerceAtMost(chapterCount - 1)
        val from = if (backfill) firstChapter else current
        return (from..last).filter { it !in processed }
    }
}
