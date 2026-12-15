package io.github.nitesh000.codex.extract

import io.github.nitesh000.codex.llm.LlmRequest

/**
 * Prompt templates. They are written for small (2-4B) instruction models: short instructions, one compact JSON
 * schema, explicit "only what the passage says" rules. [VERSION] is part of every cache key so changing a
 * prompt invalidates cached descriptions.
 */
public object Prompts {
    public const val VERSION: Int = 3

    public val EXTRACTION_SYSTEM: String =
        """
        You build a spoiler-free wiki for a novel, one passage at a time.
        List the most important named characters, places, groups (sect, clan, kingdom, school...), power
        stages (cultivation realms, ranks...), techniques and items in the passage, and what THIS passage
        reveals about each.
        Rules:
        - Only use what the passage states. No guesses, no outside knowledge.
        - name: the full name as written, without titles like Brother, Elder, Young Master. Skip unnamed people
          and generic crowds ("the students", "the seniors").
        - facts: short sentences you write yourself (not quotes or dialogue) about who or what it is, what it
          can do, and what happened to it. Name the subject in each sentence. Only new, important facts; at
          most 3 per entry.
        - links: connections to other named things, e.g. "member of", "student of", "father of", "friend of",
          "enemy of", "from", "located in", "part of", "rank", "uses", "same as".
        - p: the paragraph number that states it.
        - stages: pairs of power stages when the passage says which one is higher.
        - At most 10 entries, most important first. Answer with compact JSON on one line, nothing else.
        """.trimIndent()

    private val EXTRACTION_EXAMPLE: String =
        """
        Example passage:
        [0] Kael Varn, a young blacksmith of Ashford, polished his blade.
        [1] Ashford was a village in the Kingdom of Dren.
        [2] Kael had just reached the Iron Rank, one step above the Copper Rank.
        Example answer:
        {"entities":[{"name":"Kael Varn","cat":"character","type":"blacksmith","aliases":[],"facts":[{"p":0,"text":"Kael Varn is a young blacksmith."}],"links":[{"p":0,"rel":"from","to":"Ashford"},{"p":2,"rel":"rank","to":"Iron Rank"}]},{"name":"Ashford","cat":"place","type":"village","aliases":[],"facts":[],"links":[{"p":1,"rel":"part of","to":"Kingdom of Dren"}]},{"name":"Kingdom of Dren","cat":"place","type":"kingdom","aliases":[],"facts":[],"links":[]}],"stages":[{"p":2,"system":"Ranks","lower":"Copper Rank","higher":"Iron Rank"}]}
        """.trimIndent()

    public fun extraction(
        chunk: Chunk,
        chapterTitle: String?,
        knownNames: List<String>,
        maxOutputTokens: Int,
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
        return LlmRequest(EXTRACTION_SYSTEM, prompt, maxOutputTokens, temperature = 0f, expectJson = true)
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
                append("\nWrite the entry.")
            }
        return LlmRequest(DESCRIPTION_SYSTEM, prompt, maxOutputTokens = 200, temperature = 0.2f)
    }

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
