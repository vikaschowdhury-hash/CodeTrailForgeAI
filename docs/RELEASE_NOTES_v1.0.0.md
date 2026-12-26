# CodeTrailForgeAI 1.0.0 — release notes (draft)

> Draft for the future Git tag `v1.0.0`. The tag has not been created and nothing has been published. Fill in the release date when tagging.

First public release of a local-first, read-only repository assistant (Java 25, Spring Boot 4.2.1, Spring AI 2.1.1).

## Highlights
- Free keyword search over an in-memory index of a local folder. No database, no account, no API key.
- Overview questions ("Explain this repository", "Describe the architecture", "What technology stack does this project use?") are answered from README files, build manifests and a spread of source files. Named classes or files are prioritised.
- Optional local semantic search with Ollama `nomic-embed-text` (in-memory cosine similarity).
- Optional AI answers with Anthropic Claude (paid; default `claude-haiku-5-5`) and optional read-only tools, with cited sources (`[S1]`...) and a safe Markdown renderer.
- Bounded AI use: 60 s request deadline, 15 s model timeout, no retries by default, 3 tool calls, 4 model calls, a token budget, 1024 output tokens. These are application-level limits, not provider-side billing guarantees.
- Allowlist-based multi-language indexing with secret and sensitive-file filtering (heuristic, not a guarantee).
- Apache License 2.0.

## Privacy
Search-only mode never leaves your machine. In AI modes, selected redacted snippets are sent to Anthropic. GitHub Copilot is not required.

## Known limitations
- Indexing is extension/filename based; there is no AST or compiler-level analysis.
- No authentication; binds to 127.0.0.1 only. Do not expose it to a network.
- CI has not been run on GitHub; tested locally on macOS Apple Silicon only.
- The JS renderer tests are not run by Maven (they run in CI with Node 22).
- Secret redaction is best-effort.

## Upgrade notes
None: first public release. Earlier internal builds carried the working label "2.0.0"; that number was never published.
