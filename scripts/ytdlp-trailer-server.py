#!/usr/bin/env python3
"""
Optional lightweight yt-dlp MP4 trailer resolver server for LK21 Cinema TV.
Usage:
    pip install yt-dlp
    python3 ytdlp-trailer-server.py
Then set Settings -> "URL API Trailer MP4" to: http://<SERVER_IP>:8787
"""
import json
import subprocess
import time
from http.server import BaseHTTPRequestHandler, HTTPServer
from urllib.parse import parse_qs, urlparse

PORT = 8787
TTL_SEC = 1800
CACHE = {}


def resolve_ytdlp_mp4(video_id: str):
    now = time.time()
    cached = CACHE.get(video_id)
    if cached and cached[0] > now:
        return cached[1]

    url = f"https://www.youtube.com/watch?v={video_id}"
    cmd = [
        "yt-dlp",
        "-g",
        "-f",
        "best[ext=mp4][height<=720][acodec!=none]/best[ext=mp4][acodec!=none]/best",
        "--no-playlist",
        url,
    ]
    try:
        out = subprocess.check_output(cmd, stderr=subprocess.DEVNULL, timeout=18, text=True).strip()
        mp4_url = out.splitlines()[0].strip() if out else None
    except Exception:
        mp4_url = None

    CACHE[video_id] = (now + (TTL_SEC if mp4_url else 180), mp4_url)
    return mp4_url


class Handler(BaseHTTPRequestHandler):
    def do_GET(self):
        parsed = urlparse(self.path)
        qs = parse_qs(parsed.query)
        vid = (qs.get("id") or [""])[0].strip()
        if not vid and parsed.path.startswith("/streams/"):
            vid = parsed.path.split("/streams/", 1)[1].strip("/")
        if not vid and parsed.path.startswith("/api/v1/videos/"):
            vid = parsed.path.split("/api/v1/videos/", 1)[1].strip("/")

        mp4 = resolve_ytdlp_mp4(vid) if len(vid) == 11 else None
        payload = {"url": mp4} if mp4 else {"url": None, "error": "not found"}
        body = json.dumps(payload).encode("utf-8")
        self.send_response(200 if mp4 else 404)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def log_message(self, fmt, *args):
        return


if __name__ == "__main__":
    print(f"yt-dlp trailer server listening on http://0.0.0.0:{PORT}")
    HTTPServer(("0.0.0.0", PORT), Handler).serve_forever()
