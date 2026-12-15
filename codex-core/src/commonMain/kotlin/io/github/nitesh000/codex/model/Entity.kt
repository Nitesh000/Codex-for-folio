package io.github.nitesh000.codex.model

import kotlinx.serialization.Serializable

/**
 * Broad grouping used for browsing. The finer, book-specific label ("sect", "lower realm", "village",
 * "martial rank") lives in [Entity.type] and is chosen by the model, never hardcoded.
 */
@Serializable
public enum class EntityCategory {
    CHARACTER,

    /** Anything you could put on a map: worlds, realms, kingdoms, cities, villages, mountains, buildings. */
    PLACE,

    /** Organisations: sects, clans, families, guilds, factions, armies, schools. */
    GROUP,

    /** One stage of a power system (cultivation realm, martial rank, mage circle...). */
    POWER_STAGE,

    /** Martial arts, spells, skills, techniques. */
    TECHNIQUE,

    /** Weapons, artifacts, treasures, pills. */
    ITEM,

    /** Everything else worth remembering: races, events, laws of the world, concepts. */
    CONCEPT,
    ;

    public companion object {
        /** Lenient parse of what a small model writes ("person", "Location", "sect"...). Defaults to [CONCEPT]. */
        public fun parse(raw: String?): EntityCategory {
            val key =
                raw
                    ?.trim()
                    ?.lowercase()
                    ?.replace(' ', '_')
                    ?.replace('-', '_') ?: return CONCEPT
            return when (key) {
                "character", "person", "people", "char", "being", "creature", "beast", "monster", "god", "deity" -> {
                    CHARACTER
                }

                "place", "location", "world", "realm", "plane", "region", "kingdom", "empire", "city", "town",
                "village", "country", "state", "continent", "mountain", "building", "area",
                -> {
                    PLACE
                }

                "group", "organization", "organisation", "faction", "sect", "clan", "family", "guild", "school",
                "army", "order", "alliance", "house",
                -> {
                    GROUP
                }

                "power_stage", "power_level", "stage", "rank", "realm_stage", "cultivation_stage", "level", "tier" -> {
                    POWER_STAGE
                }

                "technique", "skill", "spell", "art", "martial_art", "ability", "magic" -> {
                    TECHNIQUE
                }

                "item", "weapon", "artifact", "artefact", "treasure", "pill", "object" -> {
                    ITEM
                }

                else -> {
                    entries.firstOrNull { it.name.equals(key, ignoreCase = true) } ?: CONCEPT
                }
            }
        }
    }
}

/** A name for an entity together with the position where the reader first learns it. */
@Serializable
public data class TaggedName(
    val name: String,
    val since: Position,
)

/**
 * Something the book talks about: a character, place, sect, power stage, etc.
 *
 * The entity itself holds only identity data. Everything the book says about it is stored as [Fact]s so it can
 * be filtered by the reader's position. [names] are tagged too, because an alias can itself be a spoiler.
 *
 * @property names every known name, earliest first. The first is the canonical display name.
 * @property type a free-form label chosen by the model when the entity first appeared ("sect", "lower realm").
 */
@Serializable
public data class Entity(
    val id: String,
    val category: EntityCategory,
    val type: String? = null,
    val names: List<TaggedName>,
    val firstAppearance: Position,
) {
    init {
        require(names.isNotEmpty()) { "entity $id needs at least one name" }
    }

    /** The canonical name (the first name the book gave). */
    public val name: String get() = names.first().name

    public fun isVisibleAt(reader: Position): Boolean = firstAppearance <= reader

    /** Names the reader has already met, earliest first. */
    public fun namesAt(reader: Position): List<String> = names.filter { it.since <= reader }.map { it.name }

    /** Name to show at [reader]: the earliest name the reader knows, or `null` if the entity is still hidden. */
    public fun displayNameAt(reader: Position): String? = names.firstOrNull { it.since <= reader }?.name
}
