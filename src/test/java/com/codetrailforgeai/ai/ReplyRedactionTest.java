package com.codetrailforgeai.ai;

import com.codetrailforgeai.index.CodeIndex;
import com.codetrailforgeai.service.RepositoryService;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.when;

/** Verifies that evidence in API replies is redacted even if retrieval returned secret-like text. No model is called. */
@SpringBootTest(properties = "spring.ai.anthropic.api-key=")
class ReplyRedactionTest {
    /** Service under test. */
    @Autowired AssistantService assistant;
    /** Mocked retrieval that returns a hit containing a secret-like token. */
    @MockitoBean RepositoryService repositories;
    /** Keeps Ollama out of the test. */
    @MockitoBean EmbeddingModel embeddings;
    /** Never invoked without a key. */
    @MockitoBean ChatModel chat;

    /**
     * Without a key the reply carries the initial evidence; its text and path must not contain the secret.
     */
    @Test
    void replySourcesAreRedacted() {
        String secret = "AKIAIOSFODNN7EXAMPLE";
        var snapshot = new CodeIndex.Snapshot(Path.of("."), "t", "r", List.of(), java.util.Map.of(), 0, 0, false, "");
        when(repositories.snapshot()).thenReturn(snapshot);
        when(repositories.search(any(), any(), anyInt())).thenReturn(List.of(new CodeIndex.Hit("a-" + secret + ".java", 1, 3, "token=" + secret + " visible", 1)));
        var reply = assistant.answer("q", false);
        assertEquals(AnswerStatus.AI_DISABLED, reply.status());
        var source = reply.sources().getFirst();
        assertEquals("S1", source.id());
        assertFalse(source.content().contains(secret));
        assertFalse(source.path().contains(secret));
        assertTrue(source.content().contains("visible"));
    }
}
