package com.codetrailforgeai.ai;

import com.codetrailforgeai.config.AiLimits;
import com.codetrailforgeai.index.CodeIndex;
import com.codetrailforgeai.index.RepositoryOverview;
import com.codetrailforgeai.service.RepositoryService;
import jakarta.annotation.PreDestroy;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.model.tool.ToolCallLimitExceededException;
import org.springframework.ai.model.tool.ToolCallingManager;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Builds retrieval-augmented answers by combining {@link RepositoryService} search results with a
 * Spring AI {@link ChatClient} backed by Anthropic Claude.
 *
 * <p><b>Configuration:</b> requires {@code spring.ai.anthropic.api-key} (normally from
 * {@code ANTHROPIC_API_KEY}); the model comes from {@code spring.ai.anthropic.chat.model}. Without a key
 * no model call is attempted and callers receive the retrieved evidence only.
 *
 * <p><b>External data:</b> in RAG and agent mode, retrieved snippets (and tool results in agent mode) are
 * sent to the external provider.
 *
 * <p><b>Thread safety:</b> the service holds only final fields and is safe for concurrent use; each request
 * works on its own immutable {@link CodeIndex.Snapshot} and its own {@link ReadOnlyTools}.
 */
@Service
public class AssistantService {
    /** Logger; only exception classes and counts are logged, never prompts, repository text or keys. */
    private static final Logger log = LoggerFactory.getLogger(AssistantService.class);
    /** Number of hits retrieved for the prompt evidence. */
    private static final int EVIDENCE_HITS = 5;
    /** Hit limit for generic repository-overview questions; the evidence character budget still applies, so only small chunks of small repositories fill it. */
    private static final int OVERVIEW_EVIDENCE_HITS = 12;
    /** Reply text when nothing relevant was indexed. */
    static final String NO_EVIDENCE_TEXT = "No relevant source chunks found. Try a class name, endpoint path or method name.";
    /** Reply text when no API key is configured. */
    static final String DISABLED_TEXT = "AI answers are disabled because ANTHROPIC_API_KEY is not set. Retrieved source evidence is still available below.";
    /** Warning shown when no API key is configured. */
    static final String DISABLED_WARNING = "Set ANTHROPIC_API_KEY and restart to enable AI answers. Search only works without a key and sends nothing externally.";
    /** Reply text when the model call failed. */
    static final String FAILED_TEXT = "Claude could not generate an answer. Retrieved source evidence is still available below.";
    /** Warning shown when the model call failed. */
    static final String FAILED_WARNING = "Check ANTHROPIC_API_KEY, the configured model name, your network connection and Anthropic rate limits.";
    /** Reply text when the tool-call limit ended the turn. */
    static final String TOOL_LIMIT_TEXT = "The AI stopped because it reached the tool-call limit before it could answer, so no AI answer was produced. Retrieved source evidence is still available below.";
    /** Warning shown when the tool-call limit ended the turn. */
    static final String TOOL_LIMIT_WARNING = "Ask a more specific question or switch to RAG mode.";
    /** Reply text when the deadline or a model timeout elapsed. */
    static final String TIMEOUT_TEXT = "The AI did not answer within the time limit, so no AI answer was produced. Retrieved source evidence is still available below.";
    /** Warning shown on a timeout. */
    static final String TIMEOUT_WARNING = "Try a more specific question, use Search only, or raise codetrailforgeai.ai.request-timeout.";
    /** Reply text when the model-call cap or token budget stopped the request. */
    static final String BUDGET_TEXT = "The AI request stopped because its model-call or token budget was used up, so no AI answer was produced. Retrieved source evidence is still available below.";
    /** Warning shown when the budget was exceeded. */
    static final String BUDGET_WARNING = "Ask a more specific question or use RAG mode; limits are codetrailforgeai.ai.max-model-calls and max-total-tokens.";
    /** Warning attached to successful agent answers. */
    private static final String AGENT_WARNING = "The evidence list below contains the initial retrieval and any files or snippets the tools returned to the model.";

