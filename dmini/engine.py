"""DMini 下载引擎（纯标准库，无第三方依赖）。

特性：
- HTTP/HTTPS 多线程分段下载（Range）
- 暂停 / 继续 / 断点续传 / 重启后恢复
- HLS (m3u8) 点播流下载与合并，检测到 ffmpeg 时自动转封装为 mp4
- 任务队列与最大同时任务数控制
"""

from __future__ import annotations

import http.client
import json
import os
import re
import shutil
import subprocess
import sys
import threading
import time
import uuid
from contextlib import contextmanager
from email.message import Message
from pathlib import Path
from urllib import request as urlrequest
from urllib.error import HTTPError, URLError
from urllib.parse import unquote, urljoin, urlparse

APP_NAME = "DMini"
VERSION = "1.0.0"
UA = (
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
    "(KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36 DMini/1.0"
)

CHUNK = 64 * 1024
MIN_SEG = 256 * 1024
ACTIVE_STATUSES = ("probing", "downloading")

STATUS_TEXT = {
    "queued": "排队中",
    "probing": "解析中",
    "downloading": "下载中",
    "paused": "已暂停",
    "finished": "已完成",
    "error": "出错",
}


class DownloadError(Exception):
    pass


class PauseRequested(Exception):
    pass


def human_size(n) -> str:
    if n is None:
        return "—"
    try:
        v = float(n)
    except (TypeError, ValueError):
        return "—"
    if v < 0:
        return "—"
    units = ["B", "KB", "MB", "GB", "TB"]
    for i, unit in enumerate(units):
        if v < 1024 or i == len(units) - 1:
            if unit == "B":
                return f"{int(v)} B"
            return f"{v:.1f} {unit}"
        v /= 1024.0
    return f"{v:.1f} TB"


def human_speed(n) -> str:
    if not n or n <= 0:
        return "0 B/s"
    return human_size(n) + "/s"


def human_eta(sec) -> str:
    if sec is None or sec < 0:
        return "—"
    sec = int(sec)
    if sec >= 3600:
        return f"{sec // 3600}:{(sec % 3600) // 60:02d}:{sec % 60:02d}"
    return f"{sec // 60:02d}:{sec % 60:02d}"


def config_home() -> Path:
    override = os.environ.get("DMINI_HOME")
    if override:
        return Path(override).expanduser()
    return Path.home() / ".dmini"


def _sanitize_filename(name: str) -> str:
    name = unquote(name or "").strip().strip('"').strip("'")
    name = re.sub(r'[<>:"/\\|?*\x00-\x1f]', "_", name)
    name = name.strip(" .")
    if not name:
        name = "download"
    if len(name) > 160:
        stem, ext = os.path.splitext(name)
        ext = ext[:16]
        name = stem[: 160 - len(ext)] + ext
    return name


def filename_from_url(url: str) -> str:
    path = unquote(urlparse(url).path or "")
    base = os.path.basename(path.rstrip("/"))
    return _sanitize_filename(base or "download")


def _unique_path(directory: str, filename: str) -> str:
    path = os.path.join(directory, filename)
    if not os.path.exists(path):
        return path
    stem, ext = os.path.splitext(filename)
    for i in range(1, 10000):
        cand = os.path.join(directory, f"{stem} ({i}){ext}")
        if not os.path.exists(cand):
            return cand
    return os.path.join(directory, f"{stem} ({uuid.uuid4().hex[:6]}){ext}")


def _filename_from_headers(url: str, headers) -> str:
    cd = headers.get("Content-Disposition") if headers else None
    if cd:
        msg = Message()
        msg["Content-Disposition"] = cd
        fn = msg.get_filename()
        if fn:
            return _sanitize_filename(fn)
    return filename_from_url(url)


def _request(url: str, headers: dict | None = None, timeout: float = 25.0):
    h = {
        "User-Agent": UA,
        "Accept": "*/*",
        "Accept-Encoding": "identity",
        "Connection": "close",
    }
    if headers:
        h.update(headers)
    req = urlrequest.Request(url, headers=h)
    return urlrequest.urlopen(req, timeout=timeout)


def _fetch_text(url: str, limit: int = 6 * 1024 * 1024, timeout: float = 25.0) -> str:
    with _request(url, timeout=timeout) as resp:
        data = resp.read(limit + 1)
    if len(data) > limit:
        raise DownloadError("播放列表过大")
    return data.decode("utf-8", "replace")


class ProbeInfo:
    __slots__ = ("url", "is_hls", "total_size", "supports_range", "filename", "content_type", "playlist_text")

    def __init__(self, url, is_hls, total_size, supports_range, filename, content_type, playlist_text=""):
        self.url = url
        self.is_hls = is_hls
        self.total_size = total_size
        self.supports_range = supports_range
        self.filename = filename
        self.content_type = content_type
        self.playlist_text = playlist_text


