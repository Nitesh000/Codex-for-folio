package io.github.nitesh000.codex.cli

import io.github.nitesh000.codex.Codex
import io.github.nitesh000.codex.model.FactKind
import io.github.nitesh000.codex.model.Position
import io.github.nitesh000.codex.query.WorldNode
import io.github.nitesh000.codex.store.InMemoryCodexStore

/** Markdown report of everything Codex would show a reader at a position. Used to evaluate extraction quality. */
class Report(
    private val codex: Codex,
    private val store: InMemoryCodexStore,
    private val bookId: String,
    private val title: String,
    private val chapterTitles: List<String>,
    private val describeTop: Int,
) {
    private fun where(p: Position) =
        "${chapterTitles.getOrNull(p.chapter) ?: "ch ${p.chapter}"}" +
            if (p.paragraph == Int.MAX_VALUE) "" else ", ¶${p.paragraph}"

    suspend fun render(at: Position): String {
        val sb = StringBuilder()
        val processed = store.processedChapters(bookId).filter { it <= at.chapter }
        val factCount =
            store
                .allFacts(bookId)
                .filter { it.position <= at }
                .groupingBy { it.entityId }
                .eachCount()
        val index = codex.index(bookId, at)
        sb.appendLine("# Codex report: $title")
        sb.appendLine()
        sb.appendLine(
            "Reader position: **${where(at)}** (spine index ${at.chapter}). Nothing after this point is included.",
        )
        sb.appendLine()
        sb.appendLine("- Chapters processed up to here: ${processed.size} of ${at.chapter + 1}")
        sb.appendLine(
            "- Entities visible: ${index.characters.size} characters, ${count(index.world)} places/groups, " +
                "${index.powerSystems.sumOf { it.stages.size }} power stages, ${index.techniques.size} techniques, " +
                "${index.items.size} items, ${index.concepts.size} other",
        )
        sb.appendLine("- Facts visible: ${factCount.values.sum()}")
        sb.appendLine()

        sb.appendLine("## Power systems")
        sb.appendLine()
        if (index.powerSystems.isEmpty()) sb.appendLine("_None found yet._")
        for (ps in index.powerSystems) {
            sb.appendLine("**${ps.name}** (lowest to highest): " + ps.stages.joinToString(" → ") { it.name })
            sb.appendLine()
        }

        val chars = index.characters.sortedByDescending { factCount[it.id] ?: 0 }
        sb.appendLine("## Characters (top ${minOf(40, chars.size)} by facts known)")
        sb.appendLine()
        chars.take(40).forEachIndexed { i, c ->
            val e = codex.entry(bookId, c.id, at) ?: return@forEachIndexed
            sb.appendLine("### ${c.name}" + (c.type?.let { " · _${it}_" } ?: ""))
            sb.appendLine()
            if (e.aliases.isNotEmpty()) sb.appendLine("- Also known as: ${e.aliases.joinToString(", ")}")
            sb.appendLine("- First appears: ${where(c.firstAppearance)}")
            e.rank?.let { sb.appendLine("- Rank: ${it.name}") }
            val aff = e.links.filter { it.kind == FactKind.AFFILIATION }.map { it.name }
            if (aff.isNotEmpty()) sb.appendLine("- Affiliations: ${aff.joinToString(", ")}")
            val rel =
                e.links
                    .filter { it.kind == FactKind.RELATIONSHIP }
                    .take(8)
                    .map { it.text }
            if (rel.isNotEmpty()) sb.appendLine("- Relationships: ${rel.joinToString(" ")}")
            if (e.placePath.isNotEmpty()) sb.appendLine("- Location: ${e.placePath.joinToString(" › ") { it.name }}")
            sb.appendLine()
            val d = codex.describe(bookId, c.id, at, allowGenerate = i < describeTop)
            sb.appendLine("> ${d?.text}  ")
            sb.appendLine("> _(${d?.source?.name?.lowercase()} description)_")
            sb.appendLine()
            sb.appendLine("<details><summary>${e.current.size} current facts, ${e.background.size} older</summary>")
            sb.appendLine()
            e.current.forEach { sb.appendLine("- [${where(it.position)}] _${it.kind.name.lowercase()}_: ${it.text}") }
            e.background.forEach { sb.appendLine("- ~~[${where(it.position)}] ${it.text}~~") }
            sb.appendLine()
            sb.appendLine("</details>")
            sb.appendLine()
        }

        sb.appendLine("## World")
        sb.appendLine()

        fun tree(
            nodes: List<WorldNode>,
            depth: Int,
        ) {
            for (n in nodes.sortedByDescending { size(it) }.take(if (depth == 0) 60 else 30)) {
                sb.appendLine(
                    "  ".repeat(depth) + "- **${n.entry.name}**" + (n.entry.type?.let { " _($it)_" } ?: "") +
                        " · ${where(n.entry.firstAppearance)}",
                )
                tree(n.children, depth + 1)
            }
        }
        tree(index.world, 0)
        sb.appendLine()

        for ((label, list) in listOf(
            "Techniques" to index.techniques,
            "Items" to index.items,
            "Other concepts" to index.concepts,
        )) {
            sb.appendLine("## $label (${list.size})")
            sb.appendLine()
            sb.appendLine(list.sortedByDescending { factCount[it.id] ?: 0 }.take(60).joinToString(", ") { it.name })
            sb.appendLine()
        }

        sb.appendLine("## How entries grow (spoiler check)")
        sb.appendLine()
        sb.appendLine("The same entries at earlier reading positions. Each must only use what was known at that point.")
        sb.appendLine()
        val checkpoints =
            listOf(at.chapter / 8, at.chapter / 4, at.chapter / 2, at.chapter).distinct().map {
                Position.endOf(it)
            }
        for (c in chars.take(4)) {
            sb.appendLine("### ${c.name}")
            sb.appendLine()
            for (p in checkpoints) {
                val d = codex.describe(bookId, c.id, p, allowGenerate = false)
                sb.appendLine("- **${where(p)}**: ${d?.text ?: "_not met yet_"}")
            }
            sb.appendLine()
        }
        return sb.toString()
    }

    private fun count(nodes: List<WorldNode>): Int = nodes.sumOf { 1 + count(it.children) }

    private fun size(n: WorldNode): Int = 1 + n.children.sumOf { size(it) }
}
