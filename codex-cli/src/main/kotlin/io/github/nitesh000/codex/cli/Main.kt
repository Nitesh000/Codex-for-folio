package io.github.nitesh000.codex.cli

import io.github.nitesh000.codex.Codex
import io.github.nitesh000.codex.CodexConfig
import io.github.nitesh000.codex.ProcessingEvent
import io.github.nitesh000.codex.epub.EpubBook
import io.github.nitesh000.codex.extract.NameScanner
import io.github.nitesh000.codex.model.Position
import io.github.nitesh000.codex.store.InMemoryCodexStore
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.system.exitProcess

private const val USAGE = """
codex <command> [options]

Commands:
  chapters --epub FILE                         List chapters (spine index, title, paragraph count)
  scan     --epub FILE --chapter N             Cheap model-free name scan of one chapter
  process  --epub FILE --store FILE --endpoint URL [--model NAME] [--context 4096]
           [--from N] [--to N] [--no-json-mode] [--dump DIR]
                                               Extract chapters N..M (spine indices) into the store.
                                               The store is saved after every chapter, so it can resume.
  merge    --out FILE STORE...                 Merge stores from parallel shards
  report   --epub FILE --store FILE --out FILE (--at CH[:P] | --at-title "Chapter 639")
           [--endpoint URL --model NAME --describe N]
                                               Spoiler-capped Markdown report of what Codex knows
"""

fun main(args: Array<String>) {
    if (args.isEmpty()) usage()
    val opts = Options(args.drop(1))
    runBlocking {
        when (args[0]) {
            "chapters" -> chapters(opts)
            "scan" -> scan(opts)
            "process" -> process(opts)
            "merge" -> mergeCommand(opts)
            "report" -> report(opts)
            else -> usage()
        }
    }
}

private fun usage(): Nothing {
    System.err.println(USAGE.trimIndent())
    exitProcess(2)
}

class Options(
    args: List<String>,
) {
    private val map = HashMap<String, String>()
    val positional = ArrayList<String>()

    init {
        var i = 0
        while (i < args.size) {
            val a = args[i]
            if (a.startsWith("--")) {
                val key = a.removePrefix("--")
                if (i + 1 < args.size && !args[i + 1].startsWith("--")) {
                    map[key] = args[i + 1]
                    i += 2
                } else {
                    map[key] = "true"
                    i++
                }
            } else {
                positional += a
                i++
            }
        }
    }

    operator fun get(key: String): String? = map[key]

    fun require(key: String): String =
        map[key] ?: run {
            System.err.println("missing --$key")
            usage()
        }

    fun int(
        key: String,
        default: Int,
    ): Int = map[key]?.toInt() ?: default
}

private suspend fun chapters(o: Options) {
    EpubBook(File(o.require("epub"))).use { book ->
        println("# ${book.title ?: "(untitled)"}: ${book.chapterCount()} spine items")
        for (i in 0 until book.chapterCount()) {
            val ch = book.chapter(i)
            println("$i\t${ch.paragraphs.size}\t${ch.title ?: ""}")
        }
    }
}

private suspend fun scan(o: Options) {
    EpubBook(File(o.require("epub"))).use { book ->
        NameScanner.scan(book.chapter(o.int("chapter", 0))).take(50).forEach { println("${it.count}\t${it.firstSeen}\t${it.name}") }
    }
}

private suspend fun loadStore(
    file: File,
    bookId: String,
): InMemoryCodexStore = InMemoryCodexStore().also { if (file.exists()) it.restore(bookId, file.readText()) }

private const val BOOK_ID = "book"

private suspend fun process(o: Options) {
    val storeFile = File(o.require("store"))
    val engine =
        OpenAiCompatibleEngine(
            o.require("endpoint"),
            o["model"] ?: "local",
            o.int("context", 4096),
            o["no-json-mode"] == null,
            o["dump"]?.let(::File),
        )
    val store = loadStore(storeFile, BOOK_ID)
    val codex = Codex(store, engine, CodexConfig())
    EpubBook(File(o.require("epub"))).use { book ->
        val from = o.int("from", 0)
        val to = o.int("to", book.chapterCount() - 1).coerceAtMost(book.chapterCount() - 1)
        val started = System.nanoTime()
        var done = 0
        for (i in from..to) {
            val ch = book.chapter(i)
            if (ch.paragraphs.isEmpty()) {
                store.commitChapter(BOOK_ID, i, emptyList(), emptyList())
                continue
            }
            val t0 = System.nanoTime()
            val processed =
                codex.processChapter(BOOK_ID, ch) { e ->
                    if (e is ProcessingEvent.ChapterDone) {
                        val secs = (System.nanoTime() - t0) / 1e9
                        println("chapter $i (${ch.title}): ${e.entities} entities changed, ${e.facts} facts, %.0fs".format(secs))
                    }
                }
            if (processed) {
                done++
                storeFile.writeText(store.snapshot(BOOK_ID))
            }
        }
        val mins = (System.nanoTime() - started) / 6e10
        println(
            "processed $done chapters in %.1f min; %d model calls, %d prompt + %d output tokens".format(
                mins,
                engine.calls,
                engine.promptTokens,
                engine.completionTokens,
            ),
        )
        storeFile.writeText(store.snapshot(BOOK_ID))
    }
}

private suspend fun mergeCommand(o: Options) {
    val shards = o.positional.map { loadStore(File(it), BOOK_ID) }
    val merged = merge(BOOK_ID, shards)
    File(o.require("out")).writeText(merged.snapshot(BOOK_ID))
    println("merged ${shards.size} stores: ${merged.entities(BOOK_ID).size} entities, ${merged.allFacts(BOOK_ID).size} facts")
}

private suspend fun report(o: Options) {
    val store = loadStore(File(o.require("store")), BOOK_ID)
    val engine = o["endpoint"]?.let { OpenAiCompatibleEngine(it, o["model"] ?: "local", o.int("context", 4096)) }
    val codex = Codex(store, engine)
    EpubBook(File(o.require("epub"))).use { book ->
        val titles = (0 until book.chapterCount()).map { book.chapter(it).title ?: "Spine item $it" }
        val at =
            o["at"]?.let { if (':' in it) Position.parse(it) else Position.endOf(it.toInt()) }
                ?: o["at-title"]?.let { wanted ->
                    val idx = titles.indexOfFirst { t -> t.startsWith(wanted) && t.getOrNull(wanted.length)?.isDigit() != true }
                    require(idx >= 0) { "no chapter titled '$wanted'" }
                    Position.endOf(idx)
                }
                ?: Position.endOf(book.chapterCount() - 1)
        val md = Report(codex, store, BOOK_ID, book.title ?: "Book", titles, o.int("describe", 0)).render(at)
        File(o.require("out")).writeText(md)
        println("wrote ${o["out"]}")
    }
}
