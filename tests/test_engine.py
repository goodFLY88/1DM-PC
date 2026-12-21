"""DMini 下载引擎自动化测试（python -m unittest tests.test_engine）"""

import hashlib
import os
import random
import shutil
import sys
import tempfile
import threading
import time
import unittest
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))

from dmini.engine import DownloadError, DownloadManager, human_size, parse_media_playlist  # noqa: E402


class ServerState:
    def __init__(self):
        self.files = {}      # path -> bytes
        self.headers = {}    # path -> extra headers
        self.range_ok = True
        self.rate = 0         # bytes per second, 0 = unlimited
        self.requests = []


def make_handler(state: ServerState):
    class Handler(BaseHTTPRequestHandler):
        protocol_version = "HTTP/1.1"

        def log_message(self, fmt, *args):
            pass

        def do_GET(self):
            path = self.path.split("?", 1)[0]
            state.requests.append((path, self.headers.get("Range")))
            if path not in state.files:
                self.send_error(404, "Not Found")
                return
            data = state.files[path]
            extra = state.headers.get(path, {})
            range_header = self.headers.get("Range")
            start, end = 0, len(data) - 1
            partial = False
            if range_header and state.range_ok:
                try:
                    spec = range_header.split("=", 1)[1]
                    a, b = spec.split("-", 1)
                    start = int(a) if a else 0
                    end = int(b) if b else len(data) - 1
                    end = min(end, len(data) - 1)
                    partial = True
                except Exception:
                    start, end = 0, len(data) - 1
                    partial = False
            body = data[start:end + 1]
            self.send_response(206 if partial else 200)
            self.send_header("Content-Type", extra.get("Content-Type", "application/octet-stream"))
            self.send_header("Content-Length", str(len(body)))
            if state.range_ok:
                self.send_header("Accept-Ranges", "bytes")
            if partial:
                self.send_header("Content-Range", f"bytes {start}-{end}/{len(data)}")
            for k, v in extra.items():
                if k != "Content-Type":
                    self.send_header(k, v)
            self.send_header("Connection", "close")
            self.end_headers()
            try:
                chunk = 16 * 1024
                pos = 0
                while pos < len(body):
                    if state.rate:
                        time.sleep((chunk if pos == 0 else chunk) / state.rate)
                    self.wfile.write(body[pos:pos + chunk])
                    self.wfile.flush()
                    pos += chunk
            except (BrokenPipeError, ConnectionResetError):
                pass

    return Handler


class EngineTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.tmp = tempfile.mkdtemp(prefix="dmini-test-")
        cls.state = ServerState()
        cls.server = ThreadingHTTPServer(("127.0.0.1", 0), make_handler(cls.state))
        cls.port = cls.server.server_address[1]
        cls.thread = threading.Thread(target=cls.server.serve_forever, daemon=True)
        cls.thread.start()
        cls.base = f"http://127.0.0.1:{cls.port}"

    @classmethod
    def tearDownClass(cls):
        cls.server.shutdown()
        cls.server.server_close()
        shutil.rmtree(cls.tmp, ignore_errors=True)

    def setUp(self):
        self.state.rate = 0
        self.state.range_ok = True
        self.state.headers.clear()

    def new_manager(self, name):
        home = tempfile.mkdtemp(prefix=f"dmini-home-{name}-", dir=self.tmp)
        save = tempfile.mkdtemp(prefix=f"dmini-save-{name}-", dir=self.tmp)
        return DownloadManager(home=home), save

    def wait_status(self, mgr, task_id, statuses, timeout=20):
        deadline = time.time() + timeout
        while time.time() < deadline:
            t = mgr.get(task_id)
            if t and t.status in statuses:
                return t.snapshot()
            time.sleep(0.05)
        t = mgr.get(task_id)
        raise AssertionError(f"等待状态 {statuses} 超时，当前：{t.snapshot() if t else None}")

    def test_segmented_download(self):
        data = random.randbytes(3 * 1024 * 1024)
        self.state.files["/big.bin"] = data
        self.state.headers["/big.bin"] = {
            "Content-Disposition": 'attachment; filename="demo file.bin"'
        }
        mgr, save = self.new_manager("seg")
        task = mgr.add(self.base + "/big.bin", save_dir=save, connections=4)
        snap = self.wait_status(mgr, task.id, ("finished", "error"))
        self.assertEqual(snap["status"], "finished", snap.get("error"))
        self.assertEqual(snap["filename"], "demo file.bin")
        final = os.path.join(save, "demo file.bin")
        self.assertTrue(os.path.exists(final))
        self.assertEqual(hashlib.sha256(Path(final).read_bytes()).hexdigest(),
                         hashlib.sha256(data).hexdigest())
        # 使用了 Range 分段
        ranges = [r for p, r in self.state.requests if p == "/big.bin" and r]
        self.assertGreaterEqual(len(ranges), 4)
        self.assertEqual(len(snap["seg_progress"]), 4)
        self.assertTrue(all(p >= 0.999 for p in snap["seg_progress"]))
        # 临时目录已清理
        self.assertFalse(os.path.exists(os.path.join(save, ".dmini", task.id)))
        mgr.shutdown()

    def test_max_32_connections(self):
        data = random.randbytes(9 * 1024 * 1024)
        self.state.files["/max32.bin"] = data
        mgr, save = self.new_manager("max32")
        task = mgr.add(self.base + "/max32.bin", save_dir=save, connections=64,
                       filename="max32.bin")
        self.assertEqual(task.connections, 32)
        snap = self.wait_status(mgr, task.id, ("finished", "error"), timeout=30)
        self.assertEqual(snap["status"], "finished", snap.get("error"))
        self.assertEqual(snap["connections"], 32)
        final = os.path.join(save, "max32.bin")
        self.assertEqual(hashlib.sha256(Path(final).read_bytes()).hexdigest(),
                         hashlib.sha256(data).hexdigest())
        # 实际发出了 32 个不同的分段 Range 请求（忽略探测请求 bytes=0-0）
        ranges = {r for p, r in self.state.requests
                  if p == "/max32.bin" and r and r != "bytes=0-0"}
        self.assertGreaterEqual(len(ranges), 32)
        self.assertEqual(len(snap["seg_progress"]), 32)
        self.assertTrue(all(p >= 0.999 for p in snap["seg_progress"]))
        mgr.shutdown()

    def test_pause_resume(self):
        data = random.randbytes(2 * 1024 * 1024)
        self.state.files["/throttle.bin"] = data
        self.state.rate = 200 * 1024
        mgr, save = self.new_manager("pause")
        task = mgr.add(self.base + "/throttle.bin", save_dir=save, connections=4,
                       filename="throttle-out.bin")
        self.wait_status(mgr, task.id, ("downloading",))
        time.sleep(0.7)
        mgr.pause(task.id)
        snap = self.wait_status(mgr, task.id, ("paused",), timeout=5)
        self.assertGreater(snap["downloaded"], 0)
        self.assertLess(snap["downloaded"], len(data))
        self.assertTrue(any(0.0 < p < 1.0 for p in snap["seg_progress"]))
        part = snap["downloaded"]
        time.sleep(0.4)
        snap2 = mgr.get(task.id).snapshot()
        self.assertEqual(snap2["status"], "paused")
        self.assertLessEqual(snap2["downloaded"], part + 128 * 1024)
        self.state.rate = 0
        mgr.resume(task.id)
        snap3 = self.wait_status(mgr, task.id, ("finished", "error"))
        self.assertEqual(snap3["status"], "finished", snap3.get("error"))
        final = os.path.join(save, "throttle-out.bin")
        self.assertEqual(hashlib.sha256(Path(final).read_bytes()).hexdigest(),
                         hashlib.sha256(data).hexdigest())
        mgr.shutdown()

    def test_no_range_single_stream(self):
        data = random.randbytes(600 * 1024)
        self.state.files["/norange.bin"] = data
        self.state.range_ok = False
        mgr, save = self.new_manager("norange")
        task = mgr.add(self.base + "/norange.bin", save_dir=save, connections=4)
        snap = self.wait_status(mgr, task.id, ("finished", "error"))
        self.assertEqual(snap["status"], "finished", snap.get("error"))
        self.assertFalse(snap["resumable"])
        final = os.path.join(save, "norange.bin")
        self.assertEqual(Path(final).read_bytes(), data)
        mgr.shutdown()

    def test_hls_master_and_merge(self):
        segs = [random.randbytes(100 * 1024 + i) for i in range(4)]
        for i, b in enumerate(segs):
            self.state.files[f"/hls/high/seg{i}.ts"] = b
        media = "#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:5\n"
        for i in range(4):
            media += f"#EXTINF:4.0,\nseg{i}.ts\n"
        media += "#EXT-X-ENDLIST\n"
        low = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=300000\nlow/index.m3u8\n"
        high = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=2000000\nhigh/index.m3u8\n"
        self.state.files["/hls/master.m3u8"] = (
            "#EXTM3U\n"
            "#EXT-X-STREAM-INF:BANDWIDTH=300000\nlow/index.m3u8\n"
            "#EXT-X-STREAM-INF:BANDWIDTH=2000000\nhigh/index.m3u8\n"
        ).encode()
        self.state.files["/hls/high/index.m3u8"] = media.encode()
        self.state.files["/hls/low/index.m3u8"] = b"#EXTM3U\n#EXT-X-ENDLIST\n"
        self.state.headers["/hls/master.m3u8"] = {"Content-Type": "application/vnd.apple.mpegurl"}
        self.state.headers["/hls/high/index.m3u8"] = {"Content-Type": "application/vnd.apple.mpegurl"}
        mgr, save = self.new_manager("hls")
        task = mgr.add(self.base + "/hls/master.m3u8", save_dir=save, connections=4,
                       filename="movie.mp4")
        snap = self.wait_status(mgr, task.id, ("finished", "error"), timeout=40)
        self.assertEqual(snap["status"], "finished", snap.get("error"))
        self.assertTrue(snap["filename"].endswith((".mp4", ".ts")))
        final = snap["finished_path"]
        self.assertTrue(os.path.exists(final))
        # 假数据无法被 ffmpeg 转封装，应回退为 .ts 且内容等于分片顺序拼接
        expected = b"".join(segs)
        self.assertEqual(Path(final).read_bytes(), expected)
        # 主列表选了高码率（包含 4 个分片）
        self.assertTrue(any(p == "/hls/high/index.m3u8" for p, _ in self.state.requests))
        mgr.shutdown()

    def test_session_restore(self):
        data = random.randbytes(1024 * 1024)
        self.state.files["/restore.bin"] = data
        self.state.rate = 150 * 1024
        home = tempfile.mkdtemp(prefix="dmini-home-restore-", dir=self.tmp)
        save = tempfile.mkdtemp(prefix="dmini-save-restore-", dir=self.tmp)
        mgr = DownloadManager(home=home)
        task = mgr.add(self.base + "/restore.bin", save_dir=save, connections=4)
        self.wait_status(mgr, task.id, ("downloading",))
        time.sleep(0.6)
        mgr.shutdown()
        self.state.rate = 0
        mgr2 = DownloadManager(home=home)
        snaps = mgr2.snapshots()
        self.assertEqual(len(snaps), 1)
        self.assertEqual(snaps[0]["status"], "paused")
        self.assertGreater(snaps[0]["downloaded"], 0)
        mgr2.resume(snaps[0]["id"])
        snap = self.wait_status(mgr2, snaps[0]["id"], ("finished", "error"))
        self.assertEqual(snap["status"], "finished", snap.get("error"))
        final = os.path.join(save, "restore.bin")
        self.assertEqual(hashlib.sha256(Path(final).read_bytes()).hexdigest(),
                         hashlib.sha256(data).hexdigest())
        mgr2.shutdown()

    def test_hls_pause_resume(self):
        segs = [random.randbytes(150 * 1024) for _ in range(4)]
        for i, b in enumerate(segs):
            self.state.files[f"/hls2/seg{i}.ts"] = b
        media = "#EXTM3U\n#EXT-X-VERSION:3\n"
        for i in range(4):
            media += f"#EXTINF:4.0,\nseg{i}.ts\n"
        media += "#EXT-X-ENDLIST\n"
        self.state.files["/hls2/index.m3u8"] = media.encode()
        self.state.rate = 25 * 1024
        mgr, save = self.new_manager("hlspause")
        task = mgr.add(self.base + "/hls2/index.m3u8", save_dir=save, connections=4,
                       filename="hls_out.mp4")
        self.wait_status(mgr, task.id, ("downloading",))
        time.sleep(0.8)
        mgr.pause(task.id)
        snap = self.wait_status(mgr, task.id, ("paused",), timeout=5)
        self.assertEqual(snap["status"], "paused")
        self.state.rate = 0
        mgr.resume(task.id)
        snap = self.wait_status(mgr, task.id, ("finished", "error"), timeout=30)
        self.assertEqual(snap["status"], "finished", snap.get("error"))
        self.assertTrue(os.path.exists(snap["finished_path"]))
        self.assertEqual(Path(snap["finished_path"]).read_bytes(), b"".join(segs))
        self.assertEqual(snap["parts_done"], 4)
        mgr.shutdown()

    def test_hls_reject_encrypted_and_live(self):
        base = "http://127.0.0.1/hls/"
        encrypted = ("#EXTM3U\n#EXT-X-KEY:METHOD=AES-128,URI=\"key.bin\"\n"
                     "#EXTINF:1.0,\na.ts\n#EXT-X-ENDLIST\n")
        with self.assertRaises(DownloadError) as ctx:
            parse_media_playlist(encrypted, base)
        self.assertIn("加密", str(ctx.exception))
        live = "#EXTM3U\n#EXTINF:1.0,\na.ts\n"
        with self.assertRaises(DownloadError) as ctx:
            parse_media_playlist(live, base)
        self.assertIn("直播", str(ctx.exception))
        ok = parse_media_playlist("#EXTM3U\n#EXT-X-KEY:METHOD=NONE\n#EXTINF:1,\na.ts\n#EXT-X-ENDLIST\n", base)
        self.assertEqual(ok["segments"], [base + "a.ts"])

    def test_human_size(self):
        self.assertEqual(human_size(0), "0 B")
        self.assertEqual(human_size(1024), "1.0 KB")
        self.assertEqual(human_size(1536), "1.5 KB")


if __name__ == "__main__":
    unittest.main(verbosity=2)