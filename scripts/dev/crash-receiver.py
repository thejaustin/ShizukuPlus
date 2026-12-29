#!/usr/bin/env python3
"""Tiny Sentry-compatible receiver for testing the crash reporting add-on on this phone.

Listens on 127.0.0.1 only, saves each payload to a directory and prints one line per item.
"""
import argparse
import itertools
import json
import os
import re
import tempfile
import time
import uuid
import zlib
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

MAX_BODY = 20 * 1024 * 1024  # applies to the body both as sent and after decompression
ROUTE = re.compile(r"/api/\d+/(envelope|store)/?")
COUNTER = itertools.count(1)


class TooLarge(Exception):
    pass


def decompress(data, encoding):
    if encoding in ("", "identity"):
        return data
    if encoding not in ("gzip", "deflate"):
        raise ValueError("unsupported encoding")
    # 32 + MAX_WBITS auto-detects gzip and zlib headers; some clients send raw deflate.
    wbits = 32 + zlib.MAX_WBITS
    if encoding == "deflate" and data[:1] != b"\x78":
        wbits = -zlib.MAX_WBITS
    stream = zlib.decompressobj(wbits)
    out = stream.decompress(data, MAX_BODY + 1)
    if len(out) > MAX_BODY:
        raise TooLarge
    if not stream.eof:
        raise ValueError("truncated body")
    return out


def envelope_items(body):
    """Yield (type, payload) for each item: a header line, then `length` bytes or one line."""
    pos = body.find(b"\n") + 1  # skip the envelope header
    while 0 < pos < len(body):
        end = body.find(b"\n", pos)
        end = len(body) if end < 0 else end
        line, pos = body[pos:end], end + 1
        if not line.strip():
            continue
        header = json.loads(line)
        length = header.get("length")
        if isinstance(length, int) and length >= 0:
            payload, pos = body[pos:pos + length], pos + length + 1
        else:
            end = body.find(b"\n", pos)
            end = len(body) if end < 0 else end
            payload, pos = body[pos:end], end + 1
        yield str(header.get("type", "unknown")), payload


def clean(value):
    """Make a request value safe to print: no control characters, bounded length."""
    return "".join(c if c.isprintable() else "?" for c in str(value))[:120]


def describe(kind, payload):
    exception = release = "-"
    try:
        event = json.loads(payload)
        release = event.get("release") or "-"
        values = event.get("exception") or []
        if isinstance(values, dict):
            values = values.get("values") or []
        if values:
            # The last value is the outermost exception.
            exception = values[-1].get("type") or "-"
    except (ValueError, AttributeError, TypeError, KeyError, RecursionError):
        pass  # attachments and other binary items have nothing to report
    return f"type={clean(kind)} exception={clean(exception)} release={clean(release)}"


class Handler(BaseHTTPRequestHandler):
    timeout = 30

    def reply(self, status, data):
        body = json.dumps(data).encode()
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def read_body(self):
        if "chunked" in self.headers.get("Transfer-Encoding", "").lower():
            data = bytearray()
            while True:
                size = int(self.rfile.readline(1024).split(b";")[0], 16)
                if size == 0:
                    while self.rfile.readline(1024).strip():
                        pass  # trailers
                    return bytes(data)
                if size < 0:
                    raise ValueError("bad chunk size")
                if len(data) + size > MAX_BODY:
                    raise TooLarge
                data += self.rfile.read(size)
                self.rfile.readline(1024)
        length = int(self.headers.get("Content-Length", ""))
        if length < 0:
            raise ValueError("bad length")
        if length > MAX_BODY:
            raise TooLarge
        return self.rfile.read(length)

    def do_POST(self):
        route = ROUTE.fullmatch(self.path.split("?", 1)[0])
        if not route:
            return self.reply(404, {"error": "not found"})
        endpoint = "envelope" if route.group(1) == "envelope" else "store"
        try:
            encoding = self.headers.get("Content-Encoding", "").strip().lower()
            body = decompress(self.read_body(), encoding)
        except TooLarge:
            return self.reply(413, {"error": "body too large"})
        except (ValueError, zlib.error):
            return self.reply(400, {"error": "bad body"})

        # The name is built only from local values, never from the request.
        name = f"{time.strftime('%Y%m%d-%H%M%S')}-{os.getpid()}-{next(COUNTER):04d}.{endpoint}"
        fd = os.open(os.path.join(self.server.out, name), os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
        with os.fdopen(fd, "wb") as f:
            f.write(body)

        try:
            items = envelope_items(body) if endpoint == "envelope" else [("event", body)]
            for kind, payload in items:
                print(f"{name} {describe(kind, payload)}", flush=True)
        except (ValueError, AttributeError, RecursionError):
            print(f"{name} could not parse the payload (saved as received)", flush=True)
        self.reply(200, {"id": uuid.uuid4().hex})

    def log_message(self, *args):
        pass  # one line per item is enough


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--port", type=int, default=9999)
    default_out = os.path.join(os.environ.get("TMPDIR") or tempfile.gettempdir(), "crash-receiver")
    parser.add_argument("--out", default=default_out, help="where payloads are saved (default: %(default)s)")
    args = parser.parse_args()

    os.makedirs(args.out, mode=0o700, exist_ok=True)
    server = ThreadingHTTPServer(("127.0.0.1", args.port), Handler)
    server.out = args.out
    print(f"DSN: http://test@127.0.0.1:{server.server_port}/1", flush=True)
    print(f"Saving to {args.out} (Ctrl+C to stop)", flush=True)
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        server.server_close()


if __name__ == "__main__":
    main()
