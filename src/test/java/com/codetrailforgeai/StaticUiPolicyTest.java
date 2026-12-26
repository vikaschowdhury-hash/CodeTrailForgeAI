package com.codetrailforgeai;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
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
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Checks that the page's Content-Security-Policy still allows what the UI needs (same-origin API calls, its own
 * scripts and stylesheet) and nothing unsafe, and that the served files and API paths match.
 */
@SpringBootTest(properties = "spring.ai.anthropic.api-key=")
class StaticUiPolicyTest {
    /** Keeps Ollama out of the test. */
    @MockitoBean EmbeddingModel embeddings;
    /** Application context served over MockMvc. */
    @Autowired WebApplicationContext context;
    /** MockMvc over the full web context. */
    private MockMvc mvc;

    /** Builds MockMvc. */
    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    /**
     * Reads the page and parses its Content-Security-Policy meta tag.
     *
     * @return directive name to its list of source expressions
     * @throws Exception if the page cannot be served
     */
    private Map<String, List<String>> policy() throws Exception {
        String html = mvc.perform(get("/index.html")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        Matcher m = Pattern.compile("http-equiv=\"Content-Security-Policy\" content=\"([^\"]*)\"").matcher(html);
        assertTrue(m.find(), "CSP meta tag");
        Map<String, List<String>> directives = new HashMap<>();
        for (String part : m.group(1).split(";")) {
            String[] tokens = part.trim().split("\\s+");
            directives.put(tokens[0], new ArrayList<>(List.of(tokens).subList(1, tokens.length)));
        }
        return directives;
    }

    /**
     * The policy allows same-origin fetches and own scripts and styles, and no unsafe source in any directive.
     *
     * @throws Exception if the page cannot be served
     */
    @Test
    void policyAllowsSameOriginNeedsOnlyAndNothingUnsafe() throws Exception {
        var csp = policy();
        assertEquals(List.of("'self'"), csp.get("connect-src"), "fetch to /api");
        assertEquals(List.of("'self'"), csp.get("script-src"));
        assertEquals(List.of("'self'"), csp.get("style-src"));
        assertEquals(List.of("'none'"), csp.get("default-src"));
        assertEquals(List.of("'none'"), csp.get("base-uri"));
        for (var entry : csp.entrySet()) {
            for (String source : entry.getValue()) {
                assertFalse(source.contains("unsafe") || source.equals("*") || source.contains(":") && !source.equals("'self'")
                        || source.startsWith("http"), entry.getKey() + " " + source);
            }
        }
    }

    /**
     * The UI needs no inline styles, inline scripts or style-attribute writes, which the policy would block.
     *
     * @throws Exception if a file cannot be read
     */
    @Test
    void uiUsesNothingThePolicyBlocks() throws Exception {
        String html = mvc.perform(get("/index.html")).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        String app = mvc.perform(get("/app.js")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        String markdown = mvc.perform(get("/markdown.js")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        mvc.perform(get("/style.css")).andExpect(status().isOk());
        assertFalse(html.contains("<style") || html.contains(" style="), "no inline styles");
        assertFalse(Pattern.compile("<script(?![^>]*\\ssrc=)").matcher(html).find(), "no inline scripts");
        for (String js : List.of(app, markdown)) {
            assertFalse(js.contains("setAttribute(\"style\"") || js.contains(".style.") || js.contains(".cssText"));
        }
    }

    /**
     * Every API path the UI script calls exists and is same-origin (starts with {@code /api/}).
     *
     * @throws Exception if the script cannot be served
     */
    @Test
    void everyUiApiCallIsSameOriginAndRouted() throws Exception {
        String app = mvc.perform(get("/app.js")).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        Matcher m = Pattern.compile("api\\(\"(/[^\"?]*)").matcher(app);
        int found = 0;
        while (m.find()) {
            found++;
            assertTrue(m.group(1).startsWith("/api/"), m.group(1));
            int code = mvc.perform(get(m.group(1))).andReturn().getResponse().getStatus();
            assertTrue(code != 404, m.group(1) + " -> " + code);
        }
        assertTrue(found >= 6, "api calls found: " + found);
        assertFalse(Pattern.compile("(fetch|api)\\(\\s*[\"']https?:").matcher(app).find());
    }

    /**
     * CI installs Node and runs the renderer test file that exists in the repository, with no API key.
     *
     * @throws IOException if the workflow cannot be read
     */
    @Test
    void ciInstallsNodeAndRunsExistingRendererTests() throws IOException {
        String ci = Files.readString(Path.of(".github/workflows/ci.yml"));
        assertTrue(ci.contains("actions/setup-node@v4") && ci.contains("node-version: '22'"));
        Matcher m = Pattern.compile("node --test (\\S+)").matcher(ci);
        assertTrue(m.find(), "node --test step");
        assertTrue(Files.isRegularFile(Path.of(m.group(1))), "test file exists: " + m.group(1));
        assertTrue(ci.indexOf("setup-node") < ci.indexOf("node --test"), "Node is set up before it is used");
        for (String os : List.of("ubuntu-latest", "windows-latest", "macos-latest")) {
            assertTrue(ci.contains(os), os);
        }
        assertFalse(ci.contains("ANTHROPIC_API_KEY:") || ci.contains("secrets."), "tests need no secret");
    }
}
