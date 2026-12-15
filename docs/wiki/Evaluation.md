# Evaluation

Codex is judged on real books: are the right people found, are facts true, and does nothing show early?

## Locally

```bash
codex process --epub book.epub --store out.codex.json --endpoint http://127.0.0.1:8080/v1 --model qwen3-4b --from 3 --to 12
codex report  --epub book.epub --store out.codex.json --at-title "Chapter 10" --describe 10 --out report.md
```

The report lists power systems, the top characters with their entries as of the position, the world tree,
techniques, items and concepts, plus growth checkpoints that show how entries change over the book.

## On GitHub Actions

The `Codex eval` workflow runs a whole book in parallel shards on free runners. Each shard starts a
llama.cpp server, processes a range of chapters and uploads its store; a final job merges the stores and
writes the report. Book files and results are encrypted with a repository secret, because artifacts in a
public repository can be downloaded by anyone. Book files are never committed.
