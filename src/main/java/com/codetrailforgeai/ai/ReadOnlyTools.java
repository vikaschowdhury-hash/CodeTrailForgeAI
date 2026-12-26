package com.codetrailforgeai.ai;

import com.codetrailforgeai.config.AiLimits;
import com.codetrailforgeai.index.CodeIndex;
import com.codetrailforgeai.security.SensitiveContent;
import com.codetrailforgeai.service.RepositoryService;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.ai.tool.annotation.Tool;

/**
 * Read-only operations exposed to Claude as Spring AI tools in agent mode.
 *
 * <p>Spring AI derives each tool's JSON schema from the method signature and sends the {@link Tool#description()}
 * text to the model. Tools operate only on one immutable {@link CodeIndex.Snapshot} and the Git log; they cannot
 * read arbitrary files or modify anything.
 *
 * <p><b>Outbound safety:</b> results go to the external provider, so every text is redacted with
 * {@link com.codetrailforgeai.security.SensitiveContent#redact}, truncated and escaped, and file paths are made
 * safe with {@link PromptSupport#safePath}. All calls of one instance share one character budget
 * ({@link AiLimits#maxToolOutputChars()}); once it is spent, tools return empty results.
 *
 * <p><b>Isolation and thread safety:</b> {@link AssistantService} creates a new instance per request, bound to
 * the snapshot current at that time, so a concurrent re-index cannot change what a running request sees and
 * budgets are never shared between requests. The snapshot is immutable and the remaining budget is an
 * {@link AtomicInteger}, so one instance may also be called concurrently by parallel tool calls.
 *
 * <p><b>Citations:</b> search and file-read results carry a citation id from the request's {@link SourceRegistry}.
 * An excerpt is registered only after it has been charged to the budget, i.e. only evidence actually returned to
 * the model can be cited. Commit summaries are not registered because they are not source files.
 */
public final class ReadOnlyTools {
    /** Maximum characters of one commit subject returned to the model. */
    static final int MAX_COMMIT_SUBJECT_CHARS = 200;
    /** Number of hits a search tool call may return. */
    static final int TOOL_HITS = 3;
    /** Number of chunks a file read tool call may return. */
    static final int TOOL_CHUNKS = 3;

    /** The immutable index all tools read from. */
    private final CodeIndex.Snapshot snapshot;
    /** Used for hybrid search and Git history. */
    private final RepositoryService repositories;
    /** Per-item character limit. */
    private final int snippetChars;
    /** Characters of tool output still available to this request. */
    private final AtomicInteger remaining;
    /** Request-scoped registry that gives every returned excerpt its citation id. */
    private final SourceRegistry registry;

    /**
     * Binds the tools to a snapshot, an output budget and a source registry.
     *
     * @param snapshot     the index the tools may read
     * @param repositories used for search and Git history
     * @param limits       source of the per-item and per-request character budgets
     * @param registry     request-scoped registry that assigns citation ids to returned excerpts; shared with the
     *                     initial evidence of the same request
     */
    public ReadOnlyTools(CodeIndex.Snapshot snapshot, RepositoryService repositories, AiLimits limits,
                         SourceRegistry registry) {
        this.snapshot = snapshot;
        this.repositories = repositories;
        this.snippetChars = limits.maxToolSnippetChars();
        this.remaining = new AtomicInteger(limits.maxToolOutputChars());
        this.registry = registry;
    }

    /**
     * Binds the tools to a snapshot and an output budget with a private, empty source registry.
     *
     * @param snapshot     the index the tools may read
     * @param repositories used for search and Git history
     * @param limits       source of the per-item and per-request character budgets
     */
    public ReadOnlyTools(CodeIndex.Snapshot snapshot, RepositoryService repositories, AiLimits limits) {
        this(snapshot, repositories, limits, new SourceRegistry());
    }

    /**
     * Text prepared for one tool item.
     *
     * @param forModel the redacted, truncated and escaped text returned to the model
     * @param forUi    the redacted and equally truncated, unescaped text shown in the evidence panel
     */
    private record Charged(String forModel, String forUi) {
    }

