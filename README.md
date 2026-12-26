# CodeTrailForgeAI

[![License: Apache 2.0](https://img.shields.io/badge/License-Apache_2.0-blue.svg)](LICENSE)
[![Java CI](https://github.com/vikaschowdhury-hash/CodeTrailForgeAI/actions/workflows/ci.yml/badge.svg)](https://github.com/vikaschowdhury-hash/CodeTrailForgeAI/actions/workflows/ci.yml)

A local-first, read-only repository assistant. It indexes a folder on your machine, lets you search it with free keyword search, optionally adds local semantic search with Ollama embeddings, and optionally asks Anthropic Claude questions about the retrieved snippets, with source citations.

It is a small Spring Boot application, not a distributed production service.

![CodeTrailForgeAI dashboard showing the repository workspace with the sample repository indexed, index statistics and the Ask your repository panel with AI answer, Search only and Agent tools modes](docs/images/dashboard.png)
*The CodeTrailForgeAI dashboard with the bundled sample repository indexed.*

## Features
- **Free keyword search** over class/method names, endpoints and source text. No API key, account, database or network needed.
- **Overview questions**: generic questions such as "Explain this repository" select README files, build manifests and a spread of source files (first chunk of each) instead of keyword-ranking. Named classes or files in the question are prioritised; it is file-name and layout based, not code understanding, and unrelated questions are not padded with README text.
- **Optional local embeddings** (Ollama `nomic-embed-text`) with an in-memory cosine-similarity index, blended with keyword ranking.
- **Optional AI answers** (Anthropic Claude, paid, default `claude-haiku-5-5`) grounded in cited snippets (`[S1]`...).
- **Optional read-only tool calling** (search, read indexed snippet, list Git commit summaries).
- **Source citations**: every excerpt shown to the model (initial retrieval and tool results) gets a stable id (`S1`, `S2`, ...); `[S#]` in an answer is a button that opens the matching entry in the Retrieved source evidence panel. Unknown ids are shown as plain text.
- **Safe Markdown answers**: headings, paragraphs, bold, lists, inline code and fenced code render via DOM construction only (no raw HTML, no external libraries, restrictive Content-Security-Policy).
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
- Citations: ids are assigned by the application, not by the model; a model can still cite the wrong id or cite none. Only evidence actually returned to the model is listed. The Markdown renderer has no nested lists, tables, italics or links (they appear as literal text).
- Server binds to `127.0.0.1`; **no authentication or multi-user isolation**. Do not expose it to a network.
- Secret detection is heuristic, **not a guarantee**. Hidden files, symlinks, binaries, files over 180,000 bytes, and caps of 1,200 files / 2,200 chunks apply.
- Embeddings cover the first 250 chunks; all chunks stay keyword-searchable.
- LLM answers can be wrong or incomplete; check the citations. Prompt-injection mitigation is reduction, not elimination.
- Cost controls (60 s request deadline, 15 s model timeout, 0 retries, 3 tool calls, 4 model calls, 16,000-token budget, 1,024 max output tokens; all configurable) are application-level. Cancellation cannot guarantee the provider will not bill a started call. No hard cost guarantee.
- Tested only on macOS (Apple Silicon, JDK 25.0.2) locally; other platforms rely on the CI matrix. See [docs/GETTING_STARTED.md](docs/GETTING_STARTED.md).

## Roadmap (ideas, not commitments)
Incremental refresh via JGit diffs, language-aware chunking, optional persistent vector store, evaluation harness. Any such change should keep local-first, read-only behavior.

## Screenshots
Captured from a local run on the bundled sample repository (and, for the last two, this project's own folder). Hybrid search combines keyword and optional embedding scores; the capture below was taken with embeddings off, so it shows keyword ranking.

| | |
|---|---|
| ![Search-only results for the query OrderService, listing seven source excerpts S1 to S7 with file paths and line ranges](docs/images/hybrid-search.png)<br>**Search.** Search-only mode returns ranked, cited excerpts without any API key. Embeddings were disabled in this capture. | ![AI answer mode explaining the architecture of the sample repository with bold headings, a numbered list and clickable S1 to S7 citation buttons](docs/images/repo-qa.png)<br>**AI repository Q&A.** An answer rendered as safe Markdown with `[S#]` citations. |
| ![Agent tools mode answering a question about OrderService and OrderValidator in six bullet points with citations S2 to S5](docs/images/agent-mode-qa.png)<br>**Agent tools.** The model reads indexed files through read-only tools and cites what it read. | ![Retrieved source evidence panel with source S4 expanded to show the OrderController.java excerpt](docs/images/source-navigation.png)<br>**Source navigation.** Each citation id opens the matching excerpt in the evidence panel. |
| ![Git history panel showing one recent commit of the indexed repository with its short hash, subject and date](docs/images/git-history.png)<br>**Git history.** Recent commit summaries for an indexed Git working tree. | |

## Verification
- **Automated:** `./mvnw -B clean verify` passes **217 Java tests** (December 25, 2026, macOS Apple Silicon, JDK 25.0.2). All use mocks or loopback servers, so no API key or paid call is needed. JavaDoc generation succeeds with two known default-constructor warnings. The JavaScript renderer tests run in CI with Node, not in Maven.
- **Live Anthropic runs:** RAG answers and agent-mode tool calling were verified manually against the real Anthropic API with Claude Haiku 5.5 on December 25, 2026. These are individual manual observations on a MacBook Air M4 (16 GB RAM), **not performance benchmarks and not guaranteed costs**. Latency and pricing vary.

| Mode | Latency | Model calls | Input tokens | Output tokens | Estimated cost |
|---|---:|---:|---:|---:|---:|
| RAG overview | 5,813 ms | 1 | 1,437 | 1,014 | $0.0006507 |
| Agent overview | 5,099 ms | 1 | 2,038 | 1,024 | $0.0007158 |
| Agent with tools | 3,835 ms | 2 | 4,590 | 766 | $0.0008420 |

Estimated total: $0.0022085, computed at $0.10 per million input tokens and $0.50 per million output tokens. The agent overview run reached the configured 1,024-token output limit. Check Anthropic's current pricing before relying on these figures.

## Contributing
See [CONTRIBUTING.md](CONTRIBUTING.md), [CODE_OF_CONDUCT.md](CODE_OF_CONDUCT.md) and [SECURITY.md](SECURITY.md). Build and test with `./mvnw -B clean verify`; no paid API key is needed.

## License
Apache License 2.0, Copyright 2026 Vikas Chowdhury. See [LICENSE](LICENSE) and [NOTICE](NOTICE). Third-party dependencies keep their own licenses; see [docs/DEPENDENCY_LICENSES.md](docs/DEPENDENCY_LICENSES.md).

Testing notes: [TESTING.md](TESTING.md). Manual smoke test: `python3 smoke_test.py` (add `--ai` for real calls; use `test_support/mock_*.py` to avoid them).
