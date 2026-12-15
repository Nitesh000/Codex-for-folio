package io.github.nitesh000.codex.epub

import io.github.nitesh000.codex.model.BookSource
import io.github.nitesh000.codex.model.ChapterText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import org.jsoup.parser.Parser
import java.io.File
import java.net.URI
import java.util.zip.ZipFile

/**
 * Minimal EPUB 2/3 reader that exposes a book as a [BookSource]: one chapter per linear spine item, which is
 * how reading systems such as Readium order a book. Chapters are parsed on demand; only the spine is kept in
 * memory.
 */
public class EpubBook(
    private val file: File,
    override val bookId: String = file.nameWithoutExtension,
) : BookSource,
    AutoCloseable {
    private val zip = ZipFile(file)

    /** Book title from the package metadata, if present. */
    public val title: String?

    /** Zip paths of the linear spine items, in reading order. */
    public val spine: List<String>

    init {
        val container = read("META-INF/container.xml") ?: error("Not an EPUB: META-INF/container.xml missing")
        val opfPath =
            Jsoup.parse(container, "", Parser.xmlParser()).selectFirst("rootfile")?.attr("full-path")
                ?: error("EPUB container has no rootfile")
        val opf = Jsoup.parse(read(opfPath) ?: error("Package document $opfPath missing"), "", Parser.xmlParser())
        title =
            opf
                .select(
                    "metadata > *",
                ).firstOrNull { it.tagName().endsWith("title") }
                ?.text()
                ?.takeIf { it.isNotBlank() }
        val manifest = opf.select("manifest > item").associate { it.attr("id") to it.attr("href") }
        val base = opfPath.substringBeforeLast('/', "")
        spine =
            opf
                .select("spine > itemref")
                .filter { it.attr("linear") != "no" }
                .mapNotNull { manifest[it.attr("idref")] }
                .map { resolve(base, it) }
    }

    override suspend fun chapterCount(): Int = spine.size

    override suspend fun chapter(index: Int): ChapterText =
        withContext(Dispatchers.IO) {
            val html = read(spine[index]) ?: ""
            val doc = Jsoup.parse(html)
            val heading = doc.selectFirst("h1, h2, h3")?.text()?.takeIf { it.isNotBlank() }
            ChapterText(index, heading ?: doc.title().takeIf { it.isNotBlank() }, Paragraphs.extract(html))
        }

    override suspend fun firstStoryChapter(): Int {
        for (i in spine.indices) {
            val t = chapter(i).title ?: continue
            if (StoryStart.isStoryStart(t)) return i
        }
        return 0
    }

    override fun close(): Unit = zip.close()

    private fun read(path: String): String? =
        zip.getEntry(path)?.let { e ->
            zip.getInputStream(e).use {
                String(it.readBytes(), Charsets.UTF_8)
            }
        }

    private fun resolve(
        base: String,
        href: String,
    ): String {
        val clean = href.substringBefore('#')
        val decoded = URI(null, null, clean, null).rawPath.let { java.net.URLDecoder.decode(clean, "UTF-8") }
        val joined = if (base.isEmpty()) decoded else "$base/$decoded"
        val parts = ArrayDeque<String>()
        for (seg in joined.split('/')) {
            when (seg) {
                "", "." -> Unit
                ".." -> parts.removeLastOrNull()
                else -> parts.addLast(seg)
            }
        }
        return parts.joinToString("/")
    }
}
