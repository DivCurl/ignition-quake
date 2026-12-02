# Copyright (C) 2026 Mike Dillmann (DivCurl)
# GNU General Public License v3 or later; see LICENSE.
"""Serves the browser client's spike page with local game data, for the GL color comparison:

  /                     client/web (spike.html, qnet.js)
  /<build>/quake-*.js   spike/gl-colors/build/<build>/ (before, after) or client/build/web (current)
  /id1/...              assets/quake-data/id1

Usage: python spike/gl-colors/serve.py [port]   (default 18115)
Then: http://127.0.0.1:PORT/current/spike.html?build=gl&data=/id1&args=...
"""
import http.server
import os
import sys

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), '..', '..'))
HERE = os.path.dirname(os.path.abspath(__file__))


class Handler(http.server.SimpleHTTPRequestHandler):
    def translate_path(self, path):
        path = path.split('?', 1)[0].split('#', 1)[0]
        parts = [p for p in path.split('/') if p and p != '..']
        if parts and parts[0] == 'id1':
            return os.path.join(ROOT, 'assets', 'quake-data', *parts)
        build = None
        if parts and parts[0] in ('before', 'after', 'current'):
            build = parts.pop(0)
        if parts and parts[0].startswith('quake-') and build:
            base = os.path.join(ROOT, 'client', 'build', 'web') if build == 'current' else os.path.join(HERE, 'build', build)
            return os.path.join(base, *parts)
        return os.path.join(ROOT, 'client', 'web', *parts)

    def end_headers(self):
        self.send_header('Cache-Control', 'no-store')
        super().end_headers()

    def log_message(self, *args):
        pass


Handler.extensions_map['.wasm'] = 'application/wasm'
port = int(sys.argv[1]) if len(sys.argv) > 1 else 18115
http.server.ThreadingHTTPServer(('127.0.0.1', port), Handler).serve_forever()
