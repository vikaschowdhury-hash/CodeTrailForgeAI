package com.codetrailforgeai.ai;

import com.codetrailforgeai.config.AiLimits;
import com.codetrailforgeai.service.RepositoryService;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies, against a loopback stub of the Messages API, that the request deadline, the model-call cap and the
 * token budget stop the real Spring AI tool-call loop, and that concurrent requests are budgeted independently.
 * Nothing leaves the machine and no key is real.
 */
@SpringBootTest(properties = {"spring.ai.anthropic.api-key=test-key", "spring.ai.anthropic.timeout=10s",
        "spring.ai.anthropic.max-retries=0", "spring.ai.tools.limits.max-total-tool-calls=10",
        "spring.ai.tools.limits.max-calls-per-tool-default=10", "codetrailforgeai.ai.request-timeout=1500ms",
        "codetrailforgeai.ai.max-model-calls=3", "codetrailforgeai.ai.max-total-tokens=6000"})
class AnthropicBudgetWireTest {
    /** Request bodies received by the stub. */
    static final List<String> requests = new CopyOnWriteArrayList<>();
    /** Stub behaviour: {@code TOOLS}, {@code BIG_USAGE}, {@code SLOW} or {@code OK}. */
    static volatile String mode = "OK";
    /** Loopback server impersonating the Messages endpoint. */
    static final HttpServer server = start();

    /**
     * Starts the stub. {@code TOOLS} always asks for a tool; {@code BIG_USAGE} does too but reports 5000 input
     * tokens; {@code SLOW} answers after 4 seconds; {@code OK} answers with text.
     *
     * @return the started server
     * @throws IllegalStateException if the server cannot be created
     */
    static HttpServer start() {
        try {
            var s = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            s.setExecutor(Executors.newCachedThreadPool());
            s.createContext("/v1/messages", ex -> {
                requests.add(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                if ("SLOW".equals(mode)) {
                    try { Thread.sleep(4000); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
                }
                boolean tool = "TOOLS".equals(mode) || "BIG_USAGE".equals(mode);
                int input = "BIG_USAGE".equals(mode) ? 5000 : 1;
                String content = tool ? "{\"type\":\"tool_use\",\"id\":\"toolu_" + requests.size() + "\",\"name\":\"recentCommits\",\"input\":{}}"
                        : "{\"type\":\"text\",\"text\":\"done\"}";
                byte[] body = ("{\"id\":\"msg_1\",\"type\":\"message\",\"role\":\"assistant\",\"model\":\"m\",\"content\":[" + content
                        + "],\"stop_reason\":\"" + (tool ? "tool_use" : "end_turn")
                        + "\",\"stop_sequence\":null,\"usage\":{\"input_tokens\":" + input + ",\"output_tokens\":1}}").getBytes(StandardCharsets.UTF_8);
                try {
                    ex.getResponseHeaders().add("Content-Type", "application/json");
                    ex.sendResponseHeaders(200, body.length);
                    ex.getResponseBody().write(body);
                } catch (java.io.IOException ignored) {
                    // the client cancelled the request
                } finally {
                    ex.close();
                }
            });
            s.start();
            return s;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Points the Anthropic client at the loopback server.
     *
     * @param r registry receiving {@code spring.ai.anthropic.base-url}
     */
    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("spring.ai.anthropic.base-url", () -> "http://127.0.0.1:" + server.getAddress().getPort());
    }

    /** Stops the loopback server after all tests. */
    @AfterAll
    static void stop() {
        server.stop(0);
    }

    @Autowired AssistantService assistant;
    @Autowired RepositoryService repositories;
    @Autowired AiLimits limits;
    @MockitoBean EmbeddingModel embeddings;
    @TempDir Path root;

    /**
     * Indexes a sample repository and resets stub state.
     *
     * @throws Exception on file I/O failure
     */
    @BeforeEach
    void prepare() throws Exception {
        Files.writeString(root.resolve("OrderService.java"), "class OrderService { void createOrder() {} }\n");
        repositories.index(root.toString(), false);
        requests.clear();
        mode = "OK";
    }

    /** The configured limits are bound from {@code codetrailforgeai.ai.*}. */
    @Test
    void limitsAreBoundFromConfiguration() {
        assertEquals(3, limits.maxModelCalls());
        assertEquals(6000, limits.maxTotalTokens());
        assertEquals(java.time.Duration.ofMillis(1500), limits.requestTimeout());
    }

    /** A model that keeps asking for tools is stopped by the model-call cap, which counts calls rather than tools. */
    @Test
    void modelCallCapStopsTheToolLoop() {
        mode = "TOOLS";
        var reply = assistant.answer("List recent Git commits", true);
        assertEquals(AnswerStatus.BUDGET_EXCEEDED, reply.status());
        assertEquals(AnswerMode.SEARCH, reply.mode());
        assertEquals(3, requests.size(), "exactly the allowed number of model calls");
        assertTrue(reply.answer().contains("budget"));
    }

    /** Provider-reported usage makes the cumulative token budget refuse the next call before it is sent. */
    @Test
    void tokenBudgetStopsBeforeTheNextCall() {
        mode = "BIG_USAGE";
        var reply = assistant.answer("List recent Git commits", true);
        assertEquals(AnswerStatus.BUDGET_EXCEEDED, reply.status());
        assertEquals(1, requests.size());
    }

    /** An answer slower than the overall deadline becomes a timeout with the retrieved sources preserved. */
    @Test
    void deadlineCancelsASlowRequest() {
        mode = "SLOW";
        long start = System.nanoTime();
        var reply = assistant.answer("Find createOrder", false);
        long seconds = (System.nanoTime() - start) / 1_000_000_000L;
        assertEquals(AnswerStatus.TIMEOUT, reply.status());
        assertEquals(AnswerMode.SEARCH, reply.mode());
        assertFalse(reply.sources().isEmpty());
        assertTrue(seconds < 4, "returned after " + seconds + "s, before the provider answered");
    }

    /**
     * Concurrent requests each get their own budget, so one request using its calls does not starve another.
     *
     * @throws Exception if a worker fails
     */
    @Test
    void concurrentRequestsAreBudgetedIndependently() throws Exception {
        try (var pool = Executors.newFixedThreadPool(6)) {
            List<Future<AnswerStatus>> results = new ArrayList<>();
            for (int i = 0; i < 6; i++) {
                results.add(pool.submit(() -> assistant.answer("Find createOrder", false).status()));
            }
            for (var r : results) {
                assertEquals(AnswerStatus.OK, r.get());
            }
        }
        assertEquals(6, requests.size());
    }
}
