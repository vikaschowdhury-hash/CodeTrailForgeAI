package com.codetrailforgeai.index;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import com.codetrailforgeai.security.SensitiveContent;

/**
 * Stateless repository scanning, chunking and hybrid (keyword plus cosine) retrieval. Never executes or builds
 * repository code.
 *
 * <p><b>Thread safety:</b> all methods are static and {@link Snapshot} is immutable, so everything here is safe
 * for concurrent use.
 *
 * <p><b>Limitations:</b> chunks are fixed line windows, not syntax-aware; secret detection is heuristic;
 * indexing stops at {@value #MAX_FILES} files or {@value #MAX_CHUNKS} chunks.
 */
public final class CodeIndex {
    /** Scan limits: maximum files indexed, maximum chunks, and maximum size in bytes of a single file. */
    static final int MAX_FILES = 1200, MAX_CHUNKS = 2200, MAX_FILE_BYTES = 180_000;
    /** Maximum directory depth walked below the root. */
    private static final int MAX_WALK_DEPTH = 30;
    /** Keyword weight of a query term found in the file path. */
    private static final double PATH_TERM_SCORE = 3;
    /** Keyword weight of a query term found in the content or path text. */
    private static final double CONTENT_TERM_SCORE = 1.5;
    /** Best possible score of one term, used to normalise the keyword score to 1. */
    private static final double MAX_TERM_SCORE = PATH_TERM_SCORE + CONTENT_TERM_SCORE;
    /** Share of the keyword score in the combined score when a query vector is present. */
    private static final double LEXICAL_WEIGHT = 0.7;
    /** Share of the cosine score in the combined score when a query vector is present. */
    private static final double SEMANTIC_WEIGHT = 0.3;
    /** Minimum cosine similarity that makes a chunk without keyword match a candidate. */
    private static final double MIN_SEMANTIC_CANDIDATE = 0.35;
    /** Maximum distinct terms kept from a query. */
    private static final int MAX_QUERY_TERMS = 40;
    /** Minimum characters of a query term. */
    private static final int MIN_TERM_LENGTH = 2;
    /** Upper bound of the hit limit accepted by {@link #search}. */
    private static final int MAX_RESULT_LIMIT = 20;
    /** Maximum chunks returned by {@link #read}. */
    private static final int MAX_READ_CHUNKS = 12;
    /** Regex for a lower-case or digit followed by an upper-case letter (camelCase boundary). */
    private static final String CAMEL_BOUNDARY = "([a-z0-9])([A-Z])";
    /** Chunk window of {@value #CHUNK_LINES} lines, consecutive windows overlapping by {@value #OVERLAP} lines, and a character cap per chunk. */
    static final int CHUNK_LINES = 48, OVERLAP = 8, MAX_CHARS = 3000;
    /**
     * Allowlist of file extensions that are indexed (lower-case, without the dot). Grouped by purpose: Java and
     * JVM languages, scripting and web languages, systems languages, .NET, other languages, SQL and shell, build
     * and project files, infrastructure and configuration, documentation and web assets. Being listed means the
     * file is treated as UTF-8 text and chunked by lines; it does not mean the language is parsed.
     */
    private static final Set<String> EXTENSIONS = Set.of(
            "java", "kt", "kts", "groovy", "gradle", "scala", "sc", "sbt",
            "py", "pyi", "js", "mjs", "cjs", "jsx", "ts", "mts", "cts", "tsx", "php", "rb", "rake", "gemspec", "dart",
            "c", "h", "cpp", "cc", "cxx", "hpp", "hh", "hxx", "go", "mod", "rs", "swift",
            "cs", "csx", "csproj", "fsproj", "vbproj", "sln", "props", "targets",
            "sql", "sh", "bash", "zsh", "ps1", "psm1", "psd1", "bat", "cmd",
            "xml", "properties", "mk", "cmake", "toml", "cfg", "ini",
            "tf", "hcl", "yaml", "yml", "json", "proto", "graphql", "gql",
            "md", "markdown", "rst", "adoc", "txt", "html", "css", "scss", "sass", "less", "vue", "svelte");
    /** Extensionless or special file names that are indexed, compared in lower case. */
    private static final Set<String> FILE_NAMES = Set.of("dockerfile", "containerfile", "makefile", "gnumakefile",
            "jenkinsfile", "vagrantfile", "gemfile", "rakefile", "podfile", "procfile", "brewfile", "justfile",
            "gradlew", "mvnw", "readme", "license", "notice");
    /** Marker of minified or generated bundles such as {@code app.min.js}, which are never indexed. */
    private static final String MINIFIED_MARKER = ".min.";
    /** Directory names that are never entered, in addition to every directory whose name starts with a dot. */
    private static final Set<String> SKIP_DIRS = Set.of(".git",".gradle",".idea",".vscode","target","build","dist","node_modules","vendor","out","coverage",".venv");
    /** Common query words ignored by keyword scoring. */
    private static final Set<String> STOP = Set.of("the","a","an","is","are","in","of","to","and","for","how","what","which","where","does","do","this","it","me","please","explain","show","find","code","repository","repo");
    /** Matches alphanumeric and underscore runs when tokenizing queries. */
    private static final Pattern WORDS = Pattern.compile("[a-zA-Z0-9_]+");

