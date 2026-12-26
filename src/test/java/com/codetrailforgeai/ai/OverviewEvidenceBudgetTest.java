package com.codetrailforgeai.ai;

import com.codetrailforgeai.index.CodeIndex;
import com.codetrailforgeai.index.RepositoryOverview;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Overview evidence stays inside the existing evidence budget and keeps stable source ids. */
class OverviewEvidenceBudgetTest {
    /**
     * Twelve overview hits over the fixture are cut to the 4700-character budget, ids stay S1..Sn and the
     * registry matches the prompt.
     *
     * @throws Exception on I/O failure
     */
    @Test
    void overviewEvidenceRespectsBudgetAndIds() throws Exception {
        var snapshot = CodeIndex.scan(Path.of("src/test/resources/multilingual-fixture"), "f");
        var hits = RepositoryOverview.retrieve(snapshot, "Explain this repository", 12);
        var evidence = PromptSupport.renderEvidence(hits, 1200, 4700);
        assertTrue(evidence.text().length() <= 4700, "length " + evidence.text().length());
        assertTrue(evidence.sources().size() > 5, "small repositories fit more than the normal 5 hits: " + evidence.sources().size());
        var registry = new SourceRegistry();
        registry.seed(evidence.sources(), 1200);
        for (int i = 0; i < evidence.sources().size(); i++) {
            assertEquals("S" + (i + 1), registry.snapshot().get(i).id());
            assertTrue(evidence.text().contains("id=\"S" + (i + 1) + "\""));
        }
    }
}
