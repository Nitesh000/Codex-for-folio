package io.github.nitesh000.codex.extract

import io.github.nitesh000.codex.model.ChapterText
import io.github.nitesh000.codex.model.Entity
import io.github.nitesh000.codex.model.EntityCategory
import io.github.nitesh000.codex.model.Fact
import io.github.nitesh000.codex.model.FactKind
import io.github.nitesh000.codex.model.Position
import io.github.nitesh000.codex.model.TaggedName
import io.github.nitesh000.codex.text.Hashing
import io.github.nitesh000.codex.text.NameMatcher
import io.github.nitesh000.codex.text.Names

/** Entities to insert/replace and facts to store for one chapter. */
public data class IngestResult(
    val entities: List<Entity>,
    val facts: List<Fact>,
)

/**
 * Reconciles model output for one chapter with what Codex already knows.
 *
 * Spoiler safety is enforced here, where positions are assigned:
 * - a fact gets the paragraph the model cited only if it lies inside the chunk that was shown to the model and
 *   not before the entity is first mentioned in the chapter; otherwise it gets the last paragraph of the chunk.
 *   Being late is harmless, being early would be a spoiler.
 * - a new entity's first appearance is the first paragraph where any of its names occurs in the text.
 * - a new name for an existing entity is tagged with where that name first occurs.
 * - two entities that were already known separately are never merged; an `IDENTITY` fact links them from the
 *   reveal onward, so "the masked man" does not inherit the hero's history before the reveal.
 *
 * Chapters may be ingested in any order (Codex backfills earlier chapters after the reader's current one),
 * so earlier positions always win for first appearances and names.
 */
