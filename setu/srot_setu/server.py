# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright © 2026 A² presents.
"""Run with:  SROT_TOKEN=<secret> python -m srot_setu.server"""
import datetime
import hmac
import json
import os
import re
import secrets
import sys
import threading
import time
from collections import OrderedDict
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, quote, urlsplit

import yt_dlp

VIDEO_ID = re.compile(r"[A-Za-z0-9_-]{11}")
CHANNEL_ID = re.compile(r"UC[A-Za-z0-9_-]{22}")
PLAYLIST_ID = re.compile(r"[A-Za-z0-9_-]{10,64}")
MAX_PARALLEL = 4
_slots = threading.BoundedSemaphore(MAX_PARALLEL)
WEB = os.path.join(os.path.dirname(os.path.abspath(__file__)), "web")
PAGES = {"/": ("index.html", "text/html"), "/app.js": ("app.js", "text/javascript"),
         "/app.css": ("app.css", "text/css"), "/sw.js": ("sw.js", "text/javascript"),
         "/icon.svg": ("icon.svg", "image/svg+xml"),
         "/manifest.webmanifest": ("manifest.webmanifest", "application/manifest+json")}
# Short-lived memory cache: going back to a video or search is instant.
CACHE_SECONDS, CACHE_ITEMS = 300, 100
_cache = OrderedDict()
_cache_lock = threading.Lock()


def cached(key):
    with _cache_lock:
        hit = _cache.get(key)
        return hit[1] if hit and time.monotonic() - hit[0] < CACHE_SECONDS else None


def remember(key, value):
    with _cache_lock:
        _cache[key] = (time.monotonic(), value)
        _cache.move_to_end(key)
        while len(_cache) > CACHE_ITEMS:
            _cache.popitem(last=False)


def load_token(path):
    """A private token kept between restarts, so an installed app stays signed in."""
    try:
        with open(path, encoding="ascii") as f:
            token = f.read().strip()
        if len(token) >= 16:
            return token
    except FileNotFoundError:
        pass
    os.makedirs(os.path.dirname(path), mode=0o700, exist_ok=True)
    token = secrets.token_urlsafe(32)
    with os.fdopen(os.open(path, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600), "w") as f:
        f.write(token)
    return token
CSP = ("default-src 'self'; img-src 'self' https: data:; media-src 'self' https: http://127.0.0.1:*; "
       "object-src 'none'; base-uri 'none'; frame-ancestors 'none'")


def options(flat=False):
    opts = {"quiet": True, "no_warnings": True, "skip_download": True,
            "noplaylist": True, "socket_timeout": 15, "retries": 2}
    if flat:
        opts["extract_flat"] = "in_playlist"
    runtime = os.environ.get("SROT_JS_RUNTIME")  # deno (default), node or quickjs
    if runtime:
        opts["js_runtimes"] = {runtime: {}}
    return opts


def classify(error):
    text = str(error).lower()
    # Checked first: bot checks also contain words like "sign in".
    if any(s in text for s in ("not a bot", "http error 429", "http error 403")):
        return "BLOCKED"
    if any(s in text for s in ("private video", "video unavailable", "has been removed",
                               "confirm your age", "members-only", "not available in your country")):
        return "UNAVAILABLE"
    if any(s in text for s in ("timed out", "connection", "name resolution", "unable to download")):
        return "NETWORK"
    return "BROKEN"


def row(*fields):
    return "\t".join(quote(str(f), safe=" :/?&=,.;_-") for f in fields)


def views_of(info):
    """View count as a non-negative int, or None when the source did not report one."""
    v = info.get("view_count")
    return int(v) if isinstance(v, (int, float)) and not isinstance(v, bool) and v >= 0 else None


def date_of(info):
    """Upload date as YYYY-MM-DD, or None. Never guessed: only what yt-dlp reports."""
    raw = info.get("upload_date")
    if isinstance(raw, str) and re.fullmatch(r"\d{8}", raw):
        try:
            return datetime.date(int(raw[:4]), int(raw[4:6]), int(raw[6:])).isoformat()
        except ValueError:
            pass
    ts = info.get("timestamp") or info.get("release_timestamp")
    if isinstance(ts, (int, float)) and not isinstance(ts, bool) and ts > 0:
        try:
            return datetime.datetime.fromtimestamp(ts, datetime.timezone.utc).date().isoformat()
        except (OverflowError, OSError, ValueError):
            pass
    return None


