#!/usr/bin/env python3
"""Live MP3 fan-out server for the Nokia Asha Spotify bridge.

One ffmpeg continuously captures the audio source and encodes MP3 to stdout; a
reader thread broadcasts that MP3 to every connected HTTP client. ffmpeg always
runs (even with no clients) so the source never blocks, and clients can
connect/disconnect freely.

Audio source is chosen by env NS_SOURCE:
  pulse  -> ffmpeg -f pulse -i $NS_MONITOR         (official Spotify capture)
  fifo   -> ffmpeg -f s16le -ar44100 -ac2 -i FIFO  (go-librespot pipe; legacy)

GET /stream.mp3  -> live MP3 stream
GET /health      -> "ok"
"""
import os
import sys
import threading
import subprocess
from collections import deque
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

SOURCE = os.environ.get("NS_SOURCE", "pulse")
FIFO = os.environ.get("NS_FIFO", "/home/solvor/nokia-spotify/audio.fifo")
MONITOR = os.environ.get("NS_MONITOR", "spot.monitor")
PORT = int(os.environ.get("NS_PORT", "8000"))
BITRATE = os.environ.get("NS_BITRATE", "128k")
CHUNK = 4096
MAX_CLIENT_BUFFER = 256  # chunks (~1 MB) before we drop a slow client's backlog


class Client:
    """Hashable (by identity) per-connection buffer."""
    __slots__ = ("dq", "ev")

    def __init__(self):
        self.dq = deque()
        self.ev = threading.Event()


_clients = set()
_lock = threading.Lock()


def _ffmpeg_cmd():
    if SOURCE == "fifo":
        src = ["-f", "s16le", "-ar", "44100", "-ac", "2", "-i", FIFO]
    else:
        src = ["-f", "pulse", "-i", MONITOR]
    return (["ffmpeg", "-hide_banner", "-loglevel", "warning"] + src +
            ["-f", "mp3", "-b:a", BITRATE, "-flush_packets", "1", "-"])


def _broadcaster():
    while True:
        ff = subprocess.Popen(_ffmpeg_cmd(), stdout=subprocess.PIPE, bufsize=0)
        sys.stderr.write(f"[stream] ffmpeg started (source={SOURCE})\n"); sys.stderr.flush()
        while True:
            chunk = ff.stdout.read(CHUNK)
            if not chunk:
                break
            with _lock:
                for c in _clients:
                    if len(c.dq) >= MAX_CLIENT_BUFFER:
                        c.dq.clear()          # slow client: drop backlog, stay live
                    c.dq.append(chunk)
                    c.ev.set()
        sys.stderr.write("[stream] ffmpeg ended; restarting in 1s\n"); sys.stderr.flush()
        try:
            ff.stdout.close()
        except Exception:
            pass
        threading.Event().wait(1)


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, *a):
        pass

    def do_GET(self):
        if self.path.startswith("/health"):
            self.send_response(200); self.send_header("Content-Length", "2")
            self.end_headers(); self.wfile.write(b"ok"); return
        if not self.path.startswith("/stream"):
            self.send_response(404); self.end_headers(); return

        self.send_response(200)
        self.send_header("Content-Type", "audio/mpeg")
        self.send_header("Cache-Control", "no-cache, no-store")
        self.send_header("Connection", "close")
        self.end_headers()

        c = Client()
        with _lock:
            _clients.add(c)
        peer = self.client_address[0]
        sys.stderr.write(f"[stream] client connected: {peer}\n"); sys.stderr.flush()
        try:
            while True:
                if not c.dq:
                    c.ev.wait(timeout=5); c.ev.clear(); continue
                self.wfile.write(c.dq.popleft())
        except (BrokenPipeError, ConnectionResetError, OSError):
            pass
        finally:
            with _lock:
                _clients.discard(c)
            sys.stderr.write(f"[stream] client gone: {peer}\n"); sys.stderr.flush()


def main():
    threading.Thread(target=_broadcaster, daemon=True).start()
    srv = ThreadingHTTPServer(("0.0.0.0", PORT), Handler)
    print(f"nokia-spotify stream: http://0.0.0.0:{PORT}/stream.mp3  source={SOURCE} bitrate={BITRATE}")
    srv.serve_forever()


if __name__ == "__main__":
    main()
