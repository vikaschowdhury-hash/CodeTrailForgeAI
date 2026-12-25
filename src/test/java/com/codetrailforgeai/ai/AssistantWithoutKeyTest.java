package com.codetrailforgeai.ai;

import com.codetrailforgeai.config.AiLimits;
import com.codetrailforgeai.index.CodeIndex;
import com.codetrailforgeai.service.RepositoryService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import java.nio.file.Files;
import java.nio.file.Path;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.verifyNoInteractions;

/** Search-only behaviour with no Anthropic key. Model beans are mocked; no network calls. */
/** Search-only behaviour when no Anthropic key is configured. Model beans are mocked and must never be called. */
@SpringBootTest(properties="spring.ai.anthropic.api-key=")
class AssistantWithoutKeyTest {
    @Autowired AssistantService assistant;
    @Autowired RepositoryService repositories;
    @MockitoBean EmbeddingModel embeddings;
    @MockitoBean ChatModel chat;
    @Autowired AiLimits limits;
    @Autowired org.springframework.core.env.Environment env;
    @TempDir Path root;

    /** The shipped defaults: 60s deadline, 15s model timeout, no retries, 3 tool calls, 4 model calls, 1024 output tokens. */
    @Test void shippedDefaultsAreBounded() {
        assertEquals(java.time.Duration.ofSeconds(60), limits.requestTimeout());
        assertEquals(4, limits.maxModelCalls());
        assertEquals(16000, limits.maxTotalTokens());
        assertEquals("15s", env.getProperty("spring.ai.anthropic.timeout"));
        assertEquals("0", env.getProperty("spring.ai.anthropic.max-retries"));
        assertEquals("3", env.getProperty("spring.ai.tools.limits.max-total-tool-calls"));
        assertEquals("1024", env.getProperty("spring.ai.anthropic.chat.max-tokens"));
    }

    /**
     * Without a key, AI info reports "not configured", the reply is a search reply that keeps its sources, and the chat model is never invoked.
     *
     * @throws Exception on file I/O failure
     */
    @Test void searchOnlyWorksAndAiFallsBackWithoutCallingModel() throws Exception {
        Files.writeString(root.resolve("OrderService.java"),"class OrderService { void createOrder() {} }\n");
        repositories.index(root.toString(),false);
        assertFalse(assistant.info().configured());
        assertEquals("Anthropic",assistant.info().provider());
        var reply=assistant.answer("Find createOrder",false);
        assertEquals(AnswerMode.SEARCH, reply.mode());
        assertEquals(AnswerStatus.AI_DISABLED, reply.status());
        assertTrue(reply.answer().contains("ANTHROPIC_API_KEY"));
        assertEquals("OrderService.java",reply.sources().getFirst().path());
        verifyNoInteractions(chat);
    }
}
