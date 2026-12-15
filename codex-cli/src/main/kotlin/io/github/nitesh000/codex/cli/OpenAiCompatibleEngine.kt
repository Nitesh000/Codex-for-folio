package io.github.nitesh000.codex.cli

import io.github.nitesh000.codex.llm.LlmEngine
import io.github.nitesh000.codex.llm.LlmRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

/**
 * Talks to any OpenAI-compatible chat endpoint: llama.cpp server, llama-cpp-python, Ollama, LM Studio, vLLM.
 * Used to prototype and evaluate Codex prompts on a desktop or CI before running them on a phone.
 */
class OpenAiCompatibleEngine(
    baseUrl: String,
    private val model: String,
    override val contextTokens: Int,
    private val jsonMode: Boolean = true,
    /** When set, every prompt and answer is written here for inspection. */
    private val dumpDir: java.io.File? = null,
) : LlmEngine {
    private val url = URI(baseUrl.trimEnd('/') + "/chat/completions")
    private val client =
        HttpClient
            .newBuilder()
            .connectTimeout(
                Duration.ofSeconds(30),
            ).version(HttpClient.Version.HTTP_1_1)
            .build()
    var calls = 0
        private set
    var promptTokens = 0L
        private set
    var completionTokens = 0L
        private set

    override suspend fun complete(request: LlmRequest): String =
        withContext(Dispatchers.IO) {
            val body =
                buildJsonObject {
                    put("model", model)
                    put("temperature", request.temperature)
                    put("max_tokens", request.maxOutputTokens)
                    putJsonArray("messages") {
                        request.system?.let { s ->
                            addJsonObject {
                                put("role", "system")
                                put("content", s)
                            }
                        }
                        addJsonObject {
                            put("role", "user")
                            put("content", request.prompt)
                        }
                    }
                    if (request.expectJson && jsonMode) putJsonObject("response_format") { put("type", "json_object") }
                    putJsonArray("stop") { add("<|im_end|>") }
                }
            val http =
                HttpRequest
                    .newBuilder(url)
                    .timeout(Duration.ofMinutes(20))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body.toString()))
                    .build()
            var lastError: Exception? = null
            repeat(3) { attempt ->
                try {
                    val res = client.send(http, HttpResponse.BodyHandlers.ofString())
                    check(res.statusCode() == 200) { "HTTP ${res.statusCode()}: ${res.body().take(300)}" }
                    val json = Json.parseToJsonElement(res.body()).jsonObject
                    calls++
                    val answer =
                        json["choices"]!!
                            .jsonArray[0]
                            .jsonObject["message"]!!
                            .jsonObject["content"]!!
                            .jsonPrimitive.content
                    dumpDir?.let { d ->
                        d.mkdirs()
                        java.io.File(d, "call-%04d.txt".format(calls)).writeText(
                            "=== SYSTEM\n${request.system.orEmpty()}\n=== PROMPT\n${request.prompt}\n=== ANSWER\n$answer\n",
                        )
                    }
                    json["usage"]?.jsonObject?.let { u ->
                        promptTokens += u["prompt_tokens"]?.jsonPrimitive?.content?.toLongOrNull() ?: 0
                        completionTokens += u["completion_tokens"]?.jsonPrimitive?.content?.toLongOrNull() ?: 0
                    }
                    return@withContext answer
                } catch (e: Exception) {
                    lastError = e
                    System.err.println("model call failed (attempt ${attempt + 1}): ${e.message}")
                    Thread.sleep(2000L * (attempt + 1))
                }
            }
            throw IllegalStateException("model endpoint failed", lastError)
        }
}
