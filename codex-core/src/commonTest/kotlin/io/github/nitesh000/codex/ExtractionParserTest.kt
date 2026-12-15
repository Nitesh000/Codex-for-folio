package io.github.nitesh000.codex

import io.github.nitesh000.codex.extract.ExtractionParser
import io.github.nitesh000.codex.extract.ExtractionResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ExtractionParserTest {
    @Test
    fun parsesCompactSchema() {
        val r =
            ExtractionParser.parse(
                """{"entities":[{"name":"Lin Feng","cat":"character","type":"servant","aliases":["Little Feng"],
               "facts":[{"p":3,"kind":"role","text":"Lin Feng is a servant.","rel":""}]}],
               "power_systems":[{"name":"Cultivation","stages":["Qi Condensation","Foundation Establishment"],"p":5}]}""",
            )
        val e = r.entities.single()
        assertEquals("Lin Feng", e.name)
        assertEquals("character", e.category)
        assertEquals(listOf("Little Feng"), e.aliases)
        assertEquals(3, e.facts.single().paragraph)
        assertNull(e.facts.single().related)
        assertEquals(listOf("Qi Condensation", "Foundation Establishment"), r.powerSystems.single().stages)
    }

    @Test
    fun toleratesFencesProseAndAlternativeKeys() {
        val r =
            ExtractionParser.parse(
                """
                Sure! Here is the JSON:
                ```json
                {"entities":[{"name":"Mo Yan","category":"person","aliases":"Elder Mo, Old Mo",
                  "facts":["Mo Yan is an elder.", {"paragraph":"[7]","type":"rank","fact":"He is at Core Formation.","related":"Core Formation"}]}]}
                ```
                Let me know if you need more.
                """.trimIndent(),
            )
        val e = r.entities.single()
        assertEquals(listOf("Elder Mo", "Old Mo"), e.aliases)
        assertEquals(2, e.facts.size)
        assertNull(e.facts[0].paragraph)
        assertEquals(7, e.facts[1].paragraph)
        assertEquals("Core Formation", e.facts[1].related)
    }

    @Test
    fun recoversEverythingBeforeATruncation() {
        val r =
            ExtractionParser.parse(
                """{"entities":[{"name":"A","facts":[{"p":1,"kind":"event","text":"A fought."}]},{"name":"B","facts":[{"p":2,"text":"B is ta""",
            )
        assertEquals(listOf("A"), r.entities.map { it.name })
        assertEquals(
            "A fought.",
            r.entities
                .single()
                .facts
                .single()
                .text,
        )
    }

    @Test
    fun garbageGivesEmptyResult() {
        assertEquals(ExtractionResult.EMPTY, ExtractionParser.parse("I cannot help with that."))
        assertEquals(ExtractionResult.EMPTY, ExtractionParser.parse("{not json at all"))
        assertTrue(ExtractionParser.parse("""{"entities":[{"cat":"character"}]}""").entities.isEmpty())
    }

    @Test
    fun bracesInsideStringsDoNotConfuseTheScanner() {
        val r = ExtractionParser.parse("""{"entities":[{"name":"The {Hidden} One","facts":[]}]} trailing }""")
        assertEquals("The {Hidden} One", r.entities.single().name)
    }

    @Test
    fun thinkingBlockIsIgnored() {
        val r =
            ExtractionParser.parse(
                "<think>Maybe {\"entities\": []} or not.</think>\n{\"entities\":[{\"name\":\"Lin Feng\",\"category\":\"character\"}]}",
            )
        assertEquals(listOf("Lin Feng"), r.entities.map { it.name })
    }
}
