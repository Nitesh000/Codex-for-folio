package io.github.nitesh000.codex.extract

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

/**
 * Turns raw model output into an [ExtractionResult], tolerating what small models actually produce:
 * prose before/after the JSON, markdown code fences, truncated output (cut off by the token limit),
 * alternative key names, numbers as strings, facts as plain strings, and so on. It never throws.
 */
public object ExtractionParser {
    private val json = Json { isLenient = true }

    /** `true` when [raw] holds no JSON object at all (worth asking again), as opposed to an empty answer. */
    public fun isUnreadable(raw: String): Boolean = parseRoot(raw) == null

    public fun parse(raw: String): ExtractionResult {
        val root = parseRoot(raw) ?: return ExtractionResult.EMPTY
        val entities =
            (root.field("entities", "items", "wiki") as? JsonArray)
                ?.mapNotNull { (it as? JsonObject)?.let(::entity) }
                .orEmpty()
        val systems =
            (root.field("power_systems", "powerSystems", "power_system", "systems") as? JsonArray)
                ?.mapNotNull { (it as? JsonObject)?.let(::powerSystem) }
                .orEmpty()
        return ExtractionResult(entities, systems)
    }

    /**
     * Reads the answer to [Prompts.refine]: `{"type":..,"cat":..,"facts":[{"p":"3:12","text":..}],"links":[..]}`.
     * Returns `null` when there is no JSON object at all.
     */
    public fun parseRefinement(raw: String): Refinement? {
        val root = parseRoot(raw) ?: return null
        // A model that wraps it like an extraction answer: take the first entry.
        val o = ((root.field("entities", "items") as? JsonArray)?.firstOrNull() as? JsonObject) ?: root
        val facts =
            (o.field("facts", "info", "details") as? JsonArray)
                ?.mapNotNull { e -> fact(e)?.let { RefinedFact((e as? JsonObject)?.position(), it) } }
                .orEmpty()
        val links =
            (o.field("links", "relations", "connections") as? JsonArray)
                ?.mapNotNull { e -> (e as? JsonObject)?.let { j -> link(j)?.let { RefinedFact(j.position(), it) } } }
                .orEmpty()
        return Refinement(o.string("type", "subtype", "label"), o.string("cat", "category"), facts + links)
    }

    /** A passage label as the refine prompt writes it: "12:4" (also "12.4", "[12:4]", "ch 12 p 4"). */
    private fun JsonObject.position(): io.github.nitesh000.codex.model.Position? {
        val raw = string("p", "at", "passage", "paragraph") ?: return null
        val nums = Regex("\\d+").findAll(raw).map { it.value.toIntOrNull() }.toList()
        if (nums.size != 2 || nums.any { it == null }) return null
        return io.github.nitesh000.codex.model
            .Position(nums[0]!!, nums[1]!!)
    }

    private fun entity(o: JsonObject): ExtractedEntity? {
        val name = o.string("name", "title") ?: return null
        val facts = (o.field("facts", "info", "details") as? JsonArray)?.mapNotNull(::fact).orEmpty()
        val links =
            (o.field("links", "relations", "connections") as? JsonArray)
                ?.mapNotNull { (it as? JsonObject)?.let(::link) }
                .orEmpty()
        val aliases =
            when (val a = o.field("aliases", "alias", "other_names")) {
                is JsonArray -> a.mapNotNull { (it as? JsonPrimitive)?.contentOrNull() }
                is JsonPrimitive -> a.contentOrNull()?.split(',', ';').orEmpty()
                else -> emptyList()
            }.map { it.trim() }.filter { it.isNotEmpty() }
        return ExtractedEntity(
            name = name,
            category = o.string("cat", "category", "kind"),
            type = o.string("type", "subtype", "label"),
            aliases = aliases,
            facts = facts + links,
        )
    }

    private fun link(o: JsonObject): ExtractedFact? {
        val to = o.string("to", "target", "name", "entity") ?: return null
        val rel = o.string("rel", "relation", "type", "kind") ?: "related to"
        return ExtractedFact(o.int("p", "paragraph"), rel, "", to, isLink = true)
    }

    private fun stagePair(o: JsonObject): ExtractedPowerSystem? {
        val lower = o.string("lower", "low", "below") ?: return null
        val higher = o.string("higher", "high", "above") ?: return null
        return ExtractedPowerSystem(o.string("system", "name") ?: "Power levels", listOf(lower, higher), o.int("p", "paragraph"))
    }

