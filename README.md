# DMini · 1DM+ 电脑版多线程下载器

仓库地址：https://github.com/goodFLY88/1DM-PC

> **Miuix / Compose Desktop 版**：`miuix-desktop/` 目录是用 [Miuix](https://github.com/compose-miuix-ui/miuix) 重写的原生桌面版（Kotlin + Compose Multiplatform，HyperOS 风格界面 + 原生多线程/断点续传/HLS 下载引擎），构建与运行见 [miuix-desktop/README.md](miuix-desktop/README.md)。本 README 介绍的是零依赖的 Python/Tkinter 版，两者并存。

一个零第三方依赖的桌面下载管理器（Python + Tkinter），参考 1DM+ 的使用习惯做成电脑版：
深色界面、多线程分段下载、暂停/续传、HLS 视频流下载，支持 Windows / macOS / Linux。

## 功能特性

- **多线程分段下载**：HTTP/HTTPS 链接自动探测文件大小与 Range 支持，按 1–32 个连接分段并发下载（最高 32 线程）
- **每段下载进度**：任务卡片显示每个分段各自的进度条和「x/y 段完成」，可直观看到每个线程分段的完成情况
- **断点续传**：暂停后继续、意外退出或重启软件后继续未完成任务（临时分片保存在 `<保存目录>/.dmini/`）
- **任务队列**：可设置最大同时下载任务数，其余任务自动排队
- **实时状态**：进度条、已下载/总大小、实时速度、剩余时间、总速度汇总
- **HLS（m3u8）点播流**：自动展开 master 列表选择最高码率，并发下载分片并合并；检测到 `ffmpeg` 时自动转封装为 `.mp4`，否则保留 `.ts`
- **批量添加**：新建下载窗口支持每行一个链接，自动读取剪贴板中的链接
- **任务管理**：支持暂停、继续、删除（可选同时删除文件）、右键菜单、双击快捷操作、打开文件/目录
- **会话记忆**：任务列表、设置、未完成任务自动保存，下次启动直接恢复
- **纯标准库**：运行时只需 Python 3.9+ 自带的 Tkinter，无需 `pip install` 任何包
- **高 DPI 清晰显示**：Windows 下自动声明 Per-Monitor V2 DPI 感知并按缩放比例（125% / 150% / 200%）调整界面，不再位图拉伸发虚
- **静默启动**：`DMini.vbs` / `main.pyw` 启动不显示控制台窗口；PyInstaller 打包使用 `--windowed` 同样无黑框

## 界面预览

主界面：顶部操作栏 + 任务卡片列表（进度条、速度、剩余时间）+ 底部状态栏。

- 任务状态配色：蓝色「下载中」、绿色「已完成」、橙色「已暂停」、红色「出错」
- 双击任务：已完成 → 打开文件；已暂停/出错 → 继续下载；下载中 → 暂停
- 右键任务：打开文件 / 打开所在文件夹 / 复制链接 / 继续或暂停 / 删除

## 快速开始

要求：**Python 3.9 及以上**（Windows 安装 Python 时请勾选 *Add Python to PATH* 与 *tcl/tk*）。

### Windows

- 双击 **`DMini.vbs`** 启动（推荐：通过 `pythonw` 静默启动，不弹出黑色控制台窗口）
- 或双击 `main.pyw`（关联 pythonw 时同样无控制台）；`run.bat` 也已改为调用 `DMini.vbs`
- 命令行调试时可执行：

```bat
python main.py
```

### macOS / Linux

```bash
python3 main.py
# 或者
./run.sh
```

## 打包为 Windows 独立 exe

在 Windows 上双击 `build_windows.bat`，脚本会安装 PyInstaller 并生成单文件程序：

```
dist\DMini.exe
```

手动执行命令等价于：

```bat
python -m pip install pyinstaller
python -m PyInstaller --noconfirm --clean --onefile --windowed --name DMini ^
  --icon assets\icon.ico --add-data "assets;assets" main.py
```

打包后的 exe 不需要目标电脑安装 Python。注意 PyInstaller 不支持跨平台打包，Windows exe 需要在 Windows 上构建。

## 使用说明

1. 点击左上角 **「＋ 新建下载」**（快捷键 `Ctrl+N`）。
2. 粘贴一个或多个下载链接（每行一个），选择保存目录和线程数，点击 **「开始下载」**。
3. 选中任务后，用工具栏的 **继续 / 暂停 / 删除 / 打开目录** 操作；或在任务上右键。
4. 点击右上角 **「设置」** 可修改默认保存目录、默认线程数、最大同时任务数（对新任务生效）。

### 快捷键

| 快捷键 | 功能 |
| --- | --- |
| `Ctrl + N` | 新建下载 |
| `Ctrl + Enter` | 在新建下载窗口提交 |
| `Esc` | 在对话框关闭；在主界面取消选中 |
| 双击任务卡片 | 打开文件 / 继续 / 暂停 |

## 支持范围与限制

- ✅ HTTP / HTTPS 直链（含 302/307 重定向、`Content-Disposition` 文件名）
- ✅ HLS `.m3u8` 点播流（支持 master 多码率列表，选择最高带宽）
- ✅ 服务器不支持 Range 时自动回退为单线程下载（不可断点续传，界面仍会显示进度与速度）
- ✅ 断点续传与重启恢复（对支持 Range 的任务）
- ❌ 磁力链接 / BT 种子：本版未内置，暂不支持（可搭配 Motrix / qBittorrent 使用）
- ❌ HLS 直播流与 AES-128 加密的 HLS 流
- ❌ 需要登录、Cookie 或特殊鉴权的下载链接

### HLS 说明

- 若系统 PATH 中有 `ffmpeg`，HLS 下载完成后会自动无损转封装为 `.mp4`；没有 `ffmpeg` 或转封装失败时保留 `.ts` 文件（PotPlayer、VLC 等均可播放）。
- 加密流（`#EXT-X-KEY` 的 `METHOD` 非 `NONE`）与不含 `#EXT-X-ENDLIST` 的直播列表会给出明确错误提示。

## 文件与数据位置

| 位置 | 说明 |
| --- | --- |
| `~/.dmini/config.json` | 软件设置（默认保存目录、线程数、同时任务数） |
| `~/.dmini/tasks.json` | 任务历史与未完成任务（重启后恢复） |
| `<保存目录>/.dmini/<任务ID>/` | 下载中的临时分片与断点状态，完成后自动清理 |

> 设置环境变量 `DMINI_HOME` 可自定义 `~/.dmini` 的位置。

## 项目结构

```
dmini-pc/
├── main.py                  # 启动入口
├── main.pyw                 # 无控制台启动入口（pythonw）
├── DMini.vbs                # Windows 双击静默启动脚本
├── dmini/
│   ├── engine.py            # 下载引擎（多线程分段、断点续传、HLS、任务调度）
│   ├── gui.py               # Tkinter 图形界面
│   └── __main__.py          # 支持 python -m dmini
├── assets/
│   ├── icon.png             # 应用图标
│   └── icon.ico             # Windows exe 图标
├── tests/
│   └── test_engine.py       # 引擎自动化测试（8 个用例）
├── run.bat                  # Windows 启动脚本
├── run.sh                   # macOS / Linux 启动脚本
├── build_windows.bat        # Windows 打包 exe 脚本
├── requirements.txt
└── README.md
```

## 运行测试

```bash
python -m unittest tests.test_engine -v
```

测试覆盖：分段下载、暂停/续传、不支持 Range 的单流回退、HLS 多码率合并、HLS 暂停续传、加密/直播列表拒绝、会话重启恢复等。

## 技术要点

- 下载引擎 `dmini/engine.py` 与界面完全解耦，界面每 200ms 拉取任务快照刷新，不阻塞 UI。
- HTTP 分段：探测 `Range: bytes=0-0` 获取总大小；把文件划分为多个区间，每个线程维护独立 `.part` 分片文件，完成后顺序合并，避免多线程写同一文件句柄的锁竞争。
- 暂停/取消时会主动关闭活动连接并等待线程退出，确保立即暂停且不会与新线程并发写坏分片。
- 下载中每秒节流写入状态文件，异常退出后重启仍可恢复已下载分片。
- 主界面使用 Canvas 自绘任务卡片与圆角进度条，无额外 UI 库依赖。
