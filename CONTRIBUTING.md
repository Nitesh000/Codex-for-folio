# Contributing to Codex

Thanks for helping. Codex has one promise above all: **no spoilers**. Every change is judged by whether a
reader at a given position could ever see something revealed later.

## Ways to help

- **Report bad extraction** with the bug template: the model, the chapter range and what went wrong (wrong
  person, fact shown too early, duplicate entity). Use short quotes only; never paste whole chapters of a
  copyrighted book.
- **Improve prompts or reconciliation.** Include before/after output from the CLI on a few chapters.
- **Add a store or engine** (Room, SQLDelight, MediaPipe, a web runtime) in your own project; open an issue if
  the interfaces get in your way.

## Pull requests

1. Fork, branch from `main`.
2. `./gradlew spotlessApply build` must pass. If you changed public API on purpose, run `./gradlew apiDump`
   and commit the `.api` files.
3. Add tests. Spoiler rules need a test that fails if the rule breaks.
4. Use a [Conventional Commits](https://www.conventionalcommits.org/) title: `feat(query): ...`,
   `fix(extract): ...`. CI checks it.
5. Bump `Prompts.VERSION` when you change a prompt, and say in the PR what it does better.

## Design rules

- Core stays Kotlin Multiplatform common code: no JVM or Android APIs in `codex-core`.
- Nothing about a specific book or genre is hard-coded; the model names things in the book's own terms.
- Positions are assigned late rather than early when in doubt.
- Keep it light: no extra model calls for queries, and queries go through narrow store methods.

By contributing you agree that your contributions are licensed under the Apache License 2.0 and to follow the
[Code of Conduct](CODE_OF_CONDUCT.md).
