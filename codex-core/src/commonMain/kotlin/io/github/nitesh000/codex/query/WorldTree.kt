package io.github.nitesh000.codex.query

import io.github.nitesh000.codex.model.Entity
import io.github.nitesh000.codex.model.EntityCategory
import io.github.nitesh000.codex.model.Fact
import io.github.nitesh000.codex.model.FactKind
import io.github.nitesh000.codex.model.Position
import kotlinx.serialization.Serializable

/** A place or group with what the reader knows to be inside it. */
@Serializable
public data class WorldNode(
    val entry: EntrySummary,
    val children: List<WorldNode>,
)

/**
 * The map of the world as known at a position: places and groups nested by their newest visible `PART_OF`
 * fact (village in a kingdom, kingdom in a lower realm, branch hall in a sect). It grows as the reader reads.
 */
public object WorldTree {
    public fun build(
        entities: Collection<Entity>,
        partOfFacts: List<Fact>,
        at: Position,
    ): List<WorldNode> {
        val nodes =
            entities
                .filter {
                    (it.category == EntityCategory.PLACE || it.category == EntityCategory.GROUP) && it.isVisibleAt(at)
                }.associateBy { it.id }
        val parent = HashMap<String, String>()
        partOfFacts
            .filter { it.kind == FactKind.PART_OF && it.position <= at }
            .sortedBy { it.position }
            .forEach { f ->
                val p = f.relatedEntityId
                if (p != null && f.entityId in nodes && p in nodes && p != f.entityId) parent[f.entityId] = p
            }
        // Drop links that would form a cycle (contradictory or confused extraction).
        for (id in parent.keys.toList()) {
            val seen = HashSet<String>()
            var cur: String? = id
            while (cur != null && seen.add(cur)) cur = parent[cur]
            if (cur != null) parent.remove(id)
        }
        val children = parent.entries.groupBy({ it.value }, { it.key })

        fun node(id: String): WorldNode =
            WorldNode(
                nodes.getValue(id).toSummary(at),
                children[id]
                    .orEmpty()
                    .map { nodes.getValue(it) }
                    .sortedBy { it.firstAppearance }
                    .map { node(it.id) },
            )
        return nodes.values
            .filter { it.id !in parent }
            .sortedBy { it.firstAppearance }
            .map { node(it.id) }
    }
}