def channel_id_of(info):
    cid = info.get("channel_id") or info.get("uploader_id") or ""
    return cid if isinstance(cid, str) and CHANNEL_ID.fullmatch(cid) else ""


def track_row(info):
    views, date = views_of(info), date_of(info)
    return row("T", info.get("id") or "", info.get("title") or "",
               info.get("artist") or info.get("uploader") or info.get("channel") or "",
               int(info.get("duration") or 0),
               "" if views is None else views, date or "", channel_id_of(info))


def captions_of(info, limit=12):
    """WebVTT tracks: every uploaded subtitle, plus machine captions in the video's own language only."""
    out = []

    def pick(table, auto, only=None):
        for lang, items in (table or {}).items():
            if only is not None and lang.split("-")[0] != only:
                continue
            for item in items or []:
                if item.get("ext") == "vtt" and item.get("url"):
                    out.append({"url": item["url"], "language": lang, "name": item.get("name") or lang, "auto": auto})
                    break
    pick(info.get("subtitles"), False)
    spoken = (info.get("language") or "").split("-")[0] or None
    if spoken:
        pick(info.get("automatic_captions"), True, spoken)
    return out[:limit]


def search(query, limit):
    with yt_dlp.YoutubeDL(options(flat=True)) as ydl:
        info = ydl.extract_info(f"ytsearch{limit}:{query}", download=False)
    return [track_row(e) for e in info.get("entries") or []
            if e and VIDEO_ID.fullmatch(e.get("id") or "")]


def resolve(video_id):
    with yt_dlp.YoutubeDL(options()) as ydl:
        info = ydl.extract_info(f"https://www.youtube.com/watch?v={video_id}", download=False)
    rows = [track_row(info)]
    for f in info.get("formats") or []:
        # Audio only, plain HTTP(S): what a simple player can open directly.
        if (f.get("vcodec") not in (None, "none") or f.get("acodec") in (None, "none")
                or f.get("protocol") not in ("http", "https") or not f.get("url")):
            continue
        mime = {"m4a": "audio/mp4", "webm": "audio/webm"}.get(f.get("ext"), "audio/*")
        rows.append(row("S", f["url"], mime, int(f.get("abr") or 0)))
        for name, value in (f.get("http_headers") or {}).items():
            rows.append(row("H", name, value))
    for f in info.get("formats") or []:
        if (f.get("vcodec") not in (None, "none") and f.get("height")
                and f.get("protocol") in ("http", "https") and f.get("url")):
            rows.append(row("V", f["url"], f["height"], int(f.get("acodec") not in (None, "none"))))
            for name, value in (f.get("http_headers") or {}).items():
                rows.append(row("VH", name, value))
    for c in captions_of(info):
        rows.append(row("C", c["url"], c["language"], c["name"], int(c["auto"])))
    return rows


def flat_info(url, limit):
    opts = options(flat=True)
    opts["playlistend"] = limit
    with yt_dlp.YoutubeDL(opts) as ydl:
        return ydl.extract_info(url, download=False)


def flat_entries(url, limit):
    return flat_info(url, limit).get("entries") or []


def channel_videos(channel_id, limit):
    return [track_row(e) for e in flat_entries(f"https://www.youtube.com/channel/{channel_id}/videos", limit)
            if e and VIDEO_ID.fullmatch(e.get("id") or "")]


def playlist_videos(playlist_id, limit):
    return [track_row(e) for e in flat_entries(f"https://www.youtube.com/playlist?list={playlist_id}", limit)
            if e and VIDEO_ID.fullmatch(e.get("id") or "")]


def playlist_card(e):
    n = e.get("playlist_count") or e.get("n_entries")
    return {"id": e.get("id") or "", "title": e.get("title") or "",
            "count": int(n) if isinstance(n, (int, float)) and not isinstance(n, bool) and n >= 0 else None}


def channel_playlists(channel_id, limit):
    return [playlist_card(e) for e in flat_entries(f"https://www.youtube.com/channel/{channel_id}/playlists", limit)
            if e and PLAYLIST_ID.fullmatch(e.get("id") or "")]


