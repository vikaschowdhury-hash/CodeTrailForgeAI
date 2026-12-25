package com.codetrailforgeai.ai;

import com.fasterxml.jackson.annotation.JsonValue;

/**
 * Outcome of an answer request, so clients can tell a real model answer from a fallback. The JSON form is the
 * lower-case name with underscores replaced by hyphens, for example {@code "tool-limit-reached"}.
 */
public enum AnswerStatus {
    /** The model produced the answer. */
    OK,
    /** No indexed chunk matched the question; the model was not called. */
    NO_EVIDENCE,
    /** No Anthropic API key is configured; the model was not called. */
    AI_DISABLED,
    /** The model kept requesting tools until the configured tool-call limit ended the turn; there is no answer. */
    TOOL_LIMIT_REACHED,
    /** The model call failed or returned nothing; the cause is only logged by exception class. */
    MODEL_FAILED,
    /** The overall request deadline or a model timeout elapsed before an answer was produced. */
    TIMEOUT,
    /** The model-call cap or the cumulative token budget stopped the request before an answer was produced. */
    BUDGET_EXCEEDED;

    /**
     * Returns the value used in JSON responses.
     *
     * @return the lower-case name with hyphens
     */
    @JsonValue
    public String wireName() {
        return name().toLowerCase(java.util.Locale.ROOT).replace('_', '-');
    }
}
