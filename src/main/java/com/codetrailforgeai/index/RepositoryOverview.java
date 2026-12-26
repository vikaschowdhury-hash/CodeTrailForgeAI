package com.codetrailforgeai.index;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Bounded retrieval strategy for generic questions such as "Explain this repository", "Describe the
 * architecture" or "What technology stack does this project use?", which share no keywords with the code.
 *
 * <p><b>Algorithm.</b> {@link #isOverviewQuestion(String)} recognises the intent with a few phrase patterns.
 * {@link #retrieve} then returns, in priority order: (1) chunks that match explicitly named classes or files in
 * the question, using the normal keyword ranking of {@link CodeIndex#search}; (2) the first chunk of README
 * files; (3) the first chunk of build and configuration manifests (Maven, Gradle, npm, Go, Cargo, Docker, ...);
 * (4) the first chunk of representative source files, taken round-robin across directories so that the package
 * structure is covered, entry-point-looking names first; (5) the first chunk of other documentation. Every
 * returned hit is a real indexed chunk; nothing is synthesised.
 *
 * <p><b>Limitations.</b> This is name- and layout-based selection, not language parsing, and it knows nothing
 * about the semantics of any language. The caller's evidence character budget still applies on top of the
 * hit limit. If a question names classes or files that are not indexed, no results are returned, rather than
 * unrelated README text. Stateless and thread safe; it only reads the immutable snapshot.
 */
public final class RepositoryOverview {
    /** Maximum hit count accepted by {@link #retrieve}. */
    private static final int MAX_LIMIT = 20;
    /** Score of the first hit; each following hit scores {@link #SCORE_STEP} less so that ranking order is kept. */
    private static final double TOP_SCORE = 1.0;
    /** Score decrease per rank position. */
    private static final double SCORE_STEP = 0.01;
    /** Share of the hit limit that explicitly named classes or files may use before overview files are added. */
    private static final int TARGETED_SHARE_DIVISOR = 2;
    /** Words that describe an overview intent but do not name a class, file or concept of the repository. */
    private static final Set<String> GENERIC_WORDS = Set.of(
            "describe", "summarize", "summarise", "summary", "overview", "architecture", "architectural", "technology",
            "technologies", "tech", "stack", "project", "projects", "application", "app", "system", "codebase", "code",
            "base", "structure", "structured", "layout", "design", "about", "tell", "walk", "through", "main",
            "components", "component", "high", "level", "purpose", "use", "uses", "used", "using", "work", "works",
            "built", "build", "framework", "frameworks", "language", "languages", "libraries", "library", "its",
            "that", "with", "from", "have", "has", "can", "was", "were", "package", "packages", "each", "all", "up");
    /** Phrase patterns for the overview intent, matched against the lower-cased question. */
    private static final List<Pattern> INTENT = List.of(
            Pattern.compile("\\b(explain|describe|summari[sz]e|overview|walk\\s+me\\s+through|tell\\s+me\\s+about|what\\s+is|what\\s+does)\\b.{0,40}\\b(this|the)\\s+(repo|repository|project|codebase|code\\s*base|application|app|system|code)\\b"),
            Pattern.compile("\\b(architecture|project\\s+structure|code\\s*base\\s+structure|package\\s+structure|high[- ]level\\s+(design|overview))\\b"),
            Pattern.compile("\\b(tech(nology)?\\s+stack|technologies|which\\s+(frameworks?|languages?|libraries)|what\\s+(frameworks?|languages?|libraries))\\b"));
    /** Lower-case file names treated as build, dependency or deployment manifests. */
    private static final Set<String> MANIFESTS = Set.of("pom.xml", "build.gradle", "build.gradle.kts", "settings.gradle",
            "settings.gradle.kts", "build.sbt", "package.json", "requirements.txt", "pyproject.toml", "setup.py", "go.mod",
            "cargo.toml", "gemfile", "composer.json", "cmakelists.txt", "makefile", "dockerfile", "docker-compose.yml",
            "docker-compose.yaml", "compose.yml", "compose.yaml", "pubspec.yaml", "package.swift", "mix.exs",
            "application.yml", "application.yaml", "application.properties");
    /** Lower-case file-name fragments that suggest an application entry point. */
    private static final List<String> ENTRY_POINT_HINTS = List.of("main", "application", "app", "program", "server", "index", "cli");
    /** Extensions of documentation files, ranked after source files. */
    private static final Set<String> DOC_EXTENSIONS = Set.of("md", "markdown", "rst", "txt", "adoc");

    /** Utility class. */
    private RepositoryOverview() {
    }

    /**
     * Tells whether a question asks for a general overview of the repository.
     *
     * @param question the user's question; may be {@code null}
     * @return {@code true} if it matches an overview phrase; {@code false} for targeted or unrelated questions
     */
    public static boolean isOverviewQuestion(String question) {
        if (question == null || question.isBlank()) {
            return false;
        }
        String lower = question.toLowerCase(Locale.ROOT);
        return INTENT.stream().anyMatch(p -> p.matcher(lower).find());
    }

    /**
     * Selects a bounded, deterministic set of chunks that describe the repository.
     *
     * <p>Explicitly named classes or files (question terms that are not generic overview words) are searched
     * first and use at most half of {@code limit}; if the question names something and nothing matches, the
     * result is empty instead of unrelated overview text. Otherwise overview files follow in the order described
     * in the class documentation, one chunk per file, until {@code limit} is reached.
     *
     * @param s     snapshot to read; not modified
     * @param query the user's question
     * @param limit maximum number of hits, clamped to 1..20
     * @return hits with strictly decreasing scores; possibly empty
     */
    public static List<CodeIndex.Hit> retrieve(CodeIndex.Snapshot s, String query, int limit) {
        int max = Math.max(1, Math.min(limit, MAX_LIMIT));
        Set<String> named = CodeIndex.terms(query == null ? "" : query).stream()
                .filter(t -> !GENERIC_WORDS.contains(t)).collect(Collectors.toCollection(LinkedHashSet::new));
        List<CodeIndex.Chunk> chosen = new ArrayList<>();
        Set<String> usedPaths = new LinkedHashSet<>();
        if (!named.isEmpty()) {
            int targetedMax = Math.max(1, max / TARGETED_SHARE_DIVISOR);
            for (CodeIndex.Hit h : CodeIndex.search(s, String.join(" ", named), null, targetedMax)) {
                chosen.add(new CodeIndex.Chunk(h.path(), h.startLine(), h.endLine(), h.content()));
                usedPaths.add(h.path());
            }
            if (chosen.isEmpty()) {
                return List.of();
            }
        }
        for (CodeIndex.Chunk c : overviewChunks(s)) {
            if (chosen.size() >= max) {
                break;
            }
            if (usedPaths.add(c.path())) {
                chosen.add(c);
            }
        }
        List<CodeIndex.Hit> hits = new ArrayList<>();
        for (int i = 0; i < chosen.size(); i++) {
            hits.add(CodeIndex.Hit.from(chosen.get(i), TOP_SCORE - i * SCORE_STEP));
        }
        return List.copyOf(hits);
    }

    /**
     * Orders the first chunk of every indexed file by overview usefulness: READMEs, manifests, source files
     * spread across directories, then other documentation.
     *
     * @param s snapshot to read
     * @return first chunks in priority order
     */
    private static List<CodeIndex.Chunk> overviewChunks(CodeIndex.Snapshot s) {
        Map<String, CodeIndex.Chunk> firstChunks = new LinkedHashMap<>();
        for (CodeIndex.Chunk c : s.chunks()) {
            firstChunks.merge(c.path(), c, (a, b) -> b.startLine() < a.startLine() ? b : a);
        }
        List<CodeIndex.Chunk> readmes = new ArrayList<>();
        List<CodeIndex.Chunk> manifests = new ArrayList<>();
        List<CodeIndex.Chunk> sources = new ArrayList<>();
        List<CodeIndex.Chunk> docs = new ArrayList<>();
        for (CodeIndex.Chunk c : firstChunks.values()) {
            String name = fileName(c.path());
            if (name.startsWith("readme")) {
                readmes.add(c);
            } else if (MANIFESTS.contains(name) || name.endsWith(".csproj")) {
                manifests.add(c);
            } else if (DOC_EXTENSIONS.contains(extension(name))) {
                docs.add(c);
            } else {
                sources.add(c);
            }
        }
        Comparator<CodeIndex.Chunk> byDepthThenPath = Comparator.comparingInt((CodeIndex.Chunk c) -> depth(c.path()))
                .thenComparing(CodeIndex.Chunk::path);
        readmes.sort(byDepthThenPath);
        manifests.sort(byDepthThenPath);
        docs.sort(byDepthThenPath);
        List<CodeIndex.Chunk> ordered = new ArrayList<>(readmes);
        ordered.addAll(manifests);
        ordered.addAll(spreadAcrossDirectories(sources));
        ordered.addAll(docs);
        return ordered;
    }

    /**
     * Orders source files so that every directory is represented before any directory repeats, with
     * entry-point-looking names and shallow paths first within each round.
     *
     * @param sources first chunks of source files
     * @return the same chunks, round-robin by directory
     */
    private static List<CodeIndex.Chunk> spreadAcrossDirectories(List<CodeIndex.Chunk> sources) {
        Comparator<CodeIndex.Chunk> order = Comparator.comparing((CodeIndex.Chunk c) -> !looksLikeEntryPoint(c.path()))
                .thenComparingInt(c -> depth(c.path())).thenComparing(CodeIndex.Chunk::path);
        Map<String, List<CodeIndex.Chunk>> byDirectory = new LinkedHashMap<>();
        sources.stream().sorted(order).forEach(c -> byDirectory.computeIfAbsent(directory(c.path()), d -> new ArrayList<>()).add(c));
        List<CodeIndex.Chunk> result = new ArrayList<>();
        for (int round = 0; result.size() < sources.size(); round++) {
            final int r = round;
            byDirectory.values().stream().filter(l -> l.size() > r).map(l -> l.get(r)).forEach(result::add);
        }
        return result;
    }

    /**
     * Guesses whether a path is an application entry point from its file name only.
     *
     * @param path repository-relative path
     * @return {@code true} if the file name contains a hint such as {@code main} or {@code application}
     */
    private static boolean looksLikeEntryPoint(String path) {
        String name = fileName(path);
        int dot = name.indexOf('.');
        String stem = dot > 0 ? name.substring(0, dot) : name;
        return ENTRY_POINT_HINTS.stream().anyMatch(stem::contains);
    }

    /**
     * Returns the lower-case file name of a path.
     *
     * @param path repository-relative path using {@code /}
     * @return the part after the last slash, lower-cased
     */
    private static String fileName(String path) {
        return path.substring(path.lastIndexOf('/') + 1).toLowerCase(Locale.ROOT);
    }

    /**
     * Returns the extension of a lower-case file name.
     *
     * @param name file name
     * @return the text after the last dot, or an empty string
     */
    private static String extension(String name) {
        int dot = name.lastIndexOf('.');
        return dot >= 0 ? name.substring(dot + 1) : "";
    }

    /**
     * Returns the directory part of a path.
     *
     * @param path repository-relative path using {@code /}
     * @return the text before the last slash, or an empty string for root-level files
     */
    private static String directory(String path) {
        int slash = path.lastIndexOf('/');
        return slash < 0 ? "" : path.substring(0, slash);
    }

    /**
     * Counts directory levels in a path.
     *
     * @param path repository-relative path using {@code /}
     * @return the number of slashes
     */
    private static int depth(String path) {
        return (int) path.chars().filter(ch -> ch == '/').count();
    }
}
