package io.github.nitesh000.codex.store

import io.github.nitesh000.codex.model.Entity
import io.github.nitesh000.codex.model.Fact
import io.github.nitesh000.codex.model.FactKind
import io.github.nitesh000.codex.model.Position
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Simple thread-safe store kept in memory, with JSON [snapshot]/[restore] for tools, tests and prototypes.
 * Apps with large books should use a database-backed [CodexStore].
 */
public class InMemoryCodexStore : CodexStore {
    private class BookData {
        val entities = LinkedHashMap<String, Entity>()
        val factsByEntity = HashMap<String, MutableList<Fact>>()
        val factsByChapter = HashMap<Int, List<Fact>>()
        val processed = HashSet<Int>()
        val descriptions = HashMap<String, MutableList<StoredDescription>>()
    }

    private val mutex = Mutex()
    private val books = HashMap<String, BookData>()

    private fun book(bookId: String) = books.getOrPut(bookId) { BookData() }

    override suspend fun entities(bookId: String): List<Entity> = mutex.withLock { book(bookId).entities.values.toList() }

    override suspend fun entity(
        bookId: String,
        entityId: String,
    ): Entity? = mutex.withLock { book(bookId).entities[entityId] }

    override suspend fun factsFor(
        bookId: String,
        entityId: String,
        upTo: Position,
    ): List<Fact> =
        mutex.withLock {
            book(bookId)
                .factsByEntity[entityId]
                .orEmpty()
                .filter { it.position <= upTo }
                .sortedBy { it.position }
        }

    override suspend fun factsOfKinds(
        bookId: String,
        kinds: Set<FactKind>,
        upTo: Position,
    ): List<Fact> =
        mutex.withLock {
            book(bookId)
                .factsByChapter
                .filterKeys { it <= upTo.chapter }
                .values
                .asSequence()
                .flatten()
                .filter { it.kind in kinds && it.position <= upTo }
                .sortedBy { it.position }
                .toList()
        }

    override suspend fun factsPointingAt(
        bookId: String,
        entityId: String,
        upTo: Position,
    ): List<Fact> =
        mutex.withLock {
            book(bookId)
                .factsByChapter
                .filterKeys { it <= upTo.chapter }
                .values
                .asSequence()
                .flatten()
                .filter { it.relatedEntityId == entityId && it.position <= upTo }
                .sortedBy { it.position }
                .toList()
        }

    override suspend fun processedChapters(bookId: String): Set<Int> = mutex.withLock { book(bookId).processed.toSet() }

    override suspend fun commitChapter(
        bookId: String,
        chapter: Int,
        entities: List<Entity>,
        facts: List<Fact>,
    ): Unit =
        mutex.withLock {
            val data = book(bookId)
            entities.forEach { data.entities[it.id] = it }
            data.factsByChapter.remove(chapter)?.forEach { old ->
                data.factsByEntity[old.entityId]?.removeAll { it.id == old.id }
            }
            data.factsByChapter[chapter] = facts.toList()
            facts.forEach { data.factsByEntity.getOrPut(it.entityId) { mutableListOf() } += it }
            data.processed += chapter
        }

    override suspend fun latestDescription(
        bookId: String,
        entityId: String,
        upTo: Position,
    ): StoredDescription? =
        mutex.withLock {
            book(bookId)
                .descriptions[entityId]
                .orEmpty()
                .filter { it.position <= upTo }
                .maxByOrNull { it.position }
        }

    override suspend fun putDescription(
        bookId: String,
        description: StoredDescription,
    ): Unit =
        mutex.withLock {
            val list = book(bookId).descriptions.getOrPut(description.entityId) { mutableListOf() }
            list.removeAll { it.position == description.position }
            list += description
        }

    override suspend fun deleteDescriptions(
        bookId: String,
        entityId: String,
    ) {
        mutex.withLock { book(bookId).descriptions.remove(entityId) }
    }

    override suspend fun clear(bookId: String): Unit =
        mutex.withLock {
            books.remove(bookId)
            Unit
        }

    /** Every fact stored for a book, ordered by position. For tools (export, merge, statistics). */
    public suspend fun allFacts(bookId: String): List<Fact> =
        mutex.withLock {
            book(bookId)
                .factsByChapter.values
                .flatten()
                .sortedBy { it.position }
        }

    /** Serialises one book's data to JSON. */
    public suspend fun snapshot(bookId: String): String =
        mutex.withLock {
            val data = book(bookId)
            json.encodeToString(
                Snapshot.serializer(),
                Snapshot(
                    entities = data.entities.values.toList(),
                    facts =
                        data.factsByChapter.values
                            .flatten()
                            .sortedBy { it.position },
                    processedChapters = data.processed.sorted(),
                    descriptions = data.descriptions.values.flatten(),
                ),
            )
        }

    /** Replaces one book's data with a [snapshot]. */
    public suspend fun restore(
        bookId: String,
        snapshotJson: String,
    ): Unit =
        mutex.withLock {
            val snap = json.decodeFromString(Snapshot.serializer(), snapshotJson)
            val data = BookData()
            snap.entities.forEach { data.entities[it.id] = it }
            snap.facts.groupBy { it.position.chapter }.forEach { (ch, list) -> data.factsByChapter[ch] = list }
            snap.facts.forEach { data.factsByEntity.getOrPut(it.entityId) { mutableListOf() } += it }
            data.processed += snap.processedChapters
            snap.descriptions.forEach { data.descriptions.getOrPut(it.entityId) { mutableListOf() } += it }
            books[bookId] = data
        }

    @Serializable
    private data class Snapshot(
        val version: Int = 1,
        val entities: List<Entity>,
        val facts: List<Fact>,
        val processedChapters: List<Int>,
        val descriptions: List<StoredDescription> = emptyList(),
    )

    private companion object {
        val json =
            Json {
                prettyPrint = true
                ignoreUnknownKeys = true
            }
    }
}
