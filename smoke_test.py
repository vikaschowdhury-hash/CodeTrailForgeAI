"""Run against a started CodeTrailForgeAI demo. Replaces the current in-memory index."""
import argparse
import json
import urllib.error
import urllib.parse
import urllib.request

parser = argparse.ArgumentParser()
parser.add_argument("--url", default="http://127.0.0.1:8080")
parser.add_argument("--ai", action="store_true", help="Also test embeddings (Ollama) and Claude chat; needs ANTHROPIC_API_KEY (use the mocks to avoid real calls)")
parser.add_argument("--mock-agent", action="store_true", help="Test tools against test_support/mock_anthropic.py only")
args = parser.parse_args()
base = args.url.rstrip("/")

def request(path, method="GET", payload=None):
    body = None if payload is None else json.dumps(payload).encode()
    req = urllib.request.Request(base + path, data=body, method=method,
                                 headers={"Content-Type": "application/json"})
    with urllib.request.urlopen(req, timeout=180) as response:
        return json.load(response)

def check(condition, name):
    if not condition:
        raise AssertionError(name)
    print("PASS:", name)

ai = request("/api/ai")
check(ai["provider"] == "Anthropic" and bool(ai["model"]), "AI provider info")
status = request("/api/demo", "POST")
check(status["indexed"] and status["files"] == 7 and status["chunks"] >= 7, "Demo indexed")
hits = request("/api/search?" + urllib.parse.urlencode({"q": "OrderService"}))
check(hits and hits[0]["path"].endswith("OrderService.java"), "Relevant file ranks first")
check(hits[0]["startLine"] >= 1 and "createOrder" in hits[0]["content"], "Retrieved source and line range")
files = request("/api/files")
check(len(files) == 7 and any(p.endswith("OrderValidator.java") for p in files), "Indexed file list")
validator = next(p for p in files if p.endswith("OrderValidator.java"))
chunks = request("/api/file?" + urllib.parse.urlencode({"path": validator}))
check(any("Amount must be positive" in c["content"] for c in chunks), "File inspection")
check(request("/api/file?path=../README.md") == [], "Unindexed file access refused")
check(request("/api/search?q=zzzxxyyqqnothing") == [], "No-match handling")
check(request("/api/commits") == [], "Plain-folder history is empty")
try:
    request("/api/search?q=")
    raise AssertionError("Blank query should fail")
except urllib.error.HTTPError as e:
    check(e.code == 400, "Blank query rejected")

if args.ai:
    status = request("/api/demo?semantic=true", "POST")
    check(status["vectors"] > 0, "Embeddings created")
    reply = request("/api/ask", "POST", {"question": "Explain order creation", "agent": False})
    check(reply["mode"] == "rag" and bool(reply["answer"]) and bool(reply["sources"]), "AI response with source evidence")
    print("Inspect the answer manually for factual accuracy:", reply["answer"])
if args.mock_agent:
    reply = request("/api/ask", "POST", {"question": "List recent Git commits", "agent": True})
    check(reply["mode"] == "agent" and "recentCommits returned" in reply["answer"], "Read-only tool executed and returned to model")
print("Smoke tests complete.")
