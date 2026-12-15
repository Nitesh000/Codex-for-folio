package io.github.nitesh000.codex

import io.github.nitesh000.codex.model.FactKind
import io.github.nitesh000.codex.model.Position
import io.github.nitesh000.codex.query.DescriptionSource
import io.github.nitesh000.codex.store.InMemoryCodexStore
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** End-to-end: a tiny cultivation novel processed with a scripted model, queried at many positions. */
class CodexTest {
    private val book =
        ListBook(
            "book",
            listOf(
                chapter(
                    0,
                    "Lin Feng was a servant boy in Green Stone Village.",
                    "Green Stone Village lay at the edge of the Qin Kingdom.",
                    "Every night Lin Feng practised the Iron Fist.",
                    "A stranger named Mo Yan arrived, an elder of the Azure Cloud Sect.",
                ),
                chapter(
                    1,
                    "Mo Yan took Lin Feng to the Azure Cloud Sect.",
                    "In the sect, cultivators advance from Qi Condensation to Foundation Establishment.",
                    "Lin Feng became an outer disciple and reached Qi Condensation.",
                    "A Masked Man watched from the shadows.",
                ),
                chapter(
                    2,
                    "Years passed. Lin Feng broke through to Core Formation, a realm above Foundation Establishment.",
                    "He was named sect leader of the Azure Cloud Sect.",
                    "The Masked Man removed his mask: he was Mo Yan all along.",
                ),
            ),
        )

    private val ch0 =
        """{"entities":[
        {"name":"Lin Feng","cat":"character","type":"servant","facts":[
          {"p":0,"kind":"role","text":"Lin Feng is a servant boy."},
          {"p":0,"kind":"origin","text":"Lin Feng comes from Green Stone Village.","rel":"Green Stone Village"},
          {"p":2,"kind":"ability","text":"Lin Feng practises the Iron Fist.","rel":"Iron Fist"}]},
        {"name":"Green Stone Village","cat":"place","type":"village","facts":[
          {"p":1,"kind":"part_of","text":"Green Stone Village lies at the edge of the Qin Kingdom.","rel":"Qin Kingdom"}]},
        {"name":"Mo Yan","cat":"character","type":"elder","facts":[
          {"p":0,"kind":"affiliation","text":"Mo Yan is an elder of the Azure Cloud Sect.","rel":"Azure Cloud Sect"},
          {"p":99,"kind":"description","text":"Mo Yan is a stranger."}]}
        ]}"""

    private val ch1 =
        """{"entities":[
        {"name":"Lin Feng","cat":"character","facts":[
          {"p":2,"kind":"role","text":"Lin Feng is an outer disciple."},
          {"p":2,"kind":"rank","text":"Lin Feng is at Qi Condensation.","rel":"Qi Condensation"},
          {"p":2,"kind":"affiliation","text":"Lin Feng is an outer disciple of the Azure Cloud Sect.","rel":"Azure Cloud Sect"}]},
        {"name":"Mo Yan","cat":"character","facts":[
          {"p":0,"kind":"relationship","text":"Mo Yan brought Lin Feng to the sect.","rel":"Lin Feng"}]},
        {"name":"Masked Man","cat":"character","facts":[{"p":3,"kind":"description","text":"A masked man watches from the shadows."}]}
        ],
        "power_systems":[{"name":"Cultivation","stages":["Qi Condensation","Foundation Establishment"],"p":1}]}"""

    private val ch2 =
        """{"entities":[
        {"name":"Lin Feng","cat":"character","facts":[
          {"p":0,"kind":"rank","text":"Lin Feng is at Core Formation.","rel":"Core Formation"},
          {"p":1,"kind":"role","text":"Lin Feng is the sect leader of the Azure Cloud Sect."}]},
        {"name":"Masked Man","cat":"character","aliases":["Mo Yan"],"facts":[]}
        ],
        "power_systems":[{"name":"Cultivation","stages":["Foundation Establishment","Core Formation"],"p":0}]}"""

    private fun llm() =
        ScriptedLlm(
            rules =
                listOf(
                    "servant boy in Green Stone Village" to ch0,
                    "Mo Yan took Lin Feng" to ch1,
                    "Years passed." to ch2,
                    "Rewrite the entry" to "Lin Feng, once a servant, is now an outer disciple of the Azure Cloud Sect.",
                    "Entry: Lin Feng" to "Sure! Here it is: **Lin Feng** is a servant boy from Green Stone Village.",
                ),
        )

