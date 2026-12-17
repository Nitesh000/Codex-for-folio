# Changelog

All notable changes are listed here. The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/)
and versions follow [Semantic Versioning](https://semver.org/).

## [Unreleased]

### Added

- `Codex.refine(source, entityId, at, request)`: reads everything about one entry again and rewrites it, for
  when an entry came out wrong or thin. It gathers the paragraphs that name the entry in the chapters it has
  notes from (never past the reader), shows them to the model with the entry's notes so far and what the reader
  says is wrong or missing, and replaces the entry's notes in those chapters with the answer, through the usual
  ingestion and its spoiler rules. Notes past the reader and in chapters that don't fit in the requests allowed
  are kept. The description is then written afresh. An answer that can't be read changes nothing. Progress comes
  as `RefineEvent`s; `RefineResult` says which chapters were rewritten.
- `Prompts.refine` and `ExtractionParser.parseRefinement`, which reads passage labels like `"12:4"`.
- `CodexStore.deleteDescriptions(bookId, entityId)`, with a default that keeps them, so a corrected entry's
  description starts again rather than growing from the old text.
- `Prompts.description` takes an optional request from the reader.

### Changed

- Extraction prompt v3: compact one-line JSON, at most 10 entries and 3 facts each, no generic crowds.
  About a third fewer tokens per answer, which is most of the time on a phone CPU.

### Fixed

- A description that comes back as JSON (a model still answering in extraction format) is dropped, so the entry
  keeps its summary from facts instead of showing raw JSON.

## [0.1.0] - 2026-12-15

### Added

- `codex-core`: positions and the spoiler rule, entities with names revealed over time, facts with supersession,
  extraction prompts (v2) and a lenient parser, chapter ingestion with defensive positions, identity links,
  ordered power systems, world tree, rolling cached descriptions, lookup, name matcher, processing planner,
  in-memory store.
- `codex-epub`: EPUB `BookSource`, shared paragraph rule with matching JavaScript, front-matter detection.
- `codex-cli`: `chapters`, `scan`, `process`, `merge`, `report`.

### Fixed

- Reversed memberships ("a class is a member of a character") are flipped.
- Rank values such as "first" are stored as values, not power stages.
- Names ending in Academy, Sect, Realm, City and similar are never filed as characters.

[Unreleased]: https://github.com/Nitesh000/Codex-for-folio/compare/v0.1.0...HEAD
[0.1.0]: https://github.com/Nitesh000/Codex-for-folio/releases/tag/v0.1.0
