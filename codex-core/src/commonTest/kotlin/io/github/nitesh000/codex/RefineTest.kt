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
import kotlin.test.assertTrue

/** Codex.refine: an entry read again with the reader's correction. */
class RefineTest {
    private val book =
        ListBook(
            "book",
            listOf(
                chapter(
                    0,
                    "Lin Feng was a servant boy in Green Stone Village.",
                    "Mo Yan was an elder of the Azure Cloud Sect.",
                ),
                chapter(
                    1,
                    "Lin Feng joined the Azure Cloud Sect as an outer disciple.",
                    "Lin Feng cooked for the elders that night.",
                ),
                chapter(
                    2,
                    "Lin Feng became sect leader of the Azure Cloud Sect.",
                ),
            ),
        )

    // What a careless first reading noted: Lin Feng as a blacksmith and a cook.
    private val extraction =
        listOf(
            "servant boy in Green Stone" to
                """{"entities":[
                {"name":"Lin Feng","cat":"character","type":"blacksmith","facts":[{"p":0,"text":"Lin Feng is a blacksmith."}]},
                {"name":"Mo Yan","cat":"character","type":"elder","facts":[{"p":1,"text":"Mo Yan is an elder."}],
                 "links":[{"p":1,"rel":"member of","to":"Azure Cloud Sect"}]}]}""",
            "joined the Azure Cloud Sect" to
                """{"entities":[{"name":"Lin Feng","cat":"character","facts":[
                {"p":0,"text":"Lin Feng is a wandering cook."},{"p":1,"text":"Lin Feng cooks for the elders."}]}]}""",
            "became sect leader" to
                """{"entities":[{"name":"Lin Feng","cat":"character","facts":[{"p":0,"text":"Lin Feng is the sect leader."}]}]}""",
        )

    private val corrected =
        """{"type":"servant boy","cat":"character","facts":[
        {"p":"0:0","text":"Lin Feng is a servant boy from Green Stone Village."},
        {"p":"1:0","text":"Lin Feng is an outer disciple."},
        {"p":"7:3","text":"Lin Feng works hard."}],
        "links":[{"p":"1:0","rel":"member of","to":"Azure Cloud Sect"}]}"""

    private fun llm(refineAnswer: String = corrected) =
        ScriptedLlm(
            rules =
                listOf(
                    "Reader's request" to refineAnswer,
                    "Write the entry." to "Lin Feng is a servant boy from Green Stone Village who became an outer disciple.",
                ) + extraction,
        )

    private suspend fun built(model: ScriptedLlm): Pair<Codex, InMemoryCodexStore> {
        val store = InMemoryCodexStore()
        val codex = Codex(store, model)
        codex.processChapters(book.bookId, (0..2).map { book.chapter(it) })
        return codex to store
    }

    private suspend fun texts(
        store: InMemoryCodexStore,
        upTo: Position,
    ) = store.factsFor("book", "lin-feng", upTo).map { it.text }

    @Test
    fun replacesTheWrongNotesWithWhatThePassagesSay() =
        runTest {
            val model = llm()
            val (codex, store) = built(model)
            val at = Position.endOf(1)
            assertTrue(texts(store, at).any { "blacksmith" in it })

            val events = mutableListOf<RefineEvent>()
            val result = codex.refine(book, "lin-feng", at, "He's a servant, not a blacksmith", onEvent = { events += it })

            assertTrue(result.changed)
            assertEquals(listOf(0, 1), result.chapters)
            val now = texts(store, at)
            assertFalse(now.any { "blacksmith" in it || "cook" in it }, "the wrong notes are gone: $now")
            assertTrue(now.any { "servant boy" in it })
            assertTrue(now.any { "outer disciple" in it })
            val sect = store.factsFor("book", "lin-feng", at).single { it.kind == FactKind.AFFILIATION }
            assertEquals("azure-cloud-sect", sect.relatedEntityId)
            assertEquals("servant boy", store.entity("book", "lin-feng")?.type)
            // Someone else's notes in the same chapters are untouched, and so is what comes later in the book.
            assertTrue(store.factsFor("book", "mo-yan", at).any { it.text == "Mo Yan is an elder." })
            assertTrue(texts(store, Position.endOf(2)).any { it == "Lin Feng is the sect leader." })
            // The description is written afresh, and served from then on.
            assertEquals(DescriptionSource.GENERATED, result.description?.source)
            assertEquals(result.description?.text, codex.describe("book", "lin-feng", at)?.text)
            assertEquals(DescriptionSource.CACHED, codex.describe("book", "lin-feng", at)?.source)
            assertTrue(events.first() == RefineEvent.Gathering && RefineEvent.Describing in events)

            val prompt = model.requests.single { "Reader's request" in it.prompt }.prompt
            assertTrue("He's a servant, not a blacksmith" in prompt)
            assertTrue("[0:0] Lin Feng was a servant boy" in prompt)
            assertTrue("[1:1] Lin Feng cooked" in prompt)
            assertFalse("became sect leader" in prompt, "nothing past the reader is shown")
        }

    @Test
    fun aNoteCitingNoShownPassageLandsLateButNeverPastTheReader() =
        runTest {
            val (codex, store) = built(llm())
            val at = Position.endOf(1)
            codex.refine(book, "lin-feng", at)
            val hard = store.factsFor("book", "lin-feng", Position.endOf(2)).single { "works hard" in it.text }
            assertEquals(Position(1, 1), hard.position)
        }

    @Test
    fun midChapterOnlyWhatWasReadIsReplaced() =
        runTest {
            val model = llm()
            val (codex, store) = built(model)
            val at = Position(1, 0)
            codex.refine(book, "lin-feng", at)
            // The note from paragraph 1, past the reader, stays as it was; none of the new ones is past the reader.
            val all = store.factsFor("book", "lin-feng", Position.endOf(1))
            assertTrue(all.any { it.position == Position(1, 1) && it.text == "Lin Feng cooks for the elders." })
            assertTrue(all.filter { it.text.contains("disciple") || it.text.contains("servant") }.all { it.position <= at })
            val prompt = model.requests.single { "Reader's request" in it.prompt }.prompt
            assertFalse("cooked for the elders" in prompt)
        }

    @Test
    fun anUnreadableAnswerChangesNothing() =
        runTest {
            val (codex, store) = built(llm(refineAnswer = "Sorry, I can't help with that."))
            val at = Position.endOf(1)
            val before = store.factsFor("book", "lin-feng", Position.endOf(2))
            val result = codex.refine(book, "lin-feng", at, "fix it")
            assertFalse(result.changed)
            assertEquals(before, store.factsFor("book", "lin-feng", Position.endOf(2)))
            assertEquals("blacksmith", store.entity("book", "lin-feng")?.type)
        }

    @Test
    fun aRefineAnswerIsReadLeniently() {
        val r =
            assertNotNull(
                io.github.nitesh000.codex.extract.ExtractionParser.parseRefinement(
                    """Here you go: {"type":"elder","facts":[{"p":"3:12","text":"A."},{"p":"[4.2]","text":"B."},{"text":"C."}],
                    "links":[{"p":"ch 5 p 1","rel":"member of","to":"Sect"}]}""",
                ),
            )
        assertEquals("elder", r.type)
        assertEquals(listOf(Position(3, 12), Position(4, 2), null, Position(5, 1)), r.facts.map { it.position })
        assertTrue(
            r.facts
                .last()
                .fact.isLink,
        )
    }
}
