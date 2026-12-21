"""DMini 桌面图形界面（Tkinter，纯标准库）。"""

from __future__ import annotations

import os
import re
import subprocess
import sys
import time
import tkinter as tk
import tkinter.font as tkfont
from tkinter import filedialog, messagebox, ttk

from .engine import (
    DownloadManager,
    human_eta,
    human_size,
    human_speed,
    VERSION,
)

# ---------------- 配色 ----------------
BG = "#0f141d"
PANEL = "#151c28"
CARD = "#1a2231"
CARD_SEL = "#22314a"
BORDER = "#263248"
BORDER_SEL = "#4b8bff"
TEXT = "#eef3fb"
MUTED = "#8d9bb2"
FAINT = "#5c6b82"
ACCENT = "#4b8bff"
ACCENT_HOVER = "#5f9aff"
GREEN = "#35d39a"
AMBER = "#ffb454"
RED = "#ff6b6b"
RED_SOFT = "#ff9a9a"
INPUT_BG = "#0e1520"
GHOST = "#1e2838"
GHOST_HOVER = "#283549"

CARD_H = 108
GAP = 10
TOP_PAD = 10

# 高 DPI 缩放系数（Windows 125%/150%/200% 下保持清晰且尺寸协调）
UI_SCALE = 1.0


def _s(v: float) -> int:
    return int(round(v * UI_SCALE))


def enable_windows_dpi_awareness() -> None:
    """在创建 Tk 窗口前声明 Per-Monitor V2 DPI 感知，避免 Windows 位图拉伸导致界面发虚。"""
    if not sys.platform.startswith("win"):
        return
    try:
        import ctypes
        # PER_MONITOR_AWARE_V2 = -4
        if hasattr(ctypes.windll.user32, "SetProcessDpiAwarenessContext"):
            if ctypes.windll.user32.SetProcessDpiAwarenessContext(ctypes.c_void_p(-4)):
                return
        try:
            ctypes.windll.shcore.SetProcessDpiAwareness(2)  # PROCESS_PER_MONITOR_DPI_AWARE
            return
        except Exception:
            pass
        ctypes.windll.user32.SetProcessDPIAware()
    except Exception:
        pass


def resource_path(rel: str) -> str:
    base = getattr(sys, "_MEIPASS", None)
    if base:
        return os.path.join(base, rel)
    return os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), rel)


def open_path(path: str):
    if sys.platform.startswith("win"):
        os.startfile(path)  # type: ignore[attr-defined]
    elif sys.platform == "darwin":
        subprocess.Popen(["open", path])
    else:
        subprocess.Popen(["xdg-open", path], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)