def probe(url: str) -> ProbeInfo:
    headers = {"Range": "bytes=0-0"}
    try:
        resp = _request(url, headers=headers)
    except HTTPError as e:
        if e.code == 416:
            # 部分服务器不支持 Range 探测，退回普通请求
            try:
                resp = _request(url)
            except HTTPError as e2:
                raise DownloadError(f"服务器返回 HTTP {e2.code}") from e2
        else:
            reason = ""
            try:
                reason = e.reason or ""
            except Exception:
                pass
            raise DownloadError(f"服务器返回 HTTP {e.code} {reason}".strip()) from e
    except URLError as e:
        raise DownloadError(f"网络错误：{getattr(e, 'reason', e)}") from e
    except (OSError, TimeoutError) as e:
        raise DownloadError(f"网络错误：{e}") from e

    with resp:
        status = getattr(resp, "status", resp.getcode())
        hdrs = resp.headers
        final_url = resp.geturl() or url
        ctype = (hdrs.get("Content-Type") or "").lower()
        fname = _filename_from_headers(final_url, hdrs)
        path_lower = urlparse(final_url).path.lower()

        if path_lower.endswith(".m3u8") or "mpegurl" in ctype:
            if status == 200:
                data = resp.read(6 * 1024 * 1024 + 1)
                if len(data) > 6 * 1024 * 1024:
                    raise DownloadError("播放列表过大")
                text = data.decode("utf-8", "replace")
            else:
                text = ""
            if not text:
                text = _fetch_text(final_url)
            return ProbeInfo(final_url, True, 0, False, fname, ctype, text)

        if status == 206:
            cr = hdrs.get("Content-Range", "") or ""
            m = re.search(r"/(\d+)\s*$", cr)
            total = int(m.group(1)) if m else 0
            if total > 0:
                return ProbeInfo(final_url, False, total, True, fname, ctype)
            # 总大小未知，按普通单流处理
            return ProbeInfo(final_url, False, 0, False, fname, ctype)

        # 200：服务器忽略了 Range
        total = 0
        cl = hdrs.get("Content-Length")
        if cl and cl.isdigit():
            total = int(cl)
        # 某些服务器 Accept-Ranges: bytes 但对我们的小探测返回 200，这里仍保守当作单流
        return ProbeInfo(final_url, False, total, False, fname, ctype)


# ---------------------------------------------------------------- HLS 解析

def _parse_attr_list(s: str) -> dict:
    out = {}
    for m in re.finditer(r'([A-Z0-9-]+)=("[^"]*"|[^,]*)', s):
        k = m.group(1)
        v = m.group(2).strip().strip('"')
        out[k] = v
    return out


def _resolve_hls(text: str, base_url: str) -> tuple[str, str]:
    """展开 master playlist，返回 (media_playlist_text, media_playlist_url)。"""
    for _ in range(4):
        stripped = text.lstrip()
        if not stripped.startswith("#EXTM3U"):
            raise DownloadError("不是有效的 m3u8 播放列表")
        if "#EXT-X-STREAM-INF" not in text:
            return text, base_url
        candidates = []
        lines = [ln.strip() for ln in text.splitlines()]
        for i, ln in enumerate(lines):
            if ln.startswith("#EXT-X-STREAM-INF"):
                attrs = _parse_attr_list(ln.split(":", 1)[1] if ":" in ln else "")
                bw = int(attrs.get("BANDWIDTH", "0") or 0)
                for j in range(i + 1, len(lines)):
                    nxt = lines[j].strip()
                    if not nxt or nxt.startswith("#"):
                        continue
                    candidates.append((bw, urljoin(base_url, nxt)))
                    break
        if not candidates:
            raise DownloadError("无法解析 m3u8 清晰度列表")
        candidates.sort(key=lambda x: x[0], reverse=True)
        base_url = candidates[0][1]
        text = _fetch_text(base_url)
    raise DownloadError("m3u8 嵌套层级过深")


def parse_media_playlist(text: str, base_url: str) -> dict:
    if "#EXT-X-ENDLIST" not in text:
        raise DownloadError("仅支持点播 HLS，直播流暂不支持")
    segments = []
    init_url = None
    for raw in text.splitlines():
        ln = raw.strip()
        if not ln:
            continue
        if ln.startswith("#EXT-X-KEY"):
            attrs = _parse_attr_list(ln.split(":", 1)[1] if ":" in ln else "")
            method = (attrs.get("METHOD") or "NONE").upper()
            if method != "NONE":
                raise DownloadError(f"HLS 加密流（{method}）暂不支持")
        elif ln.startswith("#EXT-X-MAP"):
            attrs = _parse_attr_list(ln.split(":", 1)[1] if ":" in ln else "")
            uri = attrs.get("URI")
            if uri:
                init_url = urljoin(base_url, uri)
        elif ln.startswith("#"):
            continue
        else:
            segments.append(urljoin(base_url, ln))
    if not segments:
        raise DownloadError("m3u8 中没有找到分片")
    return {"segments": segments, "init": init_url}


def find_ffmpeg() -> str | None:
    return shutil.which("ffmpeg")


# ---------------------------------------------------------------- 任务

