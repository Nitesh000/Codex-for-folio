package io.github.nitesh000.codex.epub

import org.jsoup.Jsoup
import org.jsoup.nodes.Element

/**
 * The paragraph rule shared by Codex and the reading app.
 *
 * Codex tags every fact with a paragraph index and the reader reports its position as a paragraph index, so
 * both must count paragraphs identically. A paragraph is an element matching [SELECTOR] that is not inside
 * another matching element and has visible text. Documents with none (text in bare `div`s) fall back to `div`s
 * with no `div` inside them. [extract] implements the rule for HTML; [POSITION_SCRIPT] implements the same
 * rule in JavaScript for a WebView-based reader (Readium) to report the furthest paragraph on screen.
 */
public object Paragraphs {
    public const val SELECTOR: String = "p, h1, h2, h3, h4, h5, h6, li, blockquote, pre, dt, dd, figcaption"

    /** Text of each paragraph of an XHTML/HTML chapter, in document order. */
    public fun extract(html: String): List<String> {
        val body = Jsoup.parse(html).body()
        return elements(body).map { it.text().trim() }
    }

    internal fun elements(body: Element): List<Element> {
        val primary =
            body.select(SELECTOR).filter { el ->
                el.hasVisibleText() && el.parents().none { it.`is`(SELECTOR) }
            }
        if (primary.isNotEmpty()) return primary
        val divs = body.select("div").filter { it.select("div").size == 1 && it.hasVisibleText() }
        if (divs.isNotEmpty()) return divs
        return if (body.hasVisibleText()) listOf(body) else emptyList()
    }

    private fun Element.hasVisibleText(): Boolean = text().isNotBlank()

    /**
     * JavaScript expression evaluating to the index of the furthest paragraph the reader has on screen (or has
     * scrolled/paged past) in the current document, following the same rule as [extract]. Works for both
     * scrolled and paginated (CSS columns) layouts. Evaluates to -1 when the document has no paragraphs.
     */
    public val POSITION_SCRIPT: String =
        """
        (function () {
          var S = "$SELECTOR";
          function visible(e) { return e.textContent.replace(/\s+/g, "").length > 0; }
          var all = Array.prototype.slice.call(document.querySelectorAll(S)).filter(function (e) {
            return visible(e) && !(e.parentElement && e.parentElement.closest(S));
          });
          if (all.length === 0) {
            all = Array.prototype.slice.call(document.querySelectorAll("div")).filter(function (e) {
              return !e.querySelector("div") && visible(e);
            });
          }
          if (all.length === 0) return document.body && visible(document.body) ? 0 : -1;
          var w = window.innerWidth, h = window.innerHeight, last = -1;
          for (var i = 0; i < all.length; i++) {
            var r = all[i].getBoundingClientRect();
            if (r.width === 0 && r.height === 0) { if (last === i - 1) last = i; continue; }
            if (r.top < h && r.left < w) last = i; else break;
          }
          return last;
        })()
        """.trimIndent()
}
