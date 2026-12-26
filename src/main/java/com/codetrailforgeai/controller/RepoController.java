package com.codetrailforgeai.controller;

import com.codetrailforgeai.ai.AssistantService;
import com.codetrailforgeai.index.CodeIndex;
import com.codetrailforgeai.index.RepositoryOverview;
import com.codetrailforgeai.service.RepositoryService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.info.BuildProperties;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import java.nio.file.Path;
import java.util.*;

/**
 * JSON REST API under {@code /api} for indexing a repository, searching it and asking questions.
 *
 * <p>The application binds to 127.0.0.1 only and has no authentication. All endpoints operate on the single
 * in-memory index held by {@link RepositoryService}; endpoints that need an index fail with a 400 response
 * if none has been created. {@link IllegalArgumentException} and {@link java.io.IOException} are mapped to
 * HTTP 400 with a JSON body {@code {"error": "..."}}.
 *
 * <p>Instances are stateless and thread-safe.
 */
@RestController
@RequestMapping("/api")
public class RepoController {
    /** Maximum accepted length of a question or search query. */
    static final int MAX_QUESTION_CHARS = 1500;
    /** Number of hits returned by {@code GET /api/search}. */
    private static final int SEARCH_RESULTS = 10;
    /** Index lifecycle, search and Git history. */
    private final RepositoryService repositories;
    /** RAG and agent answer generation. */
    private final AssistantService assistant;
    /** Version shown in the UI footer. */
    private final String version;
    /** Shown when the application was not started from a Maven build (no build-info file). */
    private static final String UNKNOWN_VERSION = "dev";
    /**
     * Creates the controller.
     *
     * @param repositories index lifecycle, search and Git history
     * @param assistant    RAG and agent answers
     * @param build        Maven build metadata; absent when the classes were not built by Maven
     */
    RepoController(RepositoryService repositories,AssistantService assistant,ObjectProvider<BuildProperties> build){this.repositories=repositories;this.assistant=assistant;this.version=build.stream().findFirst().map(BuildProperties::getVersion).orElse(UNKNOWN_VERSION);}
    /**
     * Request body of {@code POST /api/index}.
     *
     * @param path     local repository folder; a leading {@code ~} is expanded to the user's home
     * @param semantic whether to also compute embeddings through the local Ollama embedding model; omitted means {@code false}
     */
    public record IndexRequest(String path,Boolean semantic){
        /**
         * Returns whether embeddings were requested.
         *
         * @return {@code true} only when the JSON field was explicitly {@code true}; omitted means {@code false}
         */
        public boolean semanticEnabled(){return Boolean.TRUE.equals(semantic);}
    }
    /**
     * Request body of {@code POST /api/ask}.
     *
     * @param question the question, 1 to 1500 characters
     * @param agent    {@code true} to let the model call the read-only tools; omitted means {@code false}
     */
    public record AskRequest(String question,Boolean agent){
        /**
         * Returns whether agent mode was requested.
         *
         * @return {@code true} only when the JSON field was explicitly {@code true}; omitted means {@code false}
         */
        public boolean agentEnabled(){return Boolean.TRUE.equals(agent);}
    }
    /**
     * Summary of the current index returned by the status, index and demo endpoints.
     *
     * @param indexed   whether an index exists
     * @param name      repository folder name
     * @param revision  abbreviated Git HEAD with {@code (working tree)}, or {@code "working tree"} for plain folders
     * @param files     number of files that produced at least one chunk
     * @param chunks    number of indexed chunks
     * @param vectors   number of chunks that have an embedding
     * @param skipped   number of files skipped by the filters
     * @param truncated whether the file or chunk limit stopped the scan early
     * @param note      human-readable index or embedding status
     */
    public record Status(boolean indexed,String name,String revision,int files,int chunks,int vectors,int skipped,boolean truncated,String note){}
    /**
     * Converts a snapshot into its API summary.
     *
     * @param s the snapshot to describe
     * @return an {@code indexed=true} status
     */
    static Status status(CodeIndex.Snapshot s) {
        return new Status(true,s.name(),s.revision(),s.fileCount(),s.chunks().size(),s.vectors().size(),s.skippedFiles(),s.truncated(),s.note());
    }
    /**
     * {@code GET /api/status}: describes the current index.
     *
     * @return the status; {@code indexed=false} with zero counts when nothing is indexed (not an error)
     */
    @GetMapping("/status")
    public Status status(){ return repositories.current().map(RepoController::status).orElse(new Status(false,"","",0,0,0,0,false,"No repository indexed")); }
    /**
     * {@code POST /api/index}: scans a local folder and replaces the current index.
     *
     * <p>Side effects: reads files from disk and, when {@code semantic} is set, calls the local embedding model.
     * Embedding failures do not fail the request; the status note reports the keyword-only fallback.
     *
     * @param r the folder and whether to compute embeddings
     * @return the status of the new index
     * @throws java.io.IOException {@link IllegalArgumentException} for a blank path or no supported files (HTTP 400),
     *                   {@link java.io.IOException} when the folder cannot be read (HTTP 400)
     */
    @PostMapping("/index")
    public Status index(@RequestBody IndexRequest r) throws java.io.IOException { return status(repositories.index(r.path(),r.semanticEnabled())); }
    /**
     * {@code POST /api/demo}: indexes the bundled {@code demo-repository} folder, resolved against the
     * process working directory, so the application must be started from the project root.
     *
     * @param semantic query parameter, default {@code false}; whether to compute embeddings
     * @return the status of the new index
     * @throws java.io.IOException as for {@link #index(IndexRequest)}; a missing demo folder yields HTTP 400
     */
    @PostMapping("/demo")
    public Status demo(@RequestParam(defaultValue="false") boolean semantic) throws java.io.IOException { return status(repositories.index(Path.of("demo-repository").toAbsolutePath().toString(),semantic)); }
    /**
     * Application version reply.
     *
     * @param version the Maven project version, or {@code "dev"} when not built by Maven
     */
    public record Version(String version){}
    /**
     * {@code GET /api/version}: the application version from Maven build metadata, shown in the UI footer.
     *
     * @return the version; never an error
     */
    @GetMapping("/version")
    public Version version(){return new Version(version);}
    /**
     * {@code GET /api/ai}: reports the chat provider, model and whether an API key is configured so the UI
     * can show the external-provider notice. The key itself is never returned.
     *
     * @return provider information
     */
    @GetMapping("/ai")
    public AssistantService.AiInfo ai(){return assistant.info();}
    /**
     * {@code GET /api/files}: lists the distinct indexed file paths in sorted order.
     *
     * @return repository-relative paths
     * @throws IllegalArgumentException if nothing is indexed (HTTP 400)
     */
    @GetMapping("/files")
    public List<String> files(){return CodeIndex.files(repositories.snapshot());}
    /**
     * {@code GET /api/file}: returns the indexed chunks of one file. Only exact indexed paths match, so
     * unindexed or traversal paths return an empty list rather than touching the filesystem.
     *
     * @param path exact repository-relative path
     * @return at most 12 chunks
     * @throws IllegalArgumentException if nothing is indexed (HTTP 400)
     */
    @GetMapping("/file")
    public List<CodeIndex.Chunk> file(@RequestParam String path){return CodeIndex.read(repositories.snapshot(),path);}
    /**
     * {@code GET /api/commits}: recent Git commit summaries of the indexed repository.
     *
     * @return up to 8 commits; empty for plain folders
     * @throws IllegalArgumentException if nothing is indexed (HTTP 400)
     */
    @GetMapping("/commits")
    public List<RepositoryService.Commit> commits(){return repositories.recentCommits(repositories.snapshot());}
    /**
     * {@code GET /api/search}: hybrid keyword and (when embeddings exist) cosine search, without any chat model.
     *
     * @param q the query, 1 to 1500 characters
     * @return up to 10 non-overlapping hits ordered by score; generic overview questions such as "Explain this repository" use {@link RepositoryOverview} instead of keyword ranking
     * @throws IllegalArgumentException if the query is invalid or nothing is indexed (HTTP 400)
     */
    @GetMapping("/search")
    public List<CodeIndex.Hit> search(@RequestParam String q){ validate(q);var s=repositories.snapshot();return RepositoryOverview.isOverviewQuestion(q)?repositories.overview(s,q,SEARCH_RESULTS):repositories.search(s,q,SEARCH_RESULTS);}
    /**
     * {@code POST /api/ask}: answers a question with Claude using retrieved evidence, optionally with tools.
     * Model failures and a missing API key are not errors; they produce a {@code "search"} reply. When the key
     * is configured, snippets are sent to Anthropic.
     *
     * @param r the question and agent flag
     * @return the reply with its sources and warning
     * @throws IllegalArgumentException if the question is invalid or nothing is indexed (HTTP 400)
     */
    @PostMapping("/ask")
    public AssistantService.Reply ask(@RequestBody AskRequest r){ validate(r.question());return assistant.answer(r.question(),r.agentEnabled());}
    /**
     * Rejects null, blank or over-long queries.
     *
     * @param q the query or question to check
     * @throws IllegalArgumentException if {@code q} is null, blank or longer than {@value #MAX_QUESTION_CHARS} characters
     */
    private static void validate(String q){if(q==null||q.isBlank()||q.length()>MAX_QUESTION_CHARS)throw new IllegalArgumentException("Enter a question between 1 and "+MAX_QUESTION_CHARS+" characters.");}

}
