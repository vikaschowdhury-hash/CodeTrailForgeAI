package com.codetrailforgeai.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Per-request limits: character budgets for the repository text sent to the AI provider, an overall deadline,
 * a model-call cap and a cumulative token budget.
 *
 * <p>Bound from {@code codetrailforgeai.ai.*}. The defaults equal the previously hard-coded evidence
 * limits, so the prompt size is unchanged. Tool-call counts and per-call token limits are configured through
 * {@code spring.ai.tools.limits.*} and {@code spring.ai.anthropic.chat.max-tokens}; together they bound the
 * total usage of one request.
 *
 * @param maxEvidenceChars   total size of the rendered evidence block, including source tags
 * @param maxSnippetChars    maximum characters of one retrieved chunk placed in the evidence
 * @param maxToolSnippetChars maximum characters of one item returned by a tool
 * @param maxToolOutputChars total content characters all tool calls of one request may return
 * @param requestTimeout     overall wall-clock deadline of one AI request, covering every model call and tool round
 * @param maxModelCalls      maximum model invocations of one request, counting each round of the tool-call loop
 *                           (not the same as tool calls)
 * @param maxTotalTokens     cumulative input plus output token budget of one request
 */
@ConfigurationProperties(prefix = "codetrailforgeai.ai")
public record AiLimits(
        @DefaultValue("4700") int maxEvidenceChars,
        @DefaultValue("1200") int maxSnippetChars,
        @DefaultValue("900") int maxToolSnippetChars,
        @DefaultValue("6000") int maxToolOutputChars,
        @DefaultValue("60s") Duration requestTimeout,
        @DefaultValue("4") int maxModelCalls,
        @DefaultValue("16000") int maxTotalTokens) {

    /** Default overall deadline. */
    public static final Duration DEFAULT_REQUEST_TIMEOUT = Duration.ofSeconds(60);
    /** Default maximum model invocations per request. */
    public static final int DEFAULT_MAX_MODEL_CALLS = 4;
    /** Default cumulative token budget per request. */
    public static final int DEFAULT_MAX_TOTAL_TOKENS = 16000;

    /**
     * Creates limits with the default request deadline, model-call cap and token budget.
     *
     * @param maxEvidenceChars    see {@link #maxEvidenceChars}
     * @param maxSnippetChars     see {@link #maxSnippetChars}
     * @param maxToolSnippetChars see {@link #maxToolSnippetChars}
     * @param maxToolOutputChars  see {@link #maxToolOutputChars}
     */
    public AiLimits(int maxEvidenceChars, int maxSnippetChars, int maxToolSnippetChars, int maxToolOutputChars) {
        this(maxEvidenceChars, maxSnippetChars, maxToolSnippetChars, maxToolOutputChars, DEFAULT_REQUEST_TIMEOUT,
                DEFAULT_MAX_MODEL_CALLS, DEFAULT_MAX_TOTAL_TOKENS);
    }

    /**
     * Validates that every budget, the model-call cap and the deadline are positive.
     *
     * @throws IllegalArgumentException if any limit is zero or negative
     */
    @ConstructorBinding
    public AiLimits {
        if (maxEvidenceChars <= 0 || maxSnippetChars <= 0 || maxToolSnippetChars <= 0 || maxToolOutputChars <= 0
                || maxModelCalls <= 0 || maxTotalTokens <= 0 || requestTimeout == null || requestTimeout.isZero() || requestTimeout.isNegative()) {
            throw new IllegalArgumentException("codetrailforgeai.ai limits must be positive");
        }
    }
}
