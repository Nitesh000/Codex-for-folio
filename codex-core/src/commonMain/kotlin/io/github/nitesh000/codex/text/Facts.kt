package io.github.nitesh000.codex.text

/** Small helpers for judging what a fact sentence actually says. */
public object Facts {
    private val STOP =
        setOf(
            "a",
            "an",
            "the",
            "is",
            "are",
            "was",
            "were",
            "be",
            "been",
            "of",
            "to",
            "in",
            "on",
            "at",
            "and",
            "or",
            "for",
            "with",
            "by",
            "as",
            "his",
            "her",
            "their",
            "its",
            "he",
            "she",
            "they",
            "it",
            "this",
            "that",
            "who",
            "which",
            "has",
            "have",
            "had",
            "also",
            "very",
            "now",
            "then",
            "from",
            "into",
            "same",
        )

    /** The words of [text] that carry meaning, without the subject's own name and filler words. */
    public fun contentWords(
        text: String,
        subject: String,
    ): Set<String> {
        val name = Names.key(subject).split(' ').toSet()
        return Names
            .key(text)
            .split(' ')
            .filter { it.isNotEmpty() && it !in STOP && it !in name }
            .map { it.removeSuffix("s") }
            .toSet()
    }

    /**
     * Keeps sentences in order, dropping any whose meaningful words were (nearly) all said already, so
     * "X is a student." and "X is a student of the Y Academy." don't both appear.
     */
    public fun distinct(
        sentences: List<String>,
        subject: String,
    ): List<String> {
        // Longest first, so the fuller sentence wins; then back to the original order.
        val words = sentences.map { contentWords(it, subject) }
        val keep = BooleanArray(sentences.size)
        val said = HashSet<String>()
        for (i in sentences.indices.sortedByDescending { words[it].size }) {
            val w = words[i]
            if (w.isEmpty()) continue
            val fresh = w.count { it !in said }
            if (fresh * 3 >= w.size) {
                keep[i] = true
                said += w
            }
        }
        return sentences.filterIndexed { i, _ -> keep[i] }
    }
}
