package com.codetrailforgeai.ai;

import com.codetrailforgeai.service.RepositoryService;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * End-to-end check of citation ids through the real Spring AI tool loop against a loopback Anthropic stub: the
 * stub asks for two file reads, and the final reply must list the initial and tool-retrieved evidence once each.
 * Nothing leaves the machine.
 */
@SpringBootTest(properties = {"spring.ai.anthropic.api-key=test-key", "spring.ai.anthropic.chat.model=claude-test"})
class SourceCitationWireTest {
    /** Request bodies received by the stub. */
    static final List<String> requests = new CopyOnWriteArrayList<>();
    /** The loopback server. */
    static final HttpServer server = start();

    /**
     * Starts a stub that first requests two {@code readIndexedFile} tool calls (one for a file that is already in
     * the initial evidence, one for a new file) and then answers with a citation of both.
     *
     * @return the started server
     * @throws IllegalStateException if the server cannot be created
     */
    static HttpServer start() {
        try {
            var s = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            s.createContext("/v1/messages", ex -> {
                requests.add(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                boolean toolResult = requests.getLast().contains("\"tool_result\"");
                String content = toolResult ? "{\"type\":\"text\",\"text\":\"Flow in [S1] and [S2], not [S9].\"}"
                        : "{\"type\":\"tool_use\",\"id\":\"toolu_1\",\"name\":\"readIndexedFile\",\"input\":{\"path\":\"Helper.java\"}},"
                        + "{\"type\":\"tool_use\",\"id\":\"toolu_2\",\"name\":\"readIndexedFile\",\"input\":{\"path\":\"OrderService.java\"}}";
                byte[] body = ("{\"id\":\"msg_1\",\"type\":\"message\",\"role\":\"assistant\",\"model\":\"claude-test\",\"content\":[" + content
                        + "],\"stop_reason\":\"" + (toolResult ? "end_turn" : "tool_use") + "\",\"stop_sequence\":null,"
                        + "\"usage\":{\"input_tokens\":1,\"output_tokens\":1}}").getBytes(StandardCharsets.UTF_8);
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

    /** Service under test. */
    @Autowired AssistantService assistant;
    /** Used to index the fixture. */
    @Autowired RepositoryService repositories;
    /** Keeps Ollama out of the test. */
    @MockitoBean EmbeddingModel embeddings;
    /** Fixture repository. */
    @TempDir Path root;

    /**
     * Initial evidence keeps its id, a tool read of the same chunk reuses it, a tool read of a new file gets the
     * next id, the tool result shown to the model carries the ids, and the reply lists each source once.
     *
     * @throws Exception on file I/O failure
     */
    @Test
    void toolRetrievedFilesAreRegisteredOnceAndCitedByStableIds() throws Exception {
        Files.writeString(root.resolve("OrderService.java"), "class OrderService { void createOrder() {} }\n");
        Files.writeString(root.resolve("Helper.java"), "class Helper { void zzunique() {} }\n");
        repositories.index(root.toString(), false);
        requests.clear();

        var reply = assistant.answer("OrderService createOrder", true);

        assertEquals(AnswerStatus.OK, reply.status());
        assertEquals(2, requests.size());
        var ids = reply.sources().stream().map(s -> s.id() + ":" + s.path()).toList();
        assertEquals(List.of("S1:OrderService.java", "S2:Helper.java"), ids);
        String toolResults = requests.getLast();
        assertTrue(toolResults.contains("S2") && toolResults.contains("Helper.java"), "model receives the id with the result");
        assertTrue(reply.sources().get(1).content().contains("zzunique"));
    }
}
