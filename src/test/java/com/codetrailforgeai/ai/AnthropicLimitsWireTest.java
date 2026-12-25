package com.codetrailforgeai.ai;

import com.codetrailforgeai.config.AiLimits;
import com.codetrailforgeai.index.CodeIndex;
import com.codetrailforgeai.service.RepositoryService;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies, against a loopback stub, that the configured timeout, retry and tool-call limits are applied by the
 * real Spring AI 2.1.1 client and tool-calling manager. Nothing leaves the machine.
 */
@SpringBootTest(properties = {"spring.ai.anthropic.api-key=test-key", "spring.ai.anthropic.timeout=1s",
        "spring.ai.anthropic.max-retries=1", "spring.ai.tools.limits.max-total-tool-calls=3"})
class AnthropicLimitsWireTest {
    /** Request bodies received by the stub. */
    static final List<String> requests = new CopyOnWriteArrayList<>();
    /** Behaviour of the stub: {@code LOOP_TOOLS}, {@code FAIL_ONCE} or {@code SLOW}. */
    static volatile String mode = "LOOP_TOOLS";
    /** Count of requests seen in {@code FAIL_ONCE} mode. */
    static final AtomicInteger failOnceCalls = new AtomicInteger();
    /** Loopback server impersonating the Messages endpoint. */
    static final HttpServer server = start();

    /**
     * Starts the stub. In {@code LOOP_TOOLS} mode it requests a tool on every call until 40 requests, then
     * answers; in {@code FAIL_ONCE} it fails the first request with 500; in {@code SLOW} it never answers in time.
     *
     * @return the started server
     * @throws IllegalStateException if the server cannot be created
     */
    static HttpServer start() {
        try {
            var s = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            s.createContext("/v1/messages", ex -> {
                requests.add(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                if ("SLOW".equals(mode)) {
                    try { Thread.sleep(3000); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
                }
                if ("FAIL_ONCE".equals(mode) && failOnceCalls.getAndIncrement() == 0) {
                    ex.sendResponseHeaders(500, -1);
                    ex.close();
                    return;
                }
                boolean loop = "LOOP_TOOLS".equals(mode) && requests.size() < 40;
                String content = loop ? "{\"type\":\"tool_use\",\"id\":\"toolu_" + requests.size() + "\",\"name\":\"recentCommits\",\"input\":{}}"
                        : "{\"type\":\"text\",\"text\":\"done\"}";
                byte[] body = ("{\"id\":\"msg_1\",\"type\":\"message\",\"role\":\"assistant\",\"model\":\"m\",\"content\":[" + content
                        + "],\"stop_reason\":\"" + (loop ? "tool_use" : "end_turn")
                        + "\",\"stop_sequence\":null,\"usage\":{\"input_tokens\":1,\"output_tokens\":1}}").getBytes(StandardCharsets.UTF_8);
                ex.getResponseHeaders().add("Content-Type", "application/json");
                ex.sendResponseHeaders(200, body.length);
                ex.getResponseBody().write(body);
                ex.close();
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
    @Autowired Environment env;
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
        failOnceCalls.set(0);
    }

    /**
     * The shipped configuration enables bounded tool use, a request timeout and limited retries.
     */
    @Test
    void shippedConfigurationDefinesTheLimits() {
        assertEquals("throw", env.getProperty("spring.ai.tools.limits.on-limit-exceeded"));
        assertEquals("3", env.getProperty("spring.ai.tools.limits.max-calls-per-tool-default"));
        assertEquals("1024", env.getProperty("spring.ai.anthropic.chat.max-tokens"));
    }

    /** A model that keeps requesting tools is stopped after the configured number of tool calls; the reply is reported as {@code TOOL_LIMIT_REACHED}, not as an AI answer. */
    @Test
    void endlessToolLoopIsBounded() {
        mode = "LOOP_TOOLS";
        var reply = assistant.answer("List recent Git commits", true);
        assertTrue(requests.size() <= 5, "requests: " + requests.size());
        assertEquals(AnswerStatus.TOOL_LIMIT_REACHED, reply.status());
        assertEquals(AnswerMode.SEARCH, reply.mode());
        assertTrue(reply.answer().contains("tool-call limit"), reply.answer());
        assertFalse(reply.warning().isBlank());
    }

    /** One transient 500 is retried once and the answer succeeds. */
    @Test
    void transientFailureIsRetriedOnce() {
        mode = "FAIL_ONCE";
        var reply = assistant.answer("Find createOrder", false);
        assertEquals(AnswerMode.RAG, reply.mode());
        assertEquals(AnswerStatus.OK, reply.status());
        assertEquals(2, requests.size());
    }

    /** A provider that does not answer within the timeout makes the request fall back to search results. */
    @Test
    void slowProviderTimesOutAndFallsBack() {
        mode = "SLOW";
        long start = System.nanoTime();
        var reply = assistant.answer("Find createOrder", false);
        assertEquals(AnswerMode.SEARCH, reply.mode());
        assertEquals(AnswerStatus.TIMEOUT, reply.status());
        assertFalse(reply.sources().isEmpty());
        assertTrue(requests.size() <= 2, "attempts: " + requests.size());
        assertTrue((System.nanoTime() - start) / 1_000_000_000L < 10);
    }
}
