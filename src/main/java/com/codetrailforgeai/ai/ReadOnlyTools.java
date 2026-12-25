package com.codetrailforgeai.ai;

import com.codetrailforgeai.config.AiLimits;
import com.codetrailforgeai.index.CodeIndex;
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

    /**
     * Binds the tools to a snapshot and an output budget.
     *
     * @param snapshot     the index the tools may read
     * @param repositories used for search and Git history
     * @param limits       source of the per-item and per-request character budgets
     */
    public ReadOnlyTools(CodeIndex.Snapshot snapshot, RepositoryService repositories, AiLimits limits) {
        this.snapshot = snapshot;
        this.repositories = repositories;
        this.snippetChars = limits.maxToolSnippetChars();
        this.remaining = new AtomicInteger(limits.maxToolOutputChars());
    }

    /**
     * Prepares one tool text and charges it to the request budget.
     *
     * @param text raw repository text
     * @return the sanitized text, or {@code null} when the budget is exhausted (the item must be dropped); the
     *         last item is shortened to fit the remaining budget
     */
    private String charge(String text) {
        return charge(text, snippetChars);
    }

    /**
     * Prepares one tool text with an explicit length cap and charges it to the request budget atomically.
     *
     * @param text raw repository text
     * @param cap  maximum characters for this item
     * @return the sanitized text, or {@code null} when the budget is exhausted
     */
    private String charge(String text, int cap) {
        while (true) {
            int left = remaining.get();
            if (left <= 0) {
                return null;
            }
            String safe = PromptSupport.sanitize(text, Math.min(cap, left));
            if (remaining.compareAndSet(left, left - Math.min(left, safe.length()))) {
                return safe;
            }
        }
    }

    /**
     * Tool: searches the snapshot with the same hybrid ranking as the UI search.
     *
     * @param query model-supplied search text; {@code null} is treated as empty
     * @return up to {@value #TOOL_HITS} hits with a safe path and sanitized, truncated content, fewer once the
     *         budget runs out; may be empty
     */
    @Tool(description = "Find relevant snippets in the indexed repository. Returns paths, line ranges and source text.")
    public List<CodeIndex.Hit> searchRepository(String query) {
        List<CodeIndex.Hit> out = new ArrayList<>();
        for (var hit : repositories.search(snapshot, query == null ? "" : query, TOOL_HITS)) {
            String content = charge(hit.content());
            if (content == null) {
                break;
            }
            out.add(new CodeIndex.Hit(PromptSupport.safePath(hit.path()), hit.startLine(), hit.endLine(), content, hit.score()));
        }
        return out;
    }

    /**
     * Tool: returns indexed chunks of one file by exact repository-relative path.
     *
     * @param path exact path as listed by the index; no normalisation is applied
     * @return up to the first {@value #TOOL_CHUNKS} chunks of that file with a safe path and sanitized,
     *         truncated content, fewer once the budget runs out; empty for unknown paths
     */
    @Tool(description = "Read indexed snippets of an exact repository-relative source file path. No arbitrary filesystem access.")
    public List<CodeIndex.Chunk> readIndexedFile(String path) {
        List<CodeIndex.Chunk> out = new ArrayList<>();
        for (var chunk : CodeIndex.read(snapshot, path).stream().limit(TOOL_CHUNKS).toList()) {
            String content = charge(chunk.content());
            if (content == null) {
                break;
            }
            out.add(new CodeIndex.Chunk(PromptSupport.safePath(chunk.path()), chunk.startLine(), chunk.endLine(), content));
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
            String subject = charge(commit.subject(), MAX_COMMIT_SUBJECT_CHARS);
            if (subject == null) {
                break;
            }
            out.add(new RepositoryService.Commit(commit.id(), subject, commit.date()));
        }
        return out;
    }
}
