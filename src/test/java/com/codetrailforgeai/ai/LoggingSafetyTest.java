package com.codetrailforgeai.ai;

import com.codetrailforgeai.config.AiLimits;
import com.codetrailforgeai.index.CodeIndex;
import com.codetrailforgeai.service.RepositoryService;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/** Verifies that failure logging exposes neither provider messages, prompts nor repository content. */
@SpringBootTest(properties = {"spring.ai.anthropic.api-key=test-key"})
class LoggingSafetyTest {
    @Autowired AssistantService assistant;
    @Autowired RepositoryService repositories;
    @MockitoBean EmbeddingModel embeddings;
    @MockitoBean ChatModel chat;
    @TempDir Path root;
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
    private final Logger logger = (Logger) LoggerFactory.getLogger("com.codetrailforgeai");

    /** Starts capturing application log events. */
    @BeforeEach void attach() {
        appender.start();
        logger.addAppender(appender);
    }

    /** Stops capturing application log events. */
    @AfterEach void detach() {
        logger.detachAppender(appender);
    }

    /**
     * A provider error whose message contains a key is logged by class only, and no log line contains prompt
     * or repository text.
     *
     * @throws Exception on file I/O failure
     */
    @Test void providerErrorIsLoggedWithoutMessageOrContent() throws Exception {
        Files.writeString(root.resolve("OrderService.java"), "class OrderService { String marker = \"UNIQUE_REPO_TEXT\"; void createOrder() {} }\n");
        repositories.index(root.toString(), false);
        when(chat.getOptions()).thenReturn(ChatOptions.builder().build());
        when(chat.call(any(Prompt.class))).thenThrow(new IllegalStateException("401 key sk-ant-api03-abcdefghijklmnopqrstu"));
        var reply = assistant.answer("Find createOrder", false);
        assertEquals(AnswerMode.SEARCH, reply.mode());
        assertEquals(AnswerStatus.MODEL_FAILED, reply.status());
        assertFalse(appender.list.isEmpty());
        for (ILoggingEvent e : appender.list) {
            String line = e.getFormattedMessage() + e.getThrowableProxy();
            assertFalse(line.contains("sk-ant"), line);
            assertFalse(line.contains("UNIQUE_REPO_TEXT"), line);
            assertFalse(line.contains("createOrder"), line);
        }
        assertTrue(appender.list.stream().anyMatch(e -> e.getFormattedMessage().contains("IllegalStateException")));
    }
}
