package io.github.nitesh000.codex.query

import io.github.nitesh000.codex.extract.ExtractionParser
import io.github.nitesh000.codex.extract.Prompts
import io.github.nitesh000.codex.llm.LlmEngine
import io.github.nitesh000.codex.llm.LlmRequest
import io.github.nitesh000.codex.model.Fact
import io.github.nitesh000.codex.model.FactKind
import io.github.nitesh000.codex.store.StoredDescription
import io.github.nitesh000.codex.text.Hashing

/**
 * Turns an entry's facts into one readable, wiki-style description.
 *
 * Descriptions grow instead of stacking: when a description already exists for an earlier point in the story,
 * the model is given that description plus only the facts revealed since, and asked to rewrite it. This keeps
 * prompts small even for a main character with thousands of facts across 2,000 chapters.
 */
public object Describer {
    /** Facts given to the model when writing from scratch. Keeps prompts within small-model context. */
    private const val MAX_FULL_FACTS = 24
    private const val MAX_BACKGROUND_FACTS = 8

    /** At most this many new facts are folded into an existing description in one go. */
    private const val MAX_ROLLING_FACTS = 20

    /** Cache key for the facts an entry is built from. Includes the prompt version. */
    public fun factsKey(entry: CodexEntry): String =
        Hashing.fnv1a64(
            listOf("v${Prompts.VERSION}") + entry.aliases + (entry.current + entry.background).map { it.id }.sorted(),
        )

    /** Newest fact position in the entry (what a stored description built from it may reveal). */
    public fun newest(entry: CodexEntry): io.github.nitesh000.codex.model.Position? =
        (entry.current + entry.background).maxOfOrNull { it.position }

    /** Deterministic description from the facts alone; used without a model and as an instant placeholder. */
    public fun template(entry: CodexEntry): String {
        val s = entry.summary
        val parts = ArrayList<String>()
        val typeLabel = s.type?.let { t -> (if (t.first().lowercaseChar() in "aeiou") "an " else "a ") + t }
        val where = entry.placePath.lastOrNull()?.name
        when {
            typeLabel != null && where != null -> parts += "${s.name} is $typeLabel in $where."
            typeLabel != null -> parts += "${s.name} is $typeLabel."
            where != null -> parts += "${s.name} is in $where."
        }
        val (keyFacts, other) = entry.current.partition { it.kind.supersedes }
        keyFacts.sortedBy { order(it.kind) }.forEach { parts += sentence(it.text) }
        other.filter { it.kind != FactKind.STAGE_ORDER }.takeLast(6).forEach { parts += sentence(it.text) }
        val now =
            io.github.nitesh000.codex.text.Facts
                .distinct(parts.distinct(), s.name)
        val before =
            io.github.nitesh000.codex.text.Facts
                .distinct(entry.background.takeLast(3).map { sentence(it.text) }, s.name)
                .filter { b -> now.none { it.equals(b, ignoreCase = true) } }
        val out = now.toMutableList()
        if (before.isNotEmpty()) out += "Previously: " + before.joinToString(" ")
        if (out.isEmpty()) out += "${s.name} has been mentioned, but little is known yet."
        return out.joinToString(" ")
    }

    internal fun request(
        entry: CodexEntry,
        previous: StoredDescription?,
        readerRequest: String? = null,
    ): LlmRequest {
        val s = entry.summary
        if (previous != null) {
            val fresh =
                (entry.current + entry.background)
                    .filter {
                        it.position > previous.position
                    }.sortedBy { it.position }
            if (fresh.size <= MAX_ROLLING_FACTS) {
                val replaced = entry.background.filter { it.position <= previous.position }.map { it.text }
                return Prompts.rolling(s.name, s.type, previous.text, fresh.map { it.text }, replaced)
            }
        }
        val (key, other) = entry.current.partition { it.kind.supersedes }
        val selected = (
            key +
                other.filter { it.kind != FactKind.STAGE_ORDER }.takeLast((MAX_FULL_FACTS - key.size).coerceAtLeast(6))
        )
        return Prompts.description(
            name = s.name,
            type = s.type,
            aliases = entry.aliases,
            current = selected.sortedBy { it.position }.map { it.text },
            background = entry.background.takeLast(MAX_BACKGROUND_FACTS).map { it.text },
            request = readerRequest,
        )
    }

    /**
     * Writes the description. With [previous], grows it with the facts revealed since; without, starts from the
     * facts alone, following [readerRequest] (what the reader asked for when correcting the entry) if given.
     */
    internal suspend fun generate(
        llm: LlmEngine,
        entry: CodexEntry,
        previous: StoredDescription?,
        readerRequest: String? = null,
    ): String? {
        val raw = llm.complete(request(entry, previous, readerRequest))
        return clean(raw)
    }

    /**
     * Strips preambles and formatting that small models add despite instructions. An answer that is JSON (a model
     * stuck in extraction mode) is no description: null, so the entry keeps its summary from facts.
     */
    internal fun clean(raw: String): String? {
        var text = ExtractionParser.stripThinking(raw).trim()
        text = text.removePrefix("```").removeSuffix("```").trim()
        text = text.removePrefix("json").trim()
        if ((text.startsWith('{') && text.endsWith('}')) || (text.startsWith('[') && text.endsWith(']'))) return null
        val preamble = Regex("^(sure|here is|here's|okay|ok)[^\\n:]*:\\s*", RegexOption.IGNORE_CASE)
        text = text.replace(preamble, "")
        text = text.lines().filterNot { it.trim().startsWith("#") }.joinToString(" ") { it.trim().removePrefix("- ") }
        text = text.replace(Regex("\\*\\*?"), "").replace(Regex("\\s+"), " ").trim()
        return text.takeIf { it.length >= 3 }
    }

    private fun sentence(text: String): String {
        val t = text.trim()
        return if (t.endsWith('.') || t.endsWith('!') || t.endsWith('?')) t else "$t."
    }

    private fun order(kind: FactKind): Int =
        when (kind) {
            FactKind.ROLE -> 0
            FactKind.AFFILIATION -> 1
            FactKind.RANK -> 2
            FactKind.ORIGIN -> 3
            FactKind.LOCATION -> 4
            FactKind.STATUS -> 5
            else -> 6
        }
}
