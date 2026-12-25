package com.codetrailforgeai.ai;

import com.codetrailforgeai.config.AiLimits;
import com.codetrailforgeai.index.CodeIndex;
import com.codetrailforgeai.service.RepositoryService;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import static org.junit.jupiter.api.Assertions.*;

/** Exercises the real Spring AI Anthropic client against a loopback stub. Nothing leaves the machine. */
/** Exercises the real Spring AI Anthropic client against a loopback stub. Nothing leaves the machine. */
@SpringBootTest(properties={"spring.ai.anthropic.api-key=test-key","spring.ai.anthropic.chat.model=claude-test"})
class AnthropicWireTest {
    static final List<String> requests=new CopyOnWriteArrayList<>();
    static final List<String> apiKeys=new CopyOnWriteArrayList<>();
    static final HttpServer server=start();

    /**
     * Starts the loopback HTTP server that impersonates the Anthropic Messages endpoint on a free port.
     * It answers plain prompts with text, and requests that offer tools with a {@code recentCommits}
     * tool call followed by a final text once a {@code tool_result} is received.
     *
     * @return the started server
     * @throws IllegalStateException if the server cannot be created
     */
    static HttpServer start() {
        try {
            var s=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
            s.createContext("/v1/messages",ex->{
                requests.add(new String(ex.getRequestBody().readAllBytes(),StandardCharsets.UTF_8));
                apiKeys.add(String.valueOf(ex.getRequestHeaders().getFirst("Authorization")));
                String last=requests.getLast();
                boolean tools=last.contains("\"tools\"");
                boolean toolResult=last.contains("\"tool_result\"");
                String content=!tools?"{\"type\":\"text\",\"text\":\"Claude stub answer [S1]\"}"
                        :toolResult?"{\"type\":\"text\",\"text\":\"Agent stub answer\"}"
                        :"{\"type\":\"tool_use\",\"id\":\"toolu_1\",\"name\":\"recentCommits\",\"input\":{}}";
                String stop=tools&&!toolResult?"tool_use":"end_turn";
                byte[] body=("{\"id\":\"msg_1\",\"type\":\"message\",\"role\":\"assistant\",\"model\":\"claude-test\",\"content\":["+content
                        +"],\"stop_reason\":\""+stop+"\",\"stop_sequence\":null,\"usage\":{\"input_tokens\":1,\"output_tokens\":1}}").getBytes(StandardCharsets.UTF_8);
                ex.getResponseHeaders().add("Content-Type","application/json");
                ex.sendResponseHeaders(200,body.length);
                ex.getResponseBody().write(body);
                ex.close();
            });
            s.start();
            return s;
        } catch(Exception e) { throw new IllegalStateException(e); }
    }
    /**
     * Points the Anthropic client at the loopback server.
     *
     * @param r registry receiving {@code spring.ai.anthropic.base-url}
     */
    @DynamicPropertySource static void props(DynamicPropertyRegistry r){
        r.add("spring.ai.anthropic.base-url",()->"http://127.0.0.1:"+server.getAddress().getPort());
    }
    /** Stops the loopback server after all tests. */
    @AfterAll static void stop(){ server.stop(0); }

    @Autowired AssistantService assistant;
    @Autowired RepositoryService repositories;
    @MockitoBean EmbeddingModel embeddings;
    @TempDir Path root;

    /**
     * Verifies the real Spring AI Anthropic client request: configured model, {@code max_tokens}, no
     * {@code temperature}, bearer authorization, and a two-request tool loop in agent mode that offers the
     * read-only tools.
     *
     * @throws Exception on file I/O failure
     */
    @Test void ragAndAgentRequestsUseFlattenedConfigWithoutSamplingOptions() throws Exception {
        Files.writeString(root.resolve("OrderService.java"),"class OrderService { void createOrder() {} }\n");
        repositories.index(root.toString(),false);
        requests.clear();apiKeys.clear();

        var rag=assistant.answer("Find createOrder",false);
        assertEquals(AnswerMode.RAG, rag.mode());
        assertEquals("Claude stub answer [S1]",rag.answer());
        assertEquals(1,requests.size());
        String body=requests.getFirst();
        assertTrue(body.contains("\"model\":\"claude-test\""),body);
        assertTrue(body.contains("\"max_tokens\""),body);
        assertFalse(body.contains("temperature"),body);
        assertEquals("Bearer test-key",apiKeys.getFirst());

        requests.clear();
        var agent=assistant.answer("List recent Git commits",true);
        assertEquals(AnswerMode.AGENT, agent.mode());
        assertEquals("Agent stub answer",agent.answer());
        assertEquals(2,requests.size(),"tool request followed by tool result");
        assertTrue(requests.getFirst().contains("searchRepository")&&requests.getFirst().contains("readIndexedFile"));
    }
}