    /** Chat client built once from the auto-configured Claude model. */
    private final ChatClient client;
    /** Provides snapshots, retrieval and Git history. */
    private final RepositoryService repositories;
    /** {@code true} when a non-blank Anthropic API key was configured at startup. */
    private final boolean configured;
    /** Configured chat model identifier, reported to the UI only. */
    private final String model;
    /** Character budgets for evidence and tool output. */
    private final AiLimits limits;
    /** Runs each AI request on its own virtual thread so the overall deadline can cancel it. */
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    /**
     * Creates the service and builds the shared chat client.
     *
     * @param builder      Spring AI builder bound to the auto-configured Anthropic chat model
     * @param repositories source of the current index snapshot and search
     * @param apiKey       Anthropic API key; blank or {@code null} disables AI answers
     * @param model        configured model name, used for display only
     * @param limits       evidence, tool-output, deadline, model-call and token budgets
     * @param toolCallingManager Spring AI manager that executes tools and enforces the tool-call limits
     */
    AssistantService(ChatClient.Builder builder, RepositoryService repositories, ToolCallingManager toolCallingManager,
                     @Value("${spring.ai.anthropic.api-key:}") String apiKey,
                     @Value("${spring.ai.anthropic.chat.model:}") String model, AiLimits limits) {
        this.client = builder.defaultAdvisors(new BudgetedToolCallingAdvisor(toolCallingManager)).build();
        this.repositories = repositories;
        this.configured = apiKey != null && !apiKey.isBlank();
        this.model = model;
        this.limits = limits;
    }

    /**
     * Describes the configured chat provider for the UI.
     *
     * @param provider   provider display name (always {@code "Anthropic"})
     * @param model      configured model identifier
     * @param configured whether an API key is present, i.e. whether AI modes can call the model
     */
    public record AiInfo(String provider, String model, boolean configured) {
    }

    /**
     * Reports the provider, model and whether AI answers are enabled. Never exposes the key.
     *
     * @return provider information; free of side effects
     */
    public AiInfo info() {
        return new AiInfo("Anthropic", model, configured);
    }

    /**
     * Result of an {@link #answer(String, boolean)} call. The first four components keep their original JSON
     * names and values; {@code status} is an additional field.
     *
     * @param mode    {@link AnswerMode#RAG}, {@link AnswerMode#AGENT}, or {@link AnswerMode#SEARCH} when no model
     *                answer was produced
     * @param answer  model text, or an explanatory message when no model answer was produced
     * @param sources every excerpt actually returned to the model, with its citation id: the initial evidence first
     *                ({@code S1..Sn}, as written in the prompt), then evidence returned by tools; deduplicated by file and
     *                line range
     * @param warning additional notice for the user; empty when there is nothing to report
     * @param status  whether the answer is a real model answer or why it is not
     */
    public record Reply(AnswerMode mode, String answer, List<CitedSource> sources, String warning, AnswerStatus status) {
        /**
         * Creates a reply without a model answer.
         *
         * @param status  the reason no model answer exists
         * @param answer  explanatory text
         * @param sources retrieved evidence to show instead
         * @param warning additional notice, possibly empty
         * @return a {@link AnswerMode#SEARCH} reply
         */
        public static Reply searchOnly(AnswerStatus status, String answer, List<CitedSource> sources, String warning) {
            return new Reply(AnswerMode.SEARCH, answer, sources, warning, status);
        }
    }

