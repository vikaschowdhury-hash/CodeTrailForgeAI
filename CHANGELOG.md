# Changelog
All notable changes follow [Keep a Changelog](https://keepachangelog.com/en/1.1.0/).

## [Unreleased]
### Added
- Apache License 2.0, NOTICE, Maven license metadata, Maven Wrapper.
- Open-source documentation: README, `docs/`, CONTRIBUTING, SECURITY, CODE_OF_CONDUCT, issue/PR templates.
- GitHub Actions matrix (Ubuntu, Windows, macOS; JDK 25), no API key required.

## [2.0.0]
### Added
- Anthropic Claude chat (default `claude-haiku-5-5`) with local Ollama `nomic-embed-text` embeddings.
- Keyless search-only startup; `GET /api/ai` status and UI notice about external providers.
- Secret/sensitive-file filtering, prompt/evidence separation, SLF4J logging, centralized exception handling.
- Bounded AI execution: 60 s request deadline, 15 s model timeout, no retries by default, 3 tool calls, 4 model calls, token budget; `timeout`, `budget-exceeded`, `tool-limit-reached` statuses.
- Multi-language allowlist indexing (extension/filename based, not parser based).
### Changed
- Packages reorganized; `ReadOnlyTools` extracted; mode/status enums with unchanged JSON names.
- Omitted `agent` / `semantic` JSON flags now default to `false`.
- `run.sh` rebuilds a stale JAR.
