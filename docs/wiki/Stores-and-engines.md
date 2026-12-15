# Stores and engines

## CodexStore

Implement `CodexStore` over your database. The important query is "facts for an entity up to a position":
`chapter < c OR (chapter = c AND paragraph <= p)`, with an index on (book, entity, chapter, paragraph).
`commitChapter` must be atomic. `InMemoryCodexStore` is a reference implementation with JSON snapshots;
Folio's `SqliteCodexStore` is a production one on Android SQLite.

## LlmEngine

```kotlin
interface LlmEngine {
    val contextTokens: Int
    suspend fun complete(request: LlmRequest): String
}
```

Return the raw text. When `request.expectJson` is true, constrain output to JSON if your runtime can (Folio
uses a llama.cpp GBNF grammar). Temperature 0 is recommended for extraction.
