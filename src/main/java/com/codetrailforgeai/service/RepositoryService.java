package com.codetrailforgeai.service;

import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.lib.ObjectId;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.stereotype.Service;
import java.io.IOException;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import java.util.regex.Matcher;
import com.codetrailforgeai.index.CodeIndex;
import com.codetrailforgeai.index.RepositoryOverview;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Owns the single in-memory repository index and exposes indexing, embedding, search and Git history.
 *
 * <p><b>Thread safety:</b> {@link #index(String, boolean)} is {@code synchronized}, so concurrent indexing runs
 * are serialized; the published snapshot is immutable and held in an {@link AtomicReference}, so readers always
 * see a complete snapshot. A new index atomically replaces the previous one only after it has been fully built.
 *
 * <p><b>Configuration:</b> embeddings come from the Spring AI {@link EmbeddingModel}, which is the local Ollama
 * model {@code spring.ai.ollama.embedding.model} (default {@code nomic-embed-text}). Nothing is persisted.
 */
@Service
public class RepositoryService {
    /** Logger; records only exception classes, never paths, queries, repository content or provider messages. */
    private static final Logger log = LoggerFactory.getLogger(RepositoryService.class);
    /** Maximum number of chunks (taken in order from the start of the index) that receive an embedding. */
    private static final int MAX_EMBEDDED = 250;
    /** Chunks sent to the embedding model per request. */
    private static final int EMBEDDING_BATCH_SIZE = 8;
    /** Length of the abbreviated commit ids used in revisions and commit summaries. */
    private static final int COMMIT_ID_LENGTH = 10;
    /** Maximum number of commits listed by {@link #recentCommits}. */
    private static final int MAX_RECENT_COMMITS = 8;
    /** Matches a leading {@code ~} that stands for the home directory. */
    private static final String HOME_PREFIX = "^~(?=/|$)";
    /** Local Ollama embedding model (see class documentation for configuration). */
    private final EmbeddingModel embeddings;
    /** The latest published snapshot, or {@code null} before the first successful index. */
    private final AtomicReference<CodeIndex.Snapshot> current=new AtomicReference<>();

    /**
     * Creates the service.
     *
     * @param embeddings model used for chunk and query embeddings; not called unless semantic indexing is requested
     */
    RepositoryService(EmbeddingModel embeddings) { this.embeddings=embeddings; }

    /**
     * Scans a folder, optionally embeds its chunks, and makes the result the current index.
     *
     * <p>The revision is the abbreviated Git HEAD when the folder is a Git repository, otherwise
     * {@code "working tree"}. Uncommitted changes are indexed from disk. Scanning limits and file filters are
     * those of {@link CodeIndex#scan(Path, String)}.
     *
     * <p><b>Embedding:</b> when {@code semantic} is true, only the first {@value #MAX_EMBEDDED} chunks are
     * embedded, in batches of {@value #EMBEDDING_BATCH_SIZE}, using the text {@code path + "\n" + content}. Remaining chunks stay
     * keyword-searchable.
     *
     * <p><b>Fallback:</b> any embedding failure (for example Ollama not running) is logged (exception class only), the index is
     * published without vectors and the snapshot note says so. Indexing itself does not fail in that case.
     *
     * <p><b>Side effects:</b> reads the file system and Git metadata; calls the local embedding model;
     * replaces the current snapshot.
     *
     * @param location absolute or relative folder; a leading {@code ~} is expanded to the user's home directory
     * @param semantic whether to compute embeddings
     * @return the newly published snapshot
     * @throws IllegalArgumentException if {@code location} is blank, is not a directory or is the filesystem
     *                                  root, or contains no supported source files
     * @throws IOException      if the folder cannot be resolved or read
     */
    public synchronized CodeIndex.Snapshot index(String location, boolean semantic) throws IOException {
        Path root=resolveFolder(location);
        CodeIndex.Snapshot next=CodeIndex.scan(root,detectRevision(root));
        if(next.chunks().isEmpty()) throw new IllegalArgumentException("No supported source files were found.");
        if(semantic) next=embedChunks(next);
        current.set(next);
        return next;
    }

    /**
     * Turns user input into the real path of an existing folder.
     *
     * @param location folder text; a leading {@code ~} is expanded to the user's home directory
     * @return the real path
     * @throws IllegalArgumentException if {@code location} is null or blank
     * @throws IOException              if the folder does not exist or cannot be resolved
     */
    private static Path resolveFolder(String location) throws IOException {
        if(location==null||location.isBlank()) throw new IllegalArgumentException("Enter a local repository path.");
        String home=Matcher.quoteReplacement(System.getProperty("user.home"));
        return Path.of(location.trim().replaceFirst(HOME_PREFIX,home)).toRealPath();
    }

    /**
     * Builds the revision label stored in the snapshot.
     *
     * @param root real path of the folder
     * @return {@code "<abbreviated HEAD> (working tree)"} for a Git repository with commits, otherwise
     *         {@code "working tree"}; failures to open Git are logged at debug level and not thrown
     */
    private static String detectRevision(Path root) {
        try(Git git=Git.open(root.toFile())){
            ObjectId head=git.getRepository().resolve("HEAD");
            if(head!=null) return head.abbreviate(COMMIT_ID_LENGTH).name()+" (working tree)";
        } catch(Exception e) { log.debug("Folder is not a readable Git repository: {}",e.getClass().getSimpleName()); }
        return "working tree";
    }

    /**
     * Embeds the first {@value #MAX_EMBEDDED} chunks with the local model.
     *
     * @param scanned keyword-only snapshot
     * @return a snapshot with vectors, or the same content without vectors and an explanatory note if the
     *         embedding model fails for any reason (the failure is logged by class only)
     */
    private CodeIndex.Snapshot embedChunks(CodeIndex.Snapshot scanned) {
        Map<Integer,float[]> vectors=new HashMap<>();
        try {
            int cap=Math.min(MAX_EMBEDDED,scanned.chunks().size());
            for(int start=0;start<cap;start+=EMBEDDING_BATCH_SIZE) {
                embedBatch(scanned.chunks().subList(start,Math.min(start+EMBEDDING_BATCH_SIZE,cap)),start,vectors);
            }
            return scanned.withVectors(vectors,"Semantic index ready: "+vectors.size()+" of "+scanned.chunks().size()+" chunks. Other chunks remain keyword searchable.");
        } catch(Exception e) {
            log.warn("Embedding failed; falling back to keyword search: {}",e.getClass().getSimpleName());
            return scanned.withVectors(Map.of(),"Embedding model unavailable; keyword search is ready. Pull nomic-embed-text and reindex to enable semantic search.");
        }
    }

    /**
     * Embeds one batch of chunks and stores the vectors by chunk id.
     *
     * @param batch   consecutive chunks
     * @param offset  chunk id of the first element of {@code batch}
     * @param vectors map receiving the vectors; modified
     * @throws IllegalStateException if the model returns a different number of vectors than texts
     */
    private void embedBatch(List<CodeIndex.Chunk> batch,int offset,Map<Integer,float[]> vectors) {
        List<String> texts=batch.stream().map(c->c.path()+"\n"+c.content()).toList();
        List<float[]> result=embeddings.embed(texts);
        if(result.size()!=texts.size()) throw new IllegalStateException("Unexpected embedding count");
        for(int i=0;i<result.size();i++) vectors.put(offset+i,result.get(i));
    }

    /**
     * Returns the current snapshot.
     *
     * @return the snapshot, never {@code null}
     * @throws IllegalArgumentException if no repository has been indexed yet
     */
    public CodeIndex.Snapshot snapshot() {
        var snapshot=current.get();
        if(snapshot==null) throw new IllegalArgumentException("Index a repository first.");
        return snapshot;
    }
    /**
     * Returns the current snapshot without failing when none exists.
     *
     * @return the snapshot, or empty before the first successful index
     */
    public Optional<CodeIndex.Snapshot> current(){ return Optional.ofNullable(current.get()); }
    /**
     * Runs hybrid retrieval over a snapshot.
     *
     * <p>If the snapshot has vectors, the query is embedded with the local model and passed to
     * {@link CodeIndex#search(CodeIndex.Snapshot, String, float[], int)} for cosine scoring. If the snapshot
     * has no vectors, or embedding the query fails, the search silently falls back to keyword scoring only.
     *
     * @param s     snapshot to search
     * @param query user query text
     * @param max   maximum number of hits (clamped to 1..20 by the index)
     * @return ranked, non-overlapping hits; possibly empty
     */
    public List<CodeIndex.Hit> search(CodeIndex.Snapshot s,String query,int max) {
        float[] vector=null;
        if(!s.vectors().isEmpty()) {
            try { vector=embeddings.embed(query); } catch(Exception e) { log.debug("Query embedding failed; using keyword ranking: {}",e.getClass().getSimpleName()); }
        }
        return CodeIndex.search(s,query,vector,max);
    }
    /**
     * Retrieves repository-overview evidence for generic questions; see {@link RepositoryOverview}. Uses no
     * embeddings and makes no network call, so it works without Ollama.
     *
     * @param s     snapshot to read
     * @param query the user's question
     * @param max   maximum number of hits (clamped to 1..20)
     * @return real indexed chunks in overview order; possibly empty
     */
    public List<CodeIndex.Hit> overview(CodeIndex.Snapshot s,String query,int max) {
        return RepositoryOverview.retrieve(s,query,max);
    }

    /**
     * Lists recent commit summaries of the snapshot's repository using JGit (summaries only, no diffs).
     *
     * @param s snapshot whose root folder is opened as a Git repository
     * @return up to {@value #MAX_RECENT_COMMITS} commits, newest first; empty if the folder is not a Git repository or the log cannot be read
     *         (such errors are swallowed)
     */
    public List<Commit> recentCommits(CodeIndex.Snapshot s) {
        List<Commit> result=new ArrayList<>();
        try(Git git=Git.open(s.root().toFile())) {
            for(var c:git.log().setMaxCount(MAX_RECENT_COMMITS).call()) result.add(new Commit(c.getName().substring(0,COMMIT_ID_LENGTH),c.getShortMessage(),Instant.ofEpochSecond(c.getCommitTime()).toString()));
        } catch(Exception e) { log.debug("Git history unavailable: {}",e.getClass().getSimpleName()); }
        return result;
    }
    /**
     * A Git commit summary.
     *
     * @param id      first 10 characters of the commit hash
     * @param subject first line of the commit message
     * @param date    commit time as an ISO-8601 instant string
     */
    public record Commit(String id,String subject,String date){}
}
