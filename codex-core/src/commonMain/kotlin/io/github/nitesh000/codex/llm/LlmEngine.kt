package io.github.nitesh000.codex.llm

/**
 * A text-generation backend. Codex never talks to a model directly; the host app plugs one in.
 *
 * Implementations exist (or can be written) for llama.cpp, Google MediaPipe / LiteRT-LM, an OpenAI-compatible
 * HTTP server (llama.cpp server, Ollama, LM Studio) for prototyping, or a fake for tests.
 *
 * Implementations should be cheap to keep around and load the model lazily, so the host can release memory
 * by closing the engine when no work is queued.
 */
public interface LlmEngine {
    /** Usable context window in tokens (prompt + output). Codex sizes its chunks from this. */
    public val contextTokens: Int

    public suspend fun complete(request: LlmRequest): String
}

/**
 * @property system instructions for the model; engines without a system role prepend it to [prompt].
 * @property maxOutputTokens hard cap on generated tokens.
 * @property temperature 0 for deterministic extraction.
 * @property expectJson hint that the answer must be a single JSON object (engines with grammar/JSON mode use it).
 */
public data class LlmRequest(
    val system: String?,
    val prompt: String,
    val maxOutputTokens: Int,
    val temperature: Float = 0f,
    val expectJson: Boolean = false,
)

/** Rough token estimate (about 4 characters per token for English prose). Good enough for chunk sizing. */
public fun estimateTokens(text: String): Int = (text.length + 3) / 4