public class ChapterIngestor(
    existing: Collection<Entity>,
) {
    private val entities = LinkedHashMap<String, Entity>()
    private val changed = LinkedHashSet<String>()
    private val idsByKey = HashMap<String, MutableList<String>>()
    private val facts = LinkedHashMap<String, Fact>()

    init {
        existing.forEach { e ->
            entities[e.id] = e
            e.names.forEach { indexName(it.name, e.id) }
        }
    }

    public fun ingest(
        chapter: ChapterText,
        results: List<Pair<Chunk, ExtractionResult>>,
    ): IngestResult {
        val mentions = MentionIndex(chapter, results)
        for ((chunk, result) in results) {
            for (e in result.entities) ingestEntity(chapter, chunk, e, mentions)
            for (ps in result.powerSystems) ingestPowerSystem(chapter, chunk, ps, mentions)
        }
        return IngestResult(changed.mapNotNull { entities[it] }, facts.values.toList())
    }

    // ---- entities -----------------------------------------------------------------------------------------

    private fun ingestEntity(
        chapter: ChapterText,
        chunk: Chunk,
        e: ExtractedEntity,
        mentions: MentionIndex,
    ) {
        val name = Names.clean(e.name)
        if (!Names.isUsable(name)) return
        val category = EntityCategory.parse(e.category)
        val aliases = e.aliases.map(Names::clean).filter { Names.isUsable(it) && Names.key(it) != Names.key(name) }
        val allNames = listOf(name) + aliases
        val firstMention = allNames.mapNotNull { mentions.first(it) }.minOrNull()
        val citedParagraphs =
            e.facts.mapNotNull { f ->
                f.paragraph?.takeIf {
                    it in
                        chunk.firstParagraph..chunk.lastParagraph
                }
            }
        val appearsAt = Position(chapter.index, firstMention ?: citedParagraphs.minOrNull() ?: chunk.lastParagraph)

        val primaryId = resolve(name, category)
        // Aliases that already belong to a *different* known entity: an identity reveal, not a merge.
        val linkedIds = aliases.mapNotNull { resolve(it, category) }.filter { it != primaryId }.distinct()
        val id =
            when {
                primaryId != null -> primaryId

                linkedIds.size == 1 -> linkedIds.single()

                // new name for something we already know
                else -> create(name, category, e.type, appearsAt)
            }
        val identityLinks = if (primaryId == null && linkedIds.size == 1) emptyList() else linkedIds

        // Names, each tagged with where it is first mentioned (or where the entity appears, if never mentioned).
        for (n in allNames) {
            if (resolve(n, category).let { it != null && it != id }) continue
            val at = mentions.first(n)?.let { Position(chapter.index, it) } ?: appearsAt
            addName(id, n, at)
        }
        noteAppearance(id, appearsAt, category, e.type)

        val minFactParagraph = firstMention ?: chunk.firstParagraph
        for (f in e.facts) {
            val text = f.text.trim()
            if (text.isEmpty()) continue
            val kind = FactKind.parse(f.kind)
            val paragraph =
                f.paragraph
                    ?.takeIf { it in chunk.firstParagraph..chunk.lastParagraph }
                    ?.coerceAtLeast(minFactParagraph)
                    ?: chunk.lastParagraph
            val at = Position(chapter.index, paragraph)
            val related =
                f.related
                    ?.let(
                        Names::clean,
                    )?.takeIf { Names.isUsable(it) && Names.key(it) != Names.key(name) }
            val relatedId = related?.let { resolveOrStub(it, kind, category, chapter, chunk, at, mentions) }
            if (kind == FactKind.IDENTITY && relatedId != null) {
                link(id, relatedId, at)
                continue
            }
            addFact(id, at, kind, text, relatedId, related)
        }
        for (other in identityLinks) link(id, other, appearsAt)
    }

    private fun ingestPowerSystem(
        chapter: ChapterText,
        chunk: Chunk,
        ps: ExtractedPowerSystem,
        mentions: MentionIndex,
    ) {
        val system = Names.clean(ps.name).ifBlank { "Power system" }
        val stages =
            ps.stages
                .map(Names::clean)
                .filter(Names::isUsable)
                .distinctBy(Names::key)
        if (stages.isEmpty()) return
        val cited = ps.paragraph?.takeIf { it in chunk.firstParagraph..chunk.lastParagraph }
        val ids =
            stages.map { stage ->
                val p = mentions.first(stage) ?: cited ?: chunk.lastParagraph
                val at = Position(chapter.index, p)
                val id =
                    resolve(stage, EntityCategory.POWER_STAGE) ?: create(stage, EntityCategory.POWER_STAGE, system, at)
                addName(id, stage, at)
                noteAppearance(id, at, EntityCategory.POWER_STAGE, system)
                id to p
            }
        for (k in 0 until ids.size - 1) {
            val (lowId, lowP) = ids[k]
            val (highId, highP) = ids[k + 1]
            // The order is known only once both stages have been mentioned.
            val at = Position(chapter.index, maxOf(lowP, highP))
            val lowName = entities.getValue(lowId).name
            val highName = entities.getValue(highId).name
            addFact(lowId, at, FactKind.STAGE_ORDER, "$lowName is below $highName.", highId, system)
        }
    }

    // ---- helpers ------------------------------------------------------------------------------------------

    private fun resolve(
        name: String,
        preferred: EntityCategory,
    ): String? {
        val ids = idsByKey[Names.key(name)] ?: return null
        return ids.firstOrNull { entities[it]?.category == preferred } ?: ids.first()
    }

    private fun resolveOrStub(
        name: String,
        kind: FactKind,
        sourceCategory: EntityCategory,
        chapter: ChapterText,
        chunk: Chunk,
        factAt: Position,
        mentions: MentionIndex,
    ): String {
        val category =
            when (kind) {
                FactKind.AFFILIATION -> EntityCategory.GROUP
                FactKind.RANK -> EntityCategory.POWER_STAGE
                FactKind.LOCATION, FactKind.ORIGIN, FactKind.PART_OF -> EntityCategory.PLACE
                FactKind.RELATIONSHIP -> EntityCategory.CHARACTER
                FactKind.IDENTITY -> sourceCategory
                else -> EntityCategory.CONCEPT
            }
        resolve(name, category)?.let { return it }
        val at = mentions.first(name)?.let { Position(chapter.index, it) } ?: factAt
        return create(name, category, null, at)
    }

    private fun create(
        name: String,
        category: EntityCategory,
        type: String?,
        at: Position,
    ): String {
        val base = Names.slug(name)
        var id = base
        var n = 2
        while (entities.containsKey(id)) id = "$base-${n++}"
        entities[id] = Entity(id, category, type?.trim()?.takeIf { it.isNotEmpty() }, listOf(TaggedName(name, at)), at)
        changed += id
        indexName(name, id)
        return id
    }

    private fun addName(
        id: String,
        name: String,
        at: Position,
    ) {
        val e = entities.getValue(id)
        val key = Names.key(name)
        val existing = e.names.indexOfFirst { Names.key(it.name) == key }
        val names =
            when {
                existing < 0 -> e.names + TaggedName(name, at)
                e.names[existing].since > at -> e.names.toMutableList().also { it[existing] = TaggedName(name, at) }
                else -> return
            }
        // Earliest first: the first name the reader meets is the display name.
        entities[id] = e.copy(names = names.sortedBy { it.since })
        changed += id
        indexName(name, id)
    }

    private fun noteAppearance(
        id: String,
        at: Position,
        category: EntityCategory,
        type: String?,
    ) {
        val e = entities.getValue(id)
        val cleanType = type?.trim()?.takeIf { it.isNotEmpty() }
        val updated =
            when {
                // An earlier chapter (backfill) defines how the entity is first presented.
                at < e.firstAppearance -> {
                    e.copy(
                        firstAppearance = at,
                        type = cleanType ?: e.type,
                        category =
                            if (e.category ==
                                EntityCategory.CONCEPT
                            ) {
                                category
                            } else {
                                e.category
                            },
                    )
                }

                e.type == null && cleanType != null -> {
                    e.copy(type = cleanType)
                }

                e.category == EntityCategory.CONCEPT && category != EntityCategory.CONCEPT -> {
                    e.copy(category = category)
                }

                else -> {
                    return
                }
            }
        entities[id] = updated
        changed += id
    }

    private fun link(
        a: String,
        b: String,
        at: Position,
    ) {
        val an = entities.getValue(a).name
        val bn = entities.getValue(b).name
        addFact(a, at, FactKind.IDENTITY, "$an is revealed to be $bn.", b, null)
        addFact(b, at, FactKind.IDENTITY, "$bn is revealed to be $an.", a, null)
    }

    private fun addFact(
        entityId: String,
        at: Position,
        kind: FactKind,
        text: String,
        relatedId: String?,
        value: String?,
    ) {
        val dedupe = Hashing.fnv1a64(entityId, kind.name, relatedId ?: "", Names.key(text))
        val existing = facts[dedupe]
        if (existing != null && existing.position <= at) return
        val id = "$entityId@$at#${dedupe.takeLast(8)}"
        facts[dedupe] =
            Fact(
                id,
                entityId,
                at,
                kind,
                text,
                relatedId,
                value?.takeIf {
                    relatedId == null ||
                        kind == FactKind.STAGE_ORDER
                },
            )
    }

    private fun indexName(
        name: String,
        id: String,
    ) {
        val list = idsByKey.getOrPut(Names.key(name)) { mutableListOf() }
        if (id !in list) list += id
    }

    /** Where each name extracted for this chapter actually occurs in the chapter text, found in one pass. */
    private class MentionIndex(
        chapter: ChapterText,
        results: List<Pair<Chunk, ExtractionResult>>,
    ) {
        private val paragraphsByKey = HashMap<String, MutableList<Int>>()

        init {
            val names = LinkedHashSet<String>()
            for ((_, r) in results) {
                for (e in r.entities) {
                    names += Names.clean(e.name)
                    e.aliases.forEach { names += Names.clean(it) }
                    e.facts.forEach { f -> f.related?.let { names += Names.clean(it) } }
                }
                r.powerSystems.forEach { ps -> ps.stages.forEach { names += Names.clean(it) } }
            }
            val usable = names.filter(Names::isUsable)
            if (usable.isNotEmpty()) {
                val matcher = NameMatcher(usable.map { it to Names.key(it) })
                chapter.paragraphs.forEachIndexed { i, p ->
                    for (m in matcher.find(p)) {
                        val list = paragraphsByKey.getOrPut(m.entityId) { mutableListOf() }
                        if (list.lastOrNull() != i) list += i
                    }
                }
            }
        }

        /** First paragraph of the chapter whose text contains [name], if any. */
        fun first(name: String): Int? = paragraphsByKey[Names.key(name)]?.first()
    }
}
