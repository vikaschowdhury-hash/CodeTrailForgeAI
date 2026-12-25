package com.codetrailforgeai.ai;

import com.codetrailforgeai.config.AiLimits;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.ai.chat.metadata.Usage;

/**
 * Tracks the deadline, model invocations and token usage of one AI request.
 *
 * <p><b>Accounting:</b> every call to {@link #beforeModelCall} that passes is counted as one model invocation,
 * including each round of Spring AI's tool-call loop; tool executions are not counted. Tokens use the
 * provider-reported usage of finished calls. Before a call, the input size is estimated conservatively from the
 * prompt length. Output of the call about to start is bounded only by {@code spring.ai.anthropic.chat.max-tokens}
 * and is not reserved, so the budget can be exceeded by at most that amount per call.
 *
 * <p><b>Limitations:</b> the budget cannot see HTTP-level retries made by the Anthropic SDK
 * ({@code spring.ai.anthropic.max-retries}, default 0), a call that was cancelled or timed out is counted but its
 * provider-side usage is unknown, and none of this guarantees what the provider bills.
 *
 * <p><b>Thread safety:</b> counters are atomic; one instance belongs to one request but may be read from the
 * request thread while the worker thread updates it.
 */
public final class RequestBudget {
    /** Conservative characters-per-token ratio used for input estimates; real code and prose average above 3. */
    static final int ESTIMATED_CHARS_PER_TOKEN = 3;

    /** Limits that apply to this request. */
    private final AiLimits limits;
    /** {@link System#nanoTime()} value after which no model call may start. */
    private final long deadlineNanos;
    /** Start of the request, for latency reporting. */
    private final long startNanos;
    /** Model invocations started so far. */
    private final AtomicInteger modelCalls = new AtomicInteger();
    /** Input tokens, reported or estimated, of finished calls. */
    private final AtomicLong inputTokens = new AtomicLong();
    /** Output tokens, reported or estimated, of finished calls. */
    private final AtomicLong outputTokens = new AtomicLong();
    /** Input tokens of the most recent finished call, a lower bound for the next one. */
    private volatile long lastInputTokens;
    /** Prompt characters of the most recently admitted call, used as fallback when no usage is reported. */
    private volatile long lastPromptChars;

    /**
     * Starts a budget now.
     *
     * @param limits the deadline, call cap and token budget to enforce
     */
    public RequestBudget(AiLimits limits) {
        this.limits = limits;
        this.startNanos = System.nanoTime();
        this.deadlineNanos = startNanos + limits.requestTimeout().toNanos();
    }

    /**
     * Estimates tokens for a text length.
     *
     * @param chars number of characters
     * @return the estimated token count, rounded up
     */
    static long estimateTokens(long chars) {
        return (chars + ESTIMATED_CHARS_PER_TOKEN - 1) / ESTIMATED_CHARS_PER_TOKEN;
    }

    /**
     * Admits or refuses the next model invocation and counts it when admitted.
     *
     * @param promptChars total characters of the prompt about to be sent
     * @throws AiBudgetExceededException if the deadline has passed, the call cap is reached, or the tokens used
     *                                   plus the estimated input of this call exceed the token budget
     */
    public void beforeModelCall(long promptChars) {
        if (System.nanoTime() - deadlineNanos >= 0) {
            throw new AiBudgetExceededException(AiBudgetExceededException.Reason.DEADLINE);
        }
        long estimatedInput = Math.max(estimateTokens(promptChars), lastInputTokens);
        if (totalTokens() + estimatedInput > limits.maxTotalTokens()) {
            throw new AiBudgetExceededException(AiBudgetExceededException.Reason.TOKENS);
        }
        int admitted;
        do {
            admitted = modelCalls.get();
            if (admitted >= limits.maxModelCalls()) {
                throw new AiBudgetExceededException(AiBudgetExceededException.Reason.MODEL_CALLS);
            }
        } while (!modelCalls.compareAndSet(admitted, admitted + 1));
        lastPromptChars = promptChars;
    }

    /**
     * Records the usage of a finished model call, falling back to estimates when the provider reported none.
     *
     * @param usage          provider-reported usage; may be {@code null} or empty
     * @param promptChars    characters of the prompt that was sent, for the fallback input estimate
     * @param responseChars  characters of the response text, for the fallback output estimate
     */
    public void afterModelCall(Usage usage, long promptChars, long responseChars) {
        Integer reportedIn = usage == null ? null : usage.getPromptTokens();
        Integer reportedOut = usage == null ? null : usage.getCompletionTokens();
        long in = reportedIn != null && reportedIn > 0 ? reportedIn : estimateTokens(promptChars);
        long out = reportedOut != null && reportedOut > 0 ? reportedOut : estimateTokens(responseChars);
        inputTokens.addAndGet(in);
        outputTokens.addAndGet(out);
        lastInputTokens = in;
    }

    /**
     * Returns the prompt size of the most recently admitted call.
     *
     * @return characters of that prompt
     */
    long lastPromptChars() {
        return lastPromptChars;
    }

    /**
     * Returns the number of model invocations started.
     *
     * @return the count, including the tool-call loop
     */
    public int modelCalls() {
        return modelCalls.get();
    }

    /**
     * Returns the input tokens of finished calls.
     *
     * @return reported or estimated input tokens
     */
    public long inputTokens() {
        return inputTokens.get();
    }

    /**
     * Returns the output tokens of finished calls.
     *
     * @return reported or estimated output tokens
     */
    public long outputTokens() {
        return outputTokens.get();
    }

    /**
     * Returns input plus output tokens of finished calls.
     *
     * @return the cumulative token count
     */
    public long totalTokens() {
        return inputTokens.get() + outputTokens.get();
    }

    /**
     * Returns the time since the budget was created.
     *
     * @return elapsed milliseconds
     */
    public long elapsedMillis() {
        return (System.nanoTime() - startNanos) / 1_000_000L;
    }
}
