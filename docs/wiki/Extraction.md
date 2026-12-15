# Extraction

1. **Chunking.** A chapter is split into chunks that fit the model's context (`CodexConfig.chunkChars`).
2. **Prompt.** Each chunk is shown with numbered paragraphs, a small made-up example, and the names Codex
   already knows that appear in the chunk (`Prompts.extraction`). The model answers JSON: entities with
   facts, `links` between entities, and `stages` pairs for power systems.
3. **Parsing.** `ExtractionParser` is lenient: it finds the JSON, repairs truncated output, and accepts
   several shapes.
4. **Ingestion.** `ChapterIngestor` reconciles the answer with what is known:
   - names are cleaned and titles stripped ("Elder Kim" → known "Kim Seok" when unique)
   - an entity must actually be mentioned in the chapter text
   - the cited paragraph is used only if it is inside the chunk and not before the first mention;
     otherwise the last paragraph of the chunk (late is harmless, early is a spoiler)
   - quotes and sentences copied from the text are rejected
   - link labels map to fact kinds ("member of" → AFFILIATION, "rank" → RANK, "same as" → IDENTITY)
   - repairs for common small-model mistakes: reversed memberships are flipped, rank values such as
     "first" stay values, names shaped like groups or places ("... Academy", "... Realm") are never characters
5. **Commit.** All facts of a chapter are written at once; reprocessing a chapter replaces them.

Bump `Prompts.VERSION` when changing the prompt.
