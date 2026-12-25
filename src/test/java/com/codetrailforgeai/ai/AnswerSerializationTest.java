package com.codetrailforgeai.ai;

import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Verifies that the enums keep the JSON values the REST API and UI have always used. */
class AnswerSerializationTest {
    /** Mapper with default settings, as used by Spring Boot for the REST responses. */
    private final JsonMapper mapper = JsonMapper.builder().build();

    /**
     * Every mode serializes to its original lower-case string, the original four fields are present and the new
     * status is additive.
     */
    @Test
    void replyJsonKeepsOriginalFieldsAndValues() {
        for (AnswerMode mode : AnswerMode.values()) {
            var reply = new AssistantService.Reply(mode, "a", List.of(), "w", AnswerStatus.TOOL_LIMIT_REACHED);
            JsonNode json = mapper.valueToTree(reply);
            assertEquals(mode.name().toLowerCase(), json.get("mode").asString());
            assertEquals("a", json.get("answer").asString());
            assertTrue(json.get("sources").isArray());
            assertEquals("w", json.get("warning").asString());
            assertEquals("tool-limit-reached", json.get("status").asString());
        }
        assertEquals(List.of("search", "rag", "agent"),
                List.of(AnswerMode.SEARCH.wireName(), AnswerMode.RAG.wireName(), AnswerMode.AGENT.wireName()));
    }
}
