package io.github.nitesh000.codex.query

import io.github.nitesh000.codex.model.EntityCategory
import io.github.nitesh000.codex.model.Fact
import io.github.nitesh000.codex.model.FactKind
import io.github.nitesh000.codex.model.Position
import kotlinx.serialization.Serializable

/** Compact listing row for an entity, as the reader may see it at a given position. */
@Serializable
public data class EntrySummary(
    val id: String,
    val name: String,
    val category: EntityCategory,
    val type: String?,
    val firstAppearance: Position,
)

/** A link from an entry to another visible entry ("disciple of", "located in"). */
@Serializable
public data class EntryLink(
    val entityId: String,
    val name: String,
    val kind: FactKind,
    val text: String,
)

/**
 * Everything the reader may know about an entity at [at]: nothing in it was revealed after [at].
 *
 * @property current the newest fact for every single-valued aspect (role, rank, status...) plus all
 *   descriptions, abilities and events, oldest first.
 * @property background older facts replaced by newer ones (servant before becoming sect leader).
 * @property placePath enclosing places/groups from the outermost inwards (realm > kingdom > village).
 * @property links visible entities this one points at.
 * @property backlinks visible entities pointing at this one (members of a sect, places inside a realm).
 */
@Serializable
public data class CodexEntry(
    val summary: EntrySummary,
    val aliases: List<String>,
    val at: Position,
    val current: List<Fact>,
    val background: List<Fact>,
    val rank: EntryLink?,
    val placePath: List<EntryLink>,
    val links: List<EntryLink>,
    val backlinks: List<EntryLink>,
)

/** Where a description came from. */
public enum class DescriptionSource {
    /** Written earlier by the model for exactly these facts. */
    CACHED,

    /** Written by the model just now. */
    GENERATED,

    /** Assembled from the facts without a model (no model available, or not allowed for this call). */
    TEMPLATE,
}

@Serializable
public data class Description(
    val entityId: String,
    val text: String,
    val source: DescriptionSource,
)
