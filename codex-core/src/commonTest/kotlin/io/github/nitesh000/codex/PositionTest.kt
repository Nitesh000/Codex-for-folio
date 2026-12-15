package io.github.nitesh000.codex

import io.github.nitesh000.codex.model.Position
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PositionTest {
    @Test
    fun ordersByChapterThenParagraph() {
        assertTrue(Position(1, 99) < Position(2, 0))
        assertTrue(Position(2, 3) < Position(2, 4))
        assertEquals(0, Position(5, 5).compareTo(Position(5, 5)))
    }

    @Test
    fun spoilerRuleShowsEarlierChaptersAndCurrentChapterUpToParagraph() {
        val reader = Position(201, 40)
        assertTrue(Position(200, 999).isVisibleAt(reader))
        assertTrue(Position(201, 40).isVisibleAt(reader))
        assertFalse(Position(201, 41).isVisibleAt(reader))
        assertFalse(Position(202, 0).isVisibleAt(reader))
    }

    @Test
    fun endOfChapterCoversEveryParagraph() {
        assertTrue(Position(3, 10_000).isVisibleAt(Position.endOf(3)))
        assertFalse(Position(4, 0).isVisibleAt(Position.endOf(3)))
    }

    @Test
    fun parsesAndRejectsNegatives() {
        assertEquals(Position(12, 40), Position.parse(" 12:40 "))
        assertEquals("12:40", Position(12, 40).toString())
        assertFailsWith<IllegalArgumentException> { Position(-1, 0) }
        assertFailsWith<IllegalArgumentException> { Position.parse("12") }
    }
}
