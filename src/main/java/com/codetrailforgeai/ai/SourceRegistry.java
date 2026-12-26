package com.codetrailforgeai.ai;

import com.codetrailforgeai.index.CodeIndex;
import com.codetrailforgeai.security.SensitiveContent;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Request-scoped registry that assigns stable, unique citation ids ({@code S1}, {@code S2}, ...) to all evidence
 * shown to the model: first the initial retrieval, then evidence returned by {@link ReadOnlyTools}.
 *
 * <p><b>Rules:</b> ids are never reassigned or reused; the initial evidence keeps the ids {@code S1..Sn} that
 * {@link PromptSupport#renderEvidence} wrote into the prompt; the same file and line range always resolves to the
 * same id (deduplication), so the first stored excerpt wins. Only evidence that was actually returned to the model
 * is registered by callers; the registry itself holds no repository snapshot and enforces no budget.
 *
 * <p><b>Consistent redaction:</b> this class is the single point where evidence becomes API-reply content. Both
 * {@link #seed} and {@link #register} pass the path and the text through {@link SensitiveContent#redact(String)}
 * (idempotent), so initial and tool-retrieved evidence are treated identically. This is defense in depth on top of
 * the index's own secret filtering, not a guarantee. The deduplication key uses the unredacted path.
 *
 * <p><b>Thread safety:</b> every method is synchronized on the instance, so parallel tool calls get distinct,
 * gap-free ids. One instance belongs to exactly one request and is never shared between requests.
 */
public final class SourceRegistry {
    /** Prefix of every citation id. */
    static final String ID_PREFIX = "S";
    /** Separator in the deduplication key; cannot occur in the numeric part. */
    private static final char KEY_SEPARATOR = '\u0000';

    /** Registered evidence in id order. */
    private final List<CitedSource> sources = new ArrayList<>();
    /** Id of the first registration per file and line range. */
    private final Map<String, String> idsByLocation = new HashMap<>();
    /** Number used for the next new id. */
    private int nextNumber = 1;

    /** Creates an empty registry for one request. */
    public SourceRegistry() {
    }

    /**
     * Registers the initial evidence with the ids already used in the prompt.
     *
     * @param hits     the hits that were rendered, in prompt order; the {@code i}-th hit gets id {@code S(i+1)}
     * @param maxChars maximum characters of stored text, equal to the per-snippet limit used for the prompt, so the
     *                 reply shows no more than the model saw
     * @throws IllegalStateException if evidence was already registered
     */
    public synchronized void seed(List<CodeIndex.Hit> hits, int maxChars) {
        if (!sources.isEmpty()) {
            throw new IllegalStateException("Registry already seeded");
        }
        for (CodeIndex.Hit hit : hits) {
            String id = ID_PREFIX + nextNumber++;
            sources.add(new CitedSource(id, SensitiveContent.redact(hit.path()), hit.startLine(), hit.endLine(),
                    PromptSupport.truncate(SensitiveContent.redact(hit.content()), maxChars), hit.score()));
            idsByLocation.putIfAbsent(key(hit.path(), hit.startLine(), hit.endLine()), id);
        }
    }

    /**
     * Registers evidence that was returned to the model, or finds the id of the same file and line range.
     *
     * @param path      repository-relative path (the real path, not the model-facing safe form); redacted before storing
     * @param startLine first line
     * @param endLine   last line
     * @param content   display text, redacted again before storing; ignored when the location is already registered
     * @param score     relevance score
     * @return the existing id for this location, otherwise a new unique id
     */
    public synchronized String register(String path, int startLine, int endLine, String content, double score) {
        String location = key(path, startLine, endLine);
        String existing = idsByLocation.get(location);
        if (existing != null) {
            return existing;
        }
        String id = ID_PREFIX + nextNumber++;
        sources.add(new CitedSource(id, SensitiveContent.redact(path), startLine, endLine,
                SensitiveContent.redact(content), score));
        idsByLocation.put(location, id);
        return id;
    }

    /**
     * Returns the evidence registered so far.
     *
     * @return an immutable copy in id order; later registrations do not change it
     */
    public synchronized List<CitedSource> snapshot() {
        return List.copyOf(sources);
    }

    /**
     * Builds the deduplication key.
     *
     * @param path      file path
     * @param startLine first line
     * @param endLine   last line
     * @return a key unique per path and line range
     */
    private static String key(String path, int startLine, int endLine) {
        return path + KEY_SEPARATOR + startLine + '-' + endLine;
    }
}
