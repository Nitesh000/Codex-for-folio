# Concepts

## Position

`Position(chapter, paragraph)`. Chapters are linear spine items of the book (0-based); paragraphs follow the
shared paragraph rule in `codex-epub` (`Paragraphs.SELECTOR`). A reader at `Position(641, 30)` has read
everything in chapters 0–640 and paragraphs 0–30 of chapter 641.

**The spoiler rule:** something is visible iff its position is `<=` the reader's position.

## Entity

A character, place, group, power stage, technique, item or concept. It has an id, a category, a free-text
type in the book's own words ("sect", "lower realm"), names each tagged with the position they were revealed,
and a first appearance.

## Fact

One small statement about an entity, tagged with a position and a kind:

| Kind | Newest wins? | Example |
|---|---|---|
| DESCRIPTION | no | Mu Chen has black hair. |
| ROLE, RANK, STATUS, LOCATION, ORIGIN | yes | Rank: Sovereign stage |
| AFFILIATION, RELATIONSHIP | yes, per related entity | Student of the Northern Spiritual Academy |
| PART_OF | yes | The academy is in the Northern Spiritual Realm |
| ABILITY, EVENT | no | Uses the Great Ruler Seal |
| IDENTITY | link | The masked man is Mu Chen (from this point on) |
| STAGE_ORDER | ordering | Spirit Stage is below Sovereign Stage |

"Newest wins" facts become *current*; the ones they replaced become *background*.

## Identity

Codex never merges two entities. A reveal adds IDENTITY links at the reveal's position, so earlier entries
stay as the reader knew them.
