package io.github.nitesh000.codex.model

import kotlinx.serialization.Serializable

/**
 * What a [Fact] is about. [supersedes] kinds hold a single current value: a newer visible fact of the same kind
 * replaces older ones in the "current" view, and the older ones become backstory
 * (servant -> outer disciple -> sect leader).
 */
@Serializable
public enum class FactKind(
    public val supersedes: Boolean,
) {
    /** General description: appearance, personality, what a place looks like. */
    DESCRIPTION(false),

    /** Where someone or something comes from. */
    ORIGIN(true),

    /**
     * Membership of a group (sect, clan, kingdom). Supersedes per group, so several memberships can be current
     * at once while "outer disciple of X" still gives way to "inner disciple of X".
     */
    AFFILIATION(true),

    /** Relation to another entity ("master of", "sworn brother of"). Keyed by the other entity. */
    RELATIONSHIP(true),

    /** Position or title held ("outer disciple", "sect leader", "crown prince"). */
    ROLE(true),

    /** Current power stage. [Fact.relatedEntityId] points at the POWER_STAGE entity when known. */
    RANK(true),

    /** A skill, technique or power the entity has or uses. */
    ABILITY(false),

    /** Alive, dead, missing, sealed, injured... */
    STATUS(true),

    /** Where the entity currently is. */
    LOCATION(true),

    /** A place or group that this one is inside or under (village in a kingdom, kingdom in a realm). */
    PART_OF(true),

    /** Something that happened (wars, battles, history, notable events). */
    EVENT(false),

    /** This entity is revealed to be the same as [Fact.relatedEntityId]. */
    IDENTITY(false),

    /** For power stages: this stage is directly below [Fact.relatedEntityId] in the system named by [Fact.value]. */
    STAGE_ORDER(false),
    ;

    public companion object {
        /** Lenient parse of model output. Unknown kinds become [DESCRIPTION]. */
        public fun parse(raw: String?): FactKind {
            val key =
                raw
                    ?.trim()
                    ?.lowercase()
                    ?.replace(' ', '_')
                    ?.replace('-', '_') ?: return DESCRIPTION
            return when (key) {
                "description", "appearance", "personality", "trait", "detail", "info", "note" -> {
                    DESCRIPTION
                }

                "origin", "birthplace", "from", "homeland", "hometown" -> {
                    ORIGIN
                }

                "affiliation", "member", "membership", "member_of", "belongs_to", "faction", "sect", "clan" -> {
                    AFFILIATION
                }

                "relationship", "relation", "relative", "family", "ally", "enemy", "friend", "master", "disciple" -> {
                    RELATIONSHIP
                }

                "role", "title", "position", "occupation", "job" -> {
                    ROLE
                }

                "rank", "power", "power_level", "level", "realm", "stage", "cultivation" -> {
                    RANK
                }

                "ability", "technique", "skill", "power_ability", "spell", "art" -> {
                    ABILITY
                }

                "status", "state", "condition" -> {
                    STATUS
                }

                "location", "current_location", "whereabouts", "located_in" -> {
                    LOCATION
                }

                "part_of", "parent", "inside", "within", "contained_in", "in", "under", "region_of" -> {
                    PART_OF
                }

                "event", "history", "action", "happening", "war", "battle" -> {
                    EVENT
                }

                "identity", "same_as", "true_identity", "alias_of" -> {
                    IDENTITY
                }

                "stage_order", "order" -> {
                    STAGE_ORDER
                }

                else -> {
                    entries.firstOrNull { it.name.equals(key, ignoreCase = true) } ?: DESCRIPTION
                }
            }
        }
    }
}

/**
 * One small, position-tagged piece of knowledge about an entity. Facts are never shown raw to readers; they are
 * filtered by position, merged (see [FactKind.supersedes]) and rewritten into a single description.
 *
 * @property relatedEntityId the other entity this fact points at (the sect, the master, the parent place).
 * @property value a short machine-friendly value: relationship label, rank name, power-system name.
 */
@Serializable
public data class Fact(
    val id: String,
    val entityId: String,
    val position: Position,
    val kind: FactKind,
    val text: String,
    val relatedEntityId: String? = null,
    val value: String? = null,
) {
    public fun isVisibleAt(reader: Position): Boolean = position <= reader
}
