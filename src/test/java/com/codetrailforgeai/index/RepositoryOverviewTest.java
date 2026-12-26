package com.codetrailforgeai.index;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Tests for {@link RepositoryOverview}: intent detection, ordering, name priority and honesty on unrelated queries. */
class RepositoryOverviewTest {
    /** Synthetic multilingual repository shared with the indexing tests. */
    private static final Path FIXTURE = Path.of("src/test/resources/multilingual-fixture");
    /** Folder for synthetic repositories. */
    @TempDir Path root;

    /**
     * Writes a small file, creating parent folders.
     *
     * @param name    repository-relative path
     * @param content file text
     * @throws Exception on I/O failure
     */
    private void write(String name, String content) throws Exception {
        Path file = root.resolve(name);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
    }

    /**
     * Builds a small mixed repository and indexes it.
     *
     * @return the snapshot
     * @throws Exception on I/O failure
     */
    private CodeIndex.Snapshot repo() throws Exception {
        write("README.md", "# Shop\nA tiny shop service.\n");
        write("pom.xml", "<project><artifactId>shop</artifactId></project>\n");
        write("src/main/java/shop/ShopApplication.java", "package shop;\nclass ShopApplication { void main() {} }\n");
        write("src/main/java/shop/OrderService.java", "package shop;\nclass OrderService { void createOrder() {} }\n");
        write("src/main/java/shop/PaymentService.java", "package shop;\nclass PaymentService {}\n");
        write("web/app.js", "export function start() {}\n");
        write("scripts/deploy.sh", "echo deploy\n");
        write("docs/notes.md", "Some notes.\n");
        return CodeIndex.scan(root, "r1");
    }

    /**
     * Generic repository, architecture and stack questions are recognised.
     *
     * @param question a generic question
     */
    @ParameterizedTest
    @ValueSource(strings = {"Explain this repository", "Describe the architecture", "What technology stack does this project use?",
            "Summarize this codebase", "what is the project structure", "Which frameworks are used?"})
    void genericQuestionsAreOverviewQuestions(String question) {
        assertTrue(RepositoryOverview.isOverviewQuestion(question), question);
    }

    /**
     * Targeted, unrelated, blank and null questions are not overview questions, so normal search is used.
     *
     * @param question a non-overview question
     */
    @ParameterizedTest
    @ValueSource(strings = {"How does OrderService create an order?", "What is the weather today?", "Where is the login endpoint?", "", "  "})
    void targetedQuestionsAreNotOverviewQuestions(String question) {
        assertFalse(RepositoryOverview.isOverviewQuestion(question), question);
    }

    /** A null question is safely ignored. */
    @Test
    void nullQuestionIsNotAnOverviewQuestion() {
        assertFalse(RepositoryOverview.isOverviewQuestion(null));
    }

    /**
     * README first, then manifests, then source spread over directories, then other documentation.
     *
     * @throws Exception on I/O failure
     */
    @Test
    void overviewOrdersReadmeManifestSourceThenDocs() throws Exception {
        var hits = RepositoryOverview.retrieve(repo(), "Explain this repository", 12);
        List<String> paths = hits.stream().map(CodeIndex.Hit::path).toList();
        assertEquals("README.md", paths.get(0));
        assertEquals("pom.xml", paths.get(1));
        assertEquals("web/app.js", paths.get(2), "shallow entry point first");
        assertTrue(paths.indexOf("src/main/java/shop/ShopApplication.java") < paths.indexOf("src/main/java/shop/OrderService.java"), "entry point before other files of a directory");
        assertEquals("docs/notes.md", paths.getLast());
        assertEquals(8, paths.size());
        assertEquals(paths.size(), paths.stream().distinct().count(), "one chunk per file");
        assertTrue(paths.indexOf("scripts/deploy.sh") < paths.indexOf("src/main/java/shop/OrderService.java"), "directories before repeats");
        for (int i = 1; i < hits.size(); i++) {
            assertTrue(hits.get(i).score() < hits.get(i - 1).score());
        }
    }

    /**
     * The limit is honoured and clamped.
     *
     * @throws Exception on I/O failure
     */
    @Test
    void limitIsHonoured() throws Exception {
        var s = repo();
        assertEquals(3, RepositoryOverview.retrieve(s, "Explain this repository", 3).size());
        assertEquals(1, RepositoryOverview.retrieve(s, "Explain this repository", 0).size());
    }

