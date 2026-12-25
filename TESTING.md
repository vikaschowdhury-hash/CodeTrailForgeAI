# Validation — Anthropic migration (December 25, 2026)

- `mvn test` (JDK 25.0.2, Spring Boot 4.2.1, Spring AI 2.1.1): 10 tests pass. They cover keyless startup and search-only fallback, a mocked `ChatModel`, a loopback Anthropic stub (verifies flattened properties, no sampling options, and the tool-call loop), and the read-only tool list. No real Anthropic or Ollama call is made.
- `smoke_test.py` and `test_support/mock_*.py` were updated but not executed in this environment (no working Python 3).

---

# Phase 1 validation

- `mvn test`: 33 tests, all external services mocked or served by a loopback stub. New suites cover secret patterns and file names, prompt delimiters and attribution, tool output budgets, Spring AI timeout/retry/tool-call limits through the real Anthropic client, exception handling (MockMvc) and log safety.
- The tests do not establish that all secrets are detected or that prompt injection is impossible.

# Phase 2 validation

- `mvn -B clean verify`: 41 tests pass (33 preserved, adapted for packages, enums and the tool-limit status; 8 new: enum JSON, safe paths, tool snapshot isolation and concurrent budget, chunk overlap). A race in the tool output budget found by the new concurrency test was fixed with a compare-and-set loop.

# Phase 3 validation

- `mvn -B clean verify`: 53 tests, no real network calls. New: `RequestBudgetTest` (call cap, token budget, estimates, deadline, concurrent admission), `AnthropicBudgetWireTest` (loopback stub through the real Spring AI client: model-call cap stops the tool loop after exactly 3 requests, reported usage stops the next call, a slow provider yields `timeout` before it answers, 6 concurrent requests are budgeted independently), shipped defaults, omitted JSON flags. `AnthropicLimitsWireTest` now expects `timeout` for a slow provider.
- Not verified: cancellation does not prove the provider stops billing; real Anthropic token counts differ from the estimates.

# Multi-language indexing validation

- `MultilingualIndexingTest` (parameterized): 65 accepted names incl. upper-case extensions and extensionless build files, 27 rejected names (sensitive, hidden, binary, minified, unknown), the 25-file synthetic fixture is fully indexed and each language file is the top keyword hit for its marker word, and a temp-folder test shows sensitive names, secret content, NUL bytes, oversize files and symlinks stay excluded. Verifies indexing only, not language semantics.

# Earlier validation — version 2.0.0 (Ollama/Qwen, December 21, 2026)

- Maven 3.9.12 ran `mvn clean package` using JDK 25.0.5.1, Spring Boot 4.2.1, Spring Framework 7.1.1 and Spring AI 2.1.1. BUILD SUCCESS; four JUnit tests passed, zero failures or errors.
- All nine offline HTTP smoke assertions passed without the Ollama server running. UI HTML was served and JavaScript passed syntax checking.
- Against the included mock Ollama server, the three additional assertions passed: embeddings, source-grounded RAG response, and a read-only recentCommits tool loop that returned the tool result to the model. The mock also verified the actual model names and 4096-token context request.
- Actual model inference, semantic relevance, answer quality, Mac memory usage and browser interaction are not established by the mock. Run the real-model smoke test on your M4 Mac.
- CI workflow runs Maven tests without Ollama. It has not been executed on GitHub because no remote repository was created.

## Reproduce
Build: `./mvnw clean package`; run source build with `bash run.sh --source` or packaged release with `bash run.sh`.
With the app running: `python3 smoke_test.py`.
With real Anthropic and Ollama (sends snippets to Anthropic): `ANTHROPIC_API_KEY=... bash run.sh`, then `python3 smoke_test.py --ai`.
For mocks only: stop real Ollama, run `python3 test_support/mock_ollama.py` and `python3 test_support/mock_anthropic.py`, start the app with `ANTHROPIC_API_KEY=test-key SPRING_AI_ANTHROPIC_BASE_URL=http://127.0.0.1:8089 bash run.sh`, then `python3 smoke_test.py --ai --mock-agent`.