    /**
     * Answers a question using the current index.
     *
     * <p>Retrieves up to {@value #EVIDENCE_HITS} hits (or up to {@value #OVERVIEW_EVIDENCE_HITS} for generic overview questions, see {@link RepositoryOverview}) and renders them with {@link PromptSupport#renderEvidence}
     * within the {@link AiLimits} evidence budget. Trusted instructions go in the system message only; the
     * question and the escaped, secret-redacted evidence go in the user message. In agent mode the model may
     * also call {@link ReadOnlyTools}, whose output is capped per request; the number of tool calls is capped by
     * {@code spring.ai.tools.limits.*} and the output size per call by {@code spring.ai.anthropic.chat.max-tokens}.
     *
     * <p><b>Fallbacks (no exception is thrown for these):</b> each produces a {@link AnswerMode#SEARCH} reply
     * that still carries the retrieved sources and a distinct {@link AnswerStatus}: no relevant chunks in
     * non-agent mode ({@code NO_EVIDENCE}), no configured API key ({@code AI_DISABLED}), the tool-call limit
     * ending the turn ({@code TOOL_LIMIT_REACHED}), or an empty response or any model/network failure
     * ({@code MODEL_FAILED}). Failures are logged with the exception class only.
     *
     * <p><b>Side effects:</b> sends redacted evidence to Anthropic when the key is configured.
     *
     * @param question  the user question; validated by the controller, not here
     * @param agentMode {@code true} to expose the read-only tools to the model
     * @return the reply; never {@code null}
     * @throws IllegalArgumentException if no repository has been indexed
     */
    public Reply answer(String question, boolean agentMode) {
        CodeIndex.Snapshot snapshot = repositories.snapshot();
        List<CodeIndex.Hit> hits = RepositoryOverview.isOverviewQuestion(question)
                ? repositories.overview(snapshot, question, OVERVIEW_EVIDENCE_HITS)
                : repositories.search(snapshot, question, EVIDENCE_HITS);
        PromptSupport.Evidence evidence = PromptSupport.renderEvidence(hits, limits.maxSnippetChars(), limits.maxEvidenceChars());
        SourceRegistry registry = new SourceRegistry();
        registry.seed(evidence.sources(), limits.maxSnippetChars());
        if (evidence.sources().isEmpty() && !agentMode) {
            return Reply.searchOnly(AnswerStatus.NO_EVIDENCE, NO_EVIDENCE_TEXT, registry.snapshot(), "");
        }
        if (!configured) {
            return Reply.searchOnly(AnswerStatus.AI_DISABLED, DISABLED_TEXT, registry.snapshot(), DISABLED_WARNING);
        }
        String prompt = PromptSupport.userMessage(snapshot.name(), snapshot.revision(), question, evidence.text());
        return generate(snapshot, prompt, agentMode, registry);
    }

    /**
     * Calls the model within the request deadline and converts every outcome into a reply.
     *
     * <p>The call runs on a virtual thread. If the overall deadline elapses, the task is cancelled by
     * interrupting that thread, which aborts the blocking HTTP call where the client supports it. Cancellation
     * cannot guarantee that the provider stops processing or does not bill the call. Before every model
     * invocation (including each tool-loop round) {@link BudgetedToolCallingAdvisor} enforces the deadline,
     * the model-call cap and the token budget.
     *
     * @param snapshot  the snapshot the request works on; bound to this request's tools
     * @param prompt    the user message
     * @param agentMode whether to expose {@link ReadOnlyTools}
     * @param registry  the request's source registry, already seeded with the initial evidence and shared with the tools
     * @return a model reply, or a search-only reply with the matching {@link AnswerStatus}
     */
    private Reply generate(CodeIndex.Snapshot snapshot, String prompt, boolean agentMode, SourceRegistry registry) {
        AnswerMode mode = agentMode ? AnswerMode.AGENT : AnswerMode.RAG;
        RequestBudget budget = new RequestBudget(limits);
        Future<ChatResponse> task = executor.submit(() -> callModel(snapshot, prompt, agentMode, budget, registry));
        Reply reply;
        try {
            reply = toReply(mode, task.get(limits.requestTimeout().toNanos(), TimeUnit.NANOSECONDS), registry.snapshot());
        } catch (TimeoutException e) {
            task.cancel(true);
            reply = Reply.searchOnly(AnswerStatus.TIMEOUT, TIMEOUT_TEXT, registry.snapshot(), TIMEOUT_WARNING);
        } catch (InterruptedException e) {
            task.cancel(true);
            Thread.currentThread().interrupt();
            reply = Reply.searchOnly(AnswerStatus.MODEL_FAILED, FAILED_TEXT, registry.snapshot(), FAILED_WARNING);
        } catch (ExecutionException e) {
            reply = failureReply(e.getCause(), registry.snapshot());
        } catch (RuntimeException e) {
            reply = failureReply(e, registry.snapshot());
        }
        logOutcome(mode, reply.status(), budget);
        return reply;
    }

