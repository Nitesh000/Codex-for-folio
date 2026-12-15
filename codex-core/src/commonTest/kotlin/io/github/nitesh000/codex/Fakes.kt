package io.github.nitesh000.codex

import io.github.nitesh000.codex.llm.LlmEngine
import io.github.nitesh000.codex.llm.LlmRequest
import io.github.nitesh000.codex.model.BookSource
import io.github.nitesh000.codex.model.ChapterText

/** Answers with the first rule whose key appears in the prompt; records every request. */
class ScriptedLlm(
    override val contextTokens: Int = 4096,
    private val rules: List<Pair<String, String>>,
    private val fallback: (LlmRequest) -> String = { """{"entities":[]}""" },
) : LlmEngine {
    val requests = mutableListOf<LlmRequest>()

    override suspend fun complete(request: LlmRequest): String {
        requests += request
        return rules.firstOrNull { request.prompt.contains(it.first) }?.second ?: fallback(request)
    }
}

/** Like an engine that decodes [parallelism] requests together: answers each batch in reverse order. */
class ParallelLlm(
    private val inner: ScriptedLlm,
    override val parallelism: Int = 2,
) : LlmEngine by inner {
    val batches = mutableListOf<Int>()

    override suspend fun completeAll(
        requests: List<LlmRequest>,
        onResult: (index: Int, text: String) -> Unit,
    ): List<String> {
        batches += requests.size
        val out = arrayOfNulls<String>(requests.size)
        for (i in requests.indices.reversed()) {
            out[i] = inner.complete(requests[i])
            onResult(i, out[i]!!)
        }
        return out.map { it!! }
    }
}

class ListBook(
    override val bookId: String,
    private val chapters: List<ChapterText>,
) : BookSource {
    var reads = 0

    override suspend fun chapterCount(): Int = chapters.size

    override suspend fun chapter(index: Int): ChapterText {
        reads++
        return chapters[index]
    }
}

fun chapter(
    index: Int,
    vararg paragraphs: String,
): ChapterText = ChapterText(index, "Chapter ${index + 1}", paragraphs.toList())
