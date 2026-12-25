# Contributing

Thanks for helping improve CodeTrailForgeAI.

## Setup
Requires JDK 25. No API key, Ollama or database is needed to build and test.
```bash
./mvnw -B clean verify          # Windows: mvnw.cmd -B clean verify
./mvnw -B javadoc:javadoc -Dshow=private -Ddoclint=all
```
Tests mock all model calls (mocked `ChatModel`/`EmbeddingModel` and loopback stubs). Never add a test that calls a real provider.

## Guidelines
- Keep the package layout (`controller`, `service`, `index`, `security`, `exception`, `config`, `ai`); put tests in the matching package.
- Constructor injection, named constants, SLF4J logging. Never log prompts, repository content, API keys or provider error text.
- Do not weaken `SensitiveContent`, the `CodeIndex` allowlist, size limits or symlink protection.
- Keep `@Tool` methods read-only.
- JavaDoc is required on all classes, constructors and methods, including private ones and tests.
- Do not add a database, new infrastructure or language parsers without opening an issue first.
- Do not claim capabilities (AST analysis, guaranteed secret detection, platform support) that are not evidenced.
- Update `CHANGELOG.md` and docs for user-visible changes.

## Pull requests
Fork, branch, make a focused change, fill in the PR template and ensure CI passes. By contributing you agree your contribution is licensed under the Apache License 2.0 (see LICENSE). Participation is governed by the [Code of Conduct](CODE_OF_CONDUCT.md).
