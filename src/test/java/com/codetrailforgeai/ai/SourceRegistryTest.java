package com.codetrailforgeai.ai;

import com.codetrailforgeai.index.CodeIndex;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Unit tests for {@link SourceRegistry}: stable, unique, deduplicated citation ids. */
class SourceRegistryTest {
    /** Creates a hit for a file and line range. */
    private static CodeIndex.Hit hit(String path, int start, int end) {
        return new CodeIndex.Hit(path, start, end, "code " + path, 1.0);
    }

    /** The initial evidence keeps the ids S1..Sn that the prompt used, in order. */
    @Test
    void seedAssignsPromptIds() {
        var registry = new SourceRegistry();
        registry.seed(List.of(hit("A.java", 1, 5), hit("B.java", 1, 5)), 1200);
        assertEquals(List.of("S1", "S2"), registry.snapshot().stream().map(CitedSource::id).toList());
    }

    /** Seeding twice would renumber evidence, so it is rejected. */
    @Test
    void seedingTwiceIsRejected() {
        var registry = new SourceRegistry();
        registry.seed(List.of(hit("A.java", 1, 5)), 1200);
        assertThrows(IllegalStateException.class, () -> registry.seed(List.of(hit("B.java", 1, 5)), 1200));
    }

    /** New evidence continues after the seed; the same file and range resolves to the existing id without a new entry. */
    @Test
    void registerDeduplicatesAndNeverChangesExistingIds() {
        var registry = new SourceRegistry();
        registry.seed(List.of(hit("A.java", 1, 5)), 1200);
        assertEquals("S1", registry.register("A.java", 1, 5, "other text", 0));
        assertEquals("S2", registry.register("B.java", 1, 5, "b", 0));
        assertEquals("S3", registry.register("A.java", 6, 9, "a2", 0));
        assertEquals("S2", registry.register("B.java", 1, 5, "again", 0));
        var all = registry.snapshot();
        assertEquals(3, all.size());
        assertEquals("code A.java", all.getFirst().content(), "the first stored excerpt wins");
    }

    /** A snapshot is a copy: later registrations do not change it. */
    @Test
    void snapshotIsImmutableCopy() {
        var registry = new SourceRegistry();
        var before = registry.snapshot();
        registry.register("A.java", 1, 2, "x", 0);
        assertTrue(before.isEmpty());
        assertThrows(UnsupportedOperationException.class, () -> registry.snapshot().add(null));
    }

    /**
     * Parallel registrations of overlapping evidence yield unique, gap-free ids and no duplicate locations.
     *
     * @throws Exception if a worker fails
     */
    @Test
    void concurrentRegistrationGivesUniqueGapFreeIds() throws Exception {
        var registry = new SourceRegistry();
        ExecutorService pool = Executors.newFixedThreadPool(8);
        List<Callable<String>> jobs = IntStream.range(0, 400)
                .<Callable<String>>mapToObj(i -> () -> registry.register("F" + (i % 50) + ".java", 1, 9, "c", 0)).toList();
        Set<String> ids = new HashSet<>();
        for (Future<String> f : pool.invokeAll(jobs)) {
            ids.add(f.get());
        }
        pool.shutdown();
        assertEquals(50, ids.size());
        assertEquals(IntStream.rangeClosed(1, 50).mapToObj(n -> "S" + n).toList(),
                registry.snapshot().stream().map(CitedSource::id).toList());
    }

    /** The JSON of a source is a superset of the old hit: original names kept, id added. */
    @Test
    void jsonKeepsHitFieldNamesAndAddsId() {
        var json = JsonMapper.builder().build().valueToTree(new CitedSource("S4", "A.java", 1, 2, "c", 0.5));
        assertEquals("S4", json.get("id").asString());
        for (String name : List.of("path", "startLine", "endLine", "content", "score")) {
            assertTrue(json.has(name), name);
        }
    }

    /** Initial and tool-registered evidence are redacted identically, in paths and text. */
    @Test
    void initialAndToolEvidenceAreRedactedConsistently() {
        String secret = "AKIAIOSFODNN7EXAMPLE";
        var registry = new SourceRegistry();
        registry.seed(List.of(new CodeIndex.Hit("k-" + secret + ".java", 1, 2, "key=" + secret + " ok", 1)), 1200);
        registry.register("t-" + secret + ".java", 1, 2, "key=" + secret + " ok", 0);
        var all = registry.snapshot();
        for (var s : all) {
            assertTrue(!s.path().contains(secret) && !s.content().contains(secret), s.id());
            assertTrue(s.content().contains("ok"));
        }
        assertEquals(all.get(0).content(), all.get(1).content());
    }

    /** Seeded text is limited to the prompt snippet size, so the reply shows no more than the model saw. */
    @Test
    void seededTextIsTruncatedToPromptSnippetSize() {
        var registry = new SourceRegistry();
        registry.seed(List.of(new CodeIndex.Hit("A.java", 1, 2, "x".repeat(500), 1)), 100);
        assertEquals(100, registry.snapshot().getFirst().content().length());
    }
}
