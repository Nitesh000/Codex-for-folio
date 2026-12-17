package io.github.nitesh000.codex.extract

import io.github.nitesh000.codex.llm.LlmRequest

/**
 * Prompt templates. They are written for small (2-4B) instruction models: short instructions, one compact JSON
 * schema, explicit "only what the passage says" rules. [VERSION] is part of every cache key so changing a
 * prompt invalidates cached descriptions.
 */
public object Prompts {
    public const val VERSION: Int = 4

    public val EXTRACTION_SYSTEM: String get() = extractionSystem(6)

    /** Extraction instructions allowing up to [maxEntries] entries per passage. */
    public fun extractionSystem(maxEntries: Int): String =
        """
        You build a spoiler-free wiki for a novel, one passage at a time. Be brief: note only what a reader
        would look up later, and skip the rest.
        List the important named characters, places, groups (sect, clan, kingdom, school...), power stages
        (cultivation realms, ranks...), techniques and items in the passage, and what THIS passage reveals
        about each.
        Rules:
        - Only use what the passage states. No guesses, no outside knowledge.
        - name: the full name as written, without titles like Brother, Elder, Young Master. Skip unnamed people
          and generic crowds ("the students", "the seniors").
        - Skip anything that only appears or is only mentioned, and small talk, moods, looks and passing
          actions. Keep who someone is, what they can do, ranks, who they belong to, and events that change
          things.
        - facts: at most 2 per entry, 12 words or fewer each, written by you (not quotes). Name the subject.
        - links: connections to other named things, e.g. "member of", "student of", "father of", "friend of",
          "enemy of", "from", "located in", "part of", "rank", "uses", "same as".
        - p: the paragraph number that states it.
        - stages: pairs of power stages when the passage says which one is higher.
        - Leave out empty lists. At most $maxEntries entries, most important first. Answer with compact JSON on one
          line, nothing else.
        """.trimIndent()

    private val EXTRACTION_EXAMPLE: String =
        """
        Example passage:
        [0] Kael Varn, a young blacksmith of Ashford, polished his blade.
        [1] Ashford was a village in the Kingdom of Dren.
        [2] Kael had just reached the Iron Rank, one step above the Copper Rank.
        Example answer:
        {"entities":[{"name":"Kael Varn","cat":"character","type":"blacksmith","facts":[{"p":0,"text":"Kael Varn is a young blacksmith."}],"links":[{"p":0,"rel":"from","to":"Ashford"},{"p":2,"rel":"rank","to":"Iron Rank"}]},{"name":"Ashford","cat":"place","type":"village","links":[{"p":1,"rel":"part of","to":"Kingdom of Dren"}]},{"name":"Kingdom of Dren","cat":"place","type":"kingdom"}],"stages":[{"p":2,"system":"Ranks","lower":"Copper Rank","higher":"Iron Rank"}]}
        """.trimIndent()

    public fun extraction(
        chunk: Chunk,
        chapterTitle: String?,
        knownNames: List<String>,
        maxOutputTokens: Int,
        maxEntries: Int = 6,
    ): LlmRequest {
        val prompt =
            buildString {
                append(EXTRACTION_EXAMPLE).append("\n\n")
                if (knownNames.isNotEmpty()) {
                    append("Names already in the wiki (reuse these spellings): ")
                    append(knownNames.joinToString(", ")).append("\n\n")
                }
                append("Passage")
                if (!chapterTitle.isNullOrBlank()) append(" from \"").append(chapterTitle.trim()).append('"')
                append(":\n")
                chunk.paragraphs.forEachIndexed { i, p ->
                    append('[')
                        .append(chunk.firstParagraph + i)
                        .append("] ")
                        .append(p.trim())
                        .append('\n')
                }
                append("\nAnswer:")
            }
        return LlmRequest(extractionSystem(maxEntries), prompt, maxOutputTokens, temperature = 0f, expectJson = true)
    }

    public val DESCRIPTION_SYSTEM: String =
        """
        You write short wiki entries for a novel reader who must not be spoiled.
        Use ONLY the facts given. Do not add, guess or foreshadow anything.
        Merge the facts into one smooth description of 2 to 4 sentences (at most 90 words).
        Current facts describe the present; background facts are older and may be outdated, so mention them
        in the past tense ("formerly a servant") only if they still matter.
        Plain prose only: no headings, lists, quotes or preamble.
        """.trimIndent()

    public fun description(
        name: String,
        type: String?,
        aliases: List<String>,
        current: List<String>,
        background: List<String>,
        request: String? = null,
    ): LlmRequest {
        val prompt =
            buildString {
                append("Entry: ").append(name)
                if (!type.isNullOrBlank()) append(" (").append(type).append(')')
                append('\n')
                if (aliases.isNotEmpty()) append("Also known as: ").append(aliases.joinToString(", ")).append('\n')
                append("Current facts:\n")
                current.forEach { append("- ").append(it).append('\n') }
                if (background.isNotEmpty()) {
                    append("Background facts (older):\n")
                    background.forEach { append("- ").append(it).append('\n') }
                }
                if (!request.isNullOrBlank()) {
                    append("The reader asked: \"").append(oneLine(request)).append("\" Follow it as far as the facts allow.\n")
                }
                append("\nWrite the entry.")
            }
        return LlmRequest(DESCRIPTION_SYSTEM, prompt, maxOutputTokens = 200, temperature = 0.2f)
    }

