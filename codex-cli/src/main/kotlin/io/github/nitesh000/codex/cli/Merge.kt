package io.github.nitesh000.codex.cli

import io.github.nitesh000.codex.model.Entity
import io.github.nitesh000.codex.model.Fact
import io.github.nitesh000.codex.store.InMemoryCodexStore
import io.github.nitesh000.codex.text.Names

/**
 * Merges stores built independently for different chapter ranges (parallel CI shards) into one.
 * Entities that share any name are unified; positions keep the earliest values, so the result stays
 * spoiler-safe. Shards lose the cross-range name hints a single sequential run has, so this is an
 * approximation of sequential processing, good for evaluation.
 */
suspend fun merge(
    bookId: String,
    shards: List<InMemoryCodexStore>,
): InMemoryCodexStore {
    val entities = ArrayList<Entity>()
    val facts = ArrayList<Fact>()
    val processed = HashSet<Int>()
    shards.forEachIndexed { i, s ->
        val prefix = "s$i:"
        s.entities(bookId).forEach { entities += it.copy(id = prefix + it.id) }
        s.allFacts(bookId).forEach { f ->
            facts += f.copy(entityId = prefix + f.entityId, relatedEntityId = f.relatedEntityId?.let { prefix + it })
        }
        processed += s.processedChapters(bookId)
    }
    // Union-find over shared name keys.
    val parent = HashMap<String, String>()

    fun find(x: String): String {
        var r = x
        while (parent[r] != null && parent[r] != r) r = parent.getValue(r)
        return r
    }
    val byKey = HashMap<String, String>()
    for (e in entities.sortedBy { it.firstAppearance }) {
        parent.putIfAbsent(e.id, e.id)
        for (n in e.names) {
            val key = Names.key(n.name)
            val other = byKey[key]
            if (other == null) {
                byKey[key] = e.id
            } else if (find(other) != find(e.id)) {
                parent[find(e.id)] = find(other)
            }
        }
    }
    val groups = entities.groupBy { find(it.id) }
    val finalId = HashMap<String, String>()
    val used = HashSet<String>()
    val merged =
        groups.values.map { group ->
            val first = group.minBy { it.firstAppearance }
            var id = first.id.substringAfter(':')
            var n = 2
            while (!used.add(id)) id = first.id.substringAfter(':') + "-" + n++
            group.forEach { finalId[it.id] = id }
            val names =
                group
                    .flatMap { it.names }
                    .groupBy { Names.key(it.name) }
                    .values
                    .map {
                        it.minBy { n ->
                            n.since
                        }
                    }.sortedBy { it.since }
            first.copy(
                id = id,
                names = names,
                firstAppearance = group.minOf { it.firstAppearance },
                type =
                    first.type ?: group.firstNotNullOfOrNull { it.type },
            )
        }
    val out = InMemoryCodexStore()
    val remapped =
        facts
            .map { f ->
                f.copy(
                    entityId = finalId.getValue(f.entityId),
                    relatedEntityId =
                        f.relatedEntityId?.let {
                            finalId[it]
                        },
                    id = f.id.substringAfter(':'),
                )
            }.distinctBy { it.id + "|" + it.entityId }
    val byChapter = remapped.groupBy { it.position.chapter }
    var firstCommit = true
    for (ch in processed.sorted()) {
        out.commitChapter(bookId, ch, if (firstCommit) merged else emptyList(), byChapter[ch].orEmpty())
        firstCommit = false
    }
    return out
}
