"""Test double for the local Ollama embedding endpoint; never use as a real model.
Run in an isolated terminal only when actual Ollama is not running on port 11434.
Chat is handled by mock_anthropic.py.
"""
import json
from http.server import HTTPServer, BaseHTTPRequestHandler
class Handler(BaseHTTPRequestHandler):
    def do_POST(self):
        if self.headers.get('Transfer-Encoding','').lower()=='chunked':
            raw=b''
            while True:
                n=int(self.rfile.readline().strip(),16)
                if not n: break
                raw+=self.rfile.read(n)
                self.rfile.read(2)
        else:
            raw=self.rfile.read(int(self.headers['Content-Length']))
        data=json.loads(raw)
        print(self.path, data.get('model'), flush=True)
        model=data.get("model","")
        if self.path=='/api/embed':
            assert model=='nomic-embed-text', model
            inputs=data.get('input')
            if isinstance(inputs,str): inputs=[inputs]
            ans={"model":model,"embeddings":[[1.0,0.0,0.0] for _ in inputs],"total_duration":10,"load_duration":1,"prompt_eval_count":10}
        else:
            self.send_error(404); return
        payload=json.dumps(ans).encode()
        self.send_response(200)
        self.send_header("Content-Type","application/json")
        self.send_header("Content-Length",str(len(payload)))
        self.end_headers()
        self.wfile.write(payload)
HTTPServer(('127.0.0.1',11434),Handler).serve_forever()
