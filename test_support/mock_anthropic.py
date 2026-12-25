"""Test double for the Anthropic Messages API; never contacts Anthropic.
Run with: python3 test_support/mock_anthropic.py
Start the app with ANTHROPIC_API_KEY=test-key SPRING_AI_ANTHROPIC_BASE_URL=http://127.0.0.1:8089
"""
import json
from http.server import HTTPServer, BaseHTTPRequestHandler

def message(content, stop):
    return {"id": "msg_mock", "type": "message", "role": "assistant", "model": "claude-haiku-5-5",
            "content": content, "stop_reason": stop, "stop_sequence": None,
            "usage": {"input_tokens": 100, "output_tokens": 20}}

class Handler(BaseHTTPRequestHandler):
    def do_POST(self):
        raw = self.rfile.read(int(self.headers.get('Content-Length', 0)))
        data = json.loads(raw)
        print(self.path, data.get('model'), flush=True)
        if self.path != '/v1/messages':
            self.send_error(404); return
        assert 'test-key' in (self.headers.get('Authorization','') + self.headers.get('x-api-key','')), "unexpected API key"
        assert 'temperature' not in data, "sampling options must not be sent"
        assert data.get('max_tokens'), "max_tokens is required"
        tools = [t["name"] for t in data.get("tools", [])]
        tool_result = any(isinstance(m.get("content"), list) and any(b.get("type") == "tool_result" for b in m["content"])
                          for m in data["messages"])
        if tools:
            assert "recentCommits" in tools, tools
            if tool_result:
                ans = message([{"type": "text", "text": "Mock agent: recentCommits returned the demo's empty history."}], "end_turn")
                print("TOOL RESULT RECEIVED", flush=True)
            else:
                ans = message([{"type": "tool_use", "id": "toolu_mock", "name": "recentCommits", "input": {}}], "tool_use")
                print("TOOL REQUEST SENT", flush=True)
        else:
            ans = message([{"type": "text", "text": "Mock answer: OrderService validates and saves the order. [S1]"}], "end_turn")
        payload = json.dumps(ans).encode()
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(payload)))
        self.end_headers()
        self.wfile.write(payload)

HTTPServer(('127.0.0.1', 8089), Handler).serve_forever()
