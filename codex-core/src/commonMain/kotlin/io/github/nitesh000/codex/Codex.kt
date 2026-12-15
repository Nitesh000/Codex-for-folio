package io.github.nitesh000.codex

import io.github.nitesh000.codex.extract.ChapterIngestor
import io.github.nitesh000.codex.extract.Chunk
import io.github.nitesh000.codex.extract.Chunker
import io.github.nitesh000.codex.extract.ExtractionParser
import io.github.nitesh000.codex.extract.ExtractionResult
import io.github.nitesh000.codex.extract.Prompts
import io.github.nitesh000.codex.llm.LlmEngine
import io.github.nitesh000.codex.llm.LlmRequest
import io.github.nitesh000.codex.model.BookSource
import io.github.nitesh000.codex.model.ChapterText
import io.github.nitesh000.codex.model.Entity
import io.github.nitesh000.codex.model.EntityCategory
import io.github.nitesh000.codex.model.FactKind
import io.github.nitesh000.codex.model.Position
import io.github.nitesh000.codex.query.CodexEntry
import io.github.nitesh000.codex.query.Describer
import io.github.nitesh000.codex.query.Description
import io.github.nitesh000.codex.query.DescriptionSource
import io.github.nitesh000.codex.query.EntryLink
import io.github.nitesh000.codex.query.EntrySummary
import io.github.nitesh000.codex.query.PowerSystem
import io.github.nitesh000.codex.query.PowerSystems
import io.github.nitesh000.codex.query.Supersession
import io.github.nitesh000.codex.query.WorldNode
import io.github.nitesh000.codex.query.WorldTree
import io.github.nitesh000.codex.query.toSummary
import io.github.nitesh000.codex.schedule.ProcessingPlanner
import io.github.nitesh000.codex.store.CodexStore
import io.github.nitesh000.codex.store.StoredDescription
import io.github.nitesh000.codex.text.NameMatcher
import io.github.nitesh000.codex.text.Names
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable

/** Progress of background processing. */
public sealed interface ProcessingEvent {
    public val bookId: String
    public val chapter: Int

    public data class ChunkDone(
        override val bookId: String,
        override val chapter: Int,
        val chunk: Int,
        val chunks: Int,
    ) : ProcessingEvent

    public data class ChapterDone(
        override val bookId: String,
        override val chapter: Int,
        val entities: Int,
        val facts: Int,
    ) : ProcessingEvent
}

/** The browsable Codex for one book at one reading position. Nothing in it was revealed after [at]. */
public data class CodexIndex(
    val at: Position,
    val characters: List<EntrySummary>,
    val world: List<WorldNode>,
    val powerSystems: List<PowerSystem>,
    val techniques: List<EntrySummary>,
    val items: List<EntrySummary>,
    val concepts: List<EntrySummary>,
    /**
     * Who belongs to each group, as far as the reader knows: group id to the ids of the characters with a
     * visible affiliation to it, in the order the reader met them. Lets a browser file characters under
     * their sect, clan or faction.
     */
    val members: Map<String, List<String>> = emptyMap(),
)

/** One raw note Codex took while reading: what it noticed, about whom, and exactly where. */
@Serializable
public data class CodexNote(
    val entry: EntrySummary,
    val kind: FactKind,
    val text: String,
    val position: Position,
)

/**
 * Codex: a spoiler-free knowledge engine for novels.
 *
 * Feed it chapters ([processChapter] / [processAhead]); ask it about entities as of a reading position
 * ([entry], [describe], [index], [lookup]). Every answer only contains what was revealed at or before that
 * position. Codex has no UI and no platform dependencies: the host supplies the [store] and the [llm].
 *
 * @param llm the model used to extract facts and write descriptions. May be `null`, in which case nothing can be
 *   processed but stored knowledge can still be queried and template descriptions are used.
 */