    private suspend fun processed(llm: ScriptedLlm = llm()): Pair<Codex, InMemoryCodexStore> {
        val store = InMemoryCodexStore()
        val codex = Codex(store, llm)
        codex.processAhead(book, Position(0, 0)) // 0 plus 2 ahead = whole book
        return codex to store
    }

    @Test
    fun factsAppearOnlyOnceTheReaderReachesTheirParagraph() =
        runTest {
            val (codex, _) = processed()
            val start = assertNotNull(codex.entry("book", "lin-feng", Position(0, 0)))
            assertEquals(
                setOf("Lin Feng is a servant boy.", "Lin Feng comes from Green Stone Village."),
                start.current.map { it.text }.toSet(),
            )

            val later = assertNotNull(codex.entry("book", "lin-feng", Position(0, 2)))
            assertTrue(later.current.any { it.kind == FactKind.ABILITY })
        }

    @Test
    fun entitiesStayHiddenUntilFirstMentioned() =
        runTest {
            val (codex, _) = processed()
            assertNull(codex.entry("book", "mo-yan", Position(0, 2)))
            val mo = assertNotNull(codex.entry("book", "mo-yan", Position(0, 3)))
            // The model cited paragraph 0, before Mo Yan is named; Codex moved it to his first mention.
            assertEquals(Position(0, 3), mo.current.first { it.kind == FactKind.AFFILIATION }.position)
            // Paragraph 99 does not exist in the chunk; the fact is pinned to the end of the chunk.
            assertEquals(Position(0, 3), mo.current.first { it.kind == FactKind.DESCRIPTION }.position)
        }

    @Test
    fun newerFactsReplaceOlderOnesWhichBecomeBackground() =
        runTest {
            val (codex, _) = processed()
            val ch1 = assertNotNull(codex.entry("book", "lin-feng", Position.endOf(1)))
            assertEquals("Lin Feng is an outer disciple.", ch1.current.single { it.kind == FactKind.ROLE }.text)
            assertEquals(listOf("Lin Feng is a servant boy."), ch1.background.filter { it.kind == FactKind.ROLE }.map { it.text })
            assertEquals("Qi Condensation", ch1.rank?.name)

            val ch2 = assertNotNull(codex.entry("book", "lin-feng", Position.endOf(2)))
            assertEquals("Lin Feng is the sect leader of the Azure Cloud Sect.", ch2.current.single { it.kind == FactKind.ROLE }.text)
            assertEquals(2, ch2.background.count { it.kind == FactKind.ROLE })
            assertEquals("Core Formation", ch2.rank?.name)
        }

    @Test
    fun identityRevealDoesNotLeakBackwards() =
        runTest {
            val (codex, _) = processed()
            val before = assertNotNull(codex.entry("book", "masked-man", Position(2, 1)))
            assertFalse("Mo Yan" in before.aliases)
            assertTrue(before.current.none { it.kind == FactKind.IDENTITY })
            val moBefore = assertNotNull(codex.entry("book", "mo-yan", Position(2, 1)))
            assertFalse("Masked Man" in moBefore.aliases)

            val after = assertNotNull(codex.entry("book", "masked-man", Position(2, 2)))
            assertTrue("Mo Yan" in after.aliases, after.aliases.toString())
            val moAfter = assertNotNull(codex.entry("book", "mo-yan", Position(2, 2)))
            assertTrue("Masked Man" in moAfter.aliases)
        }

    @Test
    fun powerSystemGrowsAndHigherStagesStayHidden() =
        runTest {
            val (codex, _) = processed()
            assertTrue(codex.index("book", Position(1, 0)).powerSystems.isEmpty())
            val early = codex.index("book", Position(1, 1)).powerSystems.single()
            assertEquals("Cultivation", early.name)
            assertEquals(listOf("Qi Condensation", "Foundation Establishment"), early.stages.map { it.name })
            val late = codex.index("book", Position.endOf(2)).powerSystems.single()
            assertEquals(listOf("Qi Condensation", "Foundation Establishment", "Core Formation"), late.stages.map { it.name })
        }

