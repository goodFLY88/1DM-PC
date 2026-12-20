# DMini Miuix 版（Compose Desktop）

用 [Miuix](https://github.com/compose-miuix-ui/miuix)（HyperOS / 澎湃风格 Compose Multiplatform 组件库）重写的 1DM+ 电脑版界面，
Kotlin + Compose Desktop，界面与下载引擎全部为原生实现。

## 技术栈

| 组件 | 版本 |
| --- | --- |
| Kotlin | 2.4.21 |
| Compose Multiplatform | 1.13.0-rc01 |
| Miuix（miuix-ui / preference / icons / window） | 0.9.5-rc02 |
| kotlinx-serialization-json | 1.13.0 |
| JDK | 21 |
| Gradle | 9.9.2 |

## 功能

- 原生 Kotlin 下载引擎（`src/main/kotlin/dmini/Engine.kt`）：
  - HTTP/HTTPS 多线程 Range 分段下载（1–16 连接），服务器不支持 Range 时自动单连接
  - 暂停 / 继续 / 断点续传（重启后恢复未完成任务）
  - 任务队列与最大同时任务数
  - 实时进度、速度、剩余时间、总速度
  - HLS（m3u8）点播流：自动选最高码率、并发下载分片并合并；有 ffmpeg 时转封装 MP4，否则 `.ts`；拒绝 AES-128 加密与直播流
  - 会话与配置持久化到 `~/.dmini/tasks.json`、`config.json`（可用 `DMINI_HOME` 覆盖）
- Miuix Compose Desktop 界面（`src/main/kotlin/Main.kt`）：
  - `MiuixTheme`（跟随系统深浅色）+ `Scaffold` / `SmallTopAppBar` / `Card` / `Button` / `IconButton` / `TextField` / `Slider` / `LinearProgressIndicator` / `OverlayDialog`
  - 侧边栏分类筛选（全部 / 下载中 / 已完成 / 暂停排队 / 失败）、搜索、统计卡片
  - 任务卡片：进度条、状态徽标、速度/剩余时间、暂停/继续/打开目录/删除
  - 新建下载（批量链接、剪贴板预填、保存目录、文件名、线程数）、设置、删除确认、任务详情弹窗

## 开发与运行

需要 JDK 21（仓库自带 `gradlew` 时会自动下载 Gradle 9.9.2）。

```bash
# 运行界面
./gradlew run

# 运行下载引擎自测（本地 HTTP/Range/HLS 服务器）
./gradlew selfTest

# 打包当前系统安装包（Windows 为 MSI，macOS 为 DMG，Linux 为 DEB）
./gradlew packageDistributionForCurrentOS

# 仅生成可执行目录（无需 WiX）
./gradlew createDistributable
```

Windows 下将 `./gradlew` 换成 `gradlew.bat`。首次构建需联网下载 Compose / Miuix 依赖。
`createDistributable` 产物在 `build/compose/binaries/main/app/DMini/`。

## 目录结构

```
miuix-desktop/
├── build.gradle.kts
├── settings.gradle.kts
└── src/main/kotlin/
    ├── Main.kt            # Miuix 界面
    ├── SelfTest.kt        # 引擎自测
    └── dmini/Engine.kt    # 下载引擎
```

## 界面截图

![DMini Miuix 版预览](docs/screenshots/preview.png)

更多：`docs/screenshots/`（下载中、新建下载、暂停续传、设置、已完成、任务详情）。
