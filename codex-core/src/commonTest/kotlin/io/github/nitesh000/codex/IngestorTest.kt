package io.github.nitesh000.codex

import io.github.nitesh000.codex.extract.ChapterIngestor
import io.github.nitesh000.codex.extract.Chunk
import io.github.nitesh000.codex.extract.ExtractedEntity
import io.github.nitesh000.codex.extract.ExtractedFact
import io.github.nitesh000.codex.extract.ExtractedPowerSystem
import io.github.nitesh000.codex.extract.ExtractionResult
import io.github.nitesh000.codex.model.EntityCategory
import io.github.nitesh000.codex.model.Fact
import io.github.nitesh000.codex.model.FactKind
import io.github.nitesh000.codex.model.Position
import io.github.nitesh000.codex.query.PowerSystems
import io.github.nitesh000.codex.query.Supersession
import io.github.nitesh000.codex.query.WorldTree
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class IngestorTest {
    private fun run(
        ingestor: ChapterIngestor,
        ch: io.github.nitesh000.codex.model.ChapterText,
        vararg entities: ExtractedEntity,
        systems: List<ExtractedPowerSystem> = emptyList(),
    ) = ingestor.ingest(ch, listOf(Chunk(ch.index, 0, ch.paragraphs) to ExtractionResult(entities.toList(), systems)))

    @Test
    fun newNameForKnownEntityIsAddedWithItsOwnPosition() {
        val ch0 = chapter(0, "Elder Kim smiled.")
        val first =
            run(
                ChapterIngestor(emptyList()),
                ch0,
                ExtractedEntity("Elder Kim", "character", "elder", emptyList(), emptyList()),
            )
        val ch1 = chapter(1, "Nothing.", "Elder Kim, whose name was Kim Seok, frowned.")
        val second =
            run(
                ChapterIngestor(first.entities),
                ch1,
                ExtractedEntity("Kim Seok", "character", null, listOf("Elder Kim"), emptyList()),
            )
        val kim = second.entities.single()
        assertEquals("elder-kim", kim.id)
        assertEquals(listOf("Elder Kim", "Kim Seok"), kim.names.map { it.name })
        assertEquals(Position(1, 1), kim.names[1].since)
        assertEquals(listOf("Elder Kim"), kim.namesAt(Position(1, 0)))
    }

    @Test
    fun relatedNamesBecomeStubEntitiesOfTheRightCategory() {
        val ch = chapter(0, "Han joined the Iron Clan.", "He reached the Gold Rank.")
        val r =
            run(
                ChapterIngestor(emptyList()),
                ch,
                ExtractedEntity(
                    "Han",
                    "character",
                    null,
                    emptyList(),
                    listOf(
                        ExtractedFact(0, "affiliation", "Han joined the Iron Clan.", "Iron Clan"),
                        ExtractedFact(1, "rank", "Han reached the Gold Rank.", "Gold Rank"),
                    ),
                ),
            )
        val byId = r.entities.associateBy { it.id }
        assertEquals(EntityCategory.GROUP, byId.getValue("iron-clan").category)
        assertEquals(EntityCategory.POWER_STAGE, byId.getValue("gold-rank").category)
        assertEquals(Position(0, 1), byId.getValue("gold-rank").firstAppearance)
        assertEquals("iron-clan", r.facts.single { it.kind == FactKind.AFFILIATION }.relatedEntityId)
    }

    @Test
    fun linksReadAsSentencesAndNonsenseIsDropped() {
        val ch =
            chapter(
                0,
                "Tang Qian\u2019Er of the Northern Spiritual Academy walked over to Brother Mu.",
                "Tang Qian'er smiled at Brother Mu.",
            )
        val r =
            run(
                ChapterIngestor(emptyList()),
                ch,
                ExtractedEntity("Brother Mu", "character", null, emptyList(), emptyList()),
                ExtractedEntity(
                    "Tang Qian'er",
                    "character",
                    "student",
                    emptyList(),
                    listOf(
                        ExtractedFact(0, "part of", "", "Northern Spiritual Academy", isLink = true),
                        ExtractedFact(1, "from", "", "Brother Mu", isLink = true),
                        ExtractedFact(0, "description", "Tang Qian\u2019Er is Tang Qian\u2019Er.", null),
                    ),
                ),
            )
        val texts = r.facts.filter { it.entityId == "tang-qianer" }.map { it.text }
        assertEquals(listOf("Tang Qian'er is a member of Northern Spiritual Academy."), texts)
    }

    @Test
    fun templateSaysEachThingOnce() {
        val text =
            io.github.nitesh000.codex.text.Facts.distinct(
                listOf(
                    "Tang Qian'er is a student.",
                    "Tang Qian'er is a student of the Northern Spiritual Academy.",
                    "Tang Qian'er is a member of Northern Spiritual Academy.",
                    "Tang Qian'er has a bouncing black ponytail.",
                ),
                "Tang Qian'er",
            )
        assertEquals(
            listOf("Tang Qian'er is a student of the Northern Spiritual Academy.", "Tang Qian'er has a bouncing black ponytail."),
            text,
        )
    }

    @Test
    fun duplicateFactsKeepTheEarliestPosition() {
        val ch = chapter(0, "Han is tall.", "Han is tall, again.")
        val r =
            run(
                ChapterIngestor(emptyList()),
                ch,
                ExtractedEntity("Han", null, null, emptyList(), listOf(ExtractedFact(1, null, "Han is tall.", null))),
                ExtractedEntity("Han", null, null, emptyList(), listOf(ExtractedFact(0, null, "Han is tall.", null))),
            )
        assertEquals(listOf(Position(0, 0)), r.facts.map { it.position })
    }

    @Test
    fun contradictoryStageOrderStillGivesEveryStageOnce() {
        val ch = chapter(0, "A B C")
        val r =
            run(
                ChapterIngestor(emptyList()),
                ch,
                systems =
                    listOf(
                        ExtractedPowerSystem("Ranks", listOf("Alpha", "Beta", "Gamma"), 0),
                        ExtractedPowerSystem("Ranks", listOf("Gamma", "Alpha"), 0),
                    ),
            )
        val systems = PowerSystems.build(r.entities, r.facts, Position.endOf(0))
        assertEquals(3, systems.single().stages.size)
        assertEquals(
            3,
            systems
                .single()
                .stages
                .map { it.id }
                .toSet()
                .size,
        )
    }

    @Test
    fun worldTreeIgnoresCycles() {
        val ch = chapter(0, "North is in South.", "South is in North.")
        val r =
            run(
                ChapterIngestor(emptyList()),
                ch,
                ExtractedEntity(
                    "North",
                    "place",
                    null,
                    emptyList(),
                    listOf(ExtractedFact(0, "part_of", "North is in South.", "South")),
                ),
                ExtractedEntity(
                    "South",
                    "place",
                    null,
                    emptyList(),
                    listOf(ExtractedFact(1, "part_of", "South is in North.", "North")),
                ),
            )
        val tree = WorldTree.build(r.entities, r.facts, Position.endOf(0))

        fun count(n: List<io.github.nitesh000.codex.query.WorldNode>): Int = n.sumOf { 1 + count(it.children) }
        assertEquals(2, count(tree))
    }

    @Test
    fun supersessionKeepsSeparateRelationshipsPerPerson() {
        fun f(
            id: String,
            ch: Int,
            kind: FactKind,
            rel: String?,
            text: String,
        ) = Fact(id, "e", Position(ch, 0), kind, text, rel)
        val split =
            Supersession.split(
                listOf(
                    f("1", 0, FactKind.RELATIONSHIP, "a", "Friend of A."),
                    f("2", 0, FactKind.RELATIONSHIP, "b", "Friend of B."),
                    f("3", 1, FactKind.RELATIONSHIP, "a", "Enemy of A."),
                    f("4", 1, FactKind.EVENT, null, "Won a duel."),
                    f("5", 2, FactKind.EVENT, null, "Won a duel."),
                ),
            )
        assertEquals(listOf("Friend of B.", "Enemy of A.", "Won a duel."), split.current.map { it.text })
        assertEquals(listOf("Friend of A."), split.background.map { it.text })
        assertTrue(split.current.none { it.id == "5" })
    }

    @Test
    fun realModelMistakesAreRepaired() {
        val ch = chapter(0, "Mu Chen of the East Branch Earth Class ranked first.", "The Northern Spiritual Academy was quiet.")
        val r =
            run(
                ChapterIngestor(emptyList()),
                ch,
                ExtractedEntity(
                    "East Branch Earth Class",
                    "group",
                    null,
                    emptyList(),
                    listOf(ExtractedFact(0, "member of", "", "Mu Chen", isLink = true)),
                ),
                ExtractedEntity(
                    "Mu Chen",
                    "character",
                    null,
                    emptyList(),
                    listOf(ExtractedFact(0, "rank", "", "first", isLink = true)),
                ),
                ExtractedEntity("Northern Spiritual Academy", "character", null, emptyList(), emptyList()),
            )
        val byId = r.entities.associateBy { it.id }
        // Membership is flipped so the character points at the group.
        val member = r.facts.single { it.kind == FactKind.AFFILIATION }
        assertEquals("mu-chen", member.entityId)
        assertEquals("east-branch-earth-class", member.relatedEntityId)
        // "first" is a value, not a power stage.
        assertTrue(r.entities.none { it.category == EntityCategory.POWER_STAGE })
        assertEquals("first", r.facts.single { it.kind == FactKind.RANK }.value)
        // Name shape beats the model's category.
        assertEquals(EntityCategory.GROUP, byId.getValue("northern-spiritual-academy").category)
    }
}
