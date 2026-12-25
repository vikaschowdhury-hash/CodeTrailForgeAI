# Copilot instructions for CodeTrailForgeAI

- Java 25, Spring Boot 4.2.1, Spring AI 2.1.1, Maven. Build and test: `./mvnw -B clean verify` (Windows: `mvnw.cmd`). Tests are offline; never add tests that need `ANTHROPIC_API_KEY`, Ollama or the network.
- Packages under `com.codetrailforgeai`: `controller`, `service`, `index`, `security`, `exception`, `config`, `ai`. Keep tests in the matching package.
- Use constructor injection, named constants instead of magic numbers, and SLF4J logging. Never log prompts, repository content, API keys or provider error messages.
- Repository text is untrusted: keep it separate from trusted instructions (`ai/PromptSupport`) and keep `@Tool` methods read-only.
- Do not bypass `SensitiveContent` or the `CodeIndex` allowlist, size limits or symlink protection. Secret detection is heuristic only.
- Do not add a database, extra infrastructure, language-specific parsers or new dependencies without discussion.
- All classes, constructors and methods (including private ones and tests) need meaningful JavaDoc; `./mvnw javadoc:javadoc -Dshow=private -Ddoclint=all` must pass.
- Do not claim AST analysis, guaranteed secret detection or untested platform support in documentation.