    @Test
    fun worldTreeNestsPlacesOnceRevealed() =
        runTest {
            val (codex, _) = processed()
            val first = codex.index("book", Position(0, 0)).world
            assertEquals(listOf("Green Stone Village"), first.map { it.entry.name })
            val later = codex.index("book", Position(0, 1)).world
            val kingdom = later.single { it.entry.name == "Qin Kingdom" }
            assertEquals(listOf("Green Stone Village"), kingdom.children.map { it.entry.name })
            val village = assertNotNull(codex.entry("book", "green-stone-village", Position(0, 1)))
            assertEquals(listOf("Qin Kingdom"), village.placePath.map { it.name })
        }

    @Test
    fun backlinksShowWhoPointsAtAnEntity() =
        runTest {
            val (codex, _) = processed()
            val sect = assertNotNull(codex.entry("book", "azure-cloud-sect", Position.endOf(1)))
            assertEquals(setOf("Mo Yan", "Lin Feng"), sect.backlinks.map { it.name }.toSet())
            val sectEarly = assertNotNull(codex.entry("book", "azure-cloud-sect", Position(0, 3)))
            assertEquals(listOf("Mo Yan"), sectEarly.backlinks.map { it.name })
        }

    @Test
    fun indexFilesCharactersUnderTheirGroups() =
        runTest {
            val (codex, _) = processed()
            assertEquals(listOf("mo-yan"), codex.index("book", Position(0, 3)).members["azure-cloud-sect"])
            val later = codex.index("book", Position.endOf(1)).members["azure-cloud-sect"].orEmpty()
            assertEquals(setOf("mo-yan", "lin-feng"), later.toSet())
        }

    @Test
    fun notesAreTaggedAndStopAtTheReader() =
        runTest {
            val (codex, _) = processed()
            assertTrue(codex.notes("book", 1, Position(0, 3)).isEmpty())
            val early = codex.notes("book", 0, Position(0, 1))
            assertTrue(early.isNotEmpty())
            assertTrue(early.all { it.position <= Position(0, 1) })
            assertEquals(early.sortedBy { it.position }, early)
            val whole = codex.notes("book", 0, Position.endOf(0))
            assertTrue(whole.size > early.size)
            assertEquals(listOf(0), codex.notedChapters("book", Position(0, 5)))
        }

    @Test
    fun descriptionsAreCachedAndGrowFromThePreviousOne() =
        runTest {
            val llm = llm()
            val (codex, _) = processed(llm)
            val template = assertNotNull(codex.describe("book", "lin-feng", Position(0, 1), allowGenerate = false))
            assertEquals(DescriptionSource.TEMPLATE, template.source)
            assertTrue(template.text.contains("servant boy"))

            val generated = assertNotNull(codex.describe("book", "lin-feng", Position(0, 1)))
            assertEquals(DescriptionSource.GENERATED, generated.source)
            assertEquals("Lin Feng is a servant boy from Green Stone Village.", generated.text) // preamble and ** stripped

            val calls = llm.requests.size
            val cached = assertNotNull(codex.describe("book", "lin-feng", Position(0, 1)))
            assertEquals(DescriptionSource.CACHED, cached.source)
            assertEquals(calls, llm.requests.size)

            val grown = assertNotNull(codex.describe("book", "lin-feng", Position.endOf(1)))
            assertEquals(DescriptionSource.GENERATED, grown.source)
            val rolling = llm.requests.last().prompt
            assertTrue(rolling.contains("Current entry text:\nLin Feng is a servant boy from Green Stone Village."))
            assertTrue(rolling.contains("Lin Feng is an outer disciple."))
            assertFalse(rolling.contains("Core Formation"), "rolling prompt must not contain later facts")

            // Going back must not serve the newer description.
            val back = assertNotNull(codex.describe("book", "lin-feng", Position(0, 1)))
            assertEquals("Lin Feng is a servant boy from Green Stone Village.", back.text)
        }

    @Test
    fun lookupAndHighlightingOnlyUseRevealedNames() =
        runTest {
            val (codex, _) = processed()
            assertEquals(listOf("lin-feng"), codex.lookup("book", "Lin Feng's", Position(0, 0)).map { it.id })
            assertTrue(codex.lookup("book", "Mo Yan", Position(0, 2)).isEmpty())
            val matcher = codex.nameMatcher("book", Position.endOf(0))
            val found = matcher.find("Mo Yan and Lin Feng met near Qin Kingdom.").map { it.entityId }
            assertEquals(listOf("mo-yan", "lin-feng", "qin-kingdom"), found)
            assertTrue(matcher.find("Qi Condensation").isEmpty())
        }