class DownloadTask:
    def __init__(
        self,
        manager: "DownloadManager",
        url: str,
        save_dir: str,
        filename: str | None = None,
        connections: int = 8,
        task_id: str | None = None,
        created_at: float | None = None,
        start_paused: bool = False,
    ):
        self.manager = manager
        self.id = task_id or uuid.uuid4().hex[:12]
        self.url = url.strip()
        self.save_dir = os.path.abspath(os.path.expanduser(save_dir))
        self.connections = max(1, min(32, int(connections or 8)))
        self.custom_filename = bool(filename)
        self.filename = _sanitize_filename(filename) if filename else filename_from_url(self.url)
        self.created_at = created_at or time.time()

        self.kind = "http"
        self.status = "paused" if start_paused else "queued"
        self.total_size = 0
        self.downloaded = 0
        self.speed = 0.0
        self.eta = None
        self.error = ""
        self.resolved_url = ""
        self.supports_range = False
        self.resumable = True
        self.parts_done = 0
        self.parts_total = 0
        self.finished_path = ""
        self.content_type = ""

        self._lock = threading.RLock()
        self._pause = threading.Event()
        self._abort = threading.Event()
        self._thread: threading.Thread | None = None
        self._segments: list[dict] = []
        self._errors: list[str] = []
        self._active_resps: set = set()
        self._resp_lock = threading.Lock()
        self._removed = False

    # ---------- 基础属性
    @property
    def state_dir(self) -> str:
        return os.path.join(self.save_dir, ".dmini", self.id)

    @property
    def state_file(self) -> str:
        return os.path.join(self.state_dir, "state.json")

    def snapshot(self) -> dict:
        with self._lock:
            if self.kind == "hls":
                progress = (self.parts_done / self.parts_total) if self.parts_total else 0.0
            elif self.total_size > 0:
                progress = min(1.0, self.downloaded / self.total_size)
            else:
                progress = 0.0
            seg_progress = []
            if self.kind == "http" and self._segments:
                for i, seg in enumerate(self._segments):
                    exp = seg["end"] - seg["start"] + 1
                    if self.status == "finished":
                        seg_progress.append(1.0)
                        continue
                    p = os.path.join(self.state_dir, f"seg_{i:04d}.part")
                    try:
                        sz = os.path.getsize(p) if os.path.exists(p) else 0
                    except OSError:
                        sz = 0
                    seg_progress.append(max(0.0, min(1.0, sz / exp if exp > 0 else 0.0)))
            return {
                "id": self.id,
                "url": self.url,
                "save_dir": self.save_dir,
                "filename": self.filename,
                "connections": self.connections,
                "kind": self.kind,
                "status": self.status,
                "status_text": STATUS_TEXT.get(self.status, self.status),
                "total_size": self.total_size,
                "downloaded": self.downloaded,
                "speed": self.speed,
                "eta": self.eta,
                "error": self.error,
                "progress": progress,
                "seg_progress": seg_progress,
                "resumable": self.resumable,
                "supports_range": self.supports_range,
                "parts_done": self.parts_done,
                "parts_total": self.parts_total,
                "finished_path": self.finished_path,
                "created_at": self.created_at,
                "custom_filename": self.custom_filename,
            }

    def _set_status(self, status: str, error: str | None = None):
        with self._lock:
            self.status = status
            if error is not None:
                self.error = error
            if status in ("paused", "finished", "error", "queued"):
                self.speed = 0.0
                self.eta = None
        self.manager._task_changed(self)

    def _record_error(self, msg: str):
        with self._lock:
            if not self.error:
                self.error = msg
        self._errors.append(msg)
        self._abort.set()

    def _stop_requested(self) -> bool:
        return self._pause.is_set() or self._abort.is_set()

    def _close_active_responses(self):
        with self._resp_lock:
            resps = list(self._active_resps)
        for r in resps:
            try:
                r.close()
            except Exception:
                pass

    def request_pause(self):
        self._pause.set()
        self._close_active_responses()

    def request_abort(self):
        self._abort.set()
        self._close_active_responses()

    @contextmanager
    def _tracked_response(self, url: str, headers: dict | None = None, timeout: float = 30.0):
        resp = _request(url, headers=headers, timeout=timeout)
        with self._resp_lock:
            self._active_resps.add(resp)
        try:
            if self._stop_requested():
                resp.close()
                raise PauseRequested()
            yield resp
        finally:
            with self._resp_lock:
                self._active_resps.discard(resp)
            try:
                resp.close()
            except Exception:
                pass

    # ---------- 线程启动
    def start_thread(self, marked: bool = False):
        old = self._thread
        if old is not None and old.is_alive():
            return
        self._pause.clear()
        self._abort.clear()
        self._errors = []
        if not marked:
            self._set_status("probing", error="")
        else:
            with self._lock:
                self.status = "probing"
                self.speed = 0.0
                self.eta = None
        t = threading.Thread(target=self._run_wrapper, name=f"task-{self.id}", daemon=True)
        self._thread = t
        t.start()

    def _run_wrapper(self):
        try:
            self._run()
        except PauseRequested:
            with self._lock:
                self.speed = 0.0
                self.eta = None
                self.status = "paused"
        except DownloadError as e:
            self._set_status("error", error=str(e))
        except Exception as e:  # 兜底，避免线程静默崩溃
            self._set_status("error", error=f"未知错误：{e}")
        finally:
            with self._lock:
                self.speed = 0.0
                self.eta = None
                skip_save = self._removed or self.status == "finished"
            if not skip_save:
                self._save_state()
            with self._lock:
                if self._thread is threading.current_thread():
                    self._thread = None
            self.manager._on_task_thread_end(self)

    # ---------- 主流程
    def _run(self):
        if self._pause.is_set():
            raise PauseRequested()
        try:
            info = probe(self.url)
        except DownloadError as e:
            raise DownloadError(str(e)) from e

        self._check_pause()
        if self._removed:
            raise PauseRequested()
        with self._lock:
            self.resolved_url = info.url
            self.content_type = info.content_type
            if not self.custom_filename and info.filename:
                self.filename = info.filename

        if info.is_hls:
            self._run_hls(info)
        else:
            self._run_http(info)

    def _check_pause(self):
        if self._pause.is_set():
            raise PauseRequested()

    # ---------- 状态保存
    def _save_state(self):
        if self._removed:
            return
        try:
            os.makedirs(self.state_dir, exist_ok=True)
            data = {
                "version": 1,
                "id": self.id,
                "url": self.url,
                "resolved_url": self.resolved_url,
                "kind": self.kind,
                "filename": self.filename,
                "total_size": self.total_size,
                "supports_range": self.supports_range,
                "segments": self._segments,
                "parts_done": self.parts_done,
                "parts_total": self.parts_total,
            }
            tmp = self.state_file + ".tmp"
            with open(tmp, "w", encoding="utf-8") as f:
                json.dump(data, f, ensure_ascii=False)
            os.replace(tmp, self.state_file)
        except OSError:
            pass

    def _load_state(self) -> dict | None:
        try:
            with open(self.state_file, "r", encoding="utf-8") as f:
                return json.load(f)
        except (OSError, ValueError):
            return None

    def _wipe_parts(self):
        try:
            shutil.rmtree(self.state_dir, ignore_errors=True)
            parent = os.path.join(self.save_dir, ".dmini")
            if os.path.isdir(parent) and not os.listdir(parent):
                os.rmdir(parent)
        except OSError:
            pass

    def _recompute_downloaded(self):
        """供加载会话后恢复已下载量。"""
        total = 0
        state = self._load_state() or {}
        self.kind = state.get("kind", self.kind)
        self.total_size = int(state.get("total_size") or self.total_size or 0)
        self.supports_range = bool(state.get("supports_range", self.supports_range))
        self._segments = state.get("segments") or []
        self.parts_total = int(state.get("parts_total") or 0)
        if self.kind == "hls":
            hls_dir = os.path.join(self.state_dir, "hls")
            if os.path.isdir(hls_dir):
                files = [f for f in os.listdir(hls_dir) if f.endswith(".seg")]
                self.parts_done = len(files)
                total = sum(os.path.getsize(os.path.join(hls_dir, f)) for f in files)
        elif self._segments:
            for i, seg in enumerate(self._segments):
                p = os.path.join(self.state_dir, f"seg_{i:04d}.part")
                if os.path.exists(p):
                    exp = seg["end"] - seg["start"] + 1
                    total += min(os.path.getsize(p), exp)
        else:
            p = os.path.join(self.state_dir, "single.part")
            if os.path.exists(p):
                total = os.path.getsize(p)
        self.downloaded = total

    # ================================================= HTTP 多线程下载
    def _run_http(self, info: ProbeInfo):
        with self._lock:
            self.kind = "http"
            self.total_size = info.total_size
            self.supports_range = bool(info.supports_range and info.total_size > 0)

        if self.supports_range:
            self._run_http_segmented(info)
        else:
            self._run_http_single(info)

    def _plan_segments(self, total: int) -> list[dict]:
        n = max(1, min(self.connections, total // MIN_SEG))
        size, rem = divmod(total, n)
        segs = []
        start = 0
        for i in range(n):
            length = size + (1 if i < rem else 0)
            if length <= 0:
                break
            end = start + length - 1
            segs.append({"start": start, "end": end})
            start = end + 1
        return segs

    def _run_http_segmented(self, info: ProbeInfo):
        os.makedirs(self.state_dir, exist_ok=True)
        state = self._load_state()
        reuse = (
            state is not None
            and state.get("kind") == "http"
            and state.get("total_size") == self.total_size
            and bool(state.get("segments"))
        )
        if reuse:
            self._segments = [dict(s) for s in state["segments"]]
        else:
            self._wipe_parts()
            os.makedirs(self.state_dir, exist_ok=True)
            self._segments = self._plan_segments(self.total_size)
            self.downloaded = 0

        # 校验并统计已有分段
        downloaded = 0
        for i, seg in enumerate(self._segments):
            p = os.path.join(self.state_dir, f"seg_{i:04d}.part")
            exp = seg["end"] - seg["start"] + 1
            if os.path.exists(p):
                sz = os.path.getsize(p)
                if sz > exp:
                    os.remove(p)
                else:
                    downloaded += sz
        with self._lock:
            self.downloaded = downloaded
            self.resumable = True
            self.error = ""
        self._save_state()
        self._check_pause()
        self._set_status("downloading")

        threads: list[threading.Thread] = []
        for i, seg in enumerate(self._segments):
            part = os.path.join(self.state_dir, f"seg_{i:04d}.part")
            t = threading.Thread(
                target=self._segment_worker,
                args=(i, seg["start"], seg["end"], part),
                name=f"seg-{self.id}-{i}",
                daemon=True,
            )
            t.start()
            threads.append(t)

        self._monitor(threads, self.total_size)

        if self._errors:
            raise DownloadError(self._errors[0])
        self._check_pause()
        self._finish_segmented()

    def _segment_worker(self, idx: int, start: int, end: int, part_path: str):
        expected = end - start + 1
        try:
            existing = os.path.getsize(part_path) if os.path.exists(part_path) else 0
        except OSError:
            existing = 0
        if existing > expected:
            try:
                os.remove(part_path)
            except OSError:
                pass
            existing = 0
        pos = start + existing
        if pos > end:
            return

        attempts = 0
        while pos <= end and not self._stop_requested():
            try:
                headers = {"Range": f"bytes={pos}-{end}"}
                with self._tracked_response(self.resolved_url, headers=headers, timeout=30) as resp:
                    status = getattr(resp, "status", resp.getcode())
                    if status != 206:
                        raise DownloadError(f"服务器未返回分段数据（HTTP {status}）")
                    cr = resp.headers.get("Content-Range", "") or ""
                    m = re.match(r"bytes\s+(\d+)-", cr)
                    if m and int(m.group(1)) != pos:
                        raise DownloadError("服务器返回的分段范围不匹配")
                    with open(part_path, "ab") as f:
                        while pos <= end:
                            if self._stop_requested():
                                return
                            try:
                                chunk = resp.read(min(CHUNK, end - pos + 1))
                            except http.client.IncompleteRead as e:
                                chunk = e.partial or b""
                                if chunk:
                                    f.write(chunk)
                                    pos += len(chunk)
                                    with self._lock:
                                        self.downloaded += len(chunk)
                                break
                            if not chunk:
                                break
                            f.write(chunk)
                            pos += len(chunk)
                            with self._lock:
                                self.downloaded += len(chunk)
                            attempts = 0
                if pos > end:
                    return
                if self._stop_requested():
                    return
                # 提前 EOF，重试剩余部分
                attempts += 1
                if attempts >= 6:
                    raise DownloadError("连接中断，重试多次后仍失败")
                time.sleep(min(2.0, 0.4 * attempts))
            except DownloadError as e:
                if self._stop_requested():
                    return
                self._record_error(str(e))
                return
            except (HTTPError, URLError, OSError, TimeoutError, http.client.HTTPException) as e:
                if self._stop_requested():
                    return
                attempts += 1
                if attempts >= 6:
                    reason = getattr(e, "reason", e)
                    self._record_error(f"下载失败：{reason}")
                    return
                time.sleep(min(3.0, 0.5 * attempts))
            except Exception as e:
                # 暂停/取消时主动关闭连接可能触发底层异常（如 AttributeError），视为正常停止
                if self._stop_requested():
                    return
                attempts += 1
                if attempts >= 6:
                    self._record_error(f"下载失败：{e}")
                    return
                time.sleep(min(3.0, 0.5 * attempts))

    def _monitor(self, threads: list[threading.Thread], known_total: int):
        last_bytes = self.downloaded
        last_t = time.monotonic()
        ema = 0.0
        last_save = time.monotonic()
        while True:
            alive = [t for t in threads if t.is_alive()]
            if not alive:
                break
            now = time.monotonic()
            if self._pause.is_set() or self._abort.is_set():
                # 已主动关闭活跃连接，等待工作线程退出
                deadline = time.monotonic() + 3.0
                for t in threads:
                    t.join(max(0.0, deadline - time.monotonic()))
                break
            cur = self.downloaded
            dt = now - last_t
            if dt >= 0.3:
                inst = (cur - last_bytes) / dt
                if inst < 0:
                    inst = 0.0
                ema = inst if ema <= 0 else ema * 0.6 + inst * 0.4
                with self._lock:
                    self.speed = ema
                    if known_total > 0 and ema > 1:
                        self.eta = max(0.0, (known_total - cur) / ema)
                    else:
                        self.eta = None
                last_bytes = cur
                last_t = now
            if now - last_save >= 2.0:
                self._save_state()
                last_save = now
            time.sleep(0.2)
        # 线程全部结束，清零速度
        with self._lock:
            self.speed = 0.0

    def _finish_segmented(self):
        n = len(self._segments)
        parts = [os.path.join(self.state_dir, f"seg_{i:04d}.part") for i in range(n)]
        for p in parts:
            if not os.path.exists(p):
                raise DownloadError("分段文件缺失")
        os.makedirs(self.save_dir, exist_ok=True)
        final_path = _unique_path(self.save_dir, self.filename)
        tmp_final = final_path + ".dmini_merge"
        try:
            with open(tmp_final, "wb") as out:
                for p in parts:
                    with open(p, "rb") as src:
                        shutil.copyfileobj(src, out, length=1024 * 1024)
            os.replace(tmp_final, final_path)
        finally:
            if os.path.exists(tmp_final):
                try:
                    os.remove(tmp_final)
                except OSError:
                    pass
        self._finish_ok(final_path)

    def _finish_ok(self, path: str):
        with self._lock:
            self.finished_path = path
            self.filename = os.path.basename(path)
            self.downloaded = self.total_size if self.total_size > 0 else self.downloaded
            self.speed = 0.0
            self.eta = None
            self.error = ""
            self.status = "finished"
        self._wipe_parts()
        self.manager._task_changed(self)

    def _run_http_single(self, info: ProbeInfo):
        """服务器不支持 Range（或大小未知）：单连接顺序下载，不支持断点续传。"""
        os.makedirs(self.state_dir, exist_ok=True)
        self._wipe_parts()
        os.makedirs(self.state_dir, exist_ok=True)
        part = os.path.join(self.state_dir, "single.part")
        with self._lock:
            self.downloaded = 0
            self.total_size = info.total_size
            self.resumable = False
            self.supports_range = False
            self.error = ""
        self._set_status("downloading")

        last_bytes = 0
        last_t = time.monotonic()
        ema = 0.0
        attempts = 0
        while True:
            if self._stop_requested():
                raise PauseRequested()
            try:
                with self._tracked_response(self.resolved_url, timeout=30) as resp:
                    with open(part, "wb") as f:
                        while True:
                            if self._stop_requested():
                                resp.close()
                                raise PauseRequested()
                            try:
                                chunk = resp.read(CHUNK)
                            except http.client.IncompleteRead as e:
                                chunk = e.partial or b""
                                if chunk:
                                    f.write(chunk)
                                    with self._lock:
                                        self.downloaded += len(chunk)
                                break
                            if not chunk:
                                break
                            f.write(chunk)
                            with self._lock:
                                self.downloaded += len(chunk)
                            now = time.monotonic()
                            dt = now - last_t
                            if dt >= 0.3:
                                inst = max(0.0, (self.downloaded - last_bytes) / dt)
                                ema = inst if ema <= 0 else ema * 0.6 + inst * 0.4
                                with self._lock:
                                    self.speed = ema
                                    if self.total_size > 0 and ema > 1:
                                        self.eta = max(0.0, (self.total_size - self.downloaded) / ema)
                                    else:
                                        self.eta = None
                                last_bytes = self.downloaded
                                last_t = now
                            attempts = 0
                if self.total_size > 0 and self.downloaded < self.total_size:
                    attempts += 1
                    if attempts >= 5:
                        raise DownloadError("连接中断，重试多次后仍失败")
                    continue
                break
            except PauseRequested:
                raise
            except DownloadError:
                raise
            except (HTTPError, URLError, OSError, TimeoutError, http.client.HTTPException) as e:
                if self._stop_requested():
                    raise PauseRequested()
                attempts += 1
                if attempts >= 5:
                    raise DownloadError(f"下载失败：{getattr(e, 'reason', e)}")
                time.sleep(1.0)
            except Exception as e:
                if self._stop_requested():
                    raise PauseRequested()
                attempts += 1
                if attempts >= 5:
                    raise DownloadError(f"下载失败：{e}")
                time.sleep(1.0)

        if self._stop_requested():
            raise PauseRequested()
        os.makedirs(self.save_dir, exist_ok=True)
        final_path = _unique_path(self.save_dir, self.filename)
        tmp_final = final_path + ".dmini_merge"
        shutil.move(part, tmp_final)
        os.replace(tmp_final, final_path)
        if self.total_size <= 0:
            with self._lock:
                self.total_size = self.downloaded
        self._finish_ok(final_path)

    # ================================================= HLS 下载
    def _run_hls(self, info: ProbeInfo):
        with self._lock:
            self.kind = "hls"
            self.resumable = True
            self.supports_range = False
            self.total_size = 0
            self.speed = 0.0
            self.eta = None
            self.error = ""
        text, base_url = _resolve_hls(info.playlist_text, info.url)
        media = parse_media_playlist(text, base_url)
        segments: list[str] = media["segments"]
        init_url: str | None = media["init"]
        ffmpeg = find_ffmpeg()

        hls_dir = os.path.join(self.state_dir, "hls")
        os.makedirs(hls_dir, exist_ok=True)

        state = self._load_state()
        reuse = (
            state is not None
            and state.get("kind") == "hls"
            and state.get("parts_total") == len(segments)
        )
        if not reuse:
            shutil.rmtree(hls_dir, ignore_errors=True)
            os.makedirs(hls_dir, exist_ok=True)

        # 输出文件名与扩展名
        if self.custom_filename:
            base_name, ext = os.path.splitext(self.filename)
            if not ext:
                ext = ".mp4" if (init_url or ffmpeg) else ".ts"
            out_name = base_name + ext
        else:
            stem = os.path.splitext(self.filename)[0]
            stem = _sanitize_filename(stem or "video")
            out_name = stem + (".mp4" if (init_url or ffmpeg) else ".ts")
        with self._lock:
            self.filename = out_name
            self.parts_total = len(segments)
            self.parts_done = 0
            self.downloaded = 0
        self._save_state()
        self._check_pause()
        self._set_status("downloading")

        # 并发下载分片
        next_idx = 0
        idx_lock = threading.Lock()
        hls_errors: list[str] = []

        def worker():
            nonlocal next_idx
            while True:
                if self._stop_requested():
                    return
                with idx_lock:
                    idx = next_idx
                    if idx >= len(segments):
                        return
                    next_idx += 1
                seg_path = os.path.join(hls_dir, f"{idx:05d}.seg")
                if os.path.exists(seg_path) and os.path.getsize(seg_path) > 0:
                    with self._lock:
                        self.parts_done += 1
                        self.downloaded += os.path.getsize(seg_path)
                    continue
                ok = self._download_hls_segment(segments[idx], seg_path)
                if not ok:
                    return
                with self._lock:
                    self.parts_done += 1

        n_workers = max(1, min(self.connections, 32, len(segments)))
        threads = [threading.Thread(target=worker, name=f"hls-{self.id}-{i}", daemon=True) for i in range(n_workers)]
        for t in threads:
            t.start()

        last_bytes = 0
        last_t = time.monotonic()
        ema = 0.0
        last_save = time.monotonic()
        while True:
            alive = [t for t in threads if t.is_alive()]
            if not alive:
                break
            if self._pause.is_set() or self._abort.is_set():
                deadline = time.monotonic() + 3.0
                for t in threads:
                    t.join(max(0.0, deadline - time.monotonic()))
                break
            now = time.monotonic()
            dt = now - last_t
            if dt >= 0.3:
                cur = self.downloaded
                inst = max(0.0, (cur - last_bytes) / dt)
                ema = inst if ema <= 0 else ema * 0.6 + inst * 0.4
                with self._lock:
                    self.speed = ema
                    self.eta = None
                last_bytes = cur
                last_t = now
            if now - last_save >= 2.0:
                self._save_state()
                last_save = now
            time.sleep(0.2)
        with self._lock:
            self.speed = 0.0

        with self._lock:
            err = self.error
        if err:
            raise DownloadError(err)
        self._check_pause()

        # 合并分片
        with self._lock:
            self.parts_done = len(segments)
        os.makedirs(self.save_dir, exist_ok=True)
        base_final = _unique_path(self.save_dir, out_name)
        if init_url:
            init_path = os.path.join(self.state_dir, "init.mp4")
            if not (os.path.exists(init_path) and os.path.getsize(init_path) > 0):
                self._download_hls_segment(init_url, init_path, field_name="init")
            merged_tmp = base_final + ".dmini_merge"
            with open(merged_tmp, "wb") as out:
                with open(init_path, "rb") as f:
                    shutil.copyfileobj(f, out, 1024 * 1024)
                for i in range(len(segments)):
                    p = os.path.join(hls_dir, f"{i:05d}.seg")
                    with open(p, "rb") as f:
                        shutil.copyfileobj(f, out, 1024 * 1024)
            os.replace(merged_tmp, base_final)
            self._finish_ok(base_final)
            return

        ts_tmp = os.path.join(self.state_dir, "merged.ts")
        with open(ts_tmp, "wb") as out:
            for i in range(len(segments)):
                p = os.path.join(hls_dir, f"{i:05d}.seg")
                if not os.path.exists(p):
                    raise DownloadError("HLS 分片缺失")
                with open(p, "rb") as f:
                    shutil.copyfileobj(f, out, 1024 * 1024)

        final_path = base_final
        if ffmpeg and final_path.lower().endswith(".mp4"):
            tmp_mp4 = final_path + ".remux.mp4"
            ok = False
            try:
                cmd = [
                    ffmpeg, "-y", "-hide_banner", "-loglevel", "error",
                    "-i", ts_tmp, "-c", "copy", "-movflags", "+faststart", tmp_mp4,
                ]
                kwargs = {}
                if sys.platform == "win32":
                    kwargs["creationflags"] = getattr(subprocess, "CREATE_NO_WINDOW", 0)
                proc = subprocess.run(cmd, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
                                      timeout=900, **kwargs)
                if proc.returncode == 0 and os.path.exists(tmp_mp4) and os.path.getsize(tmp_mp4) > 0:
                    # 若 base_final 已存在（并发情况），改名
                    if os.path.exists(final_path):
                        final_path = _unique_path(self.save_dir, out_name)
                    os.replace(tmp_mp4, final_path)
                    ok = True
                    with self._lock:
                        self.downloaded = os.path.getsize(final_path)
                        self.total_size = self.downloaded
            except Exception:
                ok = False
            finally:
                if os.path.exists(tmp_mp4):
                    try:
                        os.remove(tmp_mp4)
                    except OSError:
                        pass
            if not ok:
                # 转封装失败：保留 .ts
                ts_final = _unique_path(self.save_dir, os.path.splitext(out_name)[0] + ".ts")
                shutil.move(ts_tmp, ts_final)
                final_path = ts_final
        else:
            if os.path.exists(final_path):
                final_path = _unique_path(self.save_dir, out_name)
            shutil.move(ts_tmp, final_path)

        with self._lock:
            self.total_size = max(self.total_size, os.path.getsize(final_path))
            self.downloaded = self.total_size
        self._finish_ok(final_path)

    def _download_hls_segment(self, url: str, path: str, field_name: str = "seg") -> bool:
        tmp = path + ".tmp"
        attempts = 0
        while not self._stop_requested():
            try:
                with self._tracked_response(url, timeout=30) as resp:
                    with open(tmp, "wb") as f:
                        while True:
                            if self._stop_requested():
                                try:
                                    os.remove(tmp)
                                except OSError:
                                    pass
                                return False
                            chunk = resp.read(CHUNK)
                            if not chunk:
                                break
                            f.write(chunk)
                            with self._lock:
                                self.downloaded += len(chunk)
                os.replace(tmp, path)
                return True
            except Exception as e:
                try:
                    if os.path.exists(tmp):
                        os.remove(tmp)
                except OSError:
                    pass
                if self._stop_requested():
                    return False
                attempts += 1
                if attempts >= 6:
                    reason = getattr(e, "reason", e)
                    msg = f"HLS 分片下载失败：{reason}"
                    if field_name == "init":
                        msg = f"HLS 初始化分片下载失败：{reason}"
                    self._record_error(msg)
                    return False
                time.sleep(min(3.0, 0.5 * attempts))
        return False


# ---------------------------------------------------------------- 管理器

DEFAULT_CONFIG = {
    "save_dir": str(Path.home() / "Downloads"),
    "connections": 8,
    "max_concurrent": 2,
}


class DownloadManager:
    def __init__(self, home: str | Path | None = None):
        self.home = Path(home) if home else config_home()
        self.home.mkdir(parents=True, exist_ok=True)
        self.config_file = self.home / "config.json"
        self.session_file = self.home / "tasks.json"
        self._lock = threading.RLock()
        self._save_lock = threading.Lock()
        self._tasks: dict[str, DownloadTask] = {}
        self.config = dict(DEFAULT_CONFIG)
        self._load_config()
        self._load_session()
        self._schedule_pending = False
        self._scheduler_timer: threading.Timer | None = None

    # ---------- 配置
    def _load_config(self):
        try:
            with open(self.config_file, "r", encoding="utf-8") as f:
                data = json.load(f)
            if isinstance(data, dict):
                for k in DEFAULT_CONFIG:
                    if k in data:
                        self.config[k] = data[k]
        except (OSError, ValueError):
            pass
        self.config["connections"] = max(1, min(32, int(self.config.get("connections", 8) or 8)))
        self.config["max_concurrent"] = max(1, min(10, int(self.config.get("max_concurrent", 2) or 2)))
        self.config["save_dir"] = str(Path(self.config.get("save_dir") or DEFAULT_CONFIG["save_dir"]).expanduser())

    def save_config(self, **kwargs):
        with self._lock:
            for k, v in kwargs.items():
                if k in DEFAULT_CONFIG and v is not None:
                    self.config[k] = v
            self.config["connections"] = max(1, min(32, int(self.config["connections"])))
            self.config["max_concurrent"] = max(1, min(10, int(self.config["max_concurrent"])))
            self.config["save_dir"] = os.path.abspath(os.path.expanduser(str(self.config["save_dir"])))
            try:
                tmp = str(self.config_file) + ".tmp"
                with open(tmp, "w", encoding="utf-8") as f:
                    json.dump(self.config, f, ensure_ascii=False, indent=2)
                os.replace(tmp, self.config_file)
            except OSError:
                pass
            return dict(self.config)

    # ---------- 会话持久化
    def _load_session(self):
        try:
            with open(self.session_file, "r", encoding="utf-8") as f:
                data = json.load(f)
        except (OSError, ValueError):
            return
        items = data.get("tasks") if isinstance(data, dict) else None
        if not isinstance(items, list):
            return
        restored: list[DownloadTask] = []
        for item in items[:200]:
            try:
                url = item.get("url")
                save_dir = item.get("save_dir")
                if not url or not save_dir:
                    continue
                t = DownloadTask(
                    self,
                    url=url,
                    save_dir=save_dir,
                    filename=item.get("filename"),
                    connections=item.get("connections", self.config["connections"]),
                    task_id=item.get("id"),
                    created_at=item.get("created_at"),
                    start_paused=True,
                )
                t.custom_filename = bool(item.get("custom_filename"))
                status = item.get("status") or "paused"
                if status in ("probing", "downloading", "queued"):
                    status = "paused"
                t.status = status
                t.kind = item.get("kind", "http")
                t.finished_path = item.get("finished_path") or ""
                t.error = item.get("error") or ""
                t.total_size = int(item.get("total_size") or 0)
                t.downloaded = int(item.get("downloaded") or 0)
                t.supports_range = bool(item.get("supports_range"))
                t.resumable = bool(item.get("resumable", True))
                if status != "finished":
                    t._recompute_downloaded()
                restored.append(t)
            except Exception:
                continue
        for t in restored:
            self._tasks[t.id] = t

    def _save_session(self):
        with self._save_lock:
            try:
                with self._lock:
                    tasks = list(self._tasks.values())
                # 按创建时间倒序，最多保存 100 条
                tasks.sort(key=lambda t: t.created_at, reverse=True)
                data = {"version": 1, "tasks": [t.snapshot() for t in tasks[:100]]}
                # 只保留必要字段，去掉易失数据
                keep = ("id", "url", "save_dir", "filename", "connections", "kind", "status",
                        "total_size", "downloaded", "supports_range", "resumable", "created_at",
                        "finished_path", "error", "custom_filename")
                for item in data["tasks"]:
                    for k in list(item.keys()):
                        if k not in keep:
                            item.pop(k, None)
                tmp = str(self.session_file) + ".tmp"
                with open(tmp, "w", encoding="utf-8") as f:
                    json.dump(data, f, ensure_ascii=False)
                os.replace(tmp, self.session_file)
            except OSError:
                pass

    # ---------- 调度
    def _task_changed(self, task: DownloadTask):
        # 状态变化时落盘（节流：只在非高频状态写入）
        self._save_session()

    def _active_count(self) -> int:
        with self._lock:
            n = 0
            for t in self._tasks.values():
                if t.status in ACTIVE_STATUSES:
                    n += 1
            return n

    def _on_task_thread_end(self, task: DownloadTask):
        self._save_session()
        self._schedule()

    def _schedule(self):
        to_start = []
        with self._lock:
            limit = int(self.config.get("max_concurrent", 2) or 2)
            active = sum(1 for t in self._tasks.values() if t.status in ACTIVE_STATUSES)
            if active >= limit:
                return
            queued = sorted(
                [t for t in self._tasks.values() if t.status == "queued"],
                key=lambda t: t.created_at,
            )
            for t in queued[: limit - active]:
                # 上一个线程若尚未完全退出（极短的收尾窗口），保持排队，等其结束时再调度
                if t._thread is not None and t._thread.is_alive():
                    continue
                with t._lock:
                    t._pause.clear()
                    t._abort.clear()
                    t._errors = []
                    t.error = ""
                    t.status = "probing"
                    t.speed = 0.0
                    t.eta = None
                to_start.append(t)
        for t in to_start:
            t.start_thread(marked=True)
        if to_start:
            self._save_session()

    # ---------- 对外 API
    def add(self, url: str, save_dir: str | None = None, filename: str | None = None,
            connections: int | None = None, start: bool = True) -> DownloadTask:
        url = (url or "").strip()
        if not re.match(r"^https?://", url, re.I):
            raise ValueError("仅支持 http / https 链接")
        save_dir = os.path.abspath(os.path.expanduser(save_dir or self.config["save_dir"]))
        try:
            os.makedirs(save_dir, exist_ok=True)
        except OSError as e:
            raise ValueError(f"无法创建保存目录：{e}") from e
        if not os.access(save_dir, os.W_OK):
            raise ValueError(f"保存目录不可写：{save_dir}")
        conns = connections if connections is not None else self.config["connections"]
        task = DownloadTask(
            self, url=url, save_dir=save_dir, filename=filename,
            connections=conns, start_paused=not start,
        )
        with self._lock:
            self._tasks[task.id] = task
        self._save_session()
        if start:
            self._schedule()
        return task

    def get(self, task_id: str) -> DownloadTask | None:
        with self._lock:
            return self._tasks.get(task_id)

    def snapshots(self) -> list[dict]:
        with self._lock:
            tasks = list(self._tasks.values())
        tasks.sort(key=lambda t: t.created_at, reverse=True)
        return [t.snapshot() for t in tasks]

    def pause(self, task_id: str):
        t = self.get(task_id)
        if not t:
            return
        with t._lock:
            if t.status == "queued":
                t._pause.set()
                t.status = "paused"
            elif t.status in ACTIVE_STATUSES:
                t.request_pause()
        self._save_session()

    def resume(self, task_id: str):
        t = self.get(task_id)
        if not t:
            return
        with t._lock:
            if t.status not in ("paused", "error"):
                return
            t._pause.clear()
            t._abort.clear()
            t._errors = []
            t.error = ""
            if t.kind == "http" and t.status == "error":
                # 出错后重试：保留可分段的已下载部分，由 _run 中的校验逻辑决定是否复用
                pass
            t.status = "queued"
        self._save_session()
        self._schedule()

    def remove(self, task_id: str, delete_file: bool = False) -> bool:
        t = self.get(task_id)
        if not t:
            return False
        was_active = t.status in ACTIVE_STATUSES or (t._thread is not None and t._thread.is_alive())
        with t._lock:
            t._removed = True
            t.request_abort()
        thread = t._thread
        if was_active and thread is not None and thread.is_alive():
            thread.join(timeout=3.0)
        with self._lock:
            self._tasks.pop(task_id, None)
        # 清理临时文件
        try:
            shutil.rmtree(t.state_dir, ignore_errors=True)
            parent = os.path.join(t.save_dir, ".dmini")
            if os.path.isdir(parent) and not os.listdir(parent):
                os.rmdir(parent)
        except OSError:
            pass
        if delete_file and t.finished_path:
            try:
                if os.path.isfile(t.finished_path):
                    os.remove(t.finished_path)
            except OSError:
                pass
        self._save_session()
        self._schedule()
        return True

    def resume_all(self):
        with self._lock:
            ids = [t.id for t in self._tasks.values() if t.status == "paused"]
        for tid in ids:
            self.resume(tid)

    def pause_all(self):
        with self._lock:
            ids = [t.id for t in self._tasks.values() if t.status in ACTIVE_STATUSES or t.status == "queued"]
        for tid in ids:
            self.pause(tid)

    def shutdown(self):
        with self._lock:
            active = [t for t in self._tasks.values() if t.status in ACTIVE_STATUSES]
        for t in active:
            t.request_pause()
        for t in active:
            thread = t._thread
            if thread is not None and thread.is_alive():
                thread.join(timeout=2.0)
            with t._lock:
                if t.status in ACTIVE_STATUSES:
                    t.status = "paused"
                    t.speed = 0.0
                    t.eta = None
            t._save_state()
        self._save_session()