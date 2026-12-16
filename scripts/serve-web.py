"""Loopback static production build used by functional checks; no API server."""
from http.server import SimpleHTTPRequestHandler,ThreadingHTTPServer
from pathlib import Path
from urllib.parse import unquote,urlsplit
import os
os.chdir(Path(__file__).resolve().parents[1]/'web/dist')
class Handler(SimpleHTTPRequestHandler):
    def do_GET(self):
        if self.path.startswith('/mileage/'):
            self.path=self.path[len('/mileage'):]
        return super().do_GET()
    def log_message(self,*args):pass
ThreadingHTTPServer(('127.0.0.1',5173),Handler).serve_forever()
