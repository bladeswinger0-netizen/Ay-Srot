"""Offline stand-in for yt-dlp, used only by tests."""
class YoutubeDL:
    def __init__(self, opts): self.opts = opts
    def __enter__(self): return self
    def __exit__(self, *a): return False
    def extract_info(self, url, download=False):
        if url.startswith("ytsearch"):
            return {"entries": [{"id": "abcdefghijk", "title": "गीत\tTab & 100%", "uploader": "A\nB", "duration": 61.4}, None]}
        if url.endswith("privatevid0"):
            raise RuntimeError("ERROR: Private video")
        base = {"vcodec": "none", "acodec": "opus", "protocol": "https", "ext": "webm"}
        return {"id": url[-11:], "title": "Song + one", "uploader": "Singer", "duration": 200,
                "view_count": 1234567, "upload_date": "20240229", "formats": [
            dict(base, url="https://x.test/a?expire=4000000000&sig=a%3Db+c", abr=130.2, http_headers={"User-Agent": "UA/1.0 (x; y)"}),
            dict(base, url="https://x.test/b", abr=48),
            dict(base, url="https://x.test/video", vcodec="vp9", acodec="none", ext="mp4", height=720),
            dict(base, url="https://x.test/muxed", vcodec="avc1", acodec="mp4a", ext="mp4", height=360),
            dict(base, url="https://x.test/hls", protocol="m3u8_native", abr=300)]}
