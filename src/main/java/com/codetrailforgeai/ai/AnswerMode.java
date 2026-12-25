package com.codetrailforgeai.ai;

import com.fasterxml.jackson.annotation.JsonValue;

/**
 * How an answer was produced. The JSON form is the lower-case name ({@code "search"}, {@code "rag"},
 * {@code "agent"}), which is the value the REST API and the UI have always used.
 */
public enum AnswerMode {
    /** Retrieved sources only; no model answer was produced. */
    SEARCH,
    /** Model answer grounded in retrieved evidence. */
    RAG,
    /** Model answer that may also have used the read-only tools. */
    AGENT;

    /**
     * Returns the value used in JSON responses.
     *
     * @return the lower-case name
     */
    @JsonValue
    public String wireName() {
        return name().toLowerCase(java.util.Locale.ROOT);
    }
}
