# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright © 2026 A² presents.
import json, os, sys, tempfile, threading, unittest, urllib.error, urllib.request
from urllib.parse import unquote
HERE = os.path.dirname(__file__)
sys.path[:0] = [os.path.join(HERE, "fake"), os.path.join(HERE, "..")]
from srot_setu import server  # noqa: E402

TOKEN = "test-token-0123456789"
CHANNEL = "UC" + "a" * 22


class ServerTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.srv = server.make_server(TOKEN, port=0)
        threading.Thread(target=cls.srv.serve_forever, daemon=True).start()
        cls.base = f"http://127.0.0.1:{cls.srv.server_port}"

    @classmethod
    def tearDownClass(cls):
        cls.srv.shutdown()
        cls.srv.server_close()

    def get(self, path, token=TOKEN):
        req = urllib.request.Request(self.base + path, headers={"Authorization": f"Bearer {token}"})
        try:
            with urllib.request.urlopen(req) as r:
                return r.status, r.headers, r.read().decode()
        except urllib.error.HTTPError as e:
            return e.code, e.headers, ""

    def test_needs_token(self):
        self.assertEqual(self.get("/health", token="wrong")[0], 401)

    def test_rejects_urls_and_bad_ids(self):
        for bad in ("short", "https://evil.test", "../../etc/pw"):
            self.assertEqual(self.get("/resolve?id=" + bad)[0], 400)

    def test_search_escapes_separators(self):
        lines = self.get("/search?q=x")[2].splitlines()
        self.assertEqual(len(lines), 1)
        self.assertEqual([unquote(f) for f in lines[0].split("\t")],
                         ["T", "abcdefghijk", "गीत\tTab & 100%", "A\nB", "61", "", "", ""])  # views/date unknown stay empty

    def test_resolve_reports_views_and_date_when_known(self):
        first = self.get("/resolve?id=abcdefghijk")[2].splitlines()[0]
        self.assertEqual([unquote(f) for f in first.split("\t")],
                         ["T", "abcdefghijk", "Song + one", "Singer", "200", "1234567", "2024-02-29", CHANNEL])

    def test_metadata_helpers_never_invent(self):
        self.assertIsNone(server.views_of({}))
        self.assertIsNone(server.views_of({"view_count": None}))
        self.assertIsNone(server.views_of({"view_count": -3}))
        self.assertEqual(server.views_of({"view_count": 0}), 0)
        self.assertIsNone(server.date_of({}))
        self.assertIsNone(server.date_of({"upload_date": "2024"}))
        self.assertIsNone(server.date_of({"upload_date": "20241345"}))
        self.assertEqual(server.date_of({"upload_date": "20240229"}), "2024-02-29")
        self.assertEqual(server.date_of({"timestamp": 86400}), "1970-01-02")

    def test_web_cards_carry_views_and_date_or_null(self):
        found = json.loads(self.get("/api/search?q=x")[2])[0]
        self.assertEqual((found["views"], found["uploadDate"]), (None, None))
        watched = json.loads(self.get("/api/watch?id=abcdefghijk")[2])
        self.assertEqual((watched["views"], watched["uploadDate"]), (1234567, "2024-02-29"))

    def test_resolve_lists_captions_without_inventing(self):
        rows = [[unquote(f) for f in l.split("\t")] for l in self.get("/resolve?id=abcdefghijk")[2].splitlines()]
        caps = [r for r in rows if r[0] == "C"]
        self.assertEqual(caps, [["C", "https://x.test/hi.vtt", "hi", "Hindi", "0"],
                                ["C", "https://x.test/en.vtt", "en", "en", "1"]])  # no json3, no French machine track

    def test_channel_pages(self):
        vids = [[unquote(f) for f in l.split("\t")] for l in self.get(f"/channel/videos?id={CHANNEL}")[2].splitlines()]
        self.assertEqual(vids, [["T", "abcdefghijk", "Up 1", "Singer", "5", "7", "", CHANNEL]])
        lists = [[unquote(f) for f in l.split("\t")] for l in self.get(f"/channel/playlists?id={CHANNEL}")[2].splitlines()]
        self.assertEqual(lists, [["P", "PLabcdefghij", "Mix & Match", "4"], ["P", "PLnocount0000", "No count", ""]])
        inside = self.get("/playlist?id=PLabcdefghij")[2].splitlines()
        self.assertEqual(len(inside), 1)
        for bad in ("/channel/videos?id=short", "/channel/playlists?id=../x", "/playlist?id=a", "/api/channel?id=nope"):
            self.assertEqual(self.get(bad)[0], 400)
        self.assertEqual(self.get(f"/channel/videos?id={CHANNEL}", token="x")[0], 401)

    def test_web_channel_and_playlist(self):
        page = json.loads(self.get(f"/api/channel?id={CHANNEL}")[2])
        self.assertEqual(page["name"], "Singer")
        self.assertEqual([v["id"] for v in page["videos"]], ["abcdefghijk"])
        self.assertEqual([(p["id"], p["count"]) for p in page["playlists"]], [("PLabcdefghij", 4), ("PLnocount0000", None)])
        inner = json.loads(self.get("/api/playlist?id=PLabcdefghij")[2])
        self.assertEqual(inner["videos"][0]["title"], "In list")
        self.assertEqual(json.loads(self.get("/api/watch?id=abcdefghijk")[2])["channelId"], CHANNEL)
        self.assertEqual(len(json.loads(self.get("/api/watch?id=abcdefghijk")[2])["captions"]), 2)

    def test_only_direct_audio(self):
        body = self.get("/resolve?id=abcdefghijk")[2]
        lines = body.splitlines()
        self.assertEqual(sum(line.startswith("S\t") for line in lines), 2)
        self.assertTrue(any(line.startswith("H\tUser-Agent\t") for line in lines))
        self.assertIn("VH\tReferer\thttps://video.example/", lines)
        self.assertIn("VH\tX-Video\tvideo-only", lines)
        self.assertIn("VH\tX-Video\tmuxed-only", lines)
        self.assertNotIn("H\tReferer\thttps://video.example/", lines)

    def test_typed_error(self):
        status, headers, _ = self.get("/resolve?id=privatevid0")
        self.assertEqual((status, headers["X-Srot-Error"]), (502, "UNAVAILABLE"))

    def test_bot_check_is_blocked(self):
        self.assertEqual(server.classify("Sign in to confirm you're not a bot"), "BLOCKED")

    def test_app_shell_is_public_but_api_is_not(self):
        self.assertEqual(self.get("/", token="")[0], 200)
        self.assertEqual(self.get("/api/search?q=x", token="")[0], 401)
        self.assertEqual(self.get("/../server.py", token="")[0], 401)

    def test_watch_lists_qualities(self):
        data = json.loads(self.get("/api/watch?id=abcdefghijk")[2])
        self.assertEqual([(v["height"], v["hasAudio"]) for v in data["videos"]], [(720, False), (360, True)])
        self.assertTrue(data["audio"].startswith("https://x.test/a"))

    def test_foreign_host_refused(self):
        req = urllib.request.Request(self.base + "/", headers={"Host": "evil.test"})
        with self.assertRaises(urllib.error.HTTPError) as caught:
            urllib.request.urlopen(req)
        self.assertEqual(caught.exception.code, 403)
        caught.exception.close()

    def test_host_validation_accepts_only_valid_loopback_hosts(self):
        for host in ("127.0.0.1", "127.0.0.1:8765", "localhost", "localhost:8765"):
            req = urllib.request.Request(self.base + "/", headers={"Host": host})
            with urllib.request.urlopen(req) as response:
                self.assertEqual(response.status, 200, host)

        invalid_hosts = (
            "evil.test",
            "127.0.0.1.evil.test",
            "127.0.0.1:bad",
            "127.0.0.1:99999",
            "127.0.0.1:",
            "user@127.0.0.1",
            "[::1]",
            "127.0.0.1/path",
        )
        for host in invalid_hosts:
            req = urllib.request.Request(self.base + "/", headers={"Host": host})
            with self.assertRaises(urllib.error.HTTPError, msg=host) as caught:
                urllib.request.urlopen(req)
            self.assertEqual(caught.exception.code, 403, host)
            caught.exception.close()

    def test_repeat_requests_are_cached_unless_fresh(self):
        server._cache.clear()
        calls = []
        original = server.yt_dlp.YoutubeDL.extract_info

        def counting(ydl, url, download=False):
            calls.append(url)
            return original(ydl, url, download)

        server.yt_dlp.YoutubeDL.extract_info = counting
        try:
            for suffix in ("", "", "&fresh=1"):
                self.assertEqual(self.get("/api/watch?id=cachedvideo" + suffix)[0], 200)
        finally:
            server.yt_dlp.YoutubeDL.extract_info = original
        self.assertEqual(len(calls), 2)

    def test_token_persists_and_is_private(self):
        with tempfile.TemporaryDirectory() as folder:
            path = os.path.join(folder, "sub", "token")
            first = server.load_token(path)
            self.assertEqual(server.load_token(path), first)
            self.assertEqual(os.stat(path).st_mode & 0o777, 0o600)

    def test_install_files_served(self):
        for path in ("/sw.js", "/icon.svg", "/manifest.webmanifest"):
            self.assertEqual(self.get(path, token="")[0], 200, path)

    def test_weak_token_refused(self):
        with self.assertRaises(ValueError):
            server.make_server("short")


if __name__ == "__main__":
    unittest.main()
