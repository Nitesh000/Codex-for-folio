package io.github.nitesh000.codex

import io.github.nitesh000.codex.query.Describer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DescriberTest {
    @Test
    fun aJsonAnswerIsNoDescription() {
        assertNull(Describer.clean("""{"entities":[{"name":"Mara Quill","type":"courier"}]}"""))
        assertNull(Describer.clean("```json\n{\"name\":\"Mara Quill\"}\n```"))
        assertNull(Describer.clean("[{\"p\":0}]"))
    }

    @Test
    fun proseIsKeptAndTidied() {
        assertEquals(
            "Mara Quill keeps the lighthouse above Port Ellery.",
            Describer.clean("Sure, here is the description:\n**Mara Quill** keeps the lighthouse above Port Ellery."),
        )
    }
}
