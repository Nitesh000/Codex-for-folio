package io.github.nitesh000.codex.epub

import kotlinx.coroutines.test.runTest
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class EpubTest {
    @Test
    fun paragraphsFollowTheSharedRule() {
        val html =
            """
            <html><body>
              <h1>Chapter 1 – Start</h1>
              <p>First <b>para</b>.</p>
              <p>   </p>
              <blockquote><p>Quoted</p><p>Two</p></blockquote>
              <ul><li>Item <p>nested</p></li></ul>
              <div>ignored div text when paragraphs exist</div>
            </body></html>
            """.trimIndent()
        assertEquals(listOf("Chapter 1 – Start", "First para.", "Quoted Two", "Item nested"), Paragraphs.extract(html))
    }

    @Test
    fun fallsBackToLeafDivs() {
        val html = "<html><body><div><div>One</div><div>Two</div></div></body></html>"
        assertEquals(listOf("One", "Two"), Paragraphs.extract(html))
        assertEquals(listOf("Just text"), Paragraphs.extract("<html><body>Just text</body></html>"))
        assertTrue(Paragraphs.extract("<html><body><img src='x'/></body></html>").isEmpty())
    }

    @Test
    fun recognisesStoryStart() {
        assertTrue(StoryStart.isStoryStart("Chapter 1 – Northern Spiritual Academy"))
        assertTrue(StoryStart.isStoryStart("Prologue"))
        assertTrue(StoryStart.isStoryStart("CHAPTER ONE"))
        assertFalse(StoryStart.isStoryStart("Chapter 12"))
        assertFalse(StoryStart.isStoryStart("Characters"))
        assertFalse(StoryStart.isStoryStart("Chapter 10 – Ten"))
    }

    @Test
    fun readsSpineInOrderAndSkipsFrontMatter() =
        runTest {
            val file = File.createTempFile("test", ".epub")
            ZipOutputStream(file.outputStream()).use { z ->
                fun put(
                    name: String,
                    text: String,
                ) {
                    z.putNextEntry(ZipEntry(name))
                    z.write(text.toByteArray())
                    z.closeEntry()
                }
                put("mimetype", "application/epub+zip")
                put(
                    "META-INF/container.xml",
                    """<container><rootfiles><rootfile full-path="OPS/book.opf"/></rootfiles></container>""",
                )
                put(
                    "OPS/book.opf",
                    """<package><metadata><dc:title>Test Book</dc:title></metadata>
                    <manifest><item id="c" href="text/cast.xhtml"/><item id="a" href="text/one.xhtml"/>
                    <item id="b" href="text/two%20b.xhtml"/><item id="n" href="notes.xhtml"/></manifest>
                    <spine><itemref idref="c"/><itemref idref="a"/><itemref idref="n" linear="no"/><itemref idref="b"/></spine></package>""",
                )
                put("OPS/text/cast.xhtml", "<html><body><h1>Characters</h1><p>Hero: later the king.</p></body></html>")
                put("OPS/text/one.xhtml", "<html><body><h1>Chapter 1</h1><p>Hello.</p></body></html>")
                put("OPS/text/two b.xhtml", "<html><body><h1>Chapter 2</h1><p>Bye.</p></body></html>")
                put("OPS/notes.xhtml", "<html><body><p>Notes</p></body></html>")
            }
            EpubBook(file).use { book ->
                assertEquals("Test Book", book.title)
                assertEquals(3, book.chapterCount())
                assertEquals(listOf("Chapter 2", "Bye."), book.chapter(2).paragraphs)
                assertEquals("Chapter 1", book.chapter(1).title)
                assertEquals(1, book.firstStoryChapter())
            }
            file.delete()
        }
}
