package com.codetrailforgeai.exception;

import com.codetrailforgeai.ai.AssistantService;
import com.codetrailforgeai.service.RepositoryService;
import com.codetrailforgeai.controller.RepoController;
import java.io.IOException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Controller-level tests of {@link ApiExceptionHandler} using MockMvc over the full web context with mocked services. */
@SpringBootTest
class ApiExceptionHandlerTest {
    @MockitoBean RepositoryService repositories;
    @MockitoBean AssistantService assistant;
    @MockitoBean EmbeddingModel embeddings;
    @Autowired WebApplicationContext context;
    private MockMvc mvc;

    /** Builds MockMvc over the application context. */
    @BeforeEach void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    /**
     * A blank question keeps the existing 400 and message.
     *
     * @throws Exception if MockMvc fails
     */
    @Test void blankQuestionIs400WithMessage() throws Exception {
        mvc.perform(post("/api/ask").contentType(MediaType.APPLICATION_JSON).content("{\"question\":\" \",\"agent\":false}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Enter a question between 1 and 1500 characters."));
    }

    /**
     * Omitted {@code agent} and {@code semantic} flags default to {@code false}; explicit values are kept.
     *
     * @throws Exception if MockMvc fails
     */
    @Test void omittedFlagsDefaultToFalseAndExplicitValuesAreKept() throws Exception {
        when(assistant.answer(anyString(), anyBoolean())).thenReturn(AssistantService.Reply.searchOnly(com.codetrailforgeai.ai.AnswerStatus.NO_EVIDENCE, "x", java.util.List.of(), ""));
        mvc.perform(post("/api/ask").contentType(MediaType.APPLICATION_JSON).content("{\"question\":\"one\"}")).andExpect(status().isOk());
        mvc.perform(post("/api/ask").contentType(MediaType.APPLICATION_JSON).content("{\"question\":\"two\",\"agent\":true}")).andExpect(status().isOk());
        org.mockito.Mockito.verify(assistant).answer("one", false);
        org.mockito.Mockito.verify(assistant).answer("two", true);
        mvc.perform(post("/api/index").contentType(MediaType.APPLICATION_JSON).content("{\"path\":\"/x\"}"));
        org.mockito.Mockito.verify(repositories).index("/x", false);
    }

    /**
     * Unreadable folders are 400 with a generic message that does not echo the cause.
     *
     * @throws Exception if MockMvc fails
     */
    @Test void ioFailureIs400WithoutCause() throws Exception {
        when(repositories.index(anyString(), anyBoolean())).thenThrow(new IOException("/secret/path denied"));
        mvc.perform(post("/api/index").contentType(MediaType.APPLICATION_JSON).content("{\"path\":\"/x\",\"semantic\":false}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Repository folder could not be read. Verify the path and permissions."))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("/secret"))));
    }

    /**
     * Malformed JSON is 400 with a fixed message.
     *
     * @throws Exception if MockMvc fails
     */
    @Test void malformedJsonIs400() throws Exception {
        mvc.perform(post("/api/ask").contentType(MediaType.APPLICATION_JSON).content("{not json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Request body is missing or not valid JSON."));
    }

    /**
     * Unexpected failures are 500 with a generic message that hides the exception text.
     *
     * @throws Exception if MockMvc fails
     */
    @Test void unexpectedFailureIs500WithoutDetails() throws Exception {
        when(assistant.answer(any(), anyBoolean())).thenThrow(new IllegalStateException("sk-ant-leak-me"));
        mvc.perform(post("/api/ask").contentType(MediaType.APPLICATION_JSON).content("{\"question\":\"hi\",\"agent\":false}"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.error").value("Unexpected server error."))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("leak"))));
    }

    /**
     * Framework errors with their own 4xx status keep it.
     *
     * @throws Exception if MockMvc fails
     */
    @Test void wrongMethodKeeps405() throws Exception {
        mvc.perform(get("/api/ask")).andExpect(status().isMethodNotAllowed());
    }
}
