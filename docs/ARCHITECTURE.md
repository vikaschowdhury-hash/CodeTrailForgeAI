# Architecture

## Packages (`com.codetrailforgeai`)
| Package | Responsibility |
|---|---|
| `controller` | `RepoController`: REST under `/api` |
| `service` | `RepositoryService`: index lifecycle, embeddings, Git history |
| `index` | `CodeIndex`: allowlist scan, 48-line chunks (8 overlap), keyword scoring, cosine similarity |
| `security` | `SensitiveContent`: secret / sensitive-name detection and redaction |
| `ai` | `AssistantService`, `ReadOnlyTools`, `PromptSupport`, `RequestBudget`, `BudgetedToolCallingAdvisor`, `AnswerMode`, `AnswerStatus` |
| `config` | `AiLimits` (character, time, call and token limits) |
| `exception` | `ApiExceptionHandler` (`@RestControllerAdvice`) |

## Indexing and retrieval
`CodeIndex` walks the folder without following symlinks, accepts only allowlisted names (case-insensitive), skips hidden entries, oversized, non-UTF-8, secret-like and sensitive-named files, and splits text into overlapping line chunks. Search combines keyword ranking with, when embeddings exist, cosine similarity between the query vector and chunk vectors (held in memory). There is no AST parsing or language-specific logic.

## Embeddings
Spring AI `EmbeddingModel` talks to local Ollama (`nomic-embed-text`). The first 250 chunks are embedded in batches; on failure the app reports keyword fallback.

## AI path
`AssistantService` builds a trusted system message and puts repository evidence inside `<untrusted_repository_evidence>` with escaped delimiters and sanitized paths. A `ChatClient` (Spring AI Anthropic) answers; in agent mode a per-request `ReadOnlyTools` instance exposes read-only `@Tool` methods over an immutable snapshot with a shared output budget. `BudgetedToolCallingAdvisor` and `RequestBudget` enforce model-call count, deadline and token budget. Outcomes map to `AnswerStatus`: `ok`, `no-evidence`, `ai-disabled`, `tool-limit-reached`, `model-failed`, `timeout`, `budget-exceeded`.

## Limits (defaults)
Evidence 4,700 chars; snippet 1,200; tool snippet 900; tool output 6,000 per request; request deadline 60 s; model timeout 15 s; retries 0; tool calls 3; model calls 4; token budget 16,000; max output 1,024. These are application-level controls; they do not guarantee provider billing.


## Dependency licensing
See [DEPENDENCY_LICENSES.md](DEPENDENCY_LICENSES.md).