    /**
     * An explicitly named class comes first even in an overview question, followed by overview files.
     *
     * @throws Exception on I/O failure
     */
    @Test
    void namedClassIsPrioritised() throws Exception {
        var hits = RepositoryOverview.retrieve(repo(), "Describe the architecture of OrderService", 6);
        assertEquals("src/main/java/shop/OrderService.java", hits.getFirst().path());
        assertTrue(hits.stream().anyMatch(h -> h.path().equals("README.md")));
        assertEquals(hits.size(), hits.stream().map(CodeIndex.Hit::path).distinct().count());
    }

    /**
     * An explicitly named file name is found by its name terms.
     *
     * @throws Exception on I/O failure
     */
    @Test
    void namedFileIsPrioritised() throws Exception {
        var hits = RepositoryOverview.retrieve(repo(), "Explain this repository, especially deploy.sh", 6);
        assertEquals("scripts/deploy.sh", hits.getFirst().path());
    }

    /**
     * A named class that is not indexed yields no evidence instead of unrelated README text.
     *
     * @throws Exception on I/O failure
     */
    @Test
    void unmatchedNameReturnsNothing() throws Exception {
        assertTrue(RepositoryOverview.retrieve(repo(), "Describe the architecture of QuantumFluxCapacitor", 6).isEmpty());
    }

    /**
     * A repository with no README or manifest still gets source evidence; an empty snapshot gets none.
     *
     * @throws Exception on I/O failure
     */
    @Test
    void worksWithoutReadmeAndWithEmptyIndex() throws Exception {
        write("a/Main.go", "package main\n");
        write("b/util.rs", "fn util() {}\n");
        var hits = RepositoryOverview.retrieve(CodeIndex.scan(root, "r"), "Explain this repository", 12);
        assertEquals(List.of("a/Main.go", "b/util.rs"), hits.stream().map(CodeIndex.Hit::path).toList());
        assertTrue(RepositoryOverview.retrieve(new CodeIndex.Snapshot(root, "n", "r", List.of(), java.util.Map.of(), 0, 0, false, ""), "Explain this repository", 5).isEmpty());
    }

    /**
     * The multilingual fixture yields manifests and several languages, not only one.
     *
     * @throws Exception on I/O failure
     */
    @Test
    void multilingualFixtureIsCovered() throws Exception {
        var hits = RepositoryOverview.retrieve(CodeIndex.scan(FIXTURE, "f"), "What technology stack does this project use?", 20);
        List<String> paths = hits.stream().map(CodeIndex.Hit::path).toList();
        assertTrue(paths.contains("pom.xml") && paths.contains("Dockerfile") && paths.contains("build.gradle.kts"), paths.toString());
        long languages = paths.stream().map(p -> p.contains("/") ? p.substring(0, p.indexOf('/')) : p).distinct().count();
        assertTrue(languages >= 10, "directories covered: " + languages);
    }

    /**
     * Concurrent calls over one snapshot give identical results.
     *
     * @throws Exception on I/O failure or interruption
     */
    @Test
    void concurrentCallsAreDeterministic() throws Exception {
        var s = repo();
        var expected = RepositoryOverview.retrieve(s, "Explain this repository", 12);
        try (var pool = Executors.newFixedThreadPool(8)) {
            List<Callable<List<CodeIndex.Hit>>> tasks = java.util.stream.IntStream.range(0, 32)
                    .<Callable<List<CodeIndex.Hit>>>mapToObj(i -> () -> RepositoryOverview.retrieve(s, "Explain this repository", 12)).toList();
            for (var f : pool.invokeAll(tasks)) {
                assertEquals(expected, f.get());
            }
        }
    }

    /**
     * Normal keyword search is not affected by the overview feature.
     *
     * @throws Exception on I/O failure
     */
    @Test
    void targetedSearchKeepsHybridScoring() throws Exception {
        var hits = CodeIndex.search(repo(), "createOrder", null, 5);
        assertEquals("src/main/java/shop/OrderService.java", hits.getFirst().path());
    }
}