    private fun fact(e: JsonElement): ExtractedFact? =
        when (e) {
            is JsonPrimitive -> {
                e.contentOrNull()?.takeIf { it.isNotBlank() }?.let { ExtractedFact(null, null, it, null) }
            }

            is JsonObject -> {
                val text = e.string("text", "fact", "description", "value")
                text?.takeIf { it.isNotBlank() }?.let {
                    ExtractedFact(
                        paragraph = e.int("p", "paragraph", "para"),
                        kind = e.string("kind", "type", "category"),
                        text = it,
                        related = e.string("rel", "related", "target", "related_to"),
                    )
                }
            }

            else -> {
                null
            }
        }

    private fun powerSystem(o: JsonObject): ExtractedPowerSystem? {
        val stages =
            (o.field("stages", "levels", "ranks") as? JsonArray)
                ?.mapNotNull { el ->
                    when (el) {
                        is JsonPrimitive -> el.contentOrNull()
                        is JsonObject -> el.string("name")
                        else -> null
                    }
                }?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
                .orEmpty()
        if (stages.isEmpty()) return null
        return ExtractedPowerSystem(o.string("name", "system") ?: "Power system", stages, o.int("p", "paragraph"))
    }

    // ---- JSON recovery ------------------------------------------------------------------------------------

    private fun parseRoot(raw: String): JsonObject? {
        val candidate = extractJsonObject(stripThinking(raw)) ?: return null
        return runCatching { json.parseToJsonElement(candidate) as? JsonObject }.getOrNull()
    }

    /** Removes the reasoning block that "thinking" models (Qwen3, DeepSeek R1) write before the answer. */
    internal fun stripThinking(raw: String): String {
        val end = raw.lastIndexOf("</think>")
        return if (end >= 0) raw.substring(end + "</think>".length) else raw.replace(Regex("^\\s*<think>[\\s\\S]*$"), "")
    }

    /**
     * Returns the first top-level JSON object in [raw]. If the output was cut off, the object is closed at the
     * last complete element so everything before the cut is kept.
     */
    internal fun extractJsonObject(raw: String): String? {
        val start = raw.indexOf('{')
        if (start < 0) return null
        val stack = ArrayList<Char>()
        var inString = false
        var escaped = false
        // Last safe cut: index just after a completed value inside a container, with the closers needed then.
        var safeEnd = -1
        var safeClosers = ""
        var i = start
        while (i < raw.length) {
            val c = raw[i]
            if (inString) {
                when {
                    escaped -> escaped = false
                    c == '\\' -> escaped = true
                    c == '"' -> inString = false
                }
            } else {
                when (c) {
                    '"' -> {
                        inString = true
                    }

                    '{', '[' -> {
                        stack += c
                    }

                    '}', ']' -> {
                        if (stack.isEmpty()) return null
                        stack.removeAt(stack.size - 1)
                        if (stack.isEmpty()) return raw.substring(start, i + 1)
                        safeEnd = i + 1
                        safeClosers = closers(stack)
                    }
                }
            }
            i++
        }
        if (safeEnd < 0) return null
        return raw.substring(start, safeEnd) + safeClosers
    }

    private fun closers(stack: List<Char>): String =
        buildString { for (k in stack.indices.reversed()) append(if (stack[k] == '{') '}' else ']') }

    // ---- lenient field access -----------------------------------------------------------------------------

    private fun JsonObject.field(vararg keys: String): JsonElement? {
        for (k in keys) this[k]?.let { if (it !is JsonNull) return it }
        return null
    }

    private fun JsonObject.string(vararg keys: String): String? =
        when (val v = field(*keys)) {
            is JsonPrimitive -> v.contentOrNull()?.trim()?.takeIf { it.isNotEmpty() }
            else -> null
        }

    private fun JsonObject.int(vararg keys: String): Int? =
        when (val v = field(*keys)) {
            is JsonPrimitive -> {
                v.intOrNull ?: v.content
                    .trim()
                    .trimStart('[', 'p', 'P')
                    .trimEnd(']')
                    .toIntOrNull()
            }

            is JsonArray -> {
                (v.firstOrNull() as? JsonPrimitive)?.intOrNull
            }

            else -> {
                null
            }
        }

    private fun JsonPrimitive.contentOrNull(): String? = if (this is JsonNull) null else content
}
