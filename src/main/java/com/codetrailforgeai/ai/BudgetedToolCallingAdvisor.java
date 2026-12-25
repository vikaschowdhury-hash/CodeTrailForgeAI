package com.codetrailforgeai.ai;

import java.util.List;
import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.ToolCallingAdvisor;
import org.springframework.ai.chat.client.advisor.api.CallAdvisorChain;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.model.tool.ToolCallingManager;

/**
 * Spring AI 2.1.1 runs the tool-call loop inside the {@link ToolCallingAdvisor}, not inside the chat model.
 * This subclass hooks the two per-iteration extension points of that loop to count real model invocations and
 * to refuse a new one once the {@link RequestBudget} is used up.
 *
 * <p>The budget travels in the request context under {@link #BUDGET_KEY}; requests without a budget are not
 * limited by this advisor (the Spring AI tool-call limits still apply).
 *
 * <p><b>Thread safety:</b> stateless; all state lives in the per-request {@link RequestBudget}.
 */
public final class BudgetedToolCallingAdvisor extends ToolCallingAdvisor {
    /** Advisor-context key under which the per-request {@link RequestBudget} is passed. */
    public static final String BUDGET_KEY = "codetrailforgeai.requestBudget";

    /**
     * Creates the advisor with Spring AI's default tool-execution check and order.
     *
     * @param toolCallingManager the manager that executes tools and enforces the tool-call limits
     */
    public BudgetedToolCallingAdvisor(ToolCallingManager toolCallingManager) {
        super(toolCallingManager, DEFAULT_TOOL_EXECUTION_ELIGIBILITY_CHECKER, DEFAULT_ORDER, true);
    }

    /**
     * Admits the model call that is about to be made.
     *
     * @param chatClientRequest the request, including the full prompt for this iteration
     * @param callAdvisorChain  the remaining chain
     * @return the unchanged request
     * @throws AiBudgetExceededException if the deadline, call cap or token budget forbids another model call
     */
    @Override
    protected ChatClientRequest doBeforeCall(ChatClientRequest chatClientRequest, CallAdvisorChain callAdvisorChain) {
        RequestBudget budget = budgetOf(chatClientRequest);
        if (budget != null) {
            budget.beforeModelCall(promptChars(chatClientRequest));
        }
        return chatClientRequest;
    }

    /**
     * Records the usage of the model call that just finished.
     *
     * @param chatClientResponse the response of this iteration
     * @param callAdvisorChain   the remaining chain
     * @return the unchanged response
     */
    @Override
    protected ChatClientResponse doAfterCall(ChatClientResponse chatClientResponse, CallAdvisorChain callAdvisorChain) {
        Object budget = chatClientResponse.context().get(BUDGET_KEY);
        if (budget instanceof RequestBudget requestBudget) {
            ChatResponse response = chatClientResponse.chatResponse();
            var usage = response == null ? null : response.getMetadata().getUsage();
            String text = response == null || response.getResult() == null ? null : response.getResult().getOutput().getText();
            requestBudget.afterModelCall(usage, requestBudget.lastPromptChars(), text == null ? 0 : text.length());
        }
        return chatClientResponse;
    }

    /**
     * Looks up the budget in the request context.
     *
     * @param request the request
     * @return the budget, or {@code null} when none was supplied
     */
    private static RequestBudget budgetOf(ChatClientRequest request) {
        return request.context().get(BUDGET_KEY) instanceof RequestBudget budget ? budget : null;
    }

    /**
     * Sums the text length of all messages of the prompt.
     *
     * @param request the request
     * @return total characters, ignoring tool definitions which the provider also counts
     */
    private static long promptChars(ChatClientRequest request) {
        List<Message> messages = request.prompt().getInstructions();
        long chars = 0;
        for (Message message : messages) {
            String text = message.getText();
            chars += text == null ? 0 : text.length();
        }
        return chars;
    }
}
