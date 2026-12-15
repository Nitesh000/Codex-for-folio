# Developing Codex

## Requirements

JDK 17 or newer. Nothing else: Gradle comes from the wrapper.

## Build and test

```bash
./gradlew spotlessApply      # format (ktlint)
./gradlew build              # compile, API check, all tests
./gradlew apiDump            # after an intended public API change; commit the .api files
./gradlew :codex-cli:installDist
```

Tests use a scripted fake model (`codex-core/src/commonTest/.../Fakes.kt`), so they are fast and need no model.
Add a test for every spoiler rule you touch: the reader must never see something past their position.

## Modules

| Module | Main types |
|---|---|
| `codex-core` | `Codex`, `CodexConfig`, `Position`, `Entity`, `Fact`, `CodexStore`, `InMemoryCodexStore`, `LlmEngine`, `ChapterIngestor`, `Prompts`, `ExtractionParser`, `Describer`, `PowerSystems`, `WorldTree`, `NameMatcher`, `ProcessingPlanner` |
| `codex-epub` | `EpubBook`, `Paragraphs`, `StoryStart` |
| `codex-cli` | `chapters`, `scan`, `process`, `merge`, `report` commands; `OpenAiCompatibleEngine` |

## Trying changes on a real book

Run any OpenAI-compatible server (llama.cpp's `llama-server`, Ollama, llama-cpp-python) and use the CLI:

```bash
codex process --epub book.epub --store out.codex.json --endpoint http://127.0.0.1:8080/v1 --model qwen3-4b --from 3 --to 10
codex report  --epub book.epub --store out.codex.json --at-title "Chapter 8" --describe 10 --out report.md
```

For long books, split the chapters across machines and join the stores with `codex merge`. The
`Codex eval` workflow does this on GitHub Actions (see [docs/wiki/Evaluation.md](docs/wiki/Evaluation.md)).

Never commit book files or stores made from copyrighted books (`*.epub` and `*.codex.json` are ignored).

## Releasing

1. Update `CHANGELOG.md`.
2. Tag (`git tag v0.2.0 && git push origin v0.2.0`) or run the Release workflow from the Actions tab with the version.

The release workflow builds, publishes `codex-core` and `codex-epub` to GitHub Packages and creates a GitHub
release with the CLI zip. JitPack builds tags on demand.
