package io.github.nitesh000.codex

import io.github.nitesh000.codex.extract.Chunker
import io.github.nitesh000.codex.extract.NameScanner
import io.github.nitesh000.codex.text.Hashing
import io.github.nitesh000.codex.text.NameMatcher
import io.github.nitesh000.codex.text.Names
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class TextTest {
    @Test
    fun nameKeysIgnoreCasePunctuationArticlesAndPossessive() {
        assertEquals("azure cloud sect", Names.key("The Azure-Cloud Sect's"))
        assertEquals(Names.key("Ka'an"), Names.key("Kaan"))
        assertEquals("lin feng", Names.key("  Lin   Feng "))
        assertEquals("azure-cloud-sect", Names.slug("Azure Cloud Sect"))
        assertFalse(Names.isUsable("  "))
        assertFalse(Names.isUsable("123"))
        assertEquals("Lin Feng", Names.clean("\"Lin  Feng\"."))
    }

    @Test
    fun matcherFindsLongestNonOverlappingNamesWithPossessives() {
        val m = NameMatcher(listOf("Lin" to "lin", "Lin Feng" to "lin-feng", "Azure Cloud Sect" to "sect"))
        val text = "Lin Feng's master led the Azure Cloud Sect. Lin laughed."
        val found = m.find(text)
        assertEquals(listOf("lin-feng", "sect", "lin"), found.map { it.entityId })
        assertEquals("Lin Feng", text.substring(found[0].start, found[0].end))
        assertEquals("Azure Cloud Sect", text.substring(found[1].start, found[1].end))
    }

    @Test
    fun capitalisedNamesDoNotMatchLowercaseWords() {
        val m = NameMatcher(listOf("Sword" to "sword-saint", "qi" to "qi"))
        assertTrue(m.find("He drew his sword.").isEmpty())
        assertEquals(1, m.find("Sword bowed.").size)
        assertEquals(1, m.find("Qi flowed.").size)
    }

    @Test
    fun matcherDoesNotJoinNamesAcrossPunctuation() {
        val m = NameMatcher(listOf("Lin Feng" to "a"))
        assertTrue(m.find("Lin, Feng is here").isEmpty())
    }

    @Test
    fun hashingIsStableAndOrderSensitive() {
        assertEquals(Hashing.fnv1a64("a", "b"), Hashing.fnv1a64("a", "b"))
        assertNotEquals(Hashing.fnv1a64("a", "b"), Hashing.fnv1a64("b", "a"))
        assertNotEquals(Hashing.fnv1a64("ab"), Hashing.fnv1a64("a", "b"))
    }

    @Test
    fun chunkerKeepsParagraphNumbersAndRespectsBudget() {
        val ch = chapter(3, "a".repeat(50), "b".repeat(50), "c".repeat(50), "d".repeat(500))
        val chunks = Chunker.chunk(ch, 130)
        assertEquals(listOf(0, 2, 3), chunks.map { it.firstParagraph })
        assertEquals(listOf(1, 2, 3), chunks.map { it.lastParagraph })
        assertTrue(chunks.all { it.chapter == 3 })
    }

    @Test
    fun nameScannerFindsRepeatedProperNamesAndSkipsSentenceStarters() {
        val ch =
            chapter(
                0,
                "Lin Feng walked into the Azure Cloud Sect. The elders watched.",
                "However, Lin Feng did not care. The Azure Cloud Sect was quiet.",
                "Elder Mo said nothing to Lin Feng.",
            )
        val names = NameScanner.scan(ch).map { it.name }
        assertTrue("Lin Feng" in names, names.toString())
        assertTrue("Azure Cloud Sect" in names, names.toString())
        assertFalse("The" in names)
        assertFalse("However" in names)
        assertEquals(
            0,
            NameScanner
                .scan(ch)
                .first { it.name == "Lin Feng" }
                .firstSeen.paragraph,
        )
    }
}