    @Test
    fun chaptersAreNeverProcessedTwice() =
        runTest {
            val llm = llm()
            val (codex, store) = processed(llm)
            val calls = llm.requests.size
            assertEquals(setOf(0, 1, 2), store.processedChapters("book"))
            assertFalse(codex.processChapter("book", book.chapter(1)))
            assertTrue(codex.processAhead(book, Position(2, 0)).isEmpty())
            assertEquals(calls, llm.requests.size)
        }

    @Test
    fun parallelEngineBuildsTheSameCodex() =
        runTest {
            val (_, sequential) = processed()
            val store = InMemoryCodexStore()
            val engine = ParallelLlm(llm())
            val events = mutableListOf<ProcessingEvent>()
            assertEquals(listOf(0, 1, 2), Codex(store, engine).processAhead(book, Position(0, 0)) { events += it })
            assertEquals(listOf(2, 1), engine.batches) // two chapters together, then the last one
            assertEquals(
                listOf(0, 1, 2),
                events.filterIsInstance<ProcessingEvent.ChapterDone>().map { it.chapter },
            )
            assertEquals(sequential.entities("book").map { it.id }.toSet(), store.entities("book").map { it.id }.toSet())
            for (e in sequential.entities("book")) {
                assertEquals(
                    sequential.factsFor("book", e.id, Position(2, 99)).map { it.text },
                    store.factsFor("book", e.id, Position(2, 99)).map { it.text },
                    e.id,
                )
            }
        }

    @Test
    fun processAheadStaysJustAheadOfTheReader() =
        runTest {
            val store = InMemoryCodexStore()
            val codex = Codex(store, llm(), CodexConfig(lookahead = 1))
            assertEquals(listOf(0, 1, 2), codex.pendingChapters(book, Position(1, 0)))
            assertEquals(listOf(1, 2), codex.processAhead(book, Position(1, 0), backfill = false))
            assertEquals(listOf(0), codex.pendingChapters(book, Position(1, 0)))
        }

    @Test
    fun backfillingAnEarlierChapterMovesFirstAppearanceEarlier() =
        runTest {
            val store = InMemoryCodexStore()
            val codex = Codex(store, llm())
            codex.processChapter("book", book.chapter(1))
            assertEquals(Position(1, 0), store.entity("book", "mo-yan")?.firstAppearance)
            codex.processChapter("book", book.chapter(0))
            assertEquals(Position(0, 3), store.entity("book", "mo-yan")?.firstAppearance)
            assertEquals("elder", store.entity("book", "mo-yan")?.type)
        }

    @Test
    fun snapshotRoundTrips() =
        runTest {
            val (_, store) = processed()
            val json = store.snapshot("book")
            val copy = InMemoryCodexStore().apply { restore("book", json) }
            val codex = Codex(copy, null)
            val e = assertNotNull(codex.entry("book", "lin-feng", Position.endOf(2)))
            assertEquals("Core Formation", e.rank?.name)
            assertEquals(DescriptionSource.TEMPLATE, codex.describe("book", "mo-yan", Position.endOf(2))?.source)
        }

    @Test
    fun badModelOutputIsRetriedOnceThenSkipped() =
        runTest {
            var calls = 0
            val llm =
                ScriptedLlm(rules = emptyList(), fallback = {
                    calls++
                    "I'm sorry, I can't."
                })
            val store = InMemoryCodexStore()
            assertTrue(Codex(store, llm).processChapter("book", book.chapter(0)))
            assertEquals(2, calls)
            assertTrue(store.entities("book").isEmpty())
            assertEquals(setOf(0), store.processedChapters("book"))
        }

    @Test
    fun aQuietPassageIsNotAskedTwice() =
        runTest {
            var calls = 0
            val llm =
                ScriptedLlm(rules = emptyList(), fallback = {
                    calls++
                    """{"entities":[]}"""
                })
            assertTrue(Codex(InMemoryCodexStore(), llm).processChapter("book", book.chapter(0)))
            assertEquals(1, calls)
        }
}
