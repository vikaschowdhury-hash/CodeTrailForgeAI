package com.codetrailforgeai;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Guards the browser UI against unsafe rendering of untrusted model output. These are static checks of the
 * shipped files; the Markdown parser itself is covered by {@code src/test/js/markdown.test.js}.
 */
class StaticUiSafetyTest {
    /** APIs that turn strings into markup or code and therefore must never appear in the UI scripts. */
    private static final List<String> FORBIDDEN = List.of("innerHTML", "outerHTML", "insertAdjacentHTML", "document.write",
            "eval(", "new Function", "setTimeout(\"", "DOMParser", "createContextualFragment", "srcdoc", "javascript:");

    /**
     * Reads a classpath static resource.
     *
     * @param name file name below {@code static/}
     * @return its text
     * @throws IOException if the resource is missing or unreadable
     */
    private static String read(String name) throws IOException {
        try (InputStream in = StaticUiSafetyTest.class.getResourceAsStream("/static/" + name)) {
            return new String(java.util.Objects.requireNonNull(in, name).readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    /**
     * No UI script uses an HTML-injecting or code-evaluating API.
     *
     * @param script the script file name
     * @throws IOException if the script cannot be read
     */
    @ParameterizedTest
    @ValueSource(strings = {"app.js", "markdown.js"})
    void scriptsAvoidHtmlInjectionApis(String script) throws IOException {
        String text = read(script);
        for (String api : FORBIDDEN) {
            assertFalse(text.contains(api), script + " must not use " + api);
        }
    }

    /**
     * The page loads only same-origin scripts and styles and declares a restrictive Content-Security-Policy.
     *
     * @throws IOException if the page cannot be read
     */
    @Test
    void pageLoadsNoExternalCodeAndHasCsp() throws IOException {
        String html = read("index.html");
        assertFalse(html.matches("(?s).*(src|href)=\"https?://.*"), "no external resources or CDNs");
        assertFalse(html.matches("(?s).*\\son[a-z]+=.*"), "no inline event handlers");
        assertTrue(html.contains("Content-Security-Policy"));
        assertTrue(html.contains("script-src 'self'") && html.contains("default-src 'none'"));
        assertTrue(html.contains("/markdown.js") && html.indexOf("/markdown.js") < html.indexOf("/app.js"));
        assertFalse(read("style.css").contains("@import"));
    }

    /**
     * Answers are rendered through the Markdown renderer, never assigned as markup.
     *
     * @throws IOException if the script cannot be read
     */
    @Test
    void answersAreRenderedThroughSafeRenderer() throws IOException {
        String app = read("app.js");
        assertTrue(app.contains("CTFMarkdown.render(document"));
        assertFalse(app.contains("textContent=r.answer"), "answer is not shown as raw text any more");
    }
}
