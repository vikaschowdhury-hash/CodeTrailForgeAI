#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
if ! command -v java >/dev/null; then
  echo "Install Java 25 or newer first."; exit 1
fi
java_major="$(java -XshowSettings:properties -version 2>&1 | awk -F'= ' '/java.specification.version = / {print $2}')"
if [[ ! "$java_major" =~ ^[0-9]+$ ]] || (( java_major < 25 )); then
  echo "This project requires JDK 25 or newer. Found Java $java_major."; exit 1
fi
export CODETRAILFORGEAI_CHAT_MODEL="${CODETRAILFORGEAI_CHAT_MODEL:-claude-haiku-5-5}"
echo "CodeTrailForgeAI: http://127.0.0.1:${CODETRAILFORGEAI_PORT:-8080}"
if [[ -n "${ANTHROPIC_API_KEY:-}" ]]; then
  echo "AI mode: Anthropic $CODETRAILFORGEAI_CHAT_MODEL (selected repository snippets are sent to Anthropic)"
else
  echo "AI mode: disabled (ANTHROPIC_API_KEY not set). Search only works locally; set the key to enable AI answers."
fi
echo "Embeddings: local Ollama (optional, for semantic search)"
if [[ "${1:-}" == "--source" ]]; then
  exec ./mvnw spring-boot:run
fi
JAR=target/codetrailforgeai.jar
# Only the freshly built JAR is ever used; a copy in the project root could be stale.
stale=0
if [[ ! -f "$JAR" ]]; then stale=1
elif [[ -n "$(find src pom.xml -type f -newer "$JAR" -print -quit)" ]]; then stale=1; fi
if (( stale )); then
  echo "Building the latest version with the Maven Wrapper..."
  ./mvnw -q -DskipTests package || { echo "Build failed (the wrapper needs Maven Central access on first use)."; exit 1; }
fi
exec java -Xmx512m -jar "$JAR"