class App(tk.Tk):
    def __init__(self):
        enable_windows_dpi_awareness()
        super().__init__()
        global UI_SCALE
        dpi = float(self.winfo_fpixels("1i"))
        UI_SCALE = max(1.0, dpi / 96.0)
        self.scale = UI_SCALE
        self._s = _s
        try:
            self.tk.call("tk", "scaling", dpi / 72.0)
        except tk.TclError:
            pass
        self.manager = DownloadManager()
        self.snapshots: list[dict] = []
        self.selected_id: str | None = None
        self._cards: dict[str, dict] = {}
        self._order: list[str] = []
        self._sig = None
        self._action_sig = None
        self._dialog_new = None
        self._dialog_settings = None
        self._closing = False

        self.title("DMini · 电脑下载器")
        self.geometry(f"{_s(1080)}x{_s(700)}")
        self.minsize(_s(900), _s(600))
        self.configure(bg=BG)

        self._load_icon()
        self._setup_fonts()
        self._setup_style()
        self._build_ui()
        self._bind_keys()

        self.protocol("WM_DELETE_WINDOW", self._on_close)
        self.after(100, self._tick)

    # ---------------- 初始化 ----------------
    def _load_icon(self):
        try:
            icon = resource_path(os.path.join("assets", "icon.png"))
            if os.path.exists(icon):
                self._icon_img = tk.PhotoImage(file=icon)
                self.iconphoto(True, self._icon_img)
                self._icon_small = self._icon_img.subsample(7, 7)
        except tk.TclError:
            pass

    def _setup_fonts(self):
        families = set(tkfont.families(self))
        preferred = ["Microsoft YaHei UI", "Microsoft YaHei", "PingFang SC", "Noto Sans CJK SC",
                     "Source Han Sans SC", "WenQuanYi Micro Hei", "DejaVu Sans"]
        fam = "TkDefaultFont"
        for name in preferred:
            if name in families:
                fam = name
                break
        self.family = fam
        self.f_title = tkfont.Font(family=fam, size=20, weight="bold")
        self.f_subtitle = tkfont.Font(family=fam, size=9)
        self.f_name = tkfont.Font(family=fam, size=12, weight="bold")
        self.f_status = tkfont.Font(family=fam, size=10, weight="bold")
        self.f_sub = tkfont.Font(family=fam, size=10)
        self.f_small = tkfont.Font(family=fam, size=9)
        self.f_btn = tkfont.Font(family=fam, size=10)
        self.f_btn_bold = tkfont.Font(family=fam, size=10, weight="bold")
        self.f_empty = tkfont.Font(family=fam, size=15, weight="bold")
        self.f_dialog_title = tkfont.Font(family=fam, size=14, weight="bold")

    def _setup_style(self):
        style = ttk.Style(self)
        try:
            style.theme_use("clam")
        except tk.TclError:
            pass
        style.configure(
            "D.Vertical.TScrollbar",
            gripcount=0,
            background="#2c394e",
            darkcolor="#2c394e",
            lightcolor="#2c394e",
            troughcolor=BG,
            bordercolor=BG,
            arrowcolor=MUTED,
            relief="flat",
            arrowsize=12,
        )
        style.map("D.Vertical.TScrollbar", background=[("active", "#3b4c66")])

    def _make_button(self, parent, text, command, kind="ghost", font=None, padx=14, pady=7):
        if kind == "accent":
            bg, fg, hover = ACCENT, "#ffffff", ACCENT_HOVER
        elif kind == "danger":
            bg, fg, hover = "#2c1d24", "#ff9a9a", "#3a2229"
        else:
            bg, fg, hover = GHOST, "#dbe5f5", GHOST_HOVER
        btn = tk.Button(
            parent, text=text, command=command, font=font or self.f_btn,
            bg=bg, fg=fg, activebackground=hover, activeforeground=fg,
            relief="flat", bd=0, highlightthickness=0, padx=_s(padx), pady=_s(pady),
            cursor="hand2", disabledforeground="#56637a",
        )

        def on_enter(_):
            if str(btn["state"]) != "disabled":
                btn.configure(bg=hover)

        def on_leave(_):
            btn.configure(bg=bg)

        btn.bind("<Enter>", on_enter)
        btn.bind("<Leave>", on_leave)
        return btn

    def _build_ui(self):
        # 顶部标题栏
        header = tk.Frame(self, bg=BG)
        header.pack(fill="x", padx=_s(28), pady=(_s(20), _s(6)))
        left = tk.Frame(header, bg=BG)
        left.pack(side="left")
        if hasattr(self, "_icon_small"):
            tk.Label(left, image=self._icon_small, bg=BG).pack(side="left", padx=(0, _s(12)))
        tbox = tk.Frame(left, bg=BG)
        tbox.pack(side="left")
        tk.Label(tbox, text="DMini", font=self.f_title, fg=TEXT, bg=BG).pack(anchor="w")
        tk.Label(tbox, text="多线程下载器 · 电脑版", font=self.f_subtitle, fg=MUTED, bg=BG).pack(anchor="w")
        self.btn_settings = self._make_button(header, "设置", self._open_settings)
        self.btn_settings.pack(side="right")

        # 工具栏
        toolbar = tk.Frame(self, bg=BG)
        toolbar.pack(fill="x", padx=_s(28), pady=(_s(8), _s(10)))
        self.btn_new = self._make_button(toolbar, "＋  新建下载", self._open_new, kind="accent", font=self.f_btn_bold, padx=16, pady=8)
        self.btn_new.pack(side="left")
        self.btn_resume = self._make_button(toolbar, "继续", self._resume_selected)
        self.btn_resume.pack(side="left", padx=(_s(10), 0))
        self.btn_pause = self._make_button(toolbar, "暂停", self._pause_selected)
        self.btn_pause.pack(side="left", padx=(_s(8), 0))
        self.btn_delete = self._make_button(toolbar, "删除", self._delete_selected)
        self.btn_delete.pack(side="left", padx=(_s(8), 0))
        self.btn_folder = self._make_button(toolbar, "打开目录", self._open_default_folder)
        self.btn_folder.pack(side="left", padx=(_s(8), 0))
        self.lbl_summary = tk.Label(toolbar, text="", bg=BG, fg=MUTED, font=self.f_small)
        self.lbl_summary.pack(side="right")

        # 底部状态栏
        statusbar = tk.Frame(self, bg=PANEL, height=_s(38))
        statusbar.pack(side="bottom", fill="x")
        statusbar.pack_propagate(False)
        self.lbl_dir = tk.Label(statusbar, text="", bg=PANEL, fg=MUTED, font=self.f_small, anchor="w")
        self.lbl_dir.pack(side="left", padx=_s(28), pady=_s(8))
        self.lbl_version = tk.Label(statusbar, text=f"v{VERSION} · 纯本地运行", bg=PANEL, fg=FAINT, font=self.f_small)
        self.lbl_version.pack(side="right", padx=_s(28), pady=_s(8))

        # 任务列表
        list_frame = tk.Frame(self, bg=BG)
        list_frame.pack(fill="both", expand=True, padx=(_s(18), _s(8)), pady=(0, _s(6)))
        self.canvas = tk.Canvas(list_frame, bg=BG, highlightthickness=0, bd=0, yscrollincrement=_s(16))
        self.scrollbar = ttk.Scrollbar(list_frame, orient="vertical", command=self.canvas.yview,
                                       style="D.Vertical.TScrollbar")
        self.canvas.configure(yscrollcommand=self.scrollbar.set)
        self.canvas.pack(side="left", fill="both", expand=True)
        self.scrollbar.pack(side="right", fill="y")

        self.canvas.bind("<Button-1>", self._on_click)
        self.canvas.bind("<Double-Button-1>", self._on_double_click)
        self.canvas.bind("<Button-3>", self._on_right_click)
        self.canvas.bind("<MouseWheel>", self._on_mousewheel)
        self.canvas.bind("<Button-4>", self._on_mousewheel)
        self.canvas.bind("<Button-5>", self._on_mousewheel)
        self.canvas.bind("<Configure>", lambda e: setattr(self, "_sig", None))
        self.bind("<MouseWheel>", self._on_mousewheel)
        self.bind("<Button-4>", self._on_mousewheel)
        self.bind("<Button-5>", self._on_mousewheel)

        self._update_summary()
        self._update_actions()

    def _bind_keys(self):
        self.bind("<Control-n>", lambda e: self._open_new())
        self.bind("<Control-N>", lambda e: self._open_new())
        self.bind("<Escape>", lambda e: self._clear_selection())

    # ---------------- 定时刷新 ----------------
    def _tick(self):
        if self._closing:
            return
        try:
            self.snapshots = self.manager.snapshots()
            self._render()
            self._update_summary()
            self._update_actions()
        except tk.TclError:
            return
        self.after(200, self._tick)

    def _selected_snapshot(self):
        for s in self.snapshots:
            if s["id"] == self.selected_id:
                return s
        return None

    def _update_summary(self):
        speed = sum(s["speed"] for s in self.snapshots if s["status"] == "downloading")
        active = sum(1 for s in self.snapshots if s["status"] in ("probing", "downloading"))
        limit = self.manager.config.get("max_concurrent", 2)
        self.lbl_summary.configure(
            text=f"总速度 {human_speed(speed)}   ·   进行中 {active}/{limit}   ·   共 {len(self.snapshots)} 个任务"
        )
        self.lbl_dir.configure(text=f"保存目录：{self.manager.config.get('save_dir', '')}")

    def _update_actions(self):
        sel = self._selected_snapshot()
        st = sel["status"] if sel else None
        can_resume = st in ("paused", "error")
        can_pause = st in ("queued", "probing", "downloading")
        can_delete = bool(sel)
        sig = (can_resume, can_pause, can_delete)
        if sig == self._action_sig:
            return
        self._action_sig = sig
        self.btn_resume.configure(state="normal" if can_resume else "disabled")
        self.btn_pause.configure(state="normal" if can_pause else "disabled")
        self.btn_delete.configure(state="normal" if can_delete else "disabled")

    # ---------------- Canvas 绘制 ----------------
    @staticmethod
    def _rr_points(x1, y1, x2, y2, r):
        if x2 <= x1 or y2 <= y1:
            return [x1, y1, x2, y1, x2, y2, x1, y2]
        r = max(0.0, min(r, (x2 - x1) / 2.0, (y2 - y1) / 2.0))
        return [
            x1 + r, y1, x2 - r, y1, x2, y1, x2, y1 + r,
            x2, y2 - r, x2, y2, x2 - r, y2, x1 + r, y2,
            x1, y2, x1, y2 - r, x1, y1 + r, x1, y1,
        ]

    def _rr(self, x1, y1, x2, y2, r, **kwargs):
        return self.canvas.create_polygon(self._rr_points(x1, y1, x2, y2, r),
                                          smooth=True, splinesteps=12, **kwargs)

    def _fit(self, text: str, maxw: float, font: tkfont.Font) -> str:
        text = text or ""
        if maxw <= 10:
            return "…"
        if font.measure(text) <= maxw:
            return text
        lo, hi = 0, len(text)
        while lo < hi:
            mid = (lo + hi + 1) // 2
            if font.measure(text[:mid] + "…") <= maxw:
                lo = mid
            else:
                hi = mid - 1
        return text[:lo].rstrip() + "…"

    def _render(self):
        ids = tuple(s["id"] for s in self.snapshots)
        width = self.canvas.winfo_width()
        sig = (ids, self.selected_id, width)
        if sig != self._sig:
            self._sig = sig
            self._rebuild_cards()
        else:
            self._update_cards()

    def _set_scrollbar_visible(self, visible: bool):
        if getattr(self, "_scrollbar_visible", None) == visible:
            return
        self._scrollbar_visible = visible
        if visible:
            self.scrollbar.pack(side="right", fill="y")
        else:
            self.scrollbar.pack_forget()

    def _rebuild_cards(self):
        S = _s
        self.canvas.delete("all")
        self._cards.clear()
        self._order = [s["id"] for s in self.snapshots]
        w = max(self.canvas.winfo_width(), S(600))
        h = max(self.canvas.winfo_height(), S(300))

        if not self.snapshots:
            self._set_scrollbar_visible(False)
            self.canvas.create_text(w / 2, h / 2 - S(34), text="还没有下载任务", fill="#b9c6da",
                                    font=self.f_empty)
            self.canvas.create_text(w / 2, h / 2 + S(4), text="点击左上角「＋ 新建下载」，粘贴链接即可开始",
                                    fill=FAINT, font=self.f_sub)
            self.canvas.create_text(w / 2, h / 2 + S(30), text="支持 HTTP / HTTPS 多线程下载与 HLS（m3u8）点播流",
                                    fill=FAINT, font=self.f_small)
            self.canvas.configure(scrollregion=(0, 0, w, h))
            return

        card_h, gap, top_pad = S(CARD_H), S(GAP), S(TOP_PAD)
        content_h = top_pad + len(self.snapshots) * (card_h + gap) + S(12)
        self._set_scrollbar_visible(content_h > h + 1)
        self.canvas.configure(scrollregion=(0, 0, w, max(content_h, h)))
        x1, x2 = S(10), w - S(16)
        text_x = x1 + S(32)

        for i, s in enumerate(self.snapshots):
            y1 = top_pad + i * (card_h + gap)
            y2 = y1 + card_h
            selected = s["id"] == self.selected_id
            items = {}
            items["bg"] = self._rr(
                x1, y1, x2, y2, S(14),
                fill=CARD_SEL if selected else CARD,
                outline=BORDER_SEL if selected else BORDER, width=1,
            )
            items["accent"] = self._rr(x1 + S(14), y1 + S(20), x1 + S(18), y1 + S(66), S(2),
                                       fill=ACCENT, outline="")
            items["name"] = self.canvas.create_text(text_x, y1 + S(29), anchor="w", text="",
                                                    font=self.f_name, fill=TEXT)
            items["status"] = self.canvas.create_text(x2 - S(22), y1 + S(29), anchor="e", text="",
                                                      font=self.f_status, fill=ACCENT)
            items["sub"] = self.canvas.create_text(text_x, y1 + S(52), anchor="w", text="",
                                                   font=self.f_sub, fill=MUTED)
            items["right"] = self.canvas.create_text(x2 - S(22), y1 + S(52), anchor="e", text="",
                                                     font=self.f_sub, fill=MUTED)
            items["seg_label"] = self.canvas.create_text(text_x, y1 + S(67), anchor="w", text="",
                                                         font=self.f_small, fill=FAINT)
            items["seg_count"] = self.canvas.create_text(x2 - S(22), y1 + S(67), anchor="e", text="",
                                                         font=self.f_small, fill=FAINT)
            seg_y = y1 + S(76)
            bar_y = y2 - S(16)
            items["bar_bg"] = self._rr(text_x, bar_y, x2 - S(22), bar_y + S(4), S(2),
                                       fill="#273349", outline="")
            items["bar_fill"] = self._rr(text_x, bar_y, text_x + S(4), bar_y + S(4), S(2),
                                         fill=ACCENT, outline="", state="hidden")
            self._cards[s["id"]] = {
                "items": items, "x1": x1, "x2": x2, "text_x": text_x, "bar_y": bar_y,
                "seg_y": seg_y, "seg_items": [], "seg_n": 0,
            }
        self._update_cards()

    def _card_info(self, s: dict) -> dict:
        st = s["status"]
        total = s["total_size"]
        dl = s["downloaded"]
        pct = (s["progress"] or 0.0) * 100.0
        sub_color = MUTED
        right_color = MUTED
        info = {"status": "", "color": ACCENT, "bar": ACCENT, "progress": s["progress"],
                "sub": "", "right": "", "sub_color": MUTED, "right_color": MUTED}

        if st == "downloading":
            info["status"], info["color"], info["bar"] = "下载中", ACCENT, ACCENT
            if s["kind"] == "hls":
                info["sub"] = f"HLS · {s['parts_done']}/{s['parts_total']} 个分片 · 已下载 {human_size(dl)}"
                info["right"] = f"{pct:.1f}%  ·  {human_speed(s['speed'])}"
            elif total > 0:
                info["sub"] = f"{human_size(dl)} / {human_size(total)} · {s['connections']} 线程"
                right = f"{pct:.1f}%  ·  {human_speed(s['speed'])}"
                if s["eta"] is not None:
                    right += f"  ·  剩余 {human_eta(s['eta'])}"
                info["right"] = right
            else:
                info["sub"] = f"已下载 {human_size(dl)} · {s['connections']} 线程"
                info["right"] = human_speed(s["speed"])
            info["right_color"] = "#a9b9d0"
        elif st == "paused":
            info["status"], info["color"], info["bar"] = "已暂停", AMBER, AMBER
            if s["kind"] == "hls":
                info["sub"] = f"HLS · 已完成 {s['parts_done']}/{s['parts_total']} 个分片 · {human_size(dl)}"
                info["right"] = "已暂停"
            elif total > 0:
                info["sub"] = f"{human_size(dl)} / {human_size(total)} · {s['connections']} 线程"
                info["right"] = f"已暂停  ·  {pct:.1f}%"
            else:
                info["sub"] = f"已下载 {human_size(dl)}"
                info["right"] = "已暂停"
        elif st == "queued":
            info["status"], info["color"], info["bar"] = "排队中", MUTED, FAINT
            info["progress"] = 0.0
            info["sub"] = "等待空闲下载位…"
            info["right"] = f"大小 {human_size(total)}" if total > 0 else "大小未知"
        elif st == "probing":
            info["status"], info["color"], info["bar"] = "解析中", ACCENT, ACCENT
            info["progress"] = 0.0
            info["sub"] = "正在获取文件信息…"
            info["right"] = ""
        elif st == "finished":
            info["status"], info["color"], info["bar"] = "已完成", GREEN, GREEN
            info["progress"] = 1.0
            info["right_color"] = GREEN
            info["sub"] = ("已保存到 " + s["finished_path"]) if s.get("finished_path") else "下载完成"
            info["right"] = f"已完成  ·  {human_size(total)}"
        elif st == "error":
            info["status"], info["color"], info["bar"] = "出错", RED, RED
            info["sub"] = s["error"] or "下载失败"
            info["sub_color"] = RED_SOFT
            info["right"] = "右键可重试"
        else:
            info["status"], info["color"] = st, MUTED
        return info

    def _update_cards(self):
        now = time.time()
        for s in self.snapshots:
            c = self._cards.get(s["id"])
            if not c:
                continue
            items = c["items"]
            info = self._card_info(s)
            x2, text_x = c["x2"], c["text_x"]
            right_edge = x2 - _s(22)

            status_w = self.f_status.measure(info["status"])
            name_maxw = max(_s(50), right_edge - status_w - _s(18) - text_x)
            name = self._fit(s["filename"] or "download", name_maxw, self.f_name)
            self.canvas.itemconfigure(items["name"], text=name)
            self.canvas.itemconfigure(items["status"], text=info["status"], fill=info["color"])
            self.canvas.itemconfigure(items["accent"], fill=info["bar"])

            right_w = self.f_sub.measure(info["right"])
            sub_maxw = max(_s(50), right_edge - right_w - _s(18) - text_x)
            sub = self._fit(info["sub"], sub_maxw, self.f_sub)
            self.canvas.itemconfigure(items["sub"], text=sub, fill=info["sub_color"])
            self.canvas.itemconfigure(items["right"], text=info["right"], fill=info["right_color"])

            # 每段下载进度
            segp = s.get("seg_progress") or []
            seg_show = len(segp) > 1 and st not in ("queued", "probing")
            if seg_show:
                done_n = sum(1 for p in segp if p >= 0.999)
                self.canvas.itemconfigure(items["seg_label"], text="每段进度", state="normal")
                self.canvas.itemconfigure(items["seg_count"], text=f"{done_n}/{len(segp)} 段完成",
                                          state="normal", fill=info["right_color"])
                tx1, tx2 = text_x, x2 - _s(22)
                tw = max(1, tx2 - tx1)
                gap = _s(2)
                n = len(segp)
                seg_w = max(1.0, (tw - gap * (n - 1)) / n)
                if c["seg_n"] != n:
                    for bg, fill in c["seg_items"]:
                        self.canvas.delete(bg)
                        self.canvas.delete(fill)
                    c["seg_items"] = []
                    sy = c["seg_y"]
                    for i in range(n):
                        sx1 = tx1 + i * (seg_w + gap)
                        sx2 = sx1 + seg_w
                        bg = self.canvas.create_rectangle(sx1, sy, sx2, sy + _s(4),
                                                          fill="#273349", outline="")
                        fill = self.canvas.create_rectangle(sx1, sy, sx1 + 1, sy + _s(4),
                                                            fill=info["bar"], outline="", state="hidden")
                        c["seg_items"].append((bg, fill))
                    c["seg_n"] = n
                sy = c["seg_y"]
                for i, (bg, fill) in enumerate(c["seg_items"]):
                    self.canvas.itemconfigure(bg, state="normal")
                    p = max(0.0, min(1.0, segp[i] or 0.0))
                    if p > 0:
                        sx1 = tx1 + i * (seg_w + gap)
                        fillw = max(_s(2), seg_w * p)
                        self.canvas.itemconfigure(fill, state="normal", fill=info["bar"])
                        self.canvas.coords(fill, sx1, sy, sx1 + fillw, sy + _s(4))
                    else:
                        self.canvas.itemconfigure(fill, state="hidden")
            else:
                self.canvas.itemconfigure(items["seg_label"], text="", state="hidden")
                self.canvas.itemconfigure(items["seg_count"], text="", state="hidden")
                for bg, fill in c["seg_items"]:
                    self.canvas.itemconfigure(bg, state="hidden")
                    self.canvas.itemconfigure(fill, state="hidden")

            # 总进度条
            tx1, tx2 = text_x, x2 - _s(22)
            tw = max(1, tx2 - tx1)
            st = s["status"]
            progress = max(0.0, min(1.0, info["progress"] or 0.0))
            indeterminate = (
                st == "downloading" and s["kind"] != "hls" and s["total_size"] <= 0 and progress <= 0
            )
            if indeterminate:
                pos = (now * 0.5) % 1.35 - 0.35
                a = tx1 + tw * max(0.0, pos)
                b = tx1 + tw * min(1.0, pos + 0.32)
                if b - a < _s(10):
                    b = min(tx2, a + _s(10))
                visible = True
            elif progress > 0:
                fillw = tw * progress
                if fillw < _s(5):
                    fillw = min(_s(5), tw)
                a, b = tx1, tx1 + fillw
                visible = True
            else:
                a, b, visible = tx1, tx1, False
            if visible and b - a >= 1.0:
                self.canvas.itemconfigure(items["bar_fill"], state="normal", fill=info["bar"])
                self.canvas.coords(items["bar_fill"],
                                   *self._rr_points(a, c["bar_y"], b, c["bar_y"] + _s(4), _s(2)))
            else:
                self.canvas.itemconfigure(items["bar_fill"], state="hidden")

    # ---------------- 鼠标交互 ----------------
    def _index_at(self, event_y):
        y = self.canvas.canvasy(event_y)
        top_pad, card_h, gap = _s(TOP_PAD), _s(CARD_H), _s(GAP)
        if y < top_pad:
            return None
        rel = y - top_pad
        idx = int(rel // (card_h + gap))
        if 0 <= idx < len(self._order) and (rel % (card_h + gap)) <= card_h:
            return idx
        return None

    def _on_click(self, event):
        idx = self._index_at(event.y)
        if idx is None:
            self._clear_selection()
            return
        tid = self._order[idx]
        self.selected_id = None if self.selected_id == tid else tid
        self._sig = None
        self._render()

    def _clear_selection(self):
        if self.selected_id is not None:
            self.selected_id = None
            self._sig = None

    def _on_double_click(self, event):
        idx = self._index_at(event.y)
        if idx is None:
            return
        self.selected_id = self._order[idx]
        self._sig = None
        self._render()
        sel = self._selected_snapshot()
        if not sel:
            return
        st = sel["status"]
        if st == "finished":
            self._open_selected_file()
        elif st in ("paused", "error"):
            self._resume_selected()
        elif st in ("queued", "probing", "downloading"):
            self._pause_selected()

    def _on_right_click(self, event):
        idx = self._index_at(event.y)
        if idx is None:
            return
        self.selected_id = self._order[idx]
        self._sig = None
        self._render()
        sel = self._selected_snapshot()
        if not sel:
            return
        st = sel["status"]
        menu = tk.Menu(self, tearoff=0, bg=PANEL, fg=TEXT, activebackground="#2b3b55",
                       activeforeground=TEXT, bd=0, font=self.f_sub)
        if st == "finished":
            menu.add_command(label="打开文件", command=self._open_selected_file)
        menu.add_command(label="打开所在文件夹", command=self._open_selected_folder)
        menu.add_command(label="复制下载链接", command=lambda: self._copy_url(sel["url"]))
        if st == "finished" and sel.get("finished_path"):
            menu.add_command(label="复制文件路径", command=lambda: self._copy_url(sel["finished_path"]))
        menu.add_separator()
        if st in ("paused", "error"):
            menu.add_command(label="继续下载", command=self._resume_selected)
        elif st in ("queued", "probing", "downloading"):
            menu.add_command(label="暂停", command=self._pause_selected)
        menu.add_separator()
        menu.add_command(label="删除任务", command=self._delete_selected)
        try:
            menu.tk_popup(event.x_root, event.y_root)
        finally:
            menu.grab_release()

    def _on_mousewheel(self, event):
        try:
            if getattr(event, "num", None) == 4:
                delta = -2
            elif getattr(event, "num", None) == 5:
                delta = 2
            else:
                d = getattr(event, "delta", 0)
                if d == 0:
                    return
                delta = -int(d / 120 * 3) if abs(d) >= 120 else (-1 if d > 0 else 1)
            self.canvas.yview_scroll(delta, "units")
        except tk.TclError:
            pass

    # ---------------- 操作 ----------------
    def _resume_selected(self):
        sel = self._selected_snapshot()
        if sel and sel["status"] in ("paused", "error"):
            self.manager.resume(sel["id"])

    def _pause_selected(self):
        sel = self._selected_snapshot()
        if sel and sel["status"] in ("queued", "probing", "downloading"):
            self.manager.pause(sel["id"])

    def _delete_selected(self):
        sel = self._selected_snapshot()
        if not sel:
            return
        if sel["status"] == "finished":
            ans = messagebox.askyesnocancel(
                "删除任务",
                f"「{sel['filename']}」已完成。\n\n"
                "是：删除任务并删除已下载的文件\n"
                "否：仅从列表移除，保留文件\n"
                "取消：不操作",
                parent=self,
            )
            if ans is None:
                return
            delete_file = bool(ans)
        else:
            if not messagebox.askyesno(
                "删除任务",
                f"确定删除「{sel['filename']}」吗？\n未完成的临时文件会被清除。",
                parent=self,
            ):
                return
            delete_file = False
        self.manager.remove(sel["id"], delete_file=delete_file)
        self.selected_id = None
        self._sig = None
        self.snapshots = self.manager.snapshots()
        self._render()
        self._update_summary()
        self._update_actions()

    def _open_selected_file(self):
        sel = self._selected_snapshot()
        if not sel or not sel.get("finished_path"):
            return
        path = sel["finished_path"]
        if not os.path.exists(path):
            messagebox.showwarning("打开文件", f"文件不存在：\n{path}", parent=self)
            return
        try:
            open_path(path)
        except Exception as e:
            messagebox.showerror("打开文件", f"无法打开文件：{e}", parent=self)

    def _open_selected_folder(self):
        sel = self._selected_snapshot()
        folder = sel["save_dir"] if sel else self.manager.config["save_dir"]
        self._open_folder(folder)

    def _open_default_folder(self):
        folder = self.manager.config["save_dir"]
        self._open_folder(folder)

    def _open_folder(self, folder):
        try:
            os.makedirs(folder, exist_ok=True)
            open_path(folder)
        except Exception as e:
            messagebox.showerror("打开目录", f"无法打开目录：{e}", parent=self)

    def _copy_url(self, text):
        try:
            self.clipboard_clear()
            self.clipboard_append(text or "")
        except tk.TclError:
            pass

    # ---------------- 新建下载对话框 ----------------
    def _window_alive(self, win) -> bool:
        try:
            return win is not None and bool(win.winfo_exists())
        except tk.TclError:
            return False

    def _open_new(self):
        if self._window_alive(self._dialog_new):
            self._dialog_new.lift()
            self._dialog_new.focus_force()
            return
        dlg = tk.Toplevel(self)
        self._dialog_new = dlg
        dlg.title("新建下载")
        dlg.configure(bg=PANEL)
        dlg.transient(self)
        dlg.resizable(False, False)

        wrap = tk.Frame(dlg, bg=PANEL)
        wrap.pack(fill="both", expand=True, padx=_s(26), pady=_s(22))

        tk.Label(wrap, text="新建下载", font=self.f_dialog_title, fg=TEXT, bg=PANEL).pack(anchor="w")
        tk.Label(wrap, text="每行一个链接，支持 HTTP / HTTPS 直链与 HLS（m3u8）点播流",
                 font=self.f_small, fg=MUTED, bg=PANEL).pack(anchor="w", pady=(4, 10))

        textbox = tk.Text(
            wrap, width=62, height=6, font=self.f_sub, bg=INPUT_BG, fg=TEXT,
            insertbackground=TEXT, relief="flat", highlightthickness=1,
            highlightbackground=BORDER, highlightcolor=ACCENT, padx=10, pady=8, wrap="none",
        )
        textbox.pack(fill="x")
        # 预填剪贴板中的链接
        try:
            clip = self.clipboard_get().strip()
            if clip and re.search(r"https?://", clip, re.I) and len(clip) < 20000:
                textbox.insert("1.0", clip)
        except tk.TclError:
            pass
        textbox.focus_set()

        # 保存目录
        row1 = tk.Frame(wrap, bg=PANEL)
        row1.pack(fill="x", pady=(_s(16), 0))
        tk.Label(row1, text="保存到", font=self.f_small, fg=MUTED, bg=PANEL, width=8, anchor="w").pack(side="left")
        dir_var = tk.StringVar(value=self.manager.config["save_dir"])
        dir_entry = tk.Entry(
            row1, textvariable=dir_var, font=self.f_sub, bg=INPUT_BG, fg=TEXT,
            insertbackground=TEXT, relief="flat", highlightthickness=1,
            highlightbackground=BORDER, highlightcolor=ACCENT, width=40,
        )
        dir_entry.pack(side="left", fill="x", expand=True, ipady=5)

        def browse():
            d = filedialog.askdirectory(parent=dlg, initialdir=dir_var.get() or os.path.expanduser("~"))
            if d:
                dir_var.set(d)

        self._make_button(row1, "浏览…", browse, padx=10, pady=5).pack(side="left", padx=(_s(8), 0))

        # 线程数
        row2 = tk.Frame(wrap, bg=PANEL)
        row2.pack(fill="x", pady=(_s(12), 0))
        tk.Label(row2, text="线程数", font=self.f_small, fg=MUTED, bg=PANEL, width=8, anchor="w").pack(side="left")
        conn_var = tk.StringVar(value=str(self.manager.config.get("connections", 8)))
        spin = tk.Spinbox(
            row2, from_=1, to=32, textvariable=conn_var, width=5, font=self.f_sub,
            bg=INPUT_BG, fg=TEXT, buttonbackground="#25324a", relief="flat",
            highlightthickness=1, highlightbackground=BORDER, justify="center",
            insertbackground=TEXT,
        )
        spin.pack(side="left", ipady=3)
        tk.Label(row2, text="分段下载连接数（1–32），对支持 Range 的服务器生效",
                 font=self.f_small, fg=FAINT, bg=PANEL).pack(side="left", padx=(_s(10), 0))

        err_lbl = tk.Label(wrap, text="", font=self.f_small, fg=RED, bg=PANEL, anchor="w",
                           justify="left", wraplength=_s(560))
        err_lbl.pack(fill="x", pady=(_s(10), 0))

        footer = tk.Frame(wrap, bg=PANEL)
        footer.pack(fill="x", pady=(_s(12), 0))

        def cancel():
            try:
                dlg.grab_release()
            except tk.TclError:
                pass
            dlg.destroy()

        def submit(_event=None):
            raw = textbox.get("1.0", "end").strip()
            urls = [ln.strip() for ln in raw.splitlines() if ln.strip()]
            if not urls:
                err_lbl.configure(text="请输入至少一个下载链接")
                return
            if re.search(r"^magnet:", raw, re.I | re.M):
                err_lbl.configure(text="暂不支持磁力 / BT 链接，请使用 HTTP、HTTPS 或 m3u8 链接")
                return
            invalid = [u for u in urls if not re.match(r"^https?://", u, re.I)]
            if invalid:
                err_lbl.configure(text=f"链接格式不正确（仅支持 http/https）：{invalid[0][:70]}")
                return
            save_dir = os.path.abspath(os.path.expanduser(dir_var.get().strip() or self.manager.config["save_dir"]))
            try:
                os.makedirs(save_dir, exist_ok=True)
            except OSError as e:
                err_lbl.configure(text=f"无法创建保存目录：{e}")
                return
            if not os.access(save_dir, os.W_OK):
                err_lbl.configure(text=f"保存目录不可写：{save_dir}")
                return
            try:
                conns = int(conn_var.get().strip())
                conns = max(1, min(32, conns))
            except ValueError:
                err_lbl.configure(text="线程数必须是 1–32 的整数")
                return
            added = 0
            try:
                for u in urls:
                    self.manager.add(u, save_dir=save_dir, connections=conns)
                    added += 1
            except ValueError as e:
                err_lbl.configure(text=str(e))
                return
            if added:
                snaps = self.manager.snapshots()
                if snaps:
                    self.selected_id = snaps[0]["id"]
                cancel()
                self._sig = None

        self._make_button(footer, "取消", cancel).pack(side="right")
        self._make_button(footer, "开始下载", submit, kind="accent", font=self.f_btn_bold,
                          padx=18, pady=7).pack(side="right", padx=(0, _s(10)))
        dlg.bind("<Control-Return>", submit)
        dlg.bind("<Escape>", lambda e: cancel())
        dlg.protocol("WM_DELETE_WINDOW", cancel)

        dlg.update_idletasks()
        reqw, reqh = dlg.winfo_reqwidth(), dlg.winfo_reqheight()
        x = self.winfo_rootx() + (self.winfo_width() - reqw) // 2
        y = self.winfo_rooty() + (self.winfo_height() - reqh) // 2
        dlg.geometry(f"+{max(0, x)}+{max(0, y)}")
        dlg.grab_set()
        dlg.lift()

    # ---------------- 设置对话框 ----------------
    def _open_settings(self):
        if self._window_alive(self._dialog_settings):
            self._dialog_settings.lift()
            self._dialog_settings.focus_force()
            return
        dlg = tk.Toplevel(self)
        self._dialog_settings = dlg
        dlg.title("设置")
        dlg.configure(bg=PANEL)
        dlg.transient(self)
        dlg.resizable(False, False)

        wrap = tk.Frame(dlg, bg=PANEL)
        wrap.pack(fill="both", expand=True, padx=_s(26), pady=_s(22))
        tk.Label(wrap, text="设置", font=self.f_dialog_title, fg=TEXT, bg=PANEL).pack(anchor="w")
        tk.Label(wrap, text="修改后对新添加的任务生效；下载目录立即生效",
                 font=self.f_small, fg=MUTED, bg=PANEL).pack(anchor="w", pady=(4, 12))

        row1 = tk.Frame(wrap, bg=PANEL)
        row1.pack(fill="x")
        tk.Label(row1, text="默认保存目录", font=self.f_small, fg=MUTED, bg=PANEL,
                 width=14, anchor="w").pack(side="left")
        dir_var = tk.StringVar(value=self.manager.config["save_dir"])
        tk.Entry(row1, textvariable=dir_var, font=self.f_sub, bg=INPUT_BG, fg=TEXT,
                 insertbackground=TEXT, relief="flat", highlightthickness=1,
                 highlightbackground=BORDER, highlightcolor=ACCENT, width=40).pack(
            side="left", fill="x", expand=True, ipady=5)

        def browse():
            d = filedialog.askdirectory(parent=dlg, initialdir=dir_var.get() or os.path.expanduser("~"))
            if d:
                dir_var.set(d)

        self._make_button(row1, "浏览…", browse, padx=10, pady=5).pack(side="left", padx=(_s(8), 0))

        row2 = tk.Frame(wrap, bg=PANEL)
        row2.pack(fill="x", pady=(_s(12), 0))
        tk.Label(row2, text="默认线程数", font=self.f_small, fg=MUTED, bg=PANEL,
                 width=14, anchor="w").pack(side="left")
        conn_var = tk.StringVar(value=str(self.manager.config["connections"]))
        tk.Spinbox(row2, from_=1, to=32, textvariable=conn_var, width=5, font=self.f_sub,
                   bg=INPUT_BG, fg=TEXT, buttonbackground="#25324a", relief="flat",
                   highlightthickness=1, highlightbackground=BORDER, justify="center",
                   insertbackground=TEXT).pack(side="left", ipady=3)
        tk.Label(row2, text="分段下载连接数（1–32）", font=self.f_small, fg=FAINT,
                 bg=PANEL).pack(side="left", padx=(_s(10), 0))

        row3 = tk.Frame(wrap, bg=PANEL)
        row3.pack(fill="x", pady=(_s(12), 0))
        tk.Label(row3, text="同时下载任务数", font=self.f_small, fg=MUTED, bg=PANEL,
                 width=14, anchor="w").pack(side="left")
        par_var = tk.StringVar(value=str(self.manager.config["max_concurrent"]))
        tk.Spinbox(row3, from_=1, to=10, textvariable=par_var, width=5, font=self.f_sub,
                   bg=INPUT_BG, fg=TEXT, buttonbackground="#25324a", relief="flat",
                   highlightthickness=1, highlightbackground=BORDER, justify="center",
                   insertbackground=TEXT).pack(side="left", ipady=3)
        tk.Label(row3, text="最多同时进行的任务数（1–10），其余任务自动排队",
                 font=self.f_small, fg=FAINT, bg=PANEL).pack(side="left", padx=(_s(10), 0))

        err_lbl = tk.Label(wrap, text="", font=self.f_small, fg=RED, bg=PANEL, anchor="w")
        err_lbl.pack(fill="x", pady=(_s(10), 0))

        footer = tk.Frame(wrap, bg=PANEL)
        footer.pack(fill="x", pady=(_s(12), 0))

        def cancel():
            try:
                dlg.grab_release()
            except tk.TclError:
                pass
            dlg.destroy()

        def save():
            save_dir = os.path.abspath(os.path.expanduser(dir_var.get().strip()))
            if not save_dir:
                err_lbl.configure(text="请填写保存目录")
                return
            try:
                os.makedirs(save_dir, exist_ok=True)
            except OSError as e:
                err_lbl.configure(text=f"无法创建保存目录：{e}")
                return
            if not os.access(save_dir, os.W_OK):
                err_lbl.configure(text=f"保存目录不可写：{save_dir}")
                return
            try:
                conns = max(1, min(32, int(conn_var.get().strip())))
                par = max(1, min(10, int(par_var.get().strip())))
            except ValueError:
                err_lbl.configure(text="线程数与同时任务数必须是整数")
                return
            self.manager.save_config(save_dir=save_dir, connections=conns, max_concurrent=par)
            cancel()
            self._update_summary()
            self._sig = None

        self._make_button(footer, "取消", cancel).pack(side="right")
        self._make_button(footer, "保存", save, kind="accent", font=self.f_btn_bold,
                          padx=18, pady=7).pack(side="right", padx=(0, _s(10)))
        dlg.bind("<Escape>", lambda e: cancel())
        dlg.protocol("WM_DELETE_WINDOW", cancel)

        dlg.update_idletasks()
        reqw, reqh = dlg.winfo_reqwidth(), dlg.winfo_reqheight()
        x = self.winfo_rootx() + (self.winfo_width() - reqw) // 2
        y = self.winfo_rooty() + (self.winfo_height() - reqh) // 2
        dlg.geometry(f"+{max(0, x)}+{max(0, y)}")
        dlg.grab_set()
        dlg.lift()

    # ---------------- 退出 ----------------
    def _on_close(self):
        active = any(s["status"] in ("queued", "probing", "downloading") for s in self.snapshots)
        if active:
            if not messagebox.askokcancel(
                "退出 DMini",
                "还有任务未完成。\n退出后会自动暂停，下次启动可继续下载。\n\n确定退出？",
                parent=self,
            ):
                return
        self._closing = True
        try:
            self.manager.shutdown()
        except Exception:
            pass
        self.destroy()


def main():
    app = App()
    app.mainloop()


if __name__ == "__main__":
    main()