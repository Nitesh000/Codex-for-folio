# Changelog

All notable changes are listed here. The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/)
and versions follow [Semantic Versioning](https://semver.org/).

## [Unreleased]

### Changed

- Extraction prompt v3: compact one-line JSON, at most 10 entries and 3 facts each, no generic crowds.
  About a third fewer tokens per answer, which is most of the time on a phone CPU.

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
