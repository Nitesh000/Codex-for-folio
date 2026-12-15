package io.github.nitesh000.codex.text

/** Name helpers shared by extraction, lookup and highlighting. */
public object Names {
    private val leadingArticles = listOf("the ", "a ", "an ")

    /**
     * Comparison key for a name: lowercase, punctuation removed, whitespace collapsed, leading article and
     * possessive dropped. "The Azure-Cloud Sect's" and "azure cloud sect" share a key.
     */
    public fun key(name: String): String {
        var raw = name.trim()
        if (raw.length > 3 && (raw.endsWith("'s") || raw.endsWith("\u2019s"))) raw = raw.dropLast(2)
        val sb = StringBuilder(raw.length)
        var lastSpace = true
        for (c in raw) {
            if (c.isLetterOrDigit()) {
                sb.append(c.lowercaseChar())
                lastSpace = false
            } else if (c == '\'' || c == '\u2019') {
                // Apostrophes vanish so "Ka'an" == "Kaan".
                continue
            } else if (!lastSpace) {
                sb.append(' ')
                lastSpace = true
            }
        }
        var key = sb.toString().trim()
        for (article in leadingArticles) {
            if (key.startsWith(article) && key.length > article.length + 2) {
                key = key.removePrefix(article)
                break
            }
        }
        return key
    }

    private val titles =
        listOf(
            "big brother",
            "senior brother",
            "junior brother",
            "senior sister",
            "junior sister",
            "big sister",
            "little brother",
            "little sister",
            "young master",
            "young lady",
            "young miss",
            "fellow daoist",
            "old master",
            "grand elder",
            "great elder",
            "sect master",
            "brother",
            "sister",
            "senior",
            "junior",
            "elder",
            "master",
            "miss",
            "mister",
            "mr",
            "mrs",
            "ms",
            "lord",
            "lady",
            "sir",
            "madam",
            "uncle",
            "aunt",
            "grandpa",
            "grandma",
            "granny",
            "old",
            "little",
            "brat",
            "his majesty",
            "her majesty",
            "your majesty",
            "prince",
            "princess",
            "king",
            "queen",
            "emperor",
            "empress",
        ).sortedByDescending { it.length }

    /**
     * Removes a leading honorific or title ("Big Brother Liu Mubai" -> "Liu Mubai") when at least two words
     * remain, so the name stays specific. "Elder Kim" is kept as is.
     */
    public fun stripTitle(name: String): String {
        val trimmed = name.trim()
        val lower = trimmed.lowercase()
        for (t in titles) {
            if (lower.startsWith("$t ")) {
                val rest = trimmed.substring(t.length).trim()
                return if (rest.split(' ').count { it.isNotBlank() } >= 2) rest else trimmed
            }
        }
        return trimmed
    }

    /** The name with any leading title removed, whatever is left ("Brother Mu" -> "Mu"). */
    public fun withoutTitle(name: String): String {
        val trimmed = name.trim()
        val lower = trimmed.lowercase()
        for (t in titles) {
            if (lower.startsWith("$t ")) return trimmed.substring(t.length).trim()
        }
        return trimmed
    }

    /** URL- and database-friendly id stem: `"Azure Cloud Sect"` -> `"azure-cloud-sect"`. */
    public fun slug(name: String): String = key(name).replace(' ', '-').ifEmpty { "entity" }

    /** True when [name] looks like a plausible name to keep (not empty, not absurdly long, has a letter). */
    public fun isUsable(name: String?): Boolean {
        if (name.isNullOrBlank()) return false
        val trimmed = name.trim()
        return trimmed.length in 1..80 && trimmed.any { it.isLetter() } && key(trimmed).isNotEmpty()
    }

    /** Collapses whitespace and strips wrapping quotes / punctuation that small models like to add. */
    public fun clean(name: String): String =
        name
            .trim()
            .trim('"', '\'', '`', '*', '“', '”', '‘', '’', '.', ',', ':', ';')
            .split(Regex("\\s+"))
            .joinToString(" ")
}
