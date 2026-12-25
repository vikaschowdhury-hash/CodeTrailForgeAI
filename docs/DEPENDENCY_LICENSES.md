# Third-party dependency licenses

Source: the `<licenses>` entries in the POM files of the 135 runtime artifacts resolved by `mvn dependency:list` (Maven Central, as cached in the local repository), checked on 2026-12-25. Parent POMs were consulted where a leaf POM declares nothing. The license *text files* inside the JARs were not audited. This is an engineering summary, not legal advice.

| License (as declared) | Artifacts |
|---|---|
| Apache-2.0 (the large majority) | Spring Boot / Framework / AI, Anthropic Java SDK (`com.anthropic:anthropic-java-core`), Jackson (via parent/BOM), Netty (via parent), Tomcat, Micrometer, Reactor, Kotlin stdlib, Okio, victools jsonschema, Swagger annotations (via parent), log4j-to-slf4j, SnakeYAML, JavaEWAH |
| BSD-3-Clause | Eclipse JGit 7.3.0 (parent POM; JGit is also commonly distributed under EDL-1.0), ANTLR 4 runtime (via `antlr4-master`) |
| BSD ("The BSD License") | ST4 4.3.4; ANTLR 3.5.3 runtime (`antlr-master`: "BSD licence") |
| MIT | SLF4J (`slf4j-parent`), `com.knuddels:jtokkit`, `com.standardwebhooks:standardwebhooks` |
| MIT-0 | `org.reactivestreams:reactive-streams` 1.0.4 |
| CC0 / BSD-2-Clause (dual) | HdrHistogram 2.2.2 (runtime) |
| EPL-2.0 OR LGPL-2.1-only (dual, choose one) | Logback 1.6.8 (`logback-parent`) |
| EPL-2.0 OR GPL-2.0 with Classpath Exception | `jakarta.annotation-api` 3.0.0 |

## Obligations when redistributing a built JAR
- This repository distributes **source only** and does not bundle third-party code; `LICENSE` and `NOTICE` cover original work.
- `target/codetrailforgeai.jar` is a fat JAR containing all of the above. If you redistribute it, keep the license texts and any NOTICE files shipped inside the dependency JARs (Apache-2.0 §4, BSD/MIT notice retention), and make the dependency's EPL/LGPL source or license available as those licenses require (Logback and Jakarta Annotations are used unmodified; electing the EPL-2.0 option is the simpler route).
- Anthropic's and Ollama's service terms and the `nomic-embed-text` model license apply separately to their use; they are not bundled.

## Unresolved questions
- Netty native classifier artifacts, `commons-codec`, `commons-logging` and Jackson leaf POMs declare no license themselves; Apache-2.0 is inherited from parent POMs or project pages and was not verified from the JAR contents.
- Embedded license/NOTICE files inside the JARs have not been inventoried; a release process should generate them (for example with a license-report plugin, not added here).
- Confirm the license of the `nomic-embed-text` model before recommending it for redistribution scenarios.
