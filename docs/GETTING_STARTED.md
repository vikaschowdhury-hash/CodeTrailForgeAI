# Getting started

Requirements: **JDK 25** (the build sets `java.version` 25). Maven is provided by the wrapper (`mvnw` / `mvnw.cmd`, Maven 3.9.11 downloaded on first use, needs Maven Central access). GitHub Copilot, a database and Docker are not needed.

## Platform status
| Platform | Status |
|---|---|
| macOS Apple Silicon (arm64), JDK 25.0.2 | **Tested** locally (build, 172 tests, JavaDoc, `run.sh`) |
| macOS Intel, Windows, Linux | **Untested** by the maintainer. A GitHub Actions matrix (ubuntu, windows, macos, JDK 25 Temurin) is configured; a green run is the only evidence |

Note: `./mvnw -B clean verify` (172 tests) and JavaDoc were run successfully on the macOS machine above using the wrapper.

## macOS Apple Silicon / Intel macOS
```bash
brew install openjdk@25
export JAVA_HOME="$(brew --prefix openjdk@25)/libexec/openjdk.jdk/Contents/Home"
export PATH="$JAVA_HOME/bin:$PATH"
java -version
./mvnw -q -DskipTests package
java -jar target/codetrailforgeai.jar
```
`bash run.sh` does the same and rebuilds when `src/` or `pom.xml` changed using the Maven Wrapper (no global Maven needed) and can be launched from any directory. Intel macOS uses identical commands (untested).

## Linux (untested)
Install a JDK 25 from your distribution or [Adoptium](https://adoptium.net/), then:
```bash
./mvnw -q -DskipTests package
java -jar target/codetrailforgeai.jar     # or: bash run.sh
```

## Windows PowerShell (untested)
```powershell
java -version
.\mvnw.cmd -q -DskipTests package
java -jar target\codetrailforgeai.jar
```
`run.sh` is a Bash script; on Windows use the commands above (or WSL/Git Bash). The smoke test needs Python 3.

Open http://127.0.0.1:8080. Change the port with `CODETRAILFORGEAI_PORT` (`$env:CODETRAILFORGEAI_PORT=8081` in PowerShell).

## 1. Free keyword search (default)
Click **Load sample repository** or enter a local folder, leave semantic search unchecked, choose **Search only**. No key, account or network.

## 2. Optional local embeddings
Install [Ollama](https://ollama.com/download), start it, and `ollama pull nomic-embed-text`. Tick **Enable semantic search** and re-index. Ollama is expected at `http://localhost:11434` (`OLLAMA_BASE_URL`); the app never downloads models itself. If embedding fails, the app falls back to keyword search.

## 3. Optional paid Anthropic Claude
```bash
export ANTHROPIC_API_KEY=your-key            # PowerShell: $env:ANTHROPIC_API_KEY="your-key"
export CODETRAILFORGEAI_CHAT_MODEL=claude-haiku-5-5   # optional override
```
Usage is billed by Anthropic. In AI modes selected snippets are sent to Anthropic. Without a key the app starts and AI modes return local evidence with status `ai-disabled`.

## Run the tests
```bash
./mvnw -B clean verify        # Windows: .\mvnw.cmd -B clean verify
./mvnw -B javadoc:javadoc -Dshow=private -Ddoclint=all
```
Tests are offline and need no API key.

## Configuration
All settings are in `src/main/resources/application.yml`. Environment variables: `ANTHROPIC_API_KEY`, `CODETRAILFORGEAI_CHAT_MODEL`, `CODETRAILFORGEAI_PORT`, `CODETRAILFORGEAI_AI_TIMEOUT`, `CODETRAILFORGEAI_AI_MAX_RETRIES`, `CODETRAILFORGEAI_MAX_TOKENS`, `CODETRAILFORGEAI_MAX_TOOL_CALLS`, `CODETRAILFORGEAI_AI_REQUEST_TIMEOUT`, `CODETRAILFORGEAI_AI_MAX_MODEL_CALLS`, `CODETRAILFORGEAI_AI_MAX_TOTAL_TOKENS`, `OLLAMA_BASE_URL`, `CODETRAILFORGEAI_EMBED_MODEL`.
