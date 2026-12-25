package com.codetrailforgeai.index;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Verifies which files {@link CodeIndex} accepts: the extension and file-name allowlist for many languages, case
 * handling, and that the security filters (sensitive names, secrets, binary content, size limit, symlinks) still
 * win over the allowlist. The tests show that files are indexed and retrievable as text; they do not test any
 * language-specific understanding.
 */
class MultilingualIndexingTest {
    /** Synthetic multilingual repository used for retrieval regression checks. */
    private static final Path FIXTURE = Path.of("src/test/resources/multilingual-fixture");
    /** Number of files in the fixture, all of which must be indexed. */
    private static final int FIXTURE_FILES = 25;

    /** Scratch folder for files that are generated rather than checked in. */
    @TempDir
    Path temp;

    /**
     * Source, documentation, build and infrastructure names are accepted, including upper-case extensions.
     *
     * @param name a file name without directory
     */
    @ParameterizedTest
    @ValueSource(strings = {"Main.java", "app.py", "stubs.pyi", "index.js", "mod.mjs", "lib.cjs", "App.jsx", "main.ts", "App.tsx",
            "Program.cs", "Project.csproj", "main.c", "util.h", "main.cpp", "main.cc", "util.hpp", "main.go", "go.mod", "lib.rs",
            "Cargo.toml", "Main.kt", "build.gradle.kts", "App.scala", "build.sbt", "App.swift", "index.php", "worker.rb",
            "Gemfile", "main.dart", "schema.sql", "run.sh", "run.bash", "run.zsh", "Backup.ps1", "Mod.psm1", "pom.xml",
            "build.gradle", "settings.gradle", "gradle.properties", "main.tf", "vars.hcl", "values.yaml", "ci.yml", "data.json",
            "README.md", "guide.rst", "notes.txt", "CMakeLists.txt", "Makefile", "GNUmakefile", "Dockerfile", "Containerfile",
            "Jenkinsfile", "Dockerfile.dev", "api.Dockerfile", "style.css", "index.html",
            "MAIN.PY", "APP.JS", "Billing.CS", "BACKUP.PS1", "MAKEFILE", "DOCKERFILE", "POM.XML", "Schema.SQL"})
    void acceptsAllowlistedNames(String name) {
        assertTrue(CodeIndex.allowed(name), name);
    }

    /**
     * Sensitive, hidden, binary, minified and unknown names are rejected even when the extension looks harmless.
     *
     * @param name a file name without directory
     */
    @ParameterizedTest
    @ValueSource(strings = {".env", "prod.env", ".gitignore", "id_rsa", "server.pem", "SERVER.PEM", "private.key", "store.p12",
            "keystore.jks", "prod.tfvars", "terraform.tfstate", "kubeconfig", "credentials.json", "secrets.yaml", "passwords.txt",
            "app.min.js", "APP.MIN.JS", "logo.png", "photo.jpg", "archive.zip", "app.jar", "Main.class", "tool.exe", "lib.so",
            "notes", "binary.dat", "package-lock.lock"})
    void rejectsSensitiveBinaryAndUnknownNames(String name) {
        assertFalse(CodeIndex.allowed(name), name);
    }

    /**
     * Every file of the synthetic fixture is indexed, nested folders and extensionless files included.
     *
     * @throws Exception on I/O failure
     */
    @Test
    void fixtureIsFullyIndexed() throws Exception {
        var snapshot = CodeIndex.scan(FIXTURE, "fixture");
        List<String> files = CodeIndex.files(snapshot);
        assertEquals(FIXTURE_FILES, files.size(), files.toString());
        assertTrue(files.containsAll(List.of("Dockerfile", "Makefile", "pom.xml", "scripts/Backup.PS1")), files.toString());
    }

    /**
     * Keyword retrieval finds the matching file of each language first. Uses a unique marker word per file, so it
     * checks indexing and the unchanged keyword ranking, not language understanding.
     *
     * @param marker the unique word in the file
     * @param path   the expected top result
     * @throws Exception on I/O failure
     */
    @ParameterizedTest
    @CsvSource({"zorblaxjava,java/Greeter.java", "zorblaxpython,python/stock.py", "zorblaxjavascript,web/cart.js",
            "zorblaxtypescript,web/cart.ts", "zorblaxcsharp,dotnet/Billing.cs", "zorblaxclang,native/matrix.c",
            "zorblaxcplusplus,native/matrix.cpp", "zorblaxgolang,go/server.go", "zorblaxrustlang,rust/lib.rs",
            "zorblaxkotlin,kotlin/Report.kt", "zorblaxscala,scala/Pipeline.scala", "zorblaxswift,swift/Profile.swift",
            "zorblaxphp,php/Mailer.php", "zorblaxruby,ruby/worker.rb", "zorblaxdart,dart/widget.dart",
            "zorblaxsql,db/schema.sql", "zorblaxshell,scripts/deploy.sh", "zorblaxpowershell,scripts/Backup.PS1",
            "zorblaxmaven,pom.xml", "zorblaxgradle,build.gradle.kts", "zorblaxmakefile,Makefile", "zorblaxdocker,Dockerfile",
            "zorblaxterraform,infra/main.tf", "zorblaxyaml,k8s/app.yaml", "zorblaxmarkdown,docs/guide.md"})
    void retrievalFindsEachLanguage(String marker, String path) throws Exception {
        var snapshot = CodeIndex.scan(FIXTURE, "fixture");
        var hits = CodeIndex.search(snapshot, marker, null, 3);
        assertFalse(hits.isEmpty(), marker);
        assertEquals(path, hits.getFirst().path());
    }

    /**
     * The allowlist never bypasses the security filters: sensitive names, secret content, binary content, files
     * over the size limit and symbolic links stay out of the index while a normal file next to them is indexed.
     *
     * @throws Exception on I/O failure
     */
    @Test
    void securityFiltersStillApplyToAllowlistedExtensions() throws Exception {
        Files.writeString(temp.resolve("ok.py"), "print('fine')\n");
        Files.writeString(temp.resolve("prod.tfvars"), "region = \"eu\"\n");
        Files.writeString(temp.resolve("SERVER.PEM"), "not really a key\n");
        Files.writeString(temp.resolve("app.min.js"), "var a=1;\n");
        Files.writeString(temp.resolve("leak.sh"), "export api_key=\"abcdefgh12345678\"\n");
        Files.write(temp.resolve("data.sql"), new byte[] {'S', 'E', 'L', 0, 'C', 'T'});
        Files.writeString(temp.resolve("huge.go"), "// x\n".repeat(CodeIndex.MAX_FILE_BYTES / 5 + 10));
        Files.writeString(temp.resolve("target-file.txt"), "linked content\n");
        try {
            Files.createSymbolicLink(temp.resolve("link.py"), temp.resolve("target-file.txt"));
        } catch (UnsupportedOperationException | java.io.IOException | SecurityException e) {
            assumeTrue(false, "symbolic links are not available on this platform");
        }
        var snapshot = CodeIndex.scan(temp, "t");
        assertEquals(List.of("ok.py", "target-file.txt"), CodeIndex.files(snapshot));
    }
}