    /**
     * A contiguous, line-based slice of one source file.
     *
     * @param path      repository-relative path using {@code /} separators
     * @param startLine 1-based first line of the chunk
     * @param endLine   1-based last line of the chunk (inclusive)
     * @param content   chunk text; lines longer than {@value #MAX_CHARS} characters are truncated
     */
    public record Chunk(String path, int startLine, int endLine, String content) {
        /**
         * Builds a citation label.
         *
         * @return {@code path:startLine-endLine}
         */
        public String label() { return path + ":" + startLine + "-" + endLine; }
    }
    /**
     * A ranked search result.
     *
     * @param path      repository-relative path
     * @param startLine 1-based first line of the matching chunk
     * @param endLine   1-based last line of the matching chunk
     * @param content   chunk text
     * @param score     combined relevance score; higher is better, comparable only within one search
     */
    public record Hit(String path, int startLine, int endLine, String content, double score) {
        /**
         * Wraps a chunk with a score.
         *
         * @param c     the matched chunk
         * @param score its relevance score
         * @return the corresponding hit
         */
        static Hit from(Chunk c, double score) { return new Hit(c.path,c.startLine,c.endLine,c.content, score); }
    }
    /**
     * Immutable result of scanning a repository.
     *
     * <p>The compact constructor takes defensive immutable copies of {@code chunks} and {@code vectors}. The
     * vector arrays themselves are not copied and must not be modified by callers.
     *
     * @param root         real path of the scanned folder
     * @param name         folder name
     * @param revision     human-readable revision label supplied by the caller
     * @param chunks       all chunks; the list position is the chunk's id
     * @param vectors      embedding per chunk id; may cover only a prefix of the chunks, or be empty
     * @param fileCount    number of files that produced at least one chunk
     * @param skippedFiles number of files skipped by the filters or on read errors
     * @param truncated    whether the file or chunk limit ended the scan early
     * @param note         human-readable status, such as the embedding outcome
     */
    public record Snapshot(Path root, String name, String revision, List<Chunk> chunks,
                           Map<Integer,float[]> vectors, int fileCount, int skippedFiles,
                           boolean truncated, String note) {
        /** Canonical constructor; replaces {@code chunks} and {@code vectors} with immutable copies and fails with {@link NullPointerException} if either is {@code null}. */
        public Snapshot {
            chunks = List.copyOf(chunks);
            vectors = Map.copyOf(vectors);
        }
        /**
         * Returns a copy of this snapshot with different embeddings and note.
         *
         * @param v    chunk id to embedding
         * @param note replacement status note
         * @return a new snapshot; this instance is unchanged
         */
        public Snapshot withVectors(Map<Integer,float[]> v, String note) {
            return new Snapshot(root,name,revision,chunks,v,fileCount,skippedFiles,truncated,note);
        }
    }

