package com.codetrailforgeai.index;

import com.codetrailforgeai.index.CodeIndex;
import com.codetrailforgeai.security.SensitiveContent;import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** Unit tests for {@link CodeIndex} scanning, chunking, filtering and scoring. Uses temporary folders only. */
class CodeIndexTest {
    @TempDir Path root;
    /**
     * Keyword search ranks the file containing the queried method first, reports a positive line number, and returns nothing for unknown terms.
     *
     * @throws Exception on file I/O failure
     */
    @Test void indexesAndFindsRelevantSource() throws Exception {
        Files.writeString(root.resolve("OrderService.java"),"class OrderService { void createOrder() {} }\n");
        Files.writeString(root.resolve("Catalog.java"),"class Catalog { void listProducts() {} }\n");
        var s=CodeIndex.scan(root,"test");
        assertEquals(2,s.fileCount());
        var hits=CodeIndex.search(s,"Find createOrder",null,5);
        assertEquals("OrderService.java",hits.getFirst().path());
        assertTrue(hits.getFirst().startLine()>0);
        assertEquals(0,CodeIndex.search(s,"totallymissing",null,5).size());
    }
    /**
     * Credential-named files, files matching the secret heuristic and build-output directories are excluded, and {@code read} refuses unindexed paths.
     *
     * @throws Exception on file I/O failure
     */
    @Test void skipsSensitiveAndGeneratedPaths() throws Exception {
        Files.writeString(root.resolve("credentials.json"),"hidden");
        Files.writeString(root.resolve("settings.properties"),"api_key=abcdefgh12345");
        Files.createDirectories(root.resolve("target"));
        Files.writeString(root.resolve("target/Generated.java"),"class Generated {}");
        Files.writeString(root.resolve("Example.java"),"class Example {}");
        var s=CodeIndex.scan(root,"test");
        assertEquals(List.of("Example.java"),CodeIndex.files(s));
        assertTrue(CodeIndex.read(s,"../anything").isEmpty());
        assertTrue(CodeIndex.read(s,"credentials.json").isEmpty());
    }
    /**
     * Chunk windows are 48 lines that overlap by 8, with 1-based inclusive line numbers.
     *
     * @throws Exception on file I/O failure
     */
    @Test void chunksOverlapByEightLines() throws Exception {
        Files.writeString(root.resolve("Big.java"), String.join("\n", java.util.stream.IntStream.rangeClosed(1, 100).mapToObj(i -> "l" + i).toList()));
        var s = CodeIndex.scan(root, "t");
        assertEquals(List.of("1-48", "41-88", "81-100"), s.chunks().stream().map(c -> c.startLine() + "-" + c.endLine()).toList());
    }

    /**
     * A chunk whose vector matches the query vector outranks one that does not, and identical vectors have cosine similarity 1.
     *
     * @throws Exception on file I/O failure
     */
    @Test void supportsSemanticSimilarity() throws Exception {
        Files.writeString(root.resolve("A.java"),"class A { }");
        Files.writeString(root.resolve("B.java"),"class B { }");
        var s=CodeIndex.scan(root,"test");
        Map<Integer,float[]> vectors=new HashMap<>();
        for(int i=0;i<s.chunks().size();i++)vectors.put(i,s.chunks().get(i).path().equals("B.java")?new float[]{1,0}:new float[]{0,1});
        var hits=CodeIndex.search(s.withVectors(vectors,"test"),"unknown",new float[]{1,0},2);
        assertEquals("B.java",hits.getFirst().path());
        assertEquals(1,CodeIndex.cosine(new float[]{1,0},new float[]{1,0}),0.0001);
    }
    /**
     * A long file is split into several chunks whose first line number matches the recorded start line.
     *
     * @throws Exception on file I/O failure
     */
    @Test void chunksPreserveLineNumberAndBoundaries() throws Exception {
        StringBuilder text=new StringBuilder();
        for(int i=1;i<=100;i++)text.append("line ").append(i).append("\n");
        Files.writeString(root.resolve("Long.java"),text);
        var s=CodeIndex.scan(root,"test");
        assertTrue(s.chunks().size()>1);
        var c=s.chunks().get(1);
        assertTrue(c.content().startsWith("line "+c.startLine()+"\n"));
        assertTrue(c.endLine()>c.startLine());
    }
}
