package com.codetrailforgeai;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The displayed version comes from the Maven project version and release files agree on 1.0.0. */
@SpringBootTest(properties = "spring.ai.anthropic.api-key=")
class VersionTest {
    /** Keeps Ollama out of the test. */
    @MockitoBean EmbeddingModel embeddings;
    /** Application context. */
    @Autowired WebApplicationContext context;

    /**
     * {@code /api/version} reports the pom version, and the footer has no hard-coded number.
     *
     * @throws Exception on request or I/O failure
     */
    @Test
    void versionComesFromBuildMetadata() throws Exception {
        String pom = Files.readString(Path.of("pom.xml"));
        var m = Pattern.compile("<artifactId>codetrailforgeai</artifactId><version>([^<]+)</version>").matcher(pom);
        assertTrue(m.find());
        assertEquals("1.0.0", m.group(1));
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).build();
        mvc.perform(get("/api/version")).andExpect(status().isOk()).andExpect(jsonPath("$.version").value(m.group(1)));
        String html = mvc.perform(get("/index.html")).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertTrue(html.contains("id=\"appVersion\""));
        assertFalse(Pattern.compile("<footer>[^<]*v\\d").matcher(html).find(), "no hard-coded version in the footer");
        assertTrue(Files.readString(Path.of("CHANGELOG.md")).contains("## [1.0.0]"));
        assertTrue(Files.isRegularFile(Path.of("docs/RELEASE_NOTES_v1.0.0.md")));
    }
}
