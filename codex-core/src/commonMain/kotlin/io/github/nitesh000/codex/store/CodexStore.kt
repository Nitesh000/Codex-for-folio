package io.github.nitesh000.codex.store

import io.github.nitesh000.codex.model.Entity
import io.github.nitesh000.codex.model.Fact
import io.github.nitesh000.codex.model.FactKind
import io.github.nitesh000.codex.model.Position

/**
 * Persistence for everything Codex learns about books. Every finished chapter is committed once, so nothing
 * is ever processed twice.
 *
 * Queries are deliberately narrow (one entity, up to a position) so a database-backed implementation
 * (Room/SQLite on Android) can answer them from indexes without loading a whole 2,000-chapter book.
 * Implementations must be safe to call from multiple coroutines.
 */
public interface CodexStore {
    /** All entities of a book (identity data only; small even for huge books). */
    public suspend fun entities(bookId: String): List<Entity>

    public suspend fun entity(
        bookId: String,
        entityId: String,
    ): Entity?

    /** Facts about one entity whose position is `<= upTo`, ordered by position. */
    public suspend fun factsFor(
        bookId: String,
        entityId: String,
        upTo: Position,
    ): List<Fact>

    /** Facts of the given kinds, across the book, whose position is `<= upTo`. Used for trees and power systems. */
    public suspend fun factsOfKinds(
        bookId: String,
        kinds: Set<FactKind>,
        upTo: Position,
    ): List<Fact>

    /** Facts that point at [entityId] through [Fact.relatedEntityId] (who is in this sect, who is this one's master). */
    public suspend fun factsPointingAt(
        bookId: String,
        entityId: String,
        upTo: Position,
    ): List<Fact>

    /**
     * Every fact noted in [chapter] whose position is `<= upTo`, ordered by position: the raw notes Codex took
     * while reading that chapter. Database-backed stores should override this with an indexed query.
     */
    public suspend fun factsInChapter(
        bookId: String,
        chapter: Int,
        upTo: Position,
    ): List<Fact> =
        if (chapter > upTo.chapter) {
            emptyList()
        } else {
            factsOfKinds(bookId, FactKind.entries.toSet(), upTo).filter { it.position.chapter == chapter }.sortedBy { it.position }
        }

    /** Chapter indices that have been fully processed. */
    public suspend fun processedChapters(bookId: String): Set<Int>

    /**
     * Atomically stores the result of processing one chapter: inserts or replaces [entities], replaces every
     * fact previously stored for [chapter] with [facts], and marks the chapter as processed.
     */
    public suspend fun commitChapter(
        bookId: String,
        chapter: Int,
        entities: List<Entity>,
        facts: List<Fact>,
    )

    /**
     * The most recent rewritten description of [entityId] generated at a position `<= upTo`. Codex grows
     * descriptions from the previous one instead of starting over, so only the latest per position is needed.
     */
    public suspend fun latestDescription(
        bookId: String,
        entityId: String,
        upTo: Position,
    ): StoredDescription?

    public suspend fun putDescription(
        bookId: String,
        description: StoredDescription,
    )

    /**
     * Forgets every stored description of [entityId], so the next one is written from its facts afresh rather
     * than grown from an old text. Called after an entry is corrected. Stores that keep descriptions should
     * override it; the default keeps them, and a newer description still takes their place from its position on.
     */
    public suspend fun deleteDescriptions(
        bookId: String,
        entityId: String,
    ) {}

    /** Removes everything stored for a book. */
    public suspend fun clear(bookId: String)
}

/**
 * A model-written description of an entity.
 *
 * @property position position of the newest fact it was written from; it reveals nothing past this point.
 * @property factsKey hash of the exact facts (and prompt version) it was written from.
 */
@kotlinx.serialization.Serializable
public data class StoredDescription(
    val entityId: String,
    val position: Position,
    val factsKey: String,
    val text: String,
)
