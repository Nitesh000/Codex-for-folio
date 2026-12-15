# Security policy

## Supported versions

Only the latest release gets fixes.

## Reporting a vulnerability

Please do not open a public issue. Use
[GitHub private vulnerability reporting](https://github.com/Nitesh000/Codex-for-folio/security/advisories/new).
Include what you found and how to reproduce it. You will get a reply within a week.

Relevant areas: parsing untrusted EPUB files (`codex-epub`), parsing model output (`ExtractionParser`), and
anything that could make Codex reveal content past the reader's position.
