package io.github.nitesh000.codex.text

/** One occurrence of a known name in a piece of text. [start] inclusive, [end] exclusive, as `String` offsets. */
public data class NameMatch(
    val start: Int,
    val end: Int,
    val entityId: String,
    val name: String,
)

/**
 * Finds known names in text in a single pass, independent of how many names the book has.
 *
 * Names are tokenised once and indexed by their first word, so scanning a chapter costs roughly one hash lookup
 * per word, which keeps highlighting cheap even for web novels with thousands of named entities. Matching is
 * case-insensitive except that a capitalised name only matches capitalised text ("Sword" the character does not
 * match "sword" the object). Longest match wins and matches never overlap.
 */
public class NameMatcher(
    names: Iterable<Pair<String, String>>,
) {
    private class Pattern(
        val tokens: List<String>,
        val capitalised: Boolean,
        val entityId: String,
        val name: String,
    )

    private val byFirstToken: Map<String, List<Pattern>>

    init {
        val map = HashMap<String, MutableList<Pattern>>()
        val seen = HashSet<String>()
        for ((name, entityId) in names) {
            val tokens = tokenize(name).map { it.key }
            if (tokens.isEmpty()) continue
            if (!seen.add(tokens.joinToString(" ") + "\u0000" + entityId)) continue
            val first = name.trim().firstOrNull { it.isLetterOrDigit() } ?: continue
            map.getOrPut(tokens[0]) { mutableListOf() } += Pattern(tokens, first.isUpperCase(), entityId, name)
        }
        byFirstToken = map.mapValues { (_, list) -> list.sortedByDescending { it.tokens.size } }
    }

    public val isEmpty: Boolean get() = byFirstToken.isEmpty()

    public fun find(text: String): List<NameMatch> {
        if (byFirstToken.isEmpty() || text.isEmpty()) return emptyList()
        val tokens = tokenize(text)
        val out = ArrayList<NameMatch>()
        var i = 0
        while (i < tokens.size) {
            val candidates = byFirstToken[tokens[i].key]
            var matched = 0
            if (candidates != null) {
                for (p in candidates) {
                    if (p.capitalised && !tokens[i].capitalised) continue
                    if (i + p.tokens.size > tokens.size) continue
                    var ok = true
                    for (k in 1 until p.tokens.size) {
                        if (tokens[i + k].key != p.tokens[k] ||
                            !onlySpaceBetween(text, tokens[i + k - 1], tokens[i + k])
                        ) {
                            ok = false
                            break
                        }
                    }
                    if (ok) {
                        val last = tokens[i + p.tokens.size - 1]
                        out += NameMatch(tokens[i].start, last.end, p.entityId, p.name)
                        matched = p.tokens.size
                        break
                    }
                }
            }
            i += if (matched > 0) matched else 1
        }
        return out
    }

    /** True when any known name occurs in [text]. */
    public fun containsAny(text: String): Boolean = find(text).isNotEmpty()

    internal class Token(
        val start: Int,
        val end: Int,
        val key: String,
        val capitalised: Boolean,
    )

    internal companion object {
        private fun isWordChar(c: Char) = c.isLetterOrDigit()

        private fun isJoiner(c: Char) = c == '\'' || c == '’' || c == '-'

        /** Splits text into words. Keeps "Jin-woo" and "Ka'an" whole and drops a trailing possessive "'s". */
        fun tokenize(text: String): List<Token> {
            val out = ArrayList<Token>()
            var i = 0
            val n = text.length
            while (i < n) {
                if (!isWordChar(text[i])) {
                    i++
                    continue
                }
                val start = i
                while (i < n && (isWordChar(text[i]) || (isJoiner(text[i]) && i + 1 < n && isWordChar(text[i + 1])))) {
                    i++
                }
                var end = i
                if (end - start > 2 && (text[end - 2] == '\'' || text[end - 2] == '’') &&
                    (text[end - 1] == 's' || text[end - 1] == 'S')
                ) {
                    end -= 2
                }
                val key =
                    buildString(end - start) {
                        for (k in start until end) {
                            val c = text[k]
                            if (isWordChar(c)) {
                                append(c.lowercaseChar())
                            } else if (c == '-') {
                                append('-')
                            }
                        }
                    }
                out += Token(start, end, key, text[start].isUpperCase())
            }
            return out
        }

        private fun onlySpaceBetween(
            text: String,
            a: Token,
            b: Token,
        ): Boolean {
            for (k in a.end until b.start) {
                val c = text[k]
                // Allow whitespace and the possessive we cut off, nothing else ("Lin, Feng" is not "Lin Feng").
                if (!c.isWhitespace() && c != '\'' && c != '’' && c != 's' && c != '-') return false
            }
            return true
        }
    }
}
