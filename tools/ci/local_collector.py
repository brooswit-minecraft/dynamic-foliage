#!/usr/bin/env python3
"""Stands in for a local telemetry collector, on loopback only, and notes which of our metric names arrive.

    local_collector.py <file to write the names to>
"""
import gzip
import http.server
import re
import sys

seen = set()


class Collector(http.server.BaseHTTPRequestHandler):
    def do_POST(self):
        body = self.rfile.read(int(self.headers.get("Content-Length") or 0))
        if self.headers.get("Content-Encoding") == "gzip":
            body = gzip.decompress(body)
        names = set(re.findall(rb"dynamicfoliage\.[a-z.]+[a-z]", body))
        if names - seen:
            seen.update(names)
            with open(sys.argv[1], "w", encoding="ascii") as out:
                out.write("\n".join(sorted(name.decode() for name in seen)) + "\n")
        self.send_response(200)
        self.send_header("Content-Length", "0")
        self.end_headers()

    def log_message(self, *_):
        pass


http.server.ThreadingHTTPServer(("127.0.0.1", 14318), Collector).serve_forever()