public class Codex(
    private val store: CodexStore,
    private val llm: LlmEngine?,
    private val config: CodexConfig = CodexConfig(),
) {
    private val planner = ProcessingPlanner(config.lookahead)
    private val bookLocks = HashMap<String, Mutex>()
    private val locksGuard = Mutex()

    private suspend fun lockFor(bookId: String): Mutex = locksGuard.withLock { bookLocks.getOrPut(bookId) { Mutex() } }

    // ---- processing ---------------------------------------------------------------------------------------

    /** How many passages (model calls) [chapter] is read in. */
    public fun passagesIn(chapter: ChapterText): Int = Chunker.chunk(chapter, config.chunkChars(llm?.contextTokens ?: 4096)).size

    /**
     * Extracts and stores everything [chapter] reveals. A chapter that was already processed is skipped unless
     * [force] is set, so nothing is ever processed twice. Returns `false` if it was skipped.
     */
    public suspend fun processChapter(
        bookId: String,
        chapter: ChapterText,
        force: Boolean = false,
        onEvent: (ProcessingEvent) -> Unit = {},
    ): Boolean = processChapters(bookId, listOf(chapter), force, onEvent).isNotEmpty()

    /**
     * Extracts and stores [chapters] (in the order given), handing all their passages to the model at once so an
     * engine with [LlmEngine.parallelism] above one can read several together. Each chapter is saved as soon as
     * it and every chapter before it in the list are done. Already processed chapters are skipped unless [force]
     * is set. Returns the chapters processed.
     */
    public suspend fun processChapters(
        bookId: String,
        chapters: List<ChapterText>,
        force: Boolean = false,
        onEvent: (ProcessingEvent) -> Unit = {},
    ): List<Int> {
        val model = checkNotNull(llm) { "Codex was created without an LlmEngine; it can only answer queries." }
        return lockFor(bookId).withLock {
            val processed = store.processedChapters(bookId)
            val todo = chapters.filter { force || it.index !in processed }.distinctBy { it.index }
            if (todo.isEmpty()) return@withLock emptyList()
            val known = NameMatcher(store.entities(bookId).flatMap { e -> e.names.map { it.name to e.id } })
            val chunkChars = config.chunkChars(model.contextTokens)
            val outputTokens = config.outputTokens(model.contextTokens)

            class Job(
                val chapter: Int,
                val chunk: Chunk,
                val request: LlmRequest,
            )
            val chunksOf = todo.map { Chunker.chunk(it, chunkChars) }
            val jobs =
                todo.flatMapIndexed { c, ch ->
                    chunksOf[c].map { chunk ->
                        Job(c, chunk, Prompts.extraction(chunk, ch.title, knownNameHints(known, chunk), outputTokens, config.maxEntries))
                    }
                }
            val results = arrayOfNulls<ExtractionResult>(jobs.size)
            val doneIn = IntArray(todo.size)
            val committed = ArrayList<Int>()
            var next = 0

            suspend fun commitReady() {
                while (next < todo.size) {
                    val mine = jobs.indices.filter { jobs[it].chapter == next }
                    if (mine.any { results[it] == null }) return
                    val ch = todo[next]
                    val ingest = ChapterIngestor(store.entities(bookId)).ingest(ch, mine.map { jobs[it].chunk to results[it]!! })
                    store.commitChapter(bookId, ch.index, ingest.entities, ingest.facts)
                    onEvent(ProcessingEvent.ChapterDone(bookId, ch.index, ingest.entities.size, ingest.facts.size))
                    committed += ch.index
                    next++
                }
            }

            suspend fun run(indices: List<Int>): List<Int> {
                val empty = ArrayList<Int>()
                val finished = Channel<Pair<Int, String>>(Channel.UNLIMITED)
                coroutineScope {
                    launch {
                        try {
                            model.completeAll(indices.map { jobs[it].request }) { i, text -> finished.trySend(indices[i] to text) }
                        } finally {
                            finished.close()
                        }
                    }
                    for ((j, text) in finished) {
                        val result = ExtractionParser.parse(text)
                        if (config.retryOnEmpty && j !in empty && ExtractionParser.isUnreadable(text)) {
                            empty += j
                            continue
                        }
                        results[j] = result
                        val c = jobs[j].chapter
                        doneIn[c]++
                        onEvent(ProcessingEvent.ChunkDone(bookId, todo[c].index, doneIn[c], chunksOf[c].size))
                        commitReady()
                    }
                }
                return empty
            }

            val retry = run(jobs.indices.toList())
            if (retry.isNotEmpty()) {
                currentCoroutineContext().ensureActive()
                // A second, single try for passages that came back empty; keep whatever it gives.
                val again = run(retry)
                for (j in again) results[j] = ExtractionResult.EMPTY
                if (again.isNotEmpty()) commitReady()
            }
            committed
        }
    }

    /**
     * Processes the chapters the reader needs next: the current one, [CodexConfig.lookahead] chapters ahead and,
     * if [backfill], every earlier unprocessed chapter (in story order). Works through them a few at a time so an
     * engine with [LlmEngine.parallelism] above one stays busy. Stops after [maxChapters].
     * Cancel the calling coroutine to stop between model calls. Returns the chapters processed.
     */
    public suspend fun processAhead(
        source: BookSource,
        reader: Position,
        maxChapters: Int = Int.MAX_VALUE,
        backfill: Boolean = true,
        onEvent: (ProcessingEvent) -> Unit = {},
    ): List<Int> {
        val plan =
            planner
                .plan(reader, source.chapterCount(), store.processedChapters(source.bookId), backfill, source.firstStoryChapter())
                .take(maxChapters)
        val window = (llm?.parallelism ?: 1).coerceAtLeast(1)
        val done = ArrayList<Int>()
        for (group in plan.chunked(window)) {
            currentCoroutineContext().ensureActive()
            done += processChapters(source.bookId, group.map { source.chapter(it) }, onEvent = onEvent)
        }
        return done
    }

    /** Chapters still to process for [reader], in the order [processAhead] would do them. */
    public suspend fun pendingChapters(
        source: BookSource,
        reader: Position,
        backfill: Boolean = true,
    ): List<Int> = planner.plan(reader, source.chapterCount(), store.processedChapters(source.bookId), backfill, source.firstStoryChapter())

    // ---- queries ------------------------------------------------------------------------------------------

    /** The spoiler-free entry for [entityId] at reading position [at], or `null` if the reader hasn't met it. */
    public suspend fun entry(
        bookId: String,
        entityId: String,
        at: Position,
    ): CodexEntry? {
        val entity = store.entity(bookId, entityId)?.takeIf { it.isVisibleAt(at) } ?: return null
        val facts = store.factsFor(bookId, entityId, at)
        val nameCache = HashMap<String, Entity?>()

        suspend fun visible(id: String): Entity? =
            if (nameCache.containsKey(id)) {
                nameCache[id]
            } else {
                store.entity(bookId, id)?.takeIf { it.isVisibleAt(at) }.also {
                    nameCache[id] =
                        it
                }
            }

        val split = Supersession.split(facts)
        val links = ArrayList<EntryLink>()
        for (f in split.current) {
            val other = f.relatedEntityId?.let { visible(it) } ?: continue
            if (f.kind == FactKind.STAGE_ORDER) continue
            links += EntryLink(other.id, other.displayNameAt(at) ?: other.name, f.kind, f.text)
        }
        val rank =
            split.current.lastOrNull { it.kind == FactKind.RANK }?.let { f ->
                val stage = f.relatedEntityId?.let { visible(it) }
                EntryLink(stage?.id ?: "", stage?.displayNameAt(at) ?: f.text, FactKind.RANK, f.text)
            }
        val backlinks =
            store
                .factsPointingAt(bookId, entityId, at)
                .let { Supersession.split(it).current }
                .filter { it.kind != FactKind.STAGE_ORDER && it.kind != FactKind.IDENTITY }
                .mapNotNull { f -> visible(f.entityId)?.let { EntryLink(it.id, it.displayNameAt(at) ?: it.name, f.kind, f.text) } }
                .distinctBy { it.entityId to it.kind }
                .take(MAX_BACKLINKS)

        // Identity reveals: the other names become aliases from the reveal on.
        val revealedNames =
            split.current.filter { it.kind == FactKind.IDENTITY }.mapNotNull { f ->
                f.relatedEntityId?.let { visible(it) }?.displayNameAt(at)
            }
        val display = entity.displayNameAt(at) ?: entity.name
        val aliases = (entity.namesAt(at) + revealedNames).distinctBy(Names::key).filter { Names.key(it) != Names.key(display) }

        return CodexEntry(
            summary = entity.toSummary(at),
            aliases = aliases,
            at = at,
            current = split.current,
            background = split.background,
            rank = rank,
            placePath = placePath(bookId, entity, at, ::visible),
            links = links.distinctBy { it.entityId to it.kind },
            backlinks = backlinks,
        )
    }

    private suspend fun placePath(
        bookId: String,
        entity: Entity,
        at: Position,
        visible: suspend (String) -> Entity?,
    ): List<EntryLink> {
        val path = ArrayList<EntryLink>()
        val seen = hashSetOf(entity.id)
        var current = entity.id
        repeat(MAX_PLACE_DEPTH) {
            val f =
                store
                    .factsFor(bookId, current, at)
                    .lastOrNull { it.kind == FactKind.PART_OF || (it.kind == FactKind.LOCATION && current == entity.id) }
                    ?: return@repeat
            val parent = f.relatedEntityId?.let { visible(it) } ?: return@repeat
            if (!seen.add(parent.id)) return@repeat
            path += EntryLink(parent.id, parent.displayNameAt(at) ?: parent.name, f.kind, f.text)
            current = parent.id
        }
        return path.reversed()
    }

    /**
     * A readable description of [entityId] as of [at].
     *
     * Returns a cached model-written description when one exists for exactly the visible facts. Otherwise, if
     * [allowGenerate] and a model is available, writes one (growing the previous description with the facts
     * revealed since) and caches it. Otherwise returns a template built from the facts, which costs nothing.
     */
    public suspend fun describe(
        bookId: String,
        entityId: String,
        at: Position,
        allowGenerate: Boolean = true,
    ): Description? {
        val entry = entry(bookId, entityId, at) ?: return null
        val newest =
            Describer.newest(entry)
                ?: return Description(entityId, Describer.template(entry), DescriptionSource.TEMPLATE)
        val key = Describer.factsKey(entry)
        val previous = store.latestDescription(bookId, entityId, newest)
        if (previous != null && previous.factsKey == key) {
            return Description(entityId, previous.text, DescriptionSource.CACHED)
        }
        val model = llm
        if (!allowGenerate || model == null) {
            return Description(entityId, Describer.template(entry), DescriptionSource.TEMPLATE)
        }
        val text =
            Describer.generate(model, entry, previous)
                ?: return Description(entityId, Describer.template(entry), DescriptionSource.TEMPLATE)
        store.putDescription(bookId, StoredDescription(entityId, newest, key, text))
        return Description(entityId, text, DescriptionSource.GENERATED)
    }

    /** The browsable Codex at [at]: characters, the nested world, ordered power systems and the rest. */
    public suspend fun index(
        bookId: String,
        at: Position,
    ): CodexIndex {
        val all = store.entities(bookId)
        val visible = all.filter { it.isVisibleAt(at) }

        fun list(category: EntityCategory) =
            visible.filter { it.category == category }.sortedBy { it.firstAppearance }.map { it.toSummary(at) }
        val structural = store.factsOfKinds(bookId, setOf(FactKind.PART_OF, FactKind.STAGE_ORDER, FactKind.AFFILIATION), at)
        val byId = visible.associateBy { it.id }
        val members =
            structural
                .asSequence()
                .filter { it.kind == FactKind.AFFILIATION && it.position <= at }
                .mapNotNull { f ->
                    val member = byId[f.entityId]?.takeIf { it.category == EntityCategory.CHARACTER }
                    val group = f.relatedEntityId?.let { byId[it] }?.takeIf { it.category == EntityCategory.GROUP }
                    if (member == null || group == null) null else group.id to member
                }.groupBy({ it.first }, { it.second })
                .mapValues { (_, people) -> people.distinctBy { it.id }.sortedBy { it.firstAppearance }.map { it.id } }
        return CodexIndex(
            at = at,
            characters = list(EntityCategory.CHARACTER),
            world = WorldTree.build(visible, structural, at),
            powerSystems = PowerSystems.build(visible, structural, at),
            techniques = list(EntityCategory.TECHNIQUE),
            items = list(EntityCategory.ITEM),
            concepts = list(EntityCategory.CONCEPT),
            members = members,
        )
    }

    /**
     * The raw notes Codex took in [chapter], in reading order, as far as the reader has read ([at]). Shows how
     * the Codex was built: every line is tagged with the paragraph it came from.
     */
    public suspend fun notes(
        bookId: String,
        chapter: Int,
        at: Position,
    ): List<CodexNote> {
        if (chapter > at.chapter) return emptyList()
        val facts = store.factsInChapter(bookId, chapter, at)
        if (facts.isEmpty()) return emptyList()
        val byId = store.entities(bookId).filter { it.isVisibleAt(at) }.associateBy { it.id }
        return facts.mapNotNull { f ->
            val e = byId[f.entityId] ?: return@mapNotNull null
            CodexNote(e.toSummary(at), f.kind, f.text, f.position)
        }
    }

    /** Chapters (up to [at]) that Codex has finished reading, in order. */
    public suspend fun notedChapters(
        bookId: String,
        at: Position,
    ): List<Int> = store.processedChapters(bookId).filter { it <= at.chapter }.sorted()

    /**
     * Entities whose visible names match [text] (a tapped word, a selection). Exact name matches come first,
     * then names found inside the text.
     */
    public suspend fun lookup(
        bookId: String,
        text: String,
        at: Position,
    ): List<EntrySummary> {
        val visible = store.entities(bookId).filter { it.isVisibleAt(at) }
        val key = Names.key(text)
        if (key.isEmpty()) return emptyList()
        val exact = visible.filter { e -> e.namesAt(at).any { Names.key(it) == key } }
        val inside =
            NameMatcher(visible.flatMap { e -> e.namesAt(at).map { it to e.id } })
                .find(text)
                .map { it.entityId }
        val ids = (exact.map { it.id } + inside).distinct()
        val byId = visible.associateBy { it.id }
        return ids.mapNotNull { byId[it]?.toSummary(at) }
    }

    /**
     * A matcher for highlighting names in the reader. Includes every name revealed up to [upTo]; build it once
     * per chapter (pass the chapter's end) and reuse it for every paragraph.
     */
    public suspend fun nameMatcher(
        bookId: String,
        upTo: Position,
    ): NameMatcher = NameMatcher(store.entities(bookId).flatMap { e -> e.names.filter { it.since <= upTo }.map { it.name to e.id } })

    private fun knownNameHints(
        known: NameMatcher,
        chunk: Chunk,
    ): List<String> {
        if (known.isEmpty) return emptyList()
        val seen = LinkedHashSet<String>()
        for (p in chunk.paragraphs) {
            for (m in known.find(p)) {
                seen += m.name
                if (seen.size >= config.maxKnownNameHints) return seen.toList()
            }
        }
        return seen.toList()
    }

    private companion object {
        const val MAX_BACKLINKS = 60
        const val MAX_PLACE_DEPTH = 12
    }
}
