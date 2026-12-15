package io.github.nitesh000.codex

/**
 * Tuning knobs. Defaults suit a 2-4B model with a 4k context on a phone.
 *
 * @property lookahead chapters to keep processed beyond the one being read.
 * @property maxOutputTokens cap for one extraction answer; `null` derives it from the model's context.
 * @property maxKnownNameHints known names passed to the model per chunk so it reuses their spelling.
 * @property retryOnEmpty re-ask once when the model's answer contains no usable JSON.
 * @property maxEntries most entries the model may list per passage. Small on a phone, where every word written
 *   costs time and heat; larger for a cloud model that reads a whole chapter at once.
 */
public data class CodexConfig(
    val lookahead: Int = 2,
    val maxOutputTokens: Int? = null,
    val maxKnownNameHints: Int = 40,
    val retryOnEmpty: Boolean = true,
    val maxEntries: Int = 6,
) {
    /** Output budget for extraction with a model of [contextTokens]. */
    public fun outputTokens(contextTokens: Int): Int = maxOutputTokens ?: (contextTokens / 8).coerceIn(256, 512)

    /** Characters of chapter text per chunk for a model of [contextTokens]. */
    public fun chunkChars(contextTokens: Int): Int {
        val promptOverhead = 700 // system prompt, schema, name hints
        val budget = contextTokens - promptOverhead - outputTokens(contextTokens)
        return (budget * 7 / 2).coerceAtLeast(1200) // ~3.5 chars per token, conservative
    }
}
