# Queries

All queries take the reader's position and only read what is visible there.

| Call | Returns |
|---|---|
| `entry(bookId, entityId, at)` | `CodexEntry`: summary, aliases, current facts, background, rank, place path, links, backlinks |
| `describe(bookId, entityId, at, allowGenerate)` | One description: cached if the visible facts haven't changed, generated (rolling from the previous one) if allowed, otherwise a template from facts |
| `index(bookId, at)` | Characters, world tree, ordered power systems, techniques, items, concepts |
| `lookup(bookId, text, at)` | Entries whose visible names match a tapped word or selection |
| `nameMatcher(bookId, upTo)` | A single-pass matcher for marking names in text |

Descriptions are cached per entity and position, keyed by a hash of the facts used, so the model runs at most
once per entity per new reveal.
