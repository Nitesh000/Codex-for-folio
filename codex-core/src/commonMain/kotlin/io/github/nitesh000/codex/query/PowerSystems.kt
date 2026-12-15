package io.github.nitesh000.codex.query

import io.github.nitesh000.codex.model.Entity
import io.github.nitesh000.codex.model.EntityCategory
import io.github.nitesh000.codex.model.Fact
import io.github.nitesh000.codex.model.FactKind
import io.github.nitesh000.codex.model.Position
import kotlinx.serialization.Serializable

/** One power system as known at a position, stages ordered from lowest to highest. */
@Serializable
public data class PowerSystem(
    val name: String,
    val stages: List<EntrySummary>,
)

/**
 * Builds ordered power systems from visible `STAGE_ORDER` facts. Novels reveal ranks piecemeal ("above Qi
 * Condensation lies Foundation Establishment", much later "...and above that, Core Formation"), so every
 * "A is below B" edge is kept and the stages are topologically sorted. Stages with no known order keep the
 * order in which the reader met them.
 */
public object PowerSystems {
    public fun build(
        entities: Collection<Entity>,
        orderFacts: List<Fact>,
        at: Position,
    ): List<PowerSystem> {
        val stages = entities.filter { it.category == EntityCategory.POWER_STAGE && it.isVisibleAt(at) }
        if (stages.isEmpty()) return emptyList()
        val byId = stages.associateBy { it.id }
        val edges =
            orderFacts.filter {
                it.kind == FactKind.STAGE_ORDER && it.position <= at && it.entityId in byId && it.relatedEntityId in byId
            }
        // A stage belongs to the system it was first named in; edges can pull typeless stages in.
        val systemOf = HashMap<String, String>()
        stages.forEach { s -> s.type?.let { systemOf[s.id] = it } }
        edges.forEach { e ->
            val sys = e.value ?: systemOf[e.entityId] ?: systemOf[e.relatedEntityId!!]
            if (sys != null) {
                systemOf.putIfAbsent(e.entityId, sys)
                systemOf.putIfAbsent(e.relatedEntityId!!, sys)
            }
        }
        val groups = stages.groupBy { systemOf[it.id] ?: "Power levels" }
        return groups
            .map { (name, members) ->
                val ids = members.map { it.id }.toSet()
                val inner = edges.filter { it.entityId in ids && it.relatedEntityId in ids }
                val sorted = topoSort(members.sortedBy { it.firstAppearance }, inner)
                PowerSystem(name, sorted.map { it.toSummary(at) })
            }.sortedBy { sys -> sys.stages.minOf { it.firstAppearance } }
    }

    private fun topoSort(
        nodes: List<Entity>,
        edges: List<Fact>,
    ): List<Entity> {
        val index = nodes.withIndex().associate { it.value.id to it.index }
        val out = HashMap<String, MutableSet<String>>()
        val indegree = HashMap<String, Int>()
        nodes.forEach { indegree[it.id] = 0 }
        for (e in edges) {
            val from = e.entityId
            val to = e.relatedEntityId ?: continue
            if (from == to) continue
            if (out.getOrPut(from) { LinkedHashSet() }.add(to)) indegree[to] = indegree.getValue(to) + 1
        }
        val result = ArrayList<Entity>()
        val remaining = nodes.toMutableList()
        while (remaining.isNotEmpty()) {
            // Lowest-indegree node, earliest met first. A cycle (contradictory text) is broken the same way.
            val next = remaining.minWith(compareBy<Entity>({ indegree.getValue(it.id) }, { index.getValue(it.id) }))
            remaining.remove(next)
            result += next
            out[next.id]?.forEach { indegree[it] = indegree.getValue(it) - 1 }
            indegree[next.id] = Int.MAX_VALUE / 2
        }
        return result
    }
}

internal fun Entity.toSummary(at: Position): EntrySummary = EntrySummary(id, displayNameAt(at) ?: name, category, type, firstAppearance)