    /**
     * Walks a folder and splits supported source files into overlapping line-based chunks.
     *
     * <p>Algorithm: the tree is walked to depth {@value #MAX_WALK_DEPTH} without following symlinks. Dot-directories and the
     * directories in {@code SKIP_DIRS} are skipped. A file is indexed only if it is a regular file of at most
     * {@value #MAX_FILE_BYTES} bytes, has an allowlisted extension or file name (case-insensitive, see {@link #allowed}),
     * is not named like a credential file, is valid UTF-8 text without NUL bytes, and does not match the
     * secret heuristic. Each file is cut into windows of up to {@value #CHUNK_LINES} lines and
     * {@value #MAX_CHARS} characters; the next window starts {@value #OVERLAP} lines before the previous end,
     * always advancing by at least one line. Over-long lines are truncated. Blank chunks are dropped.
     * Scanning stops, and the snapshot is flagged truncated, once {@value #MAX_FILES} files or
     * {@value #MAX_CHUNKS} chunks have been reached.
     *
     * <p>Unreadable or rejected files are counted as skipped rather than reported. The snapshot has no vectors.
     *
     * @param input    repository folder
     * @param revision revision label stored in the snapshot
     * @return a snapshot with keyword-only search ready
     * @throws IOException              if the folder cannot be resolved
     * @throws IllegalArgumentException if {@code input} is not a directory or is the filesystem root
     */
    public static Snapshot scan(Path input, String revision) throws IOException {
        Path root = input.toRealPath();
        if (!Files.isDirectory(root) || root.getParent() == null) throw new IllegalArgumentException("Choose a repository folder, not the filesystem root.");
        ScanVisitor visitor = new ScanVisitor(root);
        Files.walkFileTree(root, EnumSet.noneOf(FileVisitOption.class), MAX_WALK_DEPTH, visitor);
        return new Snapshot(root,root.getFileName().toString(),revision,visitor.chunks,Map.of(),visitor.files,visitor.skipped,visitor.truncated,"Keyword index ready");
    }

    /**
     * File-tree visitor that filters files and collects their chunks during {@link #scan(Path, String)}.
     *
     * <p><b>Thread safety:</b> not thread-safe; one instance is used by one scan on one thread.
     */
    private static final class ScanVisitor extends SimpleFileVisitor<Path> {
        /** Real path of the scanned folder. */
        private final Path root;
        /** Chunks collected so far, in walk order. */
        private final List<Chunk> chunks = new ArrayList<>();
        /** Number of files that produced at least one chunk. */
        private int files;
        /** Number of files rejected by a filter or unreadable. */
        private int skipped;
        /** Whether a scan limit ended the walk early. */
        private boolean truncated;

        /**
         * Creates a visitor for one scan.
         *
         * @param root real path of the scanned folder
         */
        private ScanVisitor(Path root) { this.root = root; }

        /**
         * Prunes dot-directories and {@code SKIP_DIRS} entries (other than the root).
         *
         * @param dir   directory about to be visited
         * @param attrs its attributes
         * @return {@code SKIP_SUBTREE} for excluded directories, otherwise {@code CONTINUE}
         */
        @Override public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
            String name = String.valueOf(dir.getFileName());
            if (!dir.equals(root) && (name.startsWith(".") || SKIP_DIRS.contains(name))) return FileVisitResult.SKIP_SUBTREE;
            return FileVisitResult.CONTINUE;
        }

