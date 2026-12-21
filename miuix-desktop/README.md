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
  - HTTP/HTTPS 多线程 Range 分段下载（1–32 连接，最高 32 线程），服务器不支持 Range 时自动单连接
  - 每段下载进度：任务卡片显示全部线程分段的进度条与「x/y 段完成」，任务详情中显示每个分段的百分比
  - 暂停 / 继续 / 断点续传（重启后恢复未完成任务）
  - 任务队列与最大同时任务数
  - 实时进度、速度、剩余时间、总速度
  - HLS（m3u8）点播流：自动选最高码率、并发下载分片并合并；有 ffmpeg 时转封装 MP4，否则 `.ts`；拒绝 AES-128 加密与直播流
  - 会话与配置持久化到 `~/.dmini/tasks.json`、`config.json`（可用 `DMINI_HOME` 覆盖）
- Miuix Compose Desktop 界面（`src/main/kotlin/Main.kt`），布局与配色参考 **1DM+ 手机版**：
  - 紫色渐变顶栏：`☰` 菜单、`1DM+` 标题、搜索 / 排序 / 新建下载 / 更多操作
  - 分类标签栏：全部 / 下载中 / 已完成 / 错误 / 计划任务，选中项带黄色下划线
  - 空状态：三枚倾斜紫色标签「提示 / 常见问题 / 观看教程」，点击打开使用说明与常见问题
  - 右下角紫色圆形 `+` 悬浮按钮新建下载
  - 左侧设置抽屉：类型分类（全部 / 压缩包 / 文档 / 音乐 / 视频 / 字幕 / 图片 / 程序 / 其它）、下载位置、同时下载数、多线程数、静默启动开关、应用主题（亮色 / 暗色 / 跟随系统）、关于、退出
  - 静默启动 & 系统托盘：可在抽屉或完整设置中开启「静默启动」（或使用 `--silent` 参数），启动时不显示主窗口、驻留系统托盘；单击托盘图标或托盘菜单「显示主窗口」可随时打开，托盘菜单可退出程序
  - 自定义紫色主题色板（亮色 / 暗色两套），Miuix `Scaffold` / `Card` / `Button` / `IconButton` / `TextField` / `Slider` / `LinearProgressIndicator` / `OverlayDialog`
  - 任务卡片：进度条、状态徽标、速度/剩余时间、暂停/继续/打开目录/删除；点击查看任务详情

## 启动方式（Windows）

- 交付的 `DMini-Miuix-Windows-x64.zip` 解压后直接运行 `DMini.exe`（GUI 子系统，不弹出控制台黑框）。
- 需要启动时隐藏到托盘：`DMini.exe --silent`，或在抽屉中打开「静默启动」开关，下次启动生效。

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

更多：`docs/screenshots/`（空状态、下载中、新建下载、左侧设置抽屉、已完成、任务详情、计划任务、暗色主题）。
