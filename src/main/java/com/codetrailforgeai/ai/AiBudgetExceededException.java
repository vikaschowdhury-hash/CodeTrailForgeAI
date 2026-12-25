package com.codetrailforgeai.ai;

/**
 * Thrown by {@link BudgetedToolCallingAdvisor} to stop a request before another model call is made because the
 * deadline, the model-call cap or the token budget is used up.
 *
 * <p>The message never contains prompts, repository text or credentials; it only names the {@link Reason}.
 */
public final class AiBudgetExceededException extends RuntimeException {
    /** Serialization version. */
    private static final long serialVersionUID = 1L;

    /** Which limit stopped the request. */
    public enum Reason {
        /** The overall request deadline elapsed. */
        DEADLINE,
        /** The maximum number of model invocations was reached. */
        MODEL_CALLS,
        /** The cumulative (reported plus estimated) token budget would be exceeded. */
        TOKENS
    }

    /** The limit that was hit. */
    private final Reason reason;

    /**
     * Creates the exception.
     *
     * @param reason the limit that was hit
     */
    public AiBudgetExceededException(Reason reason) {
        super("AI request budget exceeded: " + reason);
        this.reason = reason;
    }

    /**
     * Returns the limit that was hit.
     *
     * @return the reason; never {@code null}
     */
    public Reason reason() {
        return reason;
    }
}
