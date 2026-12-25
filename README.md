# CodeTrailForgeAI

[![License: Apache 2.0](https://img.shields.io/badge/License-Apache_2.0-blue.svg)](LICENSE)
[![Java CI](https://github.com/vikaschowdhury-hash/CodeTrailForgeAI/actions/workflows/ci.yml/badge.svg)](https://github.com/vikaschowdhury-hash/CodeTrailForgeAI/actions/workflows/ci.yml)

A local-first, read-only repository assistant. It indexes a folder on your machine, lets you search it with free keyword search, optionally adds local semantic search with Ollama embeddings, and optionally asks Anthropic Claude questions about the retrieved snippets, with source citations.

It is a small Spring Boot application, not a distributed production service.

## Features
- **Free keyword search** over class/method names, endpoints and source text. No API key, account, database or network needed.
- **Optional local embeddings** (Ollama `nomic-embed-text`) with an in-memory cosine-similarity index, blended with keyword ranking.
- **Optional AI answers** (Anthropic Claude, paid, default `claude-haiku-5-5`) grounded in cited snippets (`[S1]`...).
- **Optional read-only tool calling** (search, read indexed snippet, list Git commit summaries).
- **Bounded AI use**: request deadline, per-call timeout, call and tool caps, token budget (application-level safeguards, see Limitations).
- **Defense in depth** secret/sensitive-file filtering and prompt-injection mitigation.
- In-memory only: index data is discarded when the app stops.

GitHub Copilot is **not** required to run or build this project, and **no database** is required.

## Technology stack
Java 25, Spring Boot 4.2.1, Spring AI 2.1.1 (Anthropic and Ollama starters), Eclipse JGit, Maven (wrapper included), plain HTML/CSS/JS UI.

## Architecture
```mermaid
flowchart LR
  UI[Browser UI] --> C[RepoController /api]
  C --> RS[RepositoryService]
  RS --> CI[CodeIndex in memory<br/>keyword + cosine]
  RS -. optional embeddings .-> OL[(Ollama nomic-embed-text, local)]
  C --> AS[AssistantService]
  AS --> PS[PromptSupport + SensitiveContent]
  AS --> CC[ChatClient + budget advisor]
  CC -. optional, external .-> AN[Anthropic Claude]
  CC --> RT[ReadOnlyTools]
  RT --> RS
```
Details: [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).

## Supported file types for indexing
Indexing is an **extension/filename allowlist**, matched case-insensitively. It covers Java, Kotlin, Scala, Groovy, Python, JavaScript, TypeScript, C#, C, C++, Go, Rust, Swift, PHP, Ruby, Dart, SQL, shell, PowerShell and batch, plus build and infrastructure files (Maven `pom.xml`, Gradle, Makefile, CMake, Dockerfile, Jenkinsfile, Terraform `.tf`/`.hcl`, YAML, JSON, TOML, properties) and docs/web files (Markdown, reStructuredText, AsciiDoc, HTML, CSS). The exact list is `CodeIndex.EXTENSIONS` / `FILE_NAMES`.

**This is not language understanding.** There is no AST parsing, symbol resolution, type information or compiler-level analysis. Files are split into overlapping 48-line text chunks and ranked by keyword (and optional embedding) similarity; chunk boundaries ignore language structure. Tests verify that files are accepted, rejected and retrievable, not that code is understood.

## Quick start
Requires JDK 25. Full platform instructions: [docs/GETTING_STARTED.md](docs/GETTING_STARTED.md).
```bash
./mvnw -q -DskipTests package
java -jar target/codetrailforgeai.jar
```
Or `bash run.sh` (macOS/Linux; rebuilds a stale JAR through the Maven Wrapper, works from any directory). Open http://127.0.0.1:8080, click **Load sample repository**, choose **Search only** and search for `OrderService`.

Optional AI answers:
```bash
export ANTHROPIC_API_KEY=your-key   # never commit this
```
Optional semantic search: install Ollama, run `ollama pull nomic-embed-text`, then tick **Enable semantic search** and index again.

## Main endpoints
`GET /api/status`, `POST /api/index`, `POST /api/demo`, `GET /api/ai`, `GET /api/files`, `GET /api/file`, `GET /api/commits`, `GET /api/search?q=...`, `POST /api/ask` (`mode`, `answer`, `sources`, `warning`, `status`).

## Privacy
- Search-only mode and Ollama embeddings never leave your machine.
- In **AI answer** and **Agent tools** modes, selected repository snippets (and tool results) are sent to Anthropic, an external provider. The UI shows a notice. Review your organization's policy first and only index code you are allowed to share.
- The API key is read from `ANTHROPIC_API_KEY` and is not logged. Prompts, repository content and provider error text are not logged.
- No telemetry is implemented by this project.

## Limitations
- Server binds to `127.0.0.1`; **no authentication or multi-user isolation**. Do not expose it to a network.
- Secret detection is heuristic, **not a guarantee**. Hidden files, symlinks, binaries, files over 180,000 bytes, and caps of 1,200 files / 2,200 chunks apply.
- Embeddings cover the first 250 chunks; all chunks stay keyword-searchable.
- LLM answers can be wrong or incomplete; check the citations. Prompt-injection mitigation is reduction, not elimination.
- Cost controls (60 s request deadline, 15 s model timeout, 0 retries, 3 tool calls, 4 model calls, 16,000-token budget, 1,024 max output tokens; all configurable) are application-level. Cancellation cannot guarantee the provider will not bill a started call. No hard cost guarantee.
- Tested only on macOS (Apple Silicon, JDK 25.0.2) locally; other platforms rely on the CI matrix. See [docs/GETTING_STARTED.md](docs/GETTING_STARTED.md).

## Roadmap (ideas, not commitments)
Incremental refresh via JGit diffs, language-aware chunking, optional persistent vector store, evaluation harness. Any such change should keep local-first, read-only behavior.

## Contributing
See [CONTRIBUTING.md](CONTRIBUTING.md), [CODE_OF_CONDUCT.md](CODE_OF_CONDUCT.md) and [SECURITY.md](SECURITY.md). Build and test with `./mvnw -B clean verify`; no paid API key is needed.

## Screenshots
None are included yet.

## License
Apache License 2.0, Copyright 2026 Vikas Chowdhury. See [LICENSE](LICENSE) and [NOTICE](NOTICE). Third-party dependencies keep their own licenses; see [docs/DEPENDENCY_LICENSES.md](docs/DEPENDENCY_LICENSES.md).

Testing notes: [TESTING.md](TESTING.md). Manual smoke test: `python3 smoke_test.py` (add `--ai` for real calls; use `test_support/mock_*.py` to avoid them).
