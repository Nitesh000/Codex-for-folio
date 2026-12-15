package io.github.nitesh000.codex.extract

import io.github.nitesh000.codex.model.ChapterText
import io.github.nitesh000.codex.model.Position

/** A probable proper name found by the cheap scan, with how often and where it first appeared. */
public data class NameCandidate(
    val name: String,
    val count: Int,
    val firstSeen: Position,
)

/**
 * Step 1 of processing: a fast, model-free scan for proper names (runs of capitalised words such as
 * "Lin Feng" or "Sect of the Azure Cloud"). Costs one pass over the text and no model calls, so a whole
 * book can be scanned in seconds. Useful to show "names spotted" before the model has caught up, and to
 * find where a name first appears.
 */
public object NameScanner {
    private val connectors = setOf("of", "the", "de", "van", "von", "du", "la", "le", "al", "bin", "ibn")

    // Common words that start sentences or are capitalised for other reasons; never names on their own.
    private val stopwords =
        """
        a about after again against all also although am an and another any are as at be because been before being
        both but by can could did do does doing down during each either even ever every few for from further had has
        have having he her here hers herself him himself his how however i if in into is it its itself just let like
        me might more most much must my myself never no nor not now of off oh on once only or other our ours out over
        own perhaps please same she should since so some still such than that the their theirs them themselves then
        there these they this those though through thus to too under until up upon us very was we well were what
        when where whether which while who whom whose why will with within without would yes yet you your yours
        yourself chapter mr mrs ms sir lady lord okay ok hmm huh ah eh wow hey indeed really suddenly meanwhile
        everyone someone something nothing anything everything one two three four five first second third next
        today tomorrow yesterday monday tuesday wednesday thursday friday saturday sunday god
        """.trimIndent().split(Regex("\\s+")).toSet()

    public fun scan(
        chapter: ChapterText,
        minCount: Int = 2,
    ): List<NameCandidate> {
        class Acc(
            var count: Int,
            var nonInitial: Int,
            val first: Position,
            val display: String,
        )
        val acc = LinkedHashMap<String, Acc>()
        chapter.paragraphs.forEachIndexed { pIndex, paragraph ->
            val words = words(paragraph)
            var i = 0
            while (i < words.size) {
                val w = words[i]
                if (!w.capitalised || (w.lower in stopwords && !w.allCaps)) {
                    i++
                    continue
                }
                // Grow a run of capitalised words, allowing lowercase connectors in the middle.
                var j = i + 1
                var end = i
                while (j < words.size && !words[j].breakBefore) {
                    val next = words[j]
                    if (next.capitalised && next.lower !in stopwords) {
                        end = j
                        j++
                    } else if (next.lower in connectors && j + 1 < words.size && words[j + 1].capitalised &&
                        !words[j + 1].breakBefore
                    ) {
                        j++
                    } else {
                        break
                    }
                }
                val run = words.subList(i, end + 1)
                val name = run.joinToString(" ") { it.text }
                val key = name.lowercase()
                val a = acc.getOrPut(key) { Acc(0, 0, Position(chapter.index, pIndex), name) }
                a.count++
                if (!w.sentenceInitial || run.size > 1) a.nonInitial++
                i = end + 1
            }
        }
        return acc.values
            .filter { it.count >= minCount && it.nonInitial > 0 }
            .map { NameCandidate(it.display, it.count, it.first) }
            .sortedByDescending { it.count }
    }

    private class Word(
        val text: String,
        val lower: String,
        val capitalised: Boolean,
        val allCaps: Boolean,
        val sentenceInitial: Boolean,
        val breakBefore: Boolean,
    )

    private fun words(text: String): List<Word> {
        val out = ArrayList<Word>()
        var i = 0
        var sentenceStart = true
        var punctuationSinceLast = false
        while (i < text.length) {
            val c = text[i]
            if (c.isLetter()) {
                val start = i
                while (i < text.length && (
                        text[i].isLetterOrDigit() ||
                            ((text[i] == '\'' || text[i] == '-') && i + 1 < text.length && text[i + 1].isLetter())
                    )
                ) {
                    i++
                }
                var word = text.substring(start, i)
                if (word.endsWith("'s")) word = word.dropLast(2)
                val cap = word[0].isUpperCase()
                out +=
                    Word(
                        text = word,
                        lower = word.lowercase(),
                        capitalised = cap,
                        allCaps = word.length > 1 && word.all { !it.isLetter() || it.isUpperCase() },
                        sentenceInitial = sentenceStart,
                        breakBefore = punctuationSinceLast,
                    )
                sentenceStart = false
                punctuationSinceLast = false
            } else {
                if (c == '.' || c == '!' || c == '?' || c == '"' || c == '“' || c == '”' || c == ':' ||
                    c == '—' || c == '(' || c == '['
                ) {
                    sentenceStart = true
                }
                if (!c.isWhitespace()) punctuationSinceLast = true
                i++
            }
        }
        return out
    }
}