    /**
     * Prepares one tool text with an explicit length cap and charges it to the request budget atomically.
     *
     * @param text raw repository text
     * @param cap  maximum characters for this item
     * @return the sanitized text for the model and the matching display text, or {@code null} when the budget is
     *         exhausted (the item must be dropped); the last item is shortened to fit the remaining budget
     */
    private Charged charge(String text, int cap) {
        while (true) {
            int left = remaining.get();
            if (left <= 0) {
                return null;
            }
            int limit = Math.min(cap, left);
            String safe = PromptSupport.sanitize(text, limit);
            if (remaining.compareAndSet(left, left - Math.min(left, safe.length()))) {
                return new Charged(safe, PromptSupport.truncate(SensitiveContent.redact(text), limit));
            }
        }
    }

    /**
     * Charges one excerpt to the budget and registers it, so only evidence actually returned to the model gets
     * an id.
     *
     * @param path      real repository path of the excerpt
     * @param startLine first line
     * @param endLine   last line
     * @param content   raw excerpt text
     * @param score     relevance score
     * @return the model-facing source with its citation id, or {@code null} when the budget is exhausted
     */
    private CitedSource cite(String path, int startLine, int endLine, String content, double score) {
        Charged charged = charge(content, snippetChars);
        if (charged == null) {
            return null;
        }
        String id = registry.register(path, startLine, endLine, charged.forUi(), score);
        return new CitedSource(id, PromptSupport.safePath(path), startLine, endLine, charged.forModel(), score);
    }

    /**
     * Tool: searches the snapshot with the same hybrid ranking as the UI search.
     *
     * @param query model-supplied search text; {@code null} is treated as empty
     * @return up to {@value #TOOL_HITS} hits, each with a citation id, a safe path and sanitized, truncated
     *         content, fewer once the budget runs out; may be empty
     */
    @Tool(description = "Find relevant snippets in the indexed repository. Returns ids, paths, line ranges and source text; cite results by id.")
    public List<CitedSource> searchRepository(String query) {
        List<CitedSource> out = new ArrayList<>();
        for (var hit : repositories.search(snapshot, query == null ? "" : query, TOOL_HITS)) {
            CitedSource cited = cite(hit.path(), hit.startLine(), hit.endLine(), hit.content(), hit.score());
            if (cited == null) {
                break;
            }
            out.add(cited);
        }
        return out;
    }

    /**
     * Tool: returns indexed chunks of one file by exact repository-relative path.
     *
     * @param path exact path as listed by the index; no normalisation is applied
     * @return up to the first {@value #TOOL_CHUNKS} chunks of that file, each with a citation id, a safe path and
     *         sanitized, truncated content, fewer once the budget runs out; empty for unknown paths
     */
    @Tool(description = "Read indexed snippets of an exact repository-relative source file path. Returns ids, line ranges and source text; cite results by id. No arbitrary filesystem access.")
    public List<CitedSource> readIndexedFile(String path) {
        List<CitedSource> out = new ArrayList<>();
        for (var chunk : CodeIndex.read(snapshot, path).stream().limit(TOOL_CHUNKS).toList()) {
            CitedSource cited = cite(chunk.path(), chunk.startLine(), chunk.endLine(), chunk.content(), 0);
            if (cited == null) {
                break;
            }
            out.add(cited);
        }
        return out;
    }

    /**
     * Tool: lists recent Git commit summaries (not diffs).
     *
     * @return up to 8 commits, newest first, with sanitized subjects; empty when the folder is not a Git
     *         repository, the log cannot be read, or the budget is exhausted
     */
    @Tool(description = "List up to eight recent Git commit summaries for the indexed repository")
    public List<RepositoryService.Commit> recentCommits() {
        List<RepositoryService.Commit> out = new ArrayList<>();
        for (var commit : repositories.recentCommits(snapshot)) {
            Charged subject = charge(commit.subject(), MAX_COMMIT_SUBJECT_CHARS);
            if (subject == null) {
                break;
            }
            out.add(new RepositoryService.Commit(commit.id(), subject.forModel(), commit.date()));
        }
        return out;
    }
}
