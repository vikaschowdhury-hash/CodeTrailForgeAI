# Changelog
All notable changes follow [Keep a Changelog](https://keepachangelog.com/en/1.1.0/).

## [Unreleased]

## [1.0.0] - Not yet released
First public release. Release notes: [docs/RELEASE_NOTES_v1.0.0.md](docs/RELEASE_NOTES_v1.0.0.md). The Git tag `v1.0.0` has not been created.

### Added
- Repository overview retrieval for generic questions ("Explain this repository", "Describe the architecture", "What technology stack does this project use?"): README files, build manifests and representative source files from across the directories, within the existing evidence budget. Explicitly named classes and files are prioritised; targeted questions keep the existing hybrid scoring.
- `GET /api/version` and a UI footer version taken from Maven build metadata (`build-info`).
- Stable source ids (`S1`...) for initial and tool evidence, clickable `[S#]` citations and a DOM-only safe Markdown renderer for AI answers; initial evidence is redacted and truncated in replies like tool evidence; CSP meta tag.
- Apache License 2.0, NOTICE, Maven license metadata, Maven Wrapper.
- Open-source documentation: README, `docs/`, CONTRIBUTING, SECURITY, CODE_OF_CONDUCT, issue/PR templates.
- GitHub Actions matrix (Ubuntu, Windows, macOS; JDK 25), no API key required.

### Pre-release development history
The items below were developed under the internal working label "2.0.0" (after an earlier Ollama/Qwen prototype) and were never published under that number. They are part of 1.0.0.

#### Added
- Anthropic Claude chat (default `claude-haiku-5-5`) with local Ollama `nomic-embed-text` embeddings.
- Keyless search-only startup; `GET /api/ai` status and UI notice about external providers.
- Secret/sensitive-file filtering, prompt/evidence separation, SLF4J logging, centralized exception handling.
- Bounded AI execution: 60 s request deadline, 15 s model timeout, no retries by default, 3 tool calls, 4 model calls, token budget; `timeout`, `budget-exceeded`, `tool-limit-reached` statuses.
- Multi-language allowlist indexing (extension/filename based, not parser based).
#### Changed
- Packages reorganized; `ReadOnlyTools` extracted; mode/status enums with unchanged JSON names.
- Omitted `agent` / `semantic` JSON flags now default to `false`.
- `run.sh` rebuilds a stale JAR.
