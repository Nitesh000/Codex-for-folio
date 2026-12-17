<p align="center">
  <img src="branding/codex-logo.svg" width="120" alt="Codex logo">
</p>

<h1 align="center">Codex</h1>

<p align="center">
  <a href="https://github.com/Nitesh000/Codex-for-folio/actions/workflows/ci.yml"><img src="https://github.com/Nitesh000/Codex-for-folio/actions/workflows/ci.yml/badge.svg" alt="CI"></a>
  <a href="https://jitpack.io/#Nitesh000/Codex-for-folio"><img src="https://jitpack.io/v/Nitesh000/Codex-for-folio.svg" alt="JitPack"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-Apache--2.0-blue" alt="License"></a>
</p>

**A spoiler-free knowledge engine for novels.** Codex reads a book with a small local language model and builds
a fandom-style wiki of its characters, places, groups, power systems, techniques and items. Every fact is tagged
with the chapter and paragraph where it is revealed, so you can ask *"who is this, as of where I am?"* and never
get a spoiler.

Codex is the engine behind the [Folio](https://github.com/Nitesh000/folio) reader, but it has no UI and no
dependency on Folio. Any reader, web-novel site or tool can use it.

## How it works

```
chapter text ──► chunk ──► local LLM extracts entities + facts (JSON) ──► reconcile & tag positions ──► store
                                                                                                         │
reader position (chapter 201, paragraph 40) ──► filter facts <= position ──► merge (newest wins) ──► entry
                                                                                    └──► rewrite into one description (cached)
```

* **One spoiler rule.** A fact or name is visible if its position is `<=` the reader's position: everything in
  earlier chapters, plus the current chapter up to the paragraph reached.
* **Positions are assigned defensively.** A fact gets the paragraph the model cited only if that paragraph was
  in the text shown to the model and not before the entity is first named; otherwise it is pushed later. Late is
  harmless, early would be a spoiler.
* **Descriptions grow, they don't stack.** Small facts are stored; a reader sees one clean wiki-style paragraph,
  rewritten from the previous description plus what was revealed since, and cached.
* **Newest fact wins.** Servant → outer disciple → sect leader: the latest role is current, older ones become
  background.
* **Identity reveals don't leak backwards.** Two entities known separately are linked from the reveal onward,
  never merged, so "the masked man" doesn't inherit the hero's history.
* **No hardcoded world.** The model labels things in the book's own terms (sect, lower realm, martial rank);
  places nest into a world tree and power stages are ordered from every "A is below B" the book reveals.
* **Front matter is skipped.** Character glossaries at the start of an EPUB would leak later characters.
* **Light on the device.** Chapters are processed once, just ahead of the reader; queries are narrow and
  indexed; name highlighting is a single pass per paragraph regardless of how many names the book has.

## Modules

| Module | What | Platforms |
|---|---|---|
| `codex-core` | Model, extraction prompts and parser, reconciliation, spoiler-safe queries, descriptions, planner, store interface | Kotlin Multiplatform (JVM/Android today; JS/Wasm/iOS ready) |
| `codex-epub` | EPUB reader as a `BookSource`, and the shared paragraph rule (Kotlin + the matching JavaScript for WebView readers) | JVM / Android |
| `codex-cli` | Run Codex on an EPUB against any OpenAI-compatible model server and write a report | JVM |

## Use it

```kotlin
val codex = Codex(store = myStore, llm = myEngine)          // CodexStore + LlmEngine are yours to plug in

codex.processAhead(book, reader = Position(201, 40))        // current chapter + 2 ahead, then backfill
val entry = codex.entry(book.bookId, "lin-feng", Position(201, 40))   // facts, background, rank, place path, links
val text  = codex.describe(book.bookId, "lin-feng", Position(201, 40))  // one clean description
val wiki  = codex.index(book.bookId, Position(201, 40))     // characters, world tree, power systems...
val hits  = codex.lookup(book.bookId, "Lin Feng's", Position(201, 40)) // tap / selection lookup

// An entry came out wrong? Read everything about it again, steered by the reader, and rewrite it.
codex.refine(book, "lin-feng", Position(201, 40), request = "He's her brother, not her father")
```

`LlmEngine` is one suspend function, so it can wrap llama.cpp, MediaPipe / LiteRT-LM, or an HTTP server.
Recommended models: Qwen3 4B Instruct 2507 or Qwen3 1.7B (Apache-2.0), 4k context, quantised (Q4_K_M).
Check a model's licence before shipping it: Qwen2.5 3B, for example, is non-commercial.

### Gradle

Via [JitPack](https://jitpack.io/#Nitesh000/Codex-for-folio):

```kotlin
repositories { maven("https://jitpack.io") }
dependencies { implementation("com.github.Nitesh000.Codex-for-folio:codex-core:<tag>") }
```

## Try it on a book

```bash
# any OpenAI-compatible server, e.g. llama.cpp: llama-server -m Qwen3-4B-Instruct-2507-Q4_K_M.gguf -c 4096
./gradlew :codex-cli:installDist
codex-cli/build/install/codex/bin/codex chapters --epub book.epub
codex-cli/build/install/codex/bin/codex process  --epub book.epub --store book.codex.json \
    --endpoint http://127.0.0.1:8080/v1 --from 3 --to 40
codex-cli/build/install/codex/bin/codex report   --epub book.epub --store book.codex.json \
    --at-title "Chapter 30" --out report.md
```

## Documentation

- [Docs home](docs/wiki/Home.md): concepts, the spoiler model, extraction, stores, integration, evaluation
- [DEVELOPMENT.md](DEVELOPMENT.md): building, testing, releasing
- [CONTRIBUTING.md](CONTRIBUTING.md), [CODE_OF_CONDUCT.md](CODE_OF_CONDUCT.md), [SECURITY.md](SECURITY.md),
  [CHANGELOG.md](CHANGELOG.md)

## Licence

Copyright 2026 Nitesh Kumar Tudu (Nitesh000). Licensed under the [Apache License 2.0](LICENSE). See [NOTICE](NOTICE).