        /**
         * Filters one file and appends its chunks to the shared list. Read errors are counted, not thrown.
         *
         * @param file  the file being visited
         * @param attrs its attributes
         * @return {@code TERMINATE} when a limit is hit, otherwise {@code CONTINUE}
         */
        @Override public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
            if (chunks.size() >= MAX_CHUNKS || files >= MAX_FILES) { truncated = true; return FileVisitResult.TERMINATE; }
            if (!attrs.isRegularFile() || attrs.size() > MAX_FILE_BYTES || !allowed(file.getFileName().toString())) { skipped++; return FileVisitResult.CONTINUE; }
            try {
                String source = Files.readString(file, StandardCharsets.UTF_8);
                if (source.indexOf('\0') >= 0 || SensitiveContent.containsSecret(source)) { skipped++; return FileVisitResult.CONTINUE; }
                int initial = chunks.size();
                chunkFile(root.relativize(file).toString().replace('\\','/'), source.split("\\R",-1));
                if (chunks.size() >= MAX_CHUNKS) truncated = true;
                if (chunks.size() > initial) files++;
            } catch (IOException ex) { skipped++; }
            return FileVisitResult.CONTINUE;
        }

        /**
         * Counts a file that could not be visited as skipped and keeps walking.
         *
         * @param file the failing path
         * @param exc  the failure, ignored
         * @return always {@code CONTINUE}
         */
        @Override public FileVisitResult visitFileFailed(Path file, IOException exc) {
            skipped++; return FileVisitResult.CONTINUE;
        }

        /**
         * Cuts one file into overlapping windows and appends the non-blank ones to {@link #chunks}.
         * Stops when {@value CodeIndex#MAX_CHUNKS} chunks exist overall. Each window advances by at least one line.
         *
         * @param path  repository-relative path stored in the chunks
         * @param lines the file's lines
         */
        private void chunkFile(String path, String[] lines) {
            for (int start = 0; start < lines.length && chunks.size() < MAX_CHUNKS;) {
                StringBuilder out = new StringBuilder();
                int end = fillWindow(lines, start, out);
                if (!out.toString().isBlank()) chunks.add(new Chunk(path, start + 1, end, out.toString()));
                if (end >= lines.length) break;
                start = Math.max(start + 1, end - OVERLAP);
            }
        }

        /**
         * Appends lines to a window until it holds {@value CodeIndex#CHUNK_LINES} lines or would exceed
         * {@value CodeIndex#MAX_CHARS} characters. Over-long lines are truncated with a marker.
         *
         * @param lines all lines of the file
         * @param start index of the window's first line
         * @param out   receives the window text, one newline per line
         * @return index one past the last line placed in the window
         */
        private static int fillWindow(String[] lines, int start, StringBuilder out) {
            int end = start;
            while (end < lines.length && end - start < CHUNK_LINES) {
                String line = lines[end];
                if (line.length() > MAX_CHARS) line = line.substring(0, MAX_CHARS) + " [line truncated]";
                if (out.length() > 0 && out.length() + line.length() + 1 > MAX_CHARS) break;
                out.append(line).append('\n'); end++;
            }
            return end;
        }
    }

    /**
     * Decides whether a file name is eligible for indexing.
     *
     * @param name file name without directory
     * @return {@code false} for dot-files and sensitive names (see {@link SensitiveContent#isSensitiveFileName}); {@code false} for names containing {@code .min.}; {@code true} for an allowlisted file name
     *         such as {@code Dockerfile}, {@code Dockerfile.dev} or {@code Makefile}, or an allowlisted extension; matching
     *         is case-insensitive using {@link Locale#ROOT}, so it does not depend on the platform locale or file system
     */
    static boolean allowed(String name) {
        if (name.startsWith(".") || SensitiveContent.isSensitiveFileName(name)) return false;
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.contains(MINIFIED_MARKER)) return false;
        if (FILE_NAMES.contains(lower) || lower.startsWith("dockerfile.") || lower.endsWith(".dockerfile")) return true;
        int dot = lower.lastIndexOf('.');
        return dot >= 0 && EXTENSIONS.contains(lower.substring(dot + 1));
    }

    /**
     * Extracts search terms from free text.
     *
     * <p>camelCase boundaries and underscores are split into separate words, text is lower-cased, and tokens are
     * kept if they have at least 2 characters and are not stop words. At most {@value #MAX_QUERY_TERMS} distinct terms are kept, in
     * first-seen order.
     *
     * @param text query text
     * @return the terms; possibly empty
     */
    static Set<String> terms(String text) {
        String separated=text.replaceAll(CAMEL_BOUNDARY,"$1 $2").replace('_',' ');
        Set<String> result=new LinkedHashSet<>();
        var matcher=WORDS.matcher(separated.toLowerCase(Locale.ROOT));
        while(matcher.find()) {
            String term=matcher.group();
            if(term.length()>=MIN_TERM_LENGTH && !STOP.contains(term) && result.size()<MAX_QUERY_TERMS) result.add(term);
        }
        return result;
    }

    /**
     * Ranks chunks by a hybrid of keyword and embedding similarity.
     *
     * <p><b>Lexical score</b> per chunk: for each query term, +3 if the term occurs in the path and +1.5 if it
     * occurs in the camelCase-split content-plus-path text; the sum is divided by {@code 4.5 * termCount}, so it
     * is 1.0 when every term matches both. <b>Cosine score</b> is {@link #cosine(float[], float[])} between the
     * chunk and query vectors, or 0 when either is missing (chunks beyond the embedding cap have no vector).
     * <b>Combined score</b> is {@code 0.7*lexical + 0.3*max(cosine,0)} when a query vector is given, otherwise
     * the lexical score alone.
     *
     * <p>A chunk is a candidate if {@code lexical > 0} or {@code cosine > 0.35}. Candidates are sorted by score
     * descending, then path, then start line. Results are filtered greedily so that no returned hit overlaps
     * the line range of an earlier hit in the same file, and the list is capped at {@code limit} clamped to 1..20.
     *
     * @param s           snapshot to search
     * @param query       user query text
     * @param queryVector embedding of the query, or {@code null} for keyword-only search
     * @param limit       maximum number of hits
     * @return ranked hits; empty when the query has no terms and no vector is supplied
     */
    public static List<Hit> search(Snapshot s,String query,float[] queryVector,int limit) {
        Set<String> terms=terms(query);
        if (terms.isEmpty() && queryVector==null) return List.of();
        List<Hit> hits=new ArrayList<>();
        for(int i=0;i<s.chunks.size();i++) {
            Chunk c=s.chunks.get(i);
            double lexical=lexicalScore(c,terms);
            float[] v=s.vectors.get(i);
            double cosine=(queryVector!=null && v!=null)?cosine(v,queryVector):0;
            double score=queryVector==null?lexical:LEXICAL_WEIGHT*lexical+SEMANTIC_WEIGHT*Math.max(cosine,0);
            if(lexical>0 || cosine>MIN_SEMANTIC_CANDIDATE) hits.add(Hit.from(c,score));
        }
        hits.sort(Comparator.comparingDouble(Hit::score).reversed().thenComparing(Hit::path).thenComparingInt(Hit::startLine));
        return pickNonOverlapping(hits,Math.max(1,Math.min(limit,MAX_RESULT_LIMIT)));
    }

    /**
     * Normalised keyword score of one chunk: {@value #PATH_TERM_SCORE} per term found in the path plus
     * {@value #CONTENT_TERM_SCORE} per term found in the camelCase-split content-plus-path text, divided by
     * {@code MAX_TERM_SCORE * termCount}.
     *
     * @param c     chunk to score
     * @param terms query terms from {@link #terms(String)}
     * @return a value from 0 to 1; 0 when no term matches
     */
    private static double lexicalScore(Chunk c,Set<String> terms) {
        String path=c.path.toLowerCase(Locale.ROOT);
        String normalized=(c.content+" "+c.path).replaceAll(CAMEL_BOUNDARY,"$1 $2").toLowerCase(Locale.ROOT);
        double lexical=0;
        for(String t:terms) {
            if(path.contains(t)) lexical+=PATH_TERM_SCORE;
            if(normalized.contains(t)) lexical+=CONTENT_TERM_SCORE;
        }
        return lexical/(Math.max(1,terms.size())*MAX_TERM_SCORE);
    }

    /**
     * Prefers diverse evidence: walks the ranked hits and keeps one only if it does not overlap the line range
     * of an already chosen hit in the same file.
     *
     * @param ranked hits sorted best first
     * @param max    maximum number of hits to keep
     * @return the chosen hits as an immutable list
     */
    private static List<Hit> pickNonOverlapping(List<Hit> ranked,int max) {
        List<Hit> chosen=new ArrayList<>();
        for(Hit h:ranked) {
            boolean overlaps=chosen.stream().anyMatch(x->x.path.equals(h.path) && x.startLine<=h.endLine && h.startLine<=x.endLine);
            if(!overlaps) chosen.add(h);
            if(chosen.size()>=max) break;
        }
        return List.copyOf(chosen);
    }

    /**
     * Cosine similarity {@code (a·b) / (‖a‖·‖b‖)}, accumulated in {@code double} precision.
     *
     * @param a first vector
     * @param b second vector
     * @return a value in [-1, 1]; {@code 0} if the lengths differ, the vectors are empty, or either has zero magnitude
     */
    static double cosine(float[] a,float[] b) {
        if(a.length!=b.length || a.length==0) return 0;
        double dot=0,aa=0,bb=0;
        for(int i=0;i<a.length;i++){ dot+=(double)a[i]*b[i];aa+=(double)a[i]*a[i];bb+=(double)b[i]*b[i];}
        return aa==0||bb==0?0:dot/Math.sqrt(aa*bb);
    }

    /**
     * Lists the indexed files.
     *
     * @param s snapshot
     * @return distinct paths in sorted order
     */
    public static List<String> files(Snapshot s) { return s.chunks.stream().map(Chunk::path).distinct().sorted().collect(Collectors.toList()); }
    /**
     * Returns the chunks of one file, matching the path exactly. Only indexed content is returned, so this
     * cannot be used to read arbitrary files.
     *
     * @param s         snapshot
     * @param exactPath repository-relative path as stored in the index
     * @return at most the first {@value #MAX_READ_CHUNKS} chunks in index order; empty if the path is not indexed
     */
    public static List<Chunk> read(Snapshot s,String exactPath) {
        return s.chunks.stream().filter(c->c.path.equals(exactPath)).limit(MAX_READ_CHUNKS).toList();
    }
}
