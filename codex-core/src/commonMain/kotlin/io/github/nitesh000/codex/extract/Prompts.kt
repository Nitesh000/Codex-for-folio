package io.github.nitesh000.codex.extract

import io.github.nitesh000.codex.llm.LlmRequest

/**
 * Prompt templates. They are written for small (2-4B) instruction models: short instructions, one compact JSON
 * schema, explicit "only what the passage says" rules. [VERSION] is part of every cache key so changing a
 * prompt invalidates cached descriptions.
 */
public object Prompts {
    public const val VERSION: Int = 1

    public val EXTRACTION_SYSTEM: String =
        """
        You build a spoiler-free wiki for a novel, one passage at a time.
        Read the passage and list every named character, place, group (sect, clan, kingdom, guild...),
        power stage (cultivation realm, martial rank...), technique, item and important concept.
        For each one, list what THIS passage says about it as short facts.
        Rules:
        - Use only what the passage states. Never guess, never use outside knowledge of the story.
        - Use the exact name spelling from the passage. Skip unnamed people ("the guard").
        - Each fact is one short sentence in third person, and "p" is the number of the paragraph that states it.
        - kind is one of: description, origin, affiliation, relationship, role, rank, ability, status, location,
          part_of, event, identity.
        - "rel" is the name of the other thing the fact points to (the sect for affiliation, the other person for
          relationship, the stage for rank, the bigger place for part_of, the other name for identity), else omit.
        - type is a short free label that fits this book (e.g. sect, village, lower realm, martial rank, sword art).
        - power_systems lists stages lowest to highest, only when the passage shows their order.
        Answer with JSON only, no other text.
        """.trimIndent()

    private const val EXTRACTION_SCHEMA: String =
        """{"entities":[{"name":"","cat":"character|place|group|power_stage|technique|item|concept","type":"","aliases":[""],"facts":[{"p":0,"kind":"","text":"","rel":""}]}],"power_systems":[{"name":"","stages":["lowest","higher"],"p":0}]}"""

    public fun extraction(
        chunk: Chunk,
        chapterTitle: String?,
        knownNames: List<String>,
        maxOutputTokens: Int,
    ): LlmRequest {
        val prompt =
            buildString {
                append("JSON format:\n").append(EXTRACTION_SCHEMA).append("\n\n")
                if (knownNames.isNotEmpty()) {
                    append("Names already in the wiki (reuse these spellings when they are the same thing): ")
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
