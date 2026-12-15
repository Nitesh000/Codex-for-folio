package io.github.nitesh000.codex.extract

import io.github.nitesh000.codex.model.ChapterText
import io.github.nitesh000.codex.model.Entity
import io.github.nitesh000.codex.model.EntityCategory
import io.github.nitesh000.codex.model.Fact
import io.github.nitesh000.codex.model.FactKind
import io.github.nitesh000.codex.model.Position
import io.github.nitesh000.codex.model.TaggedName
import io.github.nitesh000.codex.text.Facts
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
        val surnames = surnameIndex(results)
        for ((chunk, result) in results) {
            for (e in result.entities) ingestEntity(chapter, chunk, e, mentions, surnames)
            for (ps in result.powerSystems) ingestPowerSystem(chapter, chunk, ps, mentions)
        }
        return IngestResult(changed.mapNotNull { entities[it] }, facts.values.toList())
    }

    // ---- entities -----------------------------------------------------------------------------------------

    /**
     * Full character names by their first word ("mu" -> "Mu Chen"), from this chapter's output and known
     * entities. Used to resolve "Brother Mu" / "Mu" to the only character it can mean.
     */
    private fun surnameIndex(results: List<Pair<Chunk, ExtractionResult>>): Map<String, Set<String>> {
        val full = LinkedHashSet<String>()
        entities.values.filter { it.category == EntityCategory.CHARACTER }.forEach { e -> e.names.forEach { full += it.name } }
        results.forEach { (_, r) ->
            r.entities.filter { EntityCategory.parse(it.category) == EntityCategory.CHARACTER }.forEach { full += normalize(it.name) }
        }
        val out = HashMap<String, MutableSet<String>>()
        for (n in full) {
            val words = n.split(' ').filter { it.isNotBlank() }
            if (words.size >= 2) out.getOrPut(Names.key(words[0])) { LinkedHashSet() } += n
        }
        return out
    }

    /** Cleans a model-written name and strips titles when the rest stays specific. */
    private fun normalize(raw: String): String = Names.stripTitle(Names.clean(raw))

    /**
     * Resolves a one-word name (or a title + one word, like "Brother Mu") to the single known full name that
     * starts with it. Returns `null` to drop a name that is too short or ambiguous to be useful.
     */
    private fun resolveShortName(
        name: String,
        surnames: Map<String, Set<String>>,
    ): String? {
        val core = Names.withoutTitle(name)
        if (core.split(' ').count { it.isNotBlank() } >= 2) return name
        val candidates = surnames[Names.key(core)].orEmpty()
        if (candidates.size == 1) return candidates.single()
        return if (core.length >= 3 || name != core) name else null
    }

    private fun ingestEntity(
        chapter: ChapterText,
        chunk: Chunk,
        e: ExtractedEntity,
        mentions: MentionIndex,
        surnames: Map<String, Set<String>>,
    ) {
        val written = normalize(e.name)
        if (!Names.isUsable(written)) return
        val parsed = EntityCategory.parse(e.category)
        // "Northern Spiritual Academy" is never a character, whatever the model says.
        val category = if (parsed == EntityCategory.CHARACTER) Names.categoryHint(e.name) ?: parsed else parsed
        val name = (if (category == EntityCategory.CHARACTER) resolveShortName(written, surnames) else written) ?: return
        val aliases =
            (e.aliases.map(::normalize) + Names.clean(e.name) + written)
                .filter { Names.isUsable(it) && Names.key(it) != Names.key(name) }
                .distinctBy(Names::key)
        // The name (or an alias) must actually occur in the chapter. This drops names the model invented or
        // echoed from the prompt, and anchors the first appearance to real text.
        val mentioned = (listOf(name) + aliases).filter { mentions.first(it) != null }
        if (mentioned.isEmpty() && resolve(name, category) == null) return
        val firstMention = mentioned.mapNotNull { mentions.first(it) }.minOrNull()
        val appearsAt = Position(chapter.index, firstMention ?: chunk.lastParagraph)

        val primaryId = resolve(name, category)
        val linkedIds = aliases.mapNotNull { resolve(it, category) }.filter { it != primaryId }.distinct()
        val id =
            when {
                primaryId != null -> primaryId
                linkedIds.size == 1 -> linkedIds.single()
                else -> create(name, category, e.type, appearsAt)
            }
        val identityLinks = if (primaryId == null && linkedIds.size == 1) emptyList() else linkedIds

        for (n in listOf(name) + aliases) {
            if (resolve(n, category).let { it != null && it != id }) continue
            val at = mentions.first(n)?.let { Position(chapter.index, it) } ?: continue
            addName(id, n, at)
        }
        noteAppearance(id, appearsAt, category, e.type)

        val minFactParagraph = firstMention ?: chunk.firstParagraph
        val displayName = entities.getValue(id).name
        var kept = 0
        for (f in e.facts) {
            if (kept >= MAX_FACTS_PER_ENTITY_PER_CHUNK) break
            val paragraph =
                f.paragraph
                    ?.takeIf { it in chunk.firstParagraph..chunk.lastParagraph }
                    ?.coerceAtLeast(minFactParagraph)
                    ?: chunk.lastParagraph
            val at = Position(chapter.index, paragraph)
            if (f.isLink || f.related != null) {
                if (ingestLink(id, displayName, category, f, at, chapter, mentions)) kept++
                continue
            }
            val text = cleanFactText(f.text, displayName, chunk) ?: continue
            var kind = FactKind.parse(f.kind)
            if (kind == FactKind.IDENTITY || kind == FactKind.STAGE_ORDER) kind = FactKind.DESCRIPTION
            addFact(id, at, kind, text, null, null)
            kept++
        }
        for (other in identityLinks) link(id, other, appearsAt)
    }

    /** Adds a link fact (member of, father of, part of...). Returns false if the target is not in the text. */
    private fun ingestLink(
        id: String,
        name: String,
        sourceCategory: EntityCategory,
        f: ExtractedFact,
        at: Position,
        chapter: ChapterText,
        mentions: MentionIndex,
    ): Boolean {
        var target = f.related?.let(::normalize)?.takeIf { Names.isUsable(it) && Names.key(it) != Names.key(name) } ?: return false
        val label = (f.kind ?: "related to").trim().lowercase().ifEmpty { "related to" }
        var sourceId = id
        var sourceName = name
        var sourceCat = sourceCategory
        // Small models often reverse membership: "Some Class: member of Mu Chen". Flip it.
        if (f.isLink && sourceCat.isCollective() && isMembership(label)) {
            val other = resolve(target, EntityCategory.CHARACTER)
            val otherCat = other?.let { entities.getValue(it).category } ?: Names.categoryHint(target) ?: EntityCategory.CHARACTER
            if (otherCat == EntityCategory.CHARACTER) {
                if (other == null && mentions.first(target) == null) return false
                val otherId = other ?: create(target, EntityCategory.CHARACTER, null, Position(chapter.index, mentions.first(target)!!))
                target = name
                sourceId = otherId
                sourceName = entities.getValue(otherId).name
                sourceCat = EntityCategory.CHARACTER
            }
        }
        val hint = Names.categoryHint(target)
        val guessedKind = if (f.isLink) linkKind(label, sourceCat, hint) else FactKind.parse(f.kind)
        val wanted = hint ?: targetCategory(guessedKind, label, sourceCat)
        val existing = resolve(target, wanted)
        // Ranks are values ("first", "Spirit Stage") unless a stage entity already exists.
        if (guessedKind == FactKind.RANK && (existing == null || entities.getValue(existing).category != EntityCategory.POWER_STAGE)) {
            if (Names.isOrdinal(target) || hint != null || existing != null || mentions.first(target) == null) {
                addFact(sourceId, at, FactKind.RANK, "$sourceName's rank: $target.", null, target)
                return true
            }
        }
        if (existing == null && mentions.first(target) == null) return false
        val targetId = existing ?: create(target, wanted, null, Position(chapter.index, mentions.first(target)!!))
        val targetCategory = entities.getValue(targetId).category
        val kind = if (f.isLink) linkKind(label, sourceCat, targetCategory) else guessedKind
        if (kind == FactKind.IDENTITY) {
            link(sourceId, targetId, at)
            return true
        }
        // "From", "in", "member of" only make sense pointing at a place or group, never at a person.
        if (targetCategory == EntityCategory.CHARACTER && kind in PLACE_KINDS) return false
        val targetName = entities.getValue(targetId).name
        val text = if (f.isLink || f.text.isBlank()) linkSentence(sourceName, label, kind, targetName) else f.text.trim()
        addFact(sourceId, at, kind, text, targetId, if (kind == FactKind.RELATIONSHIP) label else null)
        return true
    }

    /** "Tang Qian'er is a member of the Northern Spiritual Academy." rather than "Tang Qian'er: part of ...". */
    private fun linkSentence(
        subject: String,
        label: String,
        kind: FactKind,
        target: String,
    ): String {
        val rel =
            label
                .removePrefix("is ")
                .removePrefix("a ")
                .removePrefix("an ")
                .trim()
        val verb = rel.substringBefore(' ')
        val phrase =
            when {
                kind == FactKind.AFFILIATION && rel in setOf("part of", "in", "at", "from", "of") -> "is a member of"

                kind == FactKind.ORIGIN -> "is from"

                kind == FactKind.LOCATION && rel.split(' ').size == 1 -> "is in"

                rel in setOf("part of", "in", "at", "from", "inside", "within", "located in", "under") -> "is $rel"

                verb.endsWith("s") && !verb.endsWith("ss") -> rel

                // "uses", "knows", "wields"
                rel.endsWith(" of") || rel.endsWith(" to") || rel.endsWith(" with") -> "is ${article(rel)} $rel"

                else -> "is $rel"
            }
        return "$subject $phrase $target."
    }

    private fun article(word: String) = if (word.first().lowercaseChar() in "aeiou") "an" else "a"

    private fun EntityCategory.isCollective() = this == EntityCategory.GROUP || this == EntityCategory.PLACE

    private fun isMembership(label: String) = listOf("member", "belongs", "student", "disciple", "joined", "part of").any { it in label }

    private fun cleanFactText(
        raw: String,
        name: String,
        chunk: Chunk,
    ): String? {
        val text = raw.trim().replace(Regex("\\s+"), " ")
        if (text.length < 4 || text.length > MAX_FACT_CHARS) return null
        // Dialogue and quotes are not facts.
        if (text.any { it == '"' || it == '\u201C' || it == '\u201D' }) return null
        // A sentence copied from the passage that doesn't even name the subject is almost always noise.
        val key = Names.key(text)
        val nameKey = Names.key(name)
        // "Tang Qian'er is Tang Qian'er." says nothing.
        if (Facts.contentWords(text, name).isEmpty()) return null
        val firstWord = nameKey.substringBefore(' ')
        if (!key.contains(firstWord) && chunk.paragraphs.any { Names.key(it).contains(key) }) return null
        return text
    }

    private fun targetCategory(
        kind: FactKind,
        label: String,
        source: EntityCategory,
    ): EntityCategory =
        when (kind) {
            FactKind.AFFILIATION -> EntityCategory.GROUP
            FactKind.RANK -> EntityCategory.POWER_STAGE
            FactKind.LOCATION, FactKind.ORIGIN, FactKind.PART_OF -> EntityCategory.PLACE
            FactKind.ABILITY -> if ("wield" in label || "own" in label || "has" in label) EntityCategory.ITEM else EntityCategory.TECHNIQUE
            FactKind.IDENTITY -> source
            else -> EntityCategory.CHARACTER
        }

    /** Maps a free relation label to a fact kind, using the categories at both ends when known. */
    private fun linkKind(
        label: String,
        source: EntityCategory,
        target: EntityCategory?,
    ): FactKind {
        fun has(vararg words: String) = words.any { it in label }
        val sourceIsPlace = source == EntityCategory.PLACE || source == EntityCategory.GROUP
        return when {
            has("same as", "alias", "also known", "identity", "real name") -> {
                FactKind.IDENTITY
            }

            has("rank", "realm", "stage", "level", "cultivation", "tier") -> {
                FactKind.RANK
            }

            has("from", "born", "origin", "hometown", "native") -> {
                FactKind.ORIGIN
            }

            has("part of", "inside", "within", "region of", "under") && sourceIsPlace -> {
                FactKind.PART_OF
            }

            has("located", "lives", "live in", "stays", "currently", "located in") || label == "in" || label == "at" -> {
                if (sourceIsPlace) FactKind.PART_OF else FactKind.LOCATION
            }

            has("uses", "use", "knows", "practi", "wield", "learn", "own", "cultivates", "masters") -> {
                FactKind.ABILITY
            }

            target == EntityCategory.CHARACTER -> {
                FactKind.RELATIONSHIP
            }

            target == EntityCategory.GROUP -> {
                if (source == EntityCategory.GROUP) FactKind.PART_OF else FactKind.AFFILIATION
            }

            target == EntityCategory.PLACE -> {
                if (sourceIsPlace) FactKind.PART_OF else FactKind.LOCATION
            }

            target == EntityCategory.POWER_STAGE -> {
                FactKind.RANK
            }

            target == EntityCategory.TECHNIQUE || target == EntityCategory.ITEM -> {
                FactKind.ABILITY
            }

            has(
                "member",
                "joined",
                "serves",
                "works for",
                "belongs",
                "head of",
                "leader of",
                "elder of",
                "student of the",
                "disciple of the",
            ) -> {
                FactKind.AFFILIATION
            }

            else -> {
                FactKind.RELATIONSHIP
            }
        }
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
                .filter { Names.isUsable(it) && !Names.isOrdinal(it) && Names.categoryHint(it) == null }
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

    private companion object {
        val PLACE_KINDS = setOf(FactKind.ORIGIN, FactKind.LOCATION, FactKind.PART_OF, FactKind.AFFILIATION)
        const val MAX_FACTS_PER_ENTITY_PER_CHUNK = 6
        const val MAX_FACT_CHARS = 240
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
                    for (n in listOf(e.name) + e.aliases + e.facts.mapNotNull { it.related }) {
                        val clean = Names.clean(n)
                        names += clean
                        names += Names.stripTitle(clean)
                    }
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