    /**
     * Performs the Spring AI call on the worker thread.
     *
     * @param snapshot  the snapshot for this request's tools
     * @param prompt    the user message
     * @param agentMode whether to expose {@link ReadOnlyTools}
     * @param budget    the request budget handed to the advisor through the request context
     * @param registry  the request's source registry shared with the tools
     * @return the chat response
     */
    private ChatResponse callModel(CodeIndex.Snapshot snapshot, String prompt, boolean agentMode, RequestBudget budget,
                                  SourceRegistry registry) {
        var spec = client.prompt().system(PromptSupport.SYSTEM_PROMPT).user(prompt)
                .advisors(a -> a.param(BudgetedToolCallingAdvisor.BUDGET_KEY, budget));
        if (agentMode) {
            spec.tools(new ReadOnlyTools(snapshot, repositories, limits, registry));
        }
        return spec.call().chatResponse();
    }

    /**
     * Maps a failure to a search-only reply: budget exhaustion, timeouts and everything else are told apart.
     *
     * @param failure the failure or its cause; only its class is logged
     * @param sources the evidence to return
     * @return the reply with {@link AnswerStatus#BUDGET_EXCEEDED}, {@link AnswerStatus#TIMEOUT} or
     *         {@link AnswerStatus#MODEL_FAILED}
     */
    private static Reply failureReply(Throwable failure, List<CitedSource> sources) {
        for (Throwable t = failure; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if (t instanceof AiBudgetExceededException budgetEx) {
                return budgetEx.reason() == AiBudgetExceededException.Reason.DEADLINE
                        ? Reply.searchOnly(AnswerStatus.TIMEOUT, TIMEOUT_TEXT, sources, TIMEOUT_WARNING)
                        : Reply.searchOnly(AnswerStatus.BUDGET_EXCEEDED, BUDGET_TEXT, sources, BUDGET_WARNING);
            }
            if (isTimeout(t)) {
                return Reply.searchOnly(AnswerStatus.TIMEOUT, TIMEOUT_TEXT, sources, TIMEOUT_WARNING);
            }
        }
        log.warn("AI answer failed: {}", failure == null ? "unknown" : failure.getClass().getSimpleName());
        return Reply.searchOnly(AnswerStatus.MODEL_FAILED, FAILED_TEXT, sources, FAILED_WARNING);
    }

    /**
     * Recognizes network and client timeouts by type or class name, since the Anthropic SDK wraps them.
     *
     * @param t a throwable from the cause chain
     * @return {@code true} if it signals a timeout
     */
    private static boolean isTimeout(Throwable t) {
        return t instanceof TimeoutException || t instanceof java.io.InterruptedIOException
                || t.getClass().getSimpleName().contains("Timeout");
    }

    /**
     * Writes one structured log line per AI request. Contains only the mode, status, latency, counts and token
     * numbers; never prompts, repository text, provider messages or keys.
     *
     * @param mode   the requested mode
     * @param status the outcome
     * @param budget the request budget holding calls and tokens
     */
    private static void logOutcome(AnswerMode mode, AnswerStatus status, RequestBudget budget) {
        log.info("ai_request mode={} status={} latencyMs={} modelCalls={} inputTokens={} outputTokens={}",
                mode.wireName(), status.wireName(), budget.elapsedMillis(), budget.modelCalls(),
                budget.inputTokens(), budget.outputTokens());
    }

    /** Stops the request executor on shutdown, interrupting any request still running. */
    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }

    /**
     * Interprets the model response.
     *
     * @param mode     the mode that was requested
     * @param response the response from Spring AI
     * @param sources  the evidence placed in the prompt
     * @return a tool-limit reply if Spring AI aborted the turn because of the tool-call limit, otherwise the answer
     * @throws IllegalStateException if the response has no text
     */
    private static Reply toReply(AnswerMode mode, ChatResponse response, List<CitedSource> sources) {
        if (response == null || response.getResult() == null) {
            throw new IllegalStateException("Empty model response");
        }
        if (ToolCallLimitExceededException.FINISH_REASON.equals(response.getResult().getMetadata().getFinishReason())) {
            log.warn("AI turn ended by the tool-call limit in {} mode", mode.wireName());
            return Reply.searchOnly(AnswerStatus.TOOL_LIMIT_REACHED, TOOL_LIMIT_TEXT, sources, TOOL_LIMIT_WARNING);
        }
        String text = response.getResult().getOutput().getText();
        if (text == null || text.isBlank()) {
            throw new IllegalStateException("Empty model response");
        }
        return new Reply(mode, text, sources, mode == AnswerMode.AGENT ? AGENT_WARNING : "", AnswerStatus.OK);
    }
}