def channel_playlist_rows(channel_id, limit):
    return [row("P", p["id"], p["title"], "" if p["count"] is None else p["count"])
            for p in channel_playlists(channel_id, limit)]


def card(info):
    return {"id": info.get("id") or "", "title": info.get("title") or "",
            "channel": info.get("channel") or info.get("uploader") or "",
            "duration": int(info.get("duration") or 0),
            "views": views_of(info), "uploadDate": date_of(info), "channelId": channel_id_of(info) or None}


def web_search(query, limit):
    with yt_dlp.YoutubeDL(options(flat=True)) as ydl:
        info = ydl.extract_info(f"ytsearch{limit}:{query}", download=False)
    return [card(e) for e in info.get("entries") or []
            if e and VIDEO_ID.fullmatch(e.get("id") or "")]


def web_channel(channel_id, limit):
    """A channel page: its uploads and its playlists. One half failing does not hide the other."""
    out, failures = {"channelId": channel_id, "name": "", "videos": [], "playlists": []}, []
    try:
        info = flat_info(f"https://www.youtube.com/channel/{channel_id}/videos", limit)
        out["name"] = info.get("channel") or info.get("uploader") or info.get("title") or ""
        out["videos"] = [card(e) for e in info.get("entries") or [] if e and VIDEO_ID.fullmatch(e.get("id") or "")]
    except Exception as e:
        failures.append(e)
    try:
        out["playlists"] = channel_playlists(channel_id, limit)
    except Exception as e:
        failures.append(e)
    if len(failures) == 2:
        raise failures[0]
    return out


def web_playlist(playlist_id, limit):
    return {"id": playlist_id, "videos": [card(e) for e in flat_entries(
        f"https://www.youtube.com/playlist?list={playlist_id}", limit) if e and VIDEO_ID.fullmatch(e.get("id") or "")]}


def web_watch(video_id):
    """One playable video stream per height, plus the best separate audio."""
    with yt_dlp.YoutubeDL(options()) as ydl:
        info = ydl.extract_info(f"https://www.youtube.com/watch?v={video_id}", download=False)
    videos, audio = {}, None
    for f in info.get("formats") or []:
        if f.get("protocol") not in ("http", "https") or not f.get("url"):
            continue
        has_video = f.get("vcodec") not in (None, "none")
        has_audio = f.get("acodec") not in (None, "none")
        if has_video and f.get("height"):
            # A stream with sound beats a silent one; then MP4, which more phones decode in hardware.
            rank = (has_audio, f.get("ext") == "mp4", f.get("tbr") or 0)
            if f["height"] not in videos or rank > videos[f["height"]][0]:
                videos[f["height"]] = (rank, {"height": f["height"], "url": f["url"], "hasAudio": has_audio})
        elif has_audio and not has_video:
            rank = (f.get("abr") or 0)
            if audio is None or rank > audio[0]:
                audio = (rank, f["url"])
    audio_url = audio[1] if audio else None
    playable = [v for _, v in videos.values() if v["hasAudio"] or audio_url]
    return dict(card(info), description=(info.get("description") or "")[:5000], audio=audio_url,
                captions=captions_of(info),
                videos=sorted(playable, key=lambda v: v["height"], reverse=True))


