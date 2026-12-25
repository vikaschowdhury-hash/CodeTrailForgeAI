# FAQ

**Is GitHub Copilot required?** No. The project builds and runs without it.

**Do I need a database or Docker?** No. Everything is in memory and lost on restart.

**Is it free?** Keyword search and local Ollama embeddings are free. Anthropic AI answers are optional and billed by Anthropic.

**Does the app work without an API key?** Yes: it starts in search-only mode and AI modes return local evidence with status `ai-disabled`.

**What is sent to Anthropic?** In AI/Agent modes, selected repository snippets, the question and tool results. Search-only and embeddings stay local.

**Does it understand my language's syntax?** No. It indexes many file types by name/extension and chunks text by lines. No AST, symbol or compiler analysis.

**Is secret filtering guaranteed?** No. It is heuristic defense in depth.

**Can I expose it on a network?** No. It binds to 127.0.0.1 and has no authentication.

**Which platforms work?** Tested: macOS Apple Silicon with JDK 25.0.2. Others are untested locally; see CI.

**Why did an answer say `tool-limit-reached`, `timeout` or `budget-exceeded`?** A configured limit stopped the AI call; local search evidence is still returned.