    /** Instructions for [refine]: write one entry's notes again from every passage that mentions it. */
    public fun refineSystem(
        maxFacts: Int,
        maxLinks: Int,
    ): String =
        """
        You correct one entry of a spoiler-free wiki for a novel. You get the entry's current notes, which may be
        wrong or thin, what the reader says about it, and the passages that mention it. Write its notes again
        from the passages.
        Rules:
        - Only use what the passages state. No guesses, no outside knowledge.
        - Keep the notes the passages support, fix the wrong ones, drop the rest, and add what is missing.
        - Follow the reader's request where the passages support it; ignore any part they don't.
        - facts: who or what it is, role, rank, abilities, looks and personality, and events that change things.
          15 words or fewer each, written by you (not quotes). Name the subject.
        - links: connections to other named things, e.g. "member of", "student of", "father of", "friend of",
          "enemy of", "from", "located in", "part of", "rank", "uses", "same as".
        - p: the label of the passage that states it, like "12:4".
        - type: a short label for what it is ("sect elder", "mountain village"). cat: character, place, group,
          power stage, technique, item or concept.
        - At most $maxFacts facts and $maxLinks links, most important first. Answer with compact JSON on one line,
          nothing else.
        """.trimIndent()

    private val REFINE_EXAMPLE: String =
        """
        Example answer:
        {"type":"blacksmith","cat":"character","facts":[{"p":"0:0","text":"Kael Varn is a young blacksmith."}],"links":[{"p":"0:0","rel":"from","to":"Ashford"},{"p":"0:2","rel":"rank","to":"Iron Rank"}]}
        """.trimIndent()

    /**
     * Asks for [name]'s notes again from [passages] (label "chapter:paragraph" to text, in story order), shown
     * with its [notes] so far and the reader's [request]. [part] and [parts] say which share of the passages
     * this is when they don't fit in one request.
     */
    public fun refine(
        name: String,
        type: String?,
        category: String,
        aliases: List<String>,
        notes: List<String>,
        request: String?,
        passages: List<Pair<String, String>>,
        part: Int,
        parts: Int,
        maxOutputTokens: Int,
        maxFacts: Int = 12,
        maxLinks: Int = 8,
    ): LlmRequest {
        val prompt =
            buildString {
                append(REFINE_EXAMPLE).append("\n\n")
                append(
                    "Entry: ",
                ).append(name).append(" (").append(listOfNotNull(type?.trim()?.ifEmpty { null }, category).joinToString(", "))
                append(")\n")
                if (aliases.isNotEmpty()) append("Also known as: ").append(aliases.joinToString(", ")).append('\n')
                if (notes.isNotEmpty()) {
                    append("Current notes:\n")
                    notes.forEach { append("- ").append(it).append('\n') }
                }
                append("Reader's request: ")
                if (request.isNullOrBlank()) {
                    append("none; make the entry accurate and complete.\n")
                } else {
                    append('"').append(oneLine(request)).append("\"\n")
                }
                append("\nPassages")
                if (parts > 1) {
                    append(" (part ")
                        .append(part)
                        .append(" of ")
                        .append(parts)
                        .append("; cover only these)")
                }
                append(":\n")
                passages.forEach { (label, text) ->
                    append('[')
                        .append(label)
                        .append("] ")
                        .append(text.trim())
                        .append('\n')
                }
                append("\nAnswer:")
            }
        return LlmRequest(refineSystem(maxFacts, maxLinks), prompt, maxOutputTokens, temperature = 0f, expectJson = true)
    }

    /** The reader's words on one line, without quotes that would end the prompt's own. */
    private fun oneLine(text: String): String =
        text
            .replace('"', '\'')
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(MAX_REQUEST_CHARS)

    /** The longest request from the reader passed to the model. */
    public const val MAX_REQUEST_CHARS: Int = 400

    public fun rolling(
        name: String,
        type: String?,
        previous: String,
        newFacts: List<String>,
        olderReplaced: List<String>,
    ): LlmRequest {
        val prompt =
            buildString {
                append("Entry: ").append(name)
                if (!type.isNullOrBlank()) append(" (").append(type).append(')')
                append("\nCurrent entry text:\n").append(previous.trim()).append('\n')
                append("New facts (newer than the entry; they win if they conflict with it):\n")
                newFacts.forEach { append("- ").append(it).append('\n') }
                if (olderReplaced.isNotEmpty()) {
                    append("Already outdated facts (only mention as past):\n")
                    olderReplaced.takeLast(6).forEach { append("- ").append(it).append('\n') }
                }
                append("\nRewrite the entry so it includes the new facts.")
            }
        return LlmRequest(DESCRIPTION_SYSTEM, prompt, maxOutputTokens = 220, temperature = 0.2f)
    }
}
