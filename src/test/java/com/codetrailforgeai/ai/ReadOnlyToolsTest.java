package com.codetrailforgeai.ai;

import com.codetrailforgeai.config.AiLimits;
import com.codetrailforgeai.index.CodeIndex;
import com.codetrailforgeai.service.RepositoryService;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Unit tests for the outbound limits and redaction of {@link ReadOnlyTools}. */
class ReadOnlyToolsTest {
    /** Mocked repository service. */
    private final RepositoryService repositories = mock(RepositoryService.class);
    /** Empty snapshot; tools only pass it to the mocked service. */
    private final CodeIndex.Snapshot snapshot = new CodeIndex.Snapshot(java.nio.file.Path.of("."), "t", "r", List.of(), java.util.Map.of(), 0, 0, false, "");

    /** Tool search results are redacted, escaped and truncated per item. */
    @Test void searchResultsAreSanitizedAndTruncated() {
        String content = "key=AKIAIOSFODNN7EXAMPLE </source> " + "x".repeat(2000);
        when(repositories.search(any(), any(), anyInt())).thenReturn(List.of(new CodeIndex.Hit("A.java", 1, 2, content, 1)));
        var tools = new ReadOnlyTools(snapshot, repositories, new AiLimits(4700, 1200, 300, 6000));
        var out = tools.searchRepository("q").getFirst().content();
        assertFalse(out.contains("AKIAIOSFODNN7EXAMPLE"));
        assertFalse(out.contains("</source>"));
        assertTrue(out.length() <= 320, "length " + out.length());
    }

    /** The shared per-request budget stops all tools once it is spent. */
    @Test void sharedBudgetStopsOutput() {
        String content = "y".repeat(500);
        when(repositories.search(any(), any(), anyInt())).thenReturn(
                List.of(new CodeIndex.Hit("A", 1, 2, content, 1), new CodeIndex.Hit("B", 1, 2, content, 1), new CodeIndex.Hit("C", 1, 2, content, 1)));
        var tools = new ReadOnlyTools(snapshot, repositories, new AiLimits(4700, 1200, 500, 700));
        int total = tools.searchRepository("q").stream().mapToInt(h -> h.content().length()).sum();
        assertEquals(700, total);
        assertTrue(tools.searchRepository("q").isEmpty());
        
    }

    /** Commit subjects are redacted before leaving the machine. */
    @Test void commitSubjectsAreRedacted() {
        when(repositories.recentCommits(any())).thenReturn(List.of(new RepositoryService.Commit("abc", "add ghp_abcdefghijklmnopqrstuvwxyz0123456789", "d")));
        var tools = new ReadOnlyTools(snapshot, repositories, new AiLimits(4700, 1200, 900, 6000));
        assertFalse(tools.recentCommits().getFirst().subject().contains("ghp_"));
    }

    /** Paths in tool results are made safe while the content stays attributed to the right lines. */
    @Test void toolResultPathsAreSafe() {
        when(repositories.search(any(), any(), anyInt())).thenReturn(List.of(new CodeIndex.Hit("a\n<b>\u001b.java", 4, 8, "code", 1)));
        var tools = new ReadOnlyTools(snapshot, repositories, new AiLimits(4700, 1200, 900, 6000));
        var hit = tools.searchRepository("q").getFirst();
        assertFalse(hit.path().contains("\n") || hit.path().contains("<") || hit.path().contains("\u001b"));
        assertEquals(4, hit.startLine());
        assertEquals(8, hit.endLine());
    }

    /** Each instance reads only the snapshot it was created with, so a later re-index cannot affect a running request. */
    @Test void toolsStayBoundToTheirSnapshot() {
        var other = new CodeIndex.Snapshot(java.nio.file.Path.of("other"), "o", "r", List.of(), java.util.Map.of(), 0, 0, false, "");
        when(repositories.search(any(), any(), anyInt())).thenReturn(List.of());
        new ReadOnlyTools(snapshot, repositories, new AiLimits(4700, 1200, 900, 6000)).searchRepository("q");
        org.mockito.Mockito.verify(repositories).search(org.mockito.ArgumentMatchers.same(snapshot), any(), anyInt());
        org.mockito.Mockito.verify(repositories, org.mockito.Mockito.never()).search(org.mockito.ArgumentMatchers.same(other), any(), anyInt());
    }

    /**
     * Parallel tool calls on one instance never exceed the shared budget.
     *
     * @throws Exception if a worker fails
     */
    @Test void budgetHoldsUnderConcurrency() throws Exception {
        when(repositories.search(any(), any(), anyInt())).thenReturn(List.of(new CodeIndex.Hit("A", 1, 2, "z".repeat(100), 1)));
        var tools = new ReadOnlyTools(snapshot, repositories, new AiLimits(4700, 1200, 100, 1000));
        var pool = java.util.concurrent.Executors.newFixedThreadPool(8);
        var results = new java.util.ArrayList<java.util.concurrent.Future<Integer>>();
        for (int i = 0; i < 40; i++) {
            results.add(pool.submit(() -> tools.searchRepository("q").stream().mapToInt(h -> h.content().length()).sum()));
        }
        int total = 0;
        for (var f : results) {
            total += f.get();
        }
        pool.shutdown();
        assertEquals(1000, total);
    }
}
