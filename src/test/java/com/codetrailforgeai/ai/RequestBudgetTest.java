package com.codetrailforgeai.ai;

import com.codetrailforgeai.config.AiLimits;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.metadata.DefaultUsage;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Unit tests of {@link RequestBudget}: deadline, model-call cap, token budget and estimates. */
class RequestBudgetTest {
    /**
     * Builds limits for a test.
     *
     * @param timeout deadline
     * @param calls   model-call cap
     * @param tokens  token budget
     * @return limits with default character budgets
     */
    private static AiLimits limits(Duration timeout, int calls, int tokens) {
        return new AiLimits(4700, 1200, 900, 6000, timeout, calls, tokens);
    }

    /** The call cap counts model invocations and refuses the next one, independent of tool calls. */
    @Test
    void modelCallCapIsEnforced() {
        var budget = new RequestBudget(limits(Duration.ofSeconds(60), 2, 100_000));
        budget.beforeModelCall(10);
        budget.beforeModelCall(10);
        var ex = assertThrows(AiBudgetExceededException.class, () -> budget.beforeModelCall(10));
        assertEquals(AiBudgetExceededException.Reason.MODEL_CALLS, ex.reason());
        assertEquals(2, budget.modelCalls());
    }

    /** Reported usage is accumulated and the next call is refused when the estimated input would exceed the budget. */
    @Test
    void tokenBudgetUsesReportedUsageAndInputEstimate() {
        var budget = new RequestBudget(limits(Duration.ofSeconds(60), 10, 1000));
        budget.beforeModelCall(300);
        budget.afterModelCall(new DefaultUsage(500, 100), 300, 10);
        assertEquals(600, budget.totalTokens());
        assertEquals(AiBudgetExceededException.Reason.TOKENS,
                assertThrows(AiBudgetExceededException.class, () -> budget.beforeModelCall(300)).reason());
        assertEquals(1, budget.modelCalls());
    }

    /** Without provider usage the input and output sizes are estimated from the text lengths. */
    @Test
    void missingUsageFallsBackToEstimates() {
        var budget = new RequestBudget(limits(Duration.ofSeconds(60), 10, 100_000));
        budget.beforeModelCall(300);
        budget.afterModelCall(null, 300, 30);
        assertEquals(100, budget.inputTokens());
        assertEquals(10, budget.outputTokens());
    }

    /** No model call may start after the deadline. */
    @Test
    void deadlineBlocksNewCalls() throws Exception {
        var budget = new RequestBudget(limits(Duration.ofMillis(20), 10, 100_000));
        Thread.sleep(50);
        assertEquals(AiBudgetExceededException.Reason.DEADLINE,
                assertThrows(AiBudgetExceededException.class, () -> budget.beforeModelCall(1)).reason());
        assertEquals(0, budget.modelCalls());
    }

    /**
     * Racing threads never admit more calls than the cap.
     *
     * @throws Exception if a worker fails
     */
    @Test
    void concurrentAdmissionNeverExceedsTheCap() throws Exception {
        var budget = new RequestBudget(limits(Duration.ofSeconds(60), 4, 100_000));
        AtomicInteger admitted = new AtomicInteger();
        try (var pool = Executors.newFixedThreadPool(8)) {
            List<Future<Integer>> results = new ArrayList<>();
            for (int i = 0; i < 40; i++) {
                Callable<Integer> task = () -> {
                    try {
                        budget.beforeModelCall(1);
                        return admitted.incrementAndGet();
                    } catch (AiBudgetExceededException e) {
                        return 0;
                    }
                };
                results.add(pool.submit(task));
            }
            for (var r : results) {
                r.get();
            }
        }
        assertEquals(4, admitted.get());
        assertEquals(4, budget.modelCalls());
    }
}
