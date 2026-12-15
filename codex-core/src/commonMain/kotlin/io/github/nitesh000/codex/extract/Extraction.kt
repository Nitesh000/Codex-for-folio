package io.github.nitesh000.codex.extract

/** What the model reported for one chunk, before it is reconciled with what Codex already knows. */
public data class ExtractionResult(
    val entities: List<ExtractedEntity>,
    val powerSystems: List<ExtractedPowerSystem>,
) {
    public companion object {
        public val EMPTY: ExtractionResult = ExtractionResult(emptyList(), emptyList())
    }
}

public data class ExtractedEntity(
    val name: String,
    val category: String?,
    val type: String?,
    val aliases: List<String>,
    val facts: List<ExtractedFact>,
)

/**
 * @property paragraph chapter-wide paragraph index the model cited, if any.
 * @property kind a fact kind, or for a link the free relation label ("member of", "father of").
 * @property isLink a connection to [related] rather than a sentence; [text] is then empty.
 */
public data class ExtractedFact(
    val paragraph: Int?,
    val kind: String?,
    val text: String,
    val related: String?,
    val isLink: Boolean = false,
)

/** An ordered (lowest first) run of stages, as revealed in this chunk. */
public data class ExtractedPowerSystem(
    val name: String,
    val stages: List<String>,
    val paragraph: Int?,
)
