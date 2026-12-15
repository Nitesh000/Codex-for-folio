package io.github.nitesh000.codex.epub

/** Recognises the first chapter of a story from its title, to skip front matter such as character glossaries. */
public object StoryStart {
    private val pattern =
        Regex(
            """^\s*(prologue|prelude|chapter\s*(1|one|i|001|01)\b|ch\.?\s*0*1\b|book\s*(1|one|i)\b|volume\s*(1|one|i)\b|part\s*(1|one|i)\b|1\s*[.:\-\u2013\u2014])""",
            RegexOption.IGNORE_CASE,
        )

    public fun isStoryStart(title: String): Boolean = pattern.containsMatchIn(title.trim())
}