class Handler(BaseHTTPRequestHandler):
    token = ""
    timeout = 20

    def do_GET(self):
        # Refusing other host names blocks DNS-rebinding pages from reaching this service.
        raw_host = self.headers.get("Host") or ""
        try:
            parsed_host = urlsplit("//" + raw_host)
            port = parsed_host.port
            valid_host = (
                parsed_host.hostname in ("127.0.0.1", "localhost")
                and parsed_host.username is None
                and parsed_host.password is None
                and not parsed_host.path
                and not parsed_host.query
                and not parsed_host.fragment
                and not parsed_host.netloc.endswith(":")
                and (port is None or 1 <= port <= 65535)
                and parsed_host.netloc == raw_host
            )
        except ValueError:
            valid_host = False

        if not valid_host:
            return self.reply(403, error="BLOCKED")
        url = urlsplit(self.path)
        if url.path in PAGES:  # the app shell holds no secrets
            name, kind = PAGES[url.path]
            with open(os.path.join(WEB, name), "rb") as page:
                return self.send(200, page.read(), kind)
        given = self.headers.get("Authorization", "")
        if not hmac.compare_digest(given.encode(), f"Bearer {self.token}".encode()):
            return self.reply(401, error="BLOCKED")
        args = {k: v[0] for k, v in parse_qs(url.query).items()}
        try:
            if url.path == "/health":
                return self.reply(200, [row("OK")])
            if url.path == "/resolve" and VIDEO_ID.fullmatch(args.get("id", "")):
                return self.run(resolve, args["id"])
            limit = max(1, min(int(args.get("limit", "30")), 100))
            if url.path == "/channel/videos" and CHANNEL_ID.fullmatch(args.get("id", "")):
                return self.run(channel_videos, args["id"], limit)
            if url.path == "/channel/playlists" and CHANNEL_ID.fullmatch(args.get("id", "")):
                return self.run(channel_playlist_rows, args["id"], limit)
            if url.path == "/playlist" and PLAYLIST_ID.fullmatch(args.get("id", "")):
                return self.run(playlist_videos, args["id"], limit)
            if url.path == "/api/channel" and CHANNEL_ID.fullmatch(args.get("id", "")):
                return self.run(web_channel, args["id"], limit)
            if url.path == "/api/playlist" and PLAYLIST_ID.fullmatch(args.get("id", "")):
                return self.run(web_playlist, args["id"], limit)
            if url.path == "/api/watch" and VIDEO_ID.fullmatch(args.get("id", "")):
                return self.run(web_watch, args["id"], fresh=args.get("fresh") == "1")
            query = args.get("q", "").strip()
            if url.path in ("/search", "/api/search") and 0 < len(query) <= 200:
                limit = max(1, min(int(args.get("limit", "10")), 50))
                return self.run(search if url.path == "/search" else web_search, query, limit)
        except ValueError:
            pass
        self.reply(400, error="BAD_INPUT")

    def run(self, job, *args, fresh=False):
        web = job in (web_search, web_watch, web_channel, web_playlist)
        key = (job.__name__, *args)
        hit = cached(key) if web and not fresh else None
        if hit is not None:
            return self.send(200, hit, "application/json")
        if not _slots.acquire(blocking=False):
            return self.reply(503, error="BLOCKED")
        try:
            result = job(*args)
        except Exception as e:  # yt-dlp raises many types; all become a typed error
            kind = classify(e)
            print(f"setu: {job.__name__} failed: {kind}: {type(e).__name__}", file=sys.stderr)
            return self.reply(502, error=kind)
        finally:
            _slots.release()
        if web:
            body = json.dumps(result).encode()
            remember(key, body)
            return self.send(200, body, "application/json")
        self.reply(200, result)

    def reply(self, code, rows=(), error=None):
        body = "".join(r + "\n" for r in rows).encode()
        self.send(code, body, "text/tab-separated-values", error)

    def send(self, code, body, kind, error=None):
        self.send_response(code)
        self.send_header("Content-Type", f"{kind}; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        self.send_header("Content-Security-Policy", CSP)
        self.send_header("X-Content-Type-Options", "nosniff")
        self.send_header("Referrer-Policy", "no-referrer")
        if error:
            self.send_header("X-Srot-Error", error)
        self.end_headers()
        self.wfile.write(body)

    def log_message(self, *args):  # keeps search text out of logs
        pass


def make_server(token, host="127.0.0.1", port=8765):
    if len(token) < 16:
        raise ValueError("SROT_TOKEN must be at least 16 characters")
    handler = type("BoundHandler", (Handler,), {"token": token})
    return ThreadingHTTPServer((host, port), handler)


def main():
    token = os.environ.get("SROT_TOKEN") or load_token(
        os.path.join(os.path.expanduser("~"), ".config", "ay-srot", "token"))
    try:
        server = make_server(token,
                             port=int(os.environ.get("SROT_PORT", "8765")))
    except ValueError as e:
        sys.exit(str(e))
    print("Open this private link on this device:")
    print(f"http://127.0.0.1:{server.server_port}/#{token}", flush=True)
    server.serve_forever()


if __name__ == "__main__":
    main()
