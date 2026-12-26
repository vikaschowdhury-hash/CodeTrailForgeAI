package com.codetrailforgeai.ai;

/**
 * One piece of source evidence with the stable id the model and the UI use to cite it.
 *
 * <p>The JSON form is a superset of {@link com.codetrailforgeai.index.CodeIndex.Hit}: {@code path},
 * {@code startLine}, {@code endLine}, {@code content} and {@code score} keep their names, and {@code id} is added.
 * In API replies the path and content are the repository's own values (the UI renders them as text only); in tool
 * results returned to the model the path is made safe with {@link PromptSupport#safePath(String)} and the content is
 * redacted, truncated and escaped.
 *
 * @param id        citation id such as {@code S1}; unique within one request
 * @param path      repository-relative file path
 * @param startLine first line of the excerpt (1-based)
 * @param endLine   last line of the excerpt
 * @param content   the excerpt text
 * @param score     relevance score for search hits, {@code 0} for file chunks and tool-read evidence
 */
public record CitedSource(String id, String path, int startLine, int endLine, String content, double score) {
}
