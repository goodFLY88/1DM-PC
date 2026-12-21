import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Tray
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberTrayState
import androidx.compose.ui.window.rememberWindowState
import dmini.APP_VERSION
import dmini.AppConfig
import dmini.DownloadManager
import dmini.TaskSnapshot
import dmini.humanEta
import dmini.humanSize
import dmini.humanSpeed
import kotlinx.coroutines.delay
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.*
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.theme.Colors
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.darkColorScheme
import top.yukonga.miuix.kmp.theme.lightColorScheme
import java.awt.Desktop
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.io.File
import java.net.URI
import kotlin.math.roundToInt

private val ACTIVE = setOf("probing", "downloading")
private val BrandPurple = Color(0xFF6A4BC4)
private val BrandPurpleDeep = Color(0xFF5535B0)
private val BrandPurpleLight = Color(0xFF8264D8)
private val TabYellow = Color(0xFFFFC107)
private val RepoUrl = "https://github.com/goodFLY88/1DM-PC"

private fun statusLabel(s: String): String = when (s) {
    "queued" -> "排队中"
    "probing" -> "解析链接"
    "downloading" -> "下载中"
    "paused" -> "已暂停"
    "finished" -> "已完成"
    "error" -> "失败"
    else -> s
}

private fun openFolder(path: String): Boolean = try {
    val dir = File(path).let { if (it.isFile) it.parentFile else it }
    if (!dir.exists()) return false
    if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
        Desktop.getDesktop().open(dir); true
    } else false
} catch (_: Exception) { false }

private fun openUrl(url: String): Boolean = try {
    if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
        Desktop.getDesktop().browse(URI(url)); true
    } else false
} catch (_: Exception) { false }

private fun clipboardText(): String = try {
    val data = Toolkit.getDefaultToolkit().systemClipboard.getData(DataFlavor.stringFlavor)
    data as? String ?: ""
} catch (_: Exception) { "" }

private fun cycleTheme(mode: String): String = when (mode) {
    "light" -> "dark"
    "dark" -> "system"
    else -> "light"
}

private fun themeLabel(mode: String): String = when (mode) {
    "light" -> "亮色"
    "dark" -> "暗色"
    else -> "跟随系统"
}

private fun purpleLightColors(): Colors = lightColorScheme(
    primary = BrandPurple,
    onPrimary = Color.White,
    primaryVariant = BrandPurpleDeep,
    onPrimaryVariant = Color.White,
    primaryContainer = Color(0xFFE9DDFF),
    onPrimaryContainer = Color(0xFF22005D),
    disabledPrimary = Color(0xFFD0BCFF),
    disabledOnPrimary = Color(0xFFFFFFFF),
    disabledPrimaryButton = Color(0xFFD8C7FF),
    disabledOnPrimaryButton = Color(0xFFFFFFFF),
    disabledPrimarySlider = Color(0xFFB9A4E8),
    secondary = Color(0xFF625B71),
    secondaryVariant = Color(0xFFE8DEF8),
    onSecondaryVariant = Color(0xFF49454F),
    secondaryContainer = Color(0xFFEADDFF),
    onSecondaryContainer = Color(0xFF21005D),
    secondaryContainerVariant = Color(0xFFF3EDF7),
    onSecondaryContainerVariant = Color(0xFF49454F),
    sliderKeyPoint = BrandPurple,
    sliderBackground = Color(0xFFE7DEF8),
)

private fun purpleDarkColors(): Colors = darkColorScheme(
    primary = Color(0xFFD0BCFF),
    onPrimary = Color(0xFF381E72),
    primaryVariant = Color(0xFFB79CFF),
    onPrimaryVariant = Color(0xFF23005C),
    disabledPrimary = Color(0xFF5C4A86),
    disabledOnPrimary = Color(0xFFCAC4D0),
    disabledPrimaryButton = Color(0xFF4A3D6B),
    disabledOnPrimaryButton = Color(0xFFB9B2C7),
    disabledPrimarySlider = Color(0xFF5F5480),
    secondary = Color(0xFFCCC2DC),
    secondaryVariant = Color(0xFF4A4458),
    onSecondaryVariant = Color(0xFFE8DEF8),
    secondaryContainer = Color(0xFF3B2F5C),
    onSecondaryContainer = Color(0xFFE9DDFF),
    secondaryContainerVariant = Color(0xFF2E2838),
    onSecondaryContainerVariant = Color(0xFFE6E0EC),
    sliderKeyPoint = Color(0xFFD0BCFF),
    sliderBackground = Color(0xFF4B4268),
)

private val sortModes = listOf("time" to "时间", "name" to "名称", "size" to "大小", "progress" to "进度")
private fun nextSort(mode: String): String = sortModes[(sortModes.indexOfFirst { it.first == mode } + 1) % sortModes.size].first
private fun sortLabel(mode: String): String = sortModes.firstOrNull { it.first == mode }?.second ?: "时间"

private fun categoryOf(t: TaskSnapshot): String {
    if (t.kind == "hls") return "video"
    val ext = t.filename.substringAfterLast('.', "").lowercase()
    return when (ext) {
        "zip", "rar", "7z", "tar", "gz", "bz2", "xz", "iso" -> "archive"
        "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "md", "epub", "csv" -> "doc"
        "mp3", "flac", "wav", "aac", "ogg", "m4a", "wma", "ape" -> "music"
        "mp4", "mkv", "avi", "mov", "flv", "webm", "wmv", "ts", "m4v", "3gp", "mpg", "mpeg" -> "video"
        "srt", "ass", "ssa", "vtt", "sub" -> "subtitle"
        "jpg", "jpeg", "png", "gif", "webp", "bmp", "svg", "ico", "tiff", "heic" -> "image"
        "exe", "msi", "apk", "dmg", "deb", "rpm", "appimage", "bat", "sh" -> "program"
        else -> "other"
    }
}

private val categoryLabels = listOf(
    "all" to "全部", "archive" to "压缩包", "doc" to "文档", "music" to "音乐",
    "video" to "视频", "subtitle" to "字幕", "image" to "图片", "program" to "程序", "other" to "其它",
)

fun main(args: Array<String>) = application {
    val manager = remember { DownloadManager() }
    var themeMode by remember { mutableStateOf(manager.config.theme) }
    val systemDark = isSystemInDarkTheme()
    val useDark = when (themeMode) { "dark" -> true; "light" -> false; else -> systemDark }
    val lightColors = remember { purpleLightColors() }
    val darkColors = remember { purpleDarkColors() }
    val trayAvailable = remember { java.awt.SystemTray.isSupported() }
    val startSilent = remember { trayAvailable && (args.contains("--silent") || manager.config.silentStart) }
    var windowVisible by remember { mutableStateOf(!startSilent) }
    val trayState = rememberTrayState()
    val trayIcon = painterResource("icon.png")
    if (trayAvailable) {
        Tray(
            icon = trayIcon,
            state = trayState,
            tooltip = "DMini · 1DM+ 电脑版",
            onAction = { windowVisible = true },
            menu = {
                Item("显示主窗口", onClick = { windowVisible = true })
                Separator()
                Item("退出", onClick = { manager.shutdown(); exitApplication() })
            },
        )
    }
    val state = rememberWindowState(
        size = DpSize(1160.dp, 760.dp),
        position = WindowPosition.Aligned(Alignment.Center),
    )
    Window(
        visible = windowVisible,
        onCloseRequest = { manager.shutdown(); exitApplication() },
        title = "DMini · 1DM+ 电脑版",
        icon = trayIcon,
        state = state,
    ) {
        MiuixTheme(colors = if (useDark) darkColors else lightColors) {
            App(
                manager = manager,
                themeMode = themeMode,
                onThemeChange = { mode ->
                    themeMode = mode
                    manager.saveConfig(manager.config.copy(theme = mode))
                },
                onExit = { manager.shutdown(); exitApplication() },
            )
        }
    }
}

@Composable
private fun App(manager: DownloadManager, themeMode: String, onThemeChange: (String) -> Unit, onExit: () -> Unit) {
    val snapshots by manager.snapshotsFlow.collectAsState()
    var configState by remember { mutableStateOf(manager.config) }
    var tab by remember { mutableStateOf("all") }
    var category by remember { mutableStateOf("all") }
    var sortMode by remember { mutableStateOf("time") }
    var showSearch by remember { mutableStateOf(false) }
    val searchState = rememberTextFieldState()
    val query = searchState.text.toString()
    var showDrawer by remember { mutableStateOf(false) }
    var showNew by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var showMore by remember { mutableStateOf(false) }
    var infoDialog by remember { mutableStateOf<String?>(null) }
    var deleteTarget by remember { mutableStateOf<TaskSnapshot?>(null) }
    var detailTarget by remember { mutableStateOf<TaskSnapshot?>(null) }
    var toast by remember { mutableStateOf<String?>(null) }
    val cs = MiuixTheme.colorScheme

    LaunchedEffect(toast) { if (toast != null) { delay(2600); toast = null } }

    fun applyConfig(cfg: AppConfig) {
        manager.saveConfig(cfg)
        configState = manager.config
    }

    val tabDefs = listOf(
        Triple("all", "全部", snapshots.size),
        Triple("downloading", "下载中", snapshots.count { it.status in ACTIVE }),
        Triple("finished", "已完成", snapshots.count { it.status == "finished" }),
        Triple("error", "错误", snapshots.count { it.status == "error" }),
        Triple("scheduled", "计划任务", 0),
    )

    val filtered = snapshots.filter { t ->
        val okTab = when (tab) {
            "downloading" -> t.status in ACTIVE
            "finished" -> t.status == "finished"
            "error" -> t.status == "error"
            "scheduled" -> false
            else -> true
        }
        val okCategory = category == "all" || categoryOf(t) == category
        val okQuery = query.isBlank() || t.filename.contains(query, true) || t.url.contains(query, true)
        okTab && okCategory && okQuery
    }.let { list ->
        when (sortMode) {
            "name" -> list.sortedBy { it.filename.lowercase() }
            "size" -> list.sortedByDescending { it.totalSize }
            "progress" -> list.sortedByDescending { it.progress }
            else -> list
        }
    }

    Scaffold(
        containerColor = cs.surface,
        contentWindowInsets = WindowInsets(0),
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            Column(Modifier.fillMaxSize()) {
                // ===== 顶部紫色栏（参考 1DM+ 手机版） =====
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(64.dp)
                        .background(Brush.horizontalGradient(listOf(BrandPurpleDeep, BrandPurple, BrandPurpleLight)))
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = { showDrawer = true }) { HamburgerIcon(Color.White) }
                    Spacer(Modifier.width(4.dp))
                    Text("1DM+", color = Color.White, fontSize = 23.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.weight(1f))
                    TopBarAction(MiuixIcons.Search, "搜索") {
                        showSearch = !showSearch
                        if (!showSearch) searchState.edit { replace(0, length, "") }
                    }
                    TopBarAction(MiuixIcons.Sort, "排序") {
                        sortMode = nextSort(sortMode)
                        toast = "排序方式：${sortLabel(sortMode)}"
                    }
                    TopBarAction(MiuixIcons.Download, "新建下载") { showNew = true }
                    TopBarAction(MiuixIcons.More, "更多") { showMore = true }
                }

                // ===== 分类标签栏 =====
                Row(Modifier.fillMaxWidth().background(cs.surface)) {
                    tabDefs.forEach { (key, label, count) ->
                        val selected = tab == key
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .clickable { tab = key }
                                .padding(top = 13.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(
                                text = if (key == "scheduled") label else "$label ($count)",
                                style = MiuixTheme.textStyles.body1,
                                color = if (selected) cs.primary else cs.onSurfaceVariantSummary,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                maxLines = 1,
                            )
                            Spacer(Modifier.height(11.dp))
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .height(3.dp)
                                    .background(if (selected) TabYellow else Color.Transparent),
                            )
                        }
                    }
                }
                Box(Modifier.fillMaxWidth().height(1.dp).background(cs.dividerLine))

                // ===== 搜索栏（点放大镜展开） =====
                if (showSearch) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextField(
                            state = searchState,
                            modifier = Modifier.weight(1f),
                            label = "搜索任务（文件名或链接）",
                            useLabelAsPlaceholder = true,
                            leadingIcon = { Icon(MiuixIcons.Search, null, Modifier.size(20.dp)) },
                        )
                        Spacer(Modifier.width(8.dp))
                        IconButton(onClick = { searchState.edit { replace(0, length, "") }; showSearch = false }) {
                            Icon(MiuixIcons.Close, "关闭搜索", Modifier.size(22.dp))
                        }
                    }
                }

                // 类型筛选提示 chip
                if (category != "all") {
                    Row(Modifier.fillMaxWidth().padding(start = 16.dp, top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Row(
                            Modifier
                                .clip(RoundedCornerShape(50))
                                .background(cs.secondaryContainer)
                                .clickable { category = "all" }
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("类型：${categoryLabels.firstOrNull { it.first == category }?.second ?: category}", style = MiuixTheme.textStyles.footnote1, color = cs.onSecondaryContainer)
                            Spacer(Modifier.width(6.dp))
                            Icon(MiuixIcons.Close, "清除类型筛选", Modifier.size(14.dp), tint = cs.onSecondaryContainer)
                        }
                    }
                }

                // ===== 主内容区 =====
                Box(Modifier.fillMaxWidth().weight(1f)) {
                    if (filtered.isEmpty()) {
                        EmptyView(
                            title = if (tab == "scheduled") "计划任务暂未支持" else if (tab == "error") "没有错误任务" else if (tab == "downloading") "当前没有下载中的任务" else if (tab == "finished") "还没有已完成的任务" else if (snapshots.isNotEmpty()) "没有符合条件的任务" else null,
                            subtitle = if (tab == "scheduled") "后续版本将加入定时开始下载" else null,
                            onTag = { infoDialog = it },
                        )
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 108.dp),
                        ) {
                            items(filtered, key = { it.id }) { t ->
                                TaskCard(
                                    t = t,
                                    onPause = { manager.pause(t.id); toast = "已暂停：${t.filename}" },
                                    onResume = { manager.resume(t.id); toast = "继续下载：${t.filename}" },
                                    onDelete = { deleteTarget = t },
                                    onOpen = {
                                        val target = if (t.status == "finished" && t.finishedPath.isNotBlank()) t.finishedPath else t.saveDir
                                        if (openFolder(target)) toast = "已打开目录" else toast = "无法打开目录：${t.saveDir}"
                                    },
                                    onDetail = { detailTarget = t },
                                )
                            }
                        }
                    }

                    // 右下角 + 悬浮按钮
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(end = 28.dp, bottom = 26.dp)
                            .size(64.dp)
                            .shadow(10.dp, CircleShape)
                            .clip(CircleShape)
                            .background(cs.primary)
                            .clickable { showNew = true },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(MiuixIcons.Add, "新建下载", Modifier.size(32.dp), tint = cs.onPrimary)
                    }
                }
            }

            // ===== 左侧抽屉遮罩与面板 =====
            AnimatedVisibility(
                visible = showDrawer,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.matchParentSize(),
            ) {
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.42f)).clickable { showDrawer = false })
            }
            AnimatedVisibility(
                visible = showDrawer,
                enter = slideInHorizontally { -it },
                exit = slideOutHorizontally { -it },
                modifier = Modifier.align(Alignment.TopStart),
            ) {
                DrawerPanel(
                    config = configState,
                    category = category,
                    themeMode = themeMode,
                    onCategory = { category = it; showDrawer = false },
                    onConfigChange = { applyConfig(it) },
                    onThemeChange = { onThemeChange(it) },
                    onOpenSettings = { showDrawer = false; showSettings = true },
                    onAbout = { showDrawer = false; infoDialog = "about" },
                    onExit = onExit,
                    onToast = { toast = it },
                )
            }

            // 底部提示条
            toast?.let { msg ->
                Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp)) {
                    val bg = cs.onSurface
                    val fg = cs.surface
                    Row(
                        Modifier.clip(RoundedCornerShape(50)).background(bg).padding(horizontal = 20.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(MiuixIcons.Info, null, Modifier.size(18.dp), tint = fg)
                        Spacer(Modifier.width(8.dp))
                        Text(msg, color = fg, style = MiuixTheme.textStyles.body2)
                    }
                }
            }

            // ===== 弹窗（位于 Scaffold 内容区内，OverlayDialog 会挂到根弹窗宿主） =====
            if (showNew) NewDownloadDialog(manager, onDismiss = { showNew = false }) { msg -> toast = msg }
            if (showSettings) SettingsDialog(manager, onDismiss = {
                showSettings = false
                configState = manager.config
            }) { msg -> toast = msg }
            if (showMore) MoreActionsDialog(
                onSettings = { showMore = false; showSettings = true },
                onFaq = { showMore = false; infoDialog = "faq" },
                onAbout = { showMore = false; infoDialog = "about" },
                onExit = { showMore = false; onExit() },
                onDismiss = { showMore = false },
            )
            infoDialog?.let { key -> InfoDialog(key, onDismiss = { infoDialog = null }, onToast = { toast = it }) }
            deleteTarget?.let { t -> DeleteDialog(t, onDismiss = { deleteTarget = null }, onConfirm = { removeFile ->
                manager.remove(t.id, removeFile); deleteTarget = null; toast = "已删除任务：${t.filename}"
            }) }
            detailTarget?.let { t -> DetailDialog(t, onDismiss = { detailTarget = null }, onCopy = { text ->
                try { Toolkit.getDefaultToolkit().systemClipboard.setContents(java.awt.datatransfer.StringSelection(text), null); toast = "已复制链接" } catch (_: Exception) { toast = "复制失败" }
            }) }
        }
    }

    if (snapshots.any { it.status in ACTIVE }) {
        LaunchedEffect(Unit) { while (true) { delay(500); manager.refresh() } }
    }
}

@Composable
private fun HamburgerIcon(tint: Color) {
    Canvas(Modifier.size(24.dp)) {
        val stroke = size.width * 0.085f
        listOf(0.28f, 0.5f, 0.72f).forEach { y ->
            drawLine(tint, Offset(size.width * 0.14f, size.height * y), Offset(size.width * 0.86f, size.height * y), strokeWidth = stroke, cap = StrokeCap.Round)
        }
    }
}

@Composable
private fun TopBarAction(icon: ImageVector, desc: String, onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(icon, desc, Modifier.size(25.dp), tint = Color.White)
    }
}

@Composable
private fun EmptyView(title: String?, subtitle: String?, onTag: (String) -> Unit) {
    val cs = MiuixTheme.colorScheme
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth().padding(top = 70.dp)) {
            if (title == "计划任务暂未支持") {
                Box(Modifier.size(78.dp).clip(CircleShape).background(cs.secondaryContainer), contentAlignment = Alignment.Center) {
                    Icon(MiuixIcons.Stopwatch, null, Modifier.size(38.dp), tint = cs.primary)
                }
                Spacer(Modifier.height(16.dp))
                Text(title ?: "", style = MiuixTheme.textStyles.title3, color = cs.onSurface, fontWeight = FontWeight.SemiBold)
                subtitle?.let { Spacer(Modifier.height(6.dp)); Text(it, style = MiuixTheme.textStyles.body2, color = cs.onSurfaceVariantSummary) }
            } else {
                TiltedTag("提示", -10f, -20) { onTag("tips") }
                Spacer(Modifier.height(20.dp))
                TiltedTag("常见问题", 8f, 14) { onTag("faq") }
                Spacer(Modifier.height(20.dp))
                TiltedTag("观看教程", -8f, -4) { onTag("tutorial") }
                if (title != null) {
                    Spacer(Modifier.height(46.dp))
                    Text(title, style = MiuixTheme.textStyles.body2, color = cs.onSurfaceVariantSummary)
                }
            }
        }
    }
}

@Composable
private fun TiltedTag(label: String, angle: Float, offsetX: Int, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .offset(x = offsetX.dp)
            .graphicsLayer {
                rotationZ = angle
                shadowElevation = 16f
                shape = RoundedCornerShape(4.dp)
                clip = true
            }
            .background(BrandPurple)
            .clickable(onClick = onClick)
            .padding(horizontal = 28.dp, vertical = 13.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
    }
}

private fun drawerCategoryIcon(key: String): ImageVector = when (key) {
    "all" -> MiuixIcons.GridView
    "archive" -> MiuixIcons.Layers
    "doc" -> MiuixIcons.Notes
    "music" -> MiuixIcons.Music
    "video" -> MiuixIcons.Play
    "subtitle" -> MiuixIcons.File
    "image" -> MiuixIcons.Image
    "program" -> MiuixIcons.Store
    else -> MiuixIcons.Help
}

@Composable
private fun DrawerPanel(
    config: AppConfig, category: String, themeMode: String,
    onCategory: (String) -> Unit, onConfigChange: (AppConfig) -> Unit, onThemeChange: (String) -> Unit,
    onOpenSettings: () -> Unit, onAbout: () -> Unit, onExit: () -> Unit, onToast: (String) -> Unit,
) {
    val cs = MiuixTheme.colorScheme
    var typeExpanded by remember { mutableStateOf(true) }
    var downloadExpanded by remember { mutableStateOf(true) }
    var appExpanded by remember { mutableStateOf(true) }
    var concurrent by remember(config.maxConcurrent) { mutableStateOf(config.maxConcurrent.toFloat()) }
    var threads by remember(config.connections) { mutableStateOf(config.connections.toFloat()) }

    Column(
        Modifier
            .width(390.dp)
            .fillMaxHeight()
            .shadow(16.dp)
            .background(cs.surface)
            .verticalScroll(rememberScrollState())
            .padding(bottom = 28.dp),
    ) {
        // 抽屉头部：设置 + 快捷按钮（参考手机版抽屉）
        Row(
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(MiuixIcons.Settings, null, Modifier.size(28.dp), tint = cs.onSurfaceVariantSummary)
            Spacer(Modifier.width(16.dp))
            Text("设置", style = MiuixTheme.textStyles.title3, color = cs.onSurfaceSecondary, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            IconButton(onClick = onOpenSettings) { Icon(MiuixIcons.Tune, "完整设置", Modifier.size(24.dp)) }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(cs.dividerLine))

        DrawerSection("类型", typeExpanded) { typeExpanded = !typeExpanded }
        if (typeExpanded) {
            categoryLabels.forEach { (key, label) ->
                val selected = category == key
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(if (selected) cs.onSurface.copy(alpha = 0.09f) else Color.Transparent)
                        .clickable { onCategory(key) }
                        .padding(horizontal = 22.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(drawerCategoryIcon(key), null, Modifier.size(25.dp), tint = cs.onSurfaceVariantSummary)
                    Spacer(Modifier.width(18.dp))
                    Text(label, style = MiuixTheme.textStyles.body1, color = cs.onSurfaceSecondary, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(cs.dividerLine))

        DrawerSection("下载", downloadExpanded) { downloadExpanded = !downloadExpanded }
        if (downloadExpanded) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 22.dp)) {
                Spacer(Modifier.height(2.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("下载位置", style = MiuixTheme.textStyles.body1, color = cs.onSurfaceSecondary)
                        Spacer(Modifier.height(2.dp))
                        Text(config.saveDir, style = MiuixTheme.textStyles.footnote1, color = cs.onSurfaceVariantSummary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    IconButton(onClick = { if (!openFolder(config.saveDir)) onToast("无法打开目录，请确认目录存在") }) {
                        Icon(MiuixIcons.Folder, "打开下载目录", Modifier.size(24.dp))
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text("同时下载：${concurrent.roundToInt()}", style = MiuixTheme.textStyles.body1, color = cs.onSurfaceSecondary)
                Slider(
                    value = concurrent,
                    onValueChange = { concurrent = it.roundToInt().toFloat().coerceIn(1f, 8f) },
                    valueRange = 1f..8f,
                    steps = 6,
                    modifier = Modifier.fillMaxWidth(),
                    onValueChangeFinished = { onConfigChange(config.copy(maxConcurrent = concurrent.roundToInt())) },
                )
                Text("多线程数：${threads.roundToInt()}（上限 32）", style = MiuixTheme.textStyles.body1, color = cs.onSurfaceSecondary)
                Slider(
                    value = threads,
                    onValueChange = { threads = it.roundToInt().toFloat().coerceIn(1f, 32f) },
                    valueRange = 1f..32f,
                    steps = 30,
                    modifier = Modifier.fillMaxWidth(),
                    onValueChangeFinished = { onConfigChange(config.copy(connections = threads.roundToInt())) },
                )
                Text("线程越多不一定越快，建议 4–8，最高 32；服务器不支持分段时自动改为单线程。", style = MiuixTheme.textStyles.footnote2, color = cs.onSurfaceVariantSummary)
                Spacer(Modifier.height(10.dp))
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(cs.dividerLine))

        DrawerSection("应用", appExpanded) { appExpanded = !appExpanded }
        if (appExpanded) {
            Row(
                Modifier.fillMaxWidth().clickable {
                    val next = !config.silentStart
                    onConfigChange(config.copy(silentStart = next))
                    onToast(if (next) "已开启静默启动：下次启动隐藏到托盘" else "已关闭静默启动")
                }.padding(horizontal = 22.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("静默启动", style = MiuixTheme.textStyles.body1, color = cs.onSurfaceSecondary)
                Spacer(Modifier.weight(1f))
                Text(if (config.silentStart) "已开启" else "已关闭", style = MiuixTheme.textStyles.body1, color = if (config.silentStart) cs.primary else cs.onSurfaceVariantSummary)
                Spacer(Modifier.width(6.dp))
                Icon(MiuixIcons.ChevronForward, null, Modifier.size(20.dp).graphicsLayer { rotationZ = 90f }, tint = cs.onSurfaceVariantSummary)
            }
            Row(
                Modifier.fillMaxWidth().clickable { onThemeChange(cycleTheme(themeMode)) }.padding(horizontal = 22.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("应用主题", style = MiuixTheme.textStyles.body1, color = cs.onSurfaceSecondary)
                Spacer(Modifier.weight(1f))
                Text(themeLabel(themeMode), style = MiuixTheme.textStyles.body1, color = cs.onSurface)
                Spacer(Modifier.width(6.dp))
                Icon(MiuixIcons.ChevronForward, null, Modifier.size(20.dp).graphicsLayer { rotationZ = 90f }, tint = cs.onSurfaceVariantSummary)
            }
            Row(
                Modifier.fillMaxWidth().clickable { onAbout() }.padding(horizontal = 22.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(MiuixIcons.Info, null, Modifier.size(24.dp), tint = cs.onSurfaceVariantSummary)
                Spacer(Modifier.width(18.dp))
                Text("关于 DMini", style = MiuixTheme.textStyles.body1, color = cs.onSurfaceSecondary, modifier = Modifier.weight(1f))
                Text("v$APP_VERSION", style = MiuixTheme.textStyles.footnote1, color = cs.onSurfaceVariantSummary)
            }
            Row(
                Modifier.fillMaxWidth().clickable { onExit() }.padding(horizontal = 22.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(MiuixIcons.Close2, null, Modifier.size(24.dp), tint = cs.onSurfaceVariantSummary)
                Spacer(Modifier.width(18.dp))
                Text("退出", style = MiuixTheme.textStyles.body1, color = cs.onSurfaceSecondary)
            }
        }
    }
}

@Composable
private fun DrawerSection(title: String, expanded: Boolean, onToggle: () -> Unit) {
    val cs = MiuixTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(horizontal = 22.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = MiuixTheme.textStyles.body1, color = cs.onSurfaceVariantSummary, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        Icon(MiuixIcons.ChevronForward, null, Modifier.size(22.dp).graphicsLayer { rotationZ = if (expanded) -90f else 90f }, tint = cs.onSurfaceVariantSummary)
    }
}

@Composable
private fun SegmentProgressBars(progress: List<Float>, accent: Color, track: Color) {
    Row(
        modifier = Modifier.fillMaxWidth().height(7.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        progress.forEach { raw ->
            val p = raw.coerceIn(0f, 1f)
            Box(
                Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(50)).background(track),
            ) {
                if (p > 0f) {
                    Box(
                        Modifier.fillMaxWidth(p).fillMaxHeight().clip(RoundedCornerShape(50)).background(accent),
                    )
                }
            }
        }
    }
}

@Composable
private fun TaskCard(t: TaskSnapshot, onPause: () -> Unit, onResume: () -> Unit, onDelete: () -> Unit, onOpen: () -> Unit, onDetail: () -> Unit) {
    val cs = MiuixTheme.colorScheme
    val accent = when (t.status) {
        "finished" -> Color(0xFF34A853)
        "error" -> Color(0xFFE5484D)
        "paused" -> Color(0xFFE8A317)
        "queued" -> cs.onSurfaceVariantSummary
        else -> cs.primary
    }
    val icon = when (t.status) {
        "downloading", "probing" -> MiuixIcons.Download
        "paused", "queued" -> MiuixIcons.Pause
        "finished" -> MiuixIcons.Play
        "error" -> MiuixIcons.Info
        else -> MiuixIcons.File
    }
    Card(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = 18.dp,
        insideMargin = PaddingValues(15.dp),
        colors = CardDefaults.defaultColors(color = cs.surfaceContainer),
        onClick = onDetail,
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Box(Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(accent.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
                Icon(icon, null, Modifier.size(24.dp), tint = accent)
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(t.filename, style = MiuixTheme.textStyles.title3, color = cs.onSurface, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    Spacer(Modifier.width(8.dp))
                    val kindLabel = if (t.kind == "hls") "HLS" else "${t.connections} 线程"
                    Box(Modifier.clip(RoundedCornerShape(8.dp)).background(cs.secondaryContainer).padding(horizontal = 8.dp, vertical = 3.dp)) {
                        Text(kindLabel, style = MiuixTheme.textStyles.footnote2, color = cs.onSecondaryContainer)
                    }
                    Spacer(Modifier.width(6.dp))
                    Box(Modifier.clip(RoundedCornerShape(8.dp)).background(accent.copy(alpha = 0.14f)).padding(horizontal = 8.dp, vertical = 3.dp)) {
                        Text(statusLabel(t.status), style = MiuixTheme.textStyles.footnote2, color = accent)
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(t.url, style = MiuixTheme.textStyles.footnote2, color = cs.onSurfaceVariantSummary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(10.dp))
                if (t.status != "error" && t.status != "queued") {
                    LinearProgressIndicator(
                        progress = { if (t.status == "finished") 1f else t.progress },
                        modifier = Modifier.fillMaxWidth(),
                        height = 7.dp,
                        colors = ProgressIndicatorDefaults.progressIndicatorColors(foregroundColor = accent),
                    )
                    if (t.segProgress.size > 1) {
                        Spacer(Modifier.height(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("每段进度", style = MiuixTheme.textStyles.footnote2, color = cs.onSurfaceVariantSummary)
                            Spacer(Modifier.weight(1f))
                            val segDone = t.segProgress.count { it >= 0.999f }
                            Text("$segDone/${t.segProgress.size} 段完成", style = MiuixTheme.textStyles.footnote2, color = cs.onSurfaceVariantSummary)
                        }
                        Spacer(Modifier.height(4.dp))
                        SegmentProgressBars(
                            progress = t.segProgress,
                            accent = accent,
                            track = cs.onSurface.copy(alpha = 0.09f),
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                }
                val detail = when (t.status) {
                    "downloading" -> buildString {
                        append("${humanSize(t.downloaded)} / ${if (t.totalSize > 0) humanSize(t.totalSize) else "计算中"}")
                        append("   ·   ${humanSpeed(t.speed)}")
                        append("   ·   剩余 ${humanEta(t.eta)}")
                        if (t.kind == "hls" && t.partsTotal > 0) append("   ·   分片 ${t.partsDone}/${t.partsTotal}")
                        else append("   ·   ${(t.progress * 100).toInt()}%")
                    }
                    "probing" -> "正在解析链接，获取文件信息…"
                    "paused" -> "已暂停 · 已下载 ${humanSize(t.downloaded)}${if (t.totalSize > 0) " / ${humanSize(t.totalSize)}" else ""}${if (t.resumable) " · 支持断点续传" else " · 重新开始下载"}"
                    "queued" -> "排队中，等待空闲下载槽位…"
                    "finished" -> "已完成 · ${humanSize(t.downloaded)} · ${t.finishedPath.ifBlank { File(t.saveDir, t.filename).absolutePath }}"
                    "error" -> t.error.ifBlank { "下载失败" }
                    else -> ""
                }
                Text(detail, style = MiuixTheme.textStyles.footnote1, color = if (t.status == "error") accent else cs.onSurfaceSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.width(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                when (t.status) {
                    "downloading", "probing" -> IconButton(onClick = onPause) { Icon(MiuixIcons.Pause, "暂停", Modifier.size(22.dp)) }
                    "paused", "error" -> IconButton(onClick = onResume) {
                        Icon(if (t.status == "error") MiuixIcons.Refresh else MiuixIcons.Play, "继续", Modifier.size(22.dp))
                    }
                    "queued" -> IconButton(onClick = onPause) { Icon(MiuixIcons.Pause, "暂停", Modifier.size(22.dp)) }
                    else -> Spacer(Modifier.width(10.dp))
                }
                if (t.status != "queued") IconButton(onClick = onOpen) { Icon(MiuixIcons.Folder, "打开目录", Modifier.size(22.dp)) }
                IconButton(onClick = onDelete) { Icon(MiuixIcons.Delete, "删除", Modifier.size(22.dp), tint = Color(0xFFE5484D)) }
            }
        }
    }
}

@Composable
private fun MoreActionsDialog(onSettings: () -> Unit, onFaq: () -> Unit, onAbout: () -> Unit, onExit: () -> Unit, onDismiss: () -> Unit) {
    OverlayDialog(
        show = true,
        title = "更多",
        onDismissRequest = onDismiss,
        maxWidth = 440.dp,
    ) {
        Column(Modifier.fillMaxWidth().padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            MoreRow(MiuixIcons.Settings, "设置（保存目录 / 并发 / 线程）", onSettings)
            MoreRow(MiuixIcons.Help, "常见问题", onFaq)
            MoreRow(MiuixIcons.Info, "关于 DMini", onAbout)
            MoreRow(MiuixIcons.Close2, "退出应用", onExit)
            TextButton("取消", onClick = onDismiss, modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun MoreRow(icon: ImageVector, label: String, onClick: () -> Unit) {
    val cs = MiuixTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(cs.secondaryContainer).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(22.dp), tint = cs.onSecondaryContainer)
        Spacer(Modifier.width(12.dp))
        Text(label, style = MiuixTheme.textStyles.body1, color = cs.onSecondaryContainer)
    }
}

@Composable
private fun InfoDialog(key: String, onDismiss: () -> Unit, onToast: (String) -> Unit) {
    val cs = MiuixTheme.colorScheme
    val title = when (key) {
        "tips" -> "提示"
        "faq" -> "常见问题"
        "tutorial" -> "观看教程"
        else -> "关于 DMini"
    }
    val summary = when (key) {
        "tips" -> "DMini 使用小贴士"
        "faq" -> "下载过程中常见的问题"
        "tutorial" -> "四步上手 DMini"
        else -> "1DM+ 风格电脑版 · 基于 Miuix (Compose Desktop)"
    }
    val lines = when (key) {
        "tips" -> listOf(
            "• 支持 HTTP / HTTPS 直链与 HLS（m3u8）点播流下载，暂不支持磁力 / BT。",
            "• 新建下载时可以一次粘贴多个链接，每行一个；剪贴板中已有链接会自动预填。",
            "• 分段线程数不是越多越快，建议 4–8，最高 32；服务器不支持 Range 时会自动改为单线程。",
            "• 多段下载时，任务卡片和详情里会显示「每段进度」，可以直观看到每个线程分段的完成情况。",
            "• 暂停、关闭软件后重新打开，任务会自动恢复为已暂停状态，点击继续即可断点续传。",
            "• 点左上角 ☰ 打开设置抽屉，可按类型筛选任务、调整同时下载数与多线程数、切换主题。",
        )
        "faq" -> listOf(
            "Q：下载速度很慢？\nA：先尝试把多线程数调到 4–8；若服务器限速或单连接，线程再多也不会变快。",
            "Q：关闭软件后还能继续下载吗？\nA：可以。未完成任务会保存在「保存目录/.dmini」中，重新打开后点击继续即可续传；不支持 Range 的链接会重新开始。",
            "Q：HLS 下载完为什么是 .ts？\nA：未检测到 ffmpeg 时会保留合并后的 .ts 文件；安装 ffmpeg 后会自动转封装为 .mp4。",
            "Q：如何删除任务和文件？\nA：点击任务右侧的红色垃圾桶，可选择「仅移除任务」或「删除任务和文件」。",
            "Q：如何查看文件在哪？\nA：已完成任务点击文件夹图标打开所在目录；也可以点击任务卡片查看完整路径。",
        )
        "tutorial" -> listOf(
            "1. 点击右下角紫色「+」按钮，打开新建下载窗口。",
            "2. 粘贴下载链接（支持批量，每行一个），确认保存目录、文件名与分段线程数，点击「开始下载」。",
            "3. 在任务卡片上可以暂停 / 继续、打开所在目录、删除任务；点击卡片查看任务详情与完整链接。",
            "4. 点击左上角 ☰ 打开设置抽屉：按文件类型筛选、调整同时下载数与多线程数、切换亮色 / 暗色主题。",
            "5. 完成！如果喜欢这个项目，欢迎到 GitHub 仓库点个 Star。",
        )
        else -> listOf(
            "版本：v$APP_VERSION",
            "界面：Miuix 0.9.5-rc02 · Compose Multiplatform 1.13",
            "引擎：Kotlin 原生实现（多线程分段 / 断点续传 / HLS）",
            "开源许可：MIT License",
            "项目地址：$RepoUrl",
            "灵感来源：1DM+ 手机版界面布局与紫色配色。",
        )
    }
    OverlayDialog(
        show = true,
        title = title,
        summary = summary,
        onDismissRequest = onDismiss,
        maxWidth = 620.dp,
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
            Column(Modifier.fillMaxWidth().heightIn(max = 360.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                lines.forEach { line ->
                    Text(line, style = MiuixTheme.textStyles.footnote1, color = cs.onSurfaceSecondary)
                }
            }
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                if (key == "tutorial" || key == "about") {
                    TextButton("打开项目主页", onClick = { if (!openUrl(RepoUrl)) onToast("无法打开浏览器，请手动访问 $RepoUrl") })
                    Spacer(Modifier.width(8.dp))
                }
                Button(onClick = onDismiss, colors = ButtonDefaults.buttonColorsPrimary()) { Text("关闭", style = MiuixTheme.textStyles.button) }
            }
        }
    }
}

@Composable
private fun NewDownloadDialog(manager: DownloadManager, onDismiss: () -> Unit, onToast: (String) -> Unit) {
    val cs = MiuixTheme.colorScheme
    val clip = remember { clipboardText().trim() }
    val urlState = rememberTextFieldState(if (Regex("^https?://\\S+$", RegexOption.IGNORE_CASE).matches(clip)) clip else "")
    val dirState = rememberTextFieldState(manager.config.saveDir)
    val nameState = rememberTextFieldState()
    var connections by remember { mutableStateOf(manager.config.connections) }
    var error by remember { mutableStateOf("") }

    OverlayDialog(
        show = true,
        title = "新建下载",
        summary = "支持 HTTP / HTTPS 直链与 HLS（m3u8）点播流；批量添加时每行一个链接",
        onDismissRequest = onDismiss,
        maxWidth = 640.dp,
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
            TextField(state = urlState, modifier = Modifier.fillMaxWidth(), label = "下载链接（每行一个）", useLabelAsPlaceholder = true,
                lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = 5))
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextField(state = dirState, modifier = Modifier.weight(1f), label = "保存目录", useLabelAsPlaceholder = true)
                Spacer(Modifier.width(8.dp))
                TextButton("默认", onClick = { dirState.edit { replace(0, length, manager.config.saveDir) } }, minWidth = 64.dp)
            }
            Spacer(Modifier.height(12.dp))
            TextField(state = nameState, modifier = Modifier.fillMaxWidth(), label = "文件名（可选，仅单个链接生效，留空自动识别）", useLabelAsPlaceholder = true)
            Spacer(Modifier.height(16.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("分段线程数", style = MiuixTheme.textStyles.body1, color = cs.onSurface)
                Spacer(Modifier.width(10.dp))
                Text("$connections", style = MiuixTheme.textStyles.body1, color = cs.primary, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(12.dp))
                Slider(
                    value = connections.toFloat(),
                    onValueChange = { connections = it.roundToInt().coerceIn(1, 32) },
                    modifier = Modifier.weight(1f),
                    valueRange = 1f..32f,
                    steps = 30,
                )
            }
            Text("线程越多不一定越快，建议 4–8，最高 32；服务器不支持分段时自动改为单线程。", style = MiuixTheme.textStyles.footnote2, color = cs.onSurfaceVariantSummary)
            if (error.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(error, style = MiuixTheme.textStyles.footnote1, color = Color(0xFFE5484D))
            }
            Spacer(Modifier.height(18.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                TextButton("取消", onClick = onDismiss)
                Spacer(Modifier.width(10.dp))
                Button(
                    onClick = {
                        val urls = urlState.text.toString().lines().map { it.trim() }.filter { it.isNotEmpty() }
                        if (urls.isEmpty()) { error = "请至少输入一个下载链接"; return@Button }
                        val dir = dirState.text.toString().trim()
                        if (dir.isEmpty()) { error = "保存目录不能为空"; return@Button }
                        val bad = urls.firstOrNull { !Regex("^https?://.+", RegexOption.IGNORE_CASE).containsMatchIn(it) }
                        if (bad != null) { error = "链接格式不正确：$bad"; return@Button }
                        var ok = 0; var lastErr = ""
                        urls.forEach { u ->
                            try {
                                val name = if (urls.size == 1 && nameState.text.isNotBlank()) nameState.text.toString().trim() else null
                                manager.add(u, dir, name, connections); ok++
                            } catch (e: Exception) { lastErr = e.message ?: "添加失败" }
                        }
                        if (ok > 0) { onToast("已添加 $ok 个下载任务"); onDismiss() } else error = lastErr.ifBlank { "添加失败" }
                    },
                    colors = ButtonDefaults.buttonColorsPrimary(),
                    insideMargin = PaddingValues(horizontal = 22.dp, vertical = 12.dp),
                ) { Text("开始下载", style = MiuixTheme.textStyles.button) }
            }
        }
    }
}

@Composable
private fun SettingsDialog(manager: DownloadManager, onDismiss: () -> Unit, onToast: (String) -> Unit) {
    val cs = MiuixTheme.colorScheme
    val dirState = rememberTextFieldState(manager.config.saveDir)
    var connections by remember { mutableStateOf(manager.config.connections) }
    var concurrent by remember { mutableStateOf(manager.config.maxConcurrent) }
    var silentStart by remember { mutableStateOf(manager.config.silentStart) }
    OverlayDialog(
        show = true,
        title = "设置",
        summary = "修改后立即生效并保存在 ~/.dmini/config.json",
        onDismissRequest = onDismiss,
        maxWidth = 620.dp,
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
            TextField(state = dirState, modifier = Modifier.fillMaxWidth(), label = "默认保存目录", useLabelAsPlaceholder = true)
            Spacer(Modifier.height(16.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("默认分段线程数", style = MiuixTheme.textStyles.body1, color = cs.onSurface, modifier = Modifier.width(124.dp))
                Text("$connections", style = MiuixTheme.textStyles.body1, color = cs.primary, fontWeight = FontWeight.Bold, modifier = Modifier.width(34.dp))
                Slider(value = connections.toFloat(), onValueChange = { connections = it.roundToInt().coerceIn(1, 32) }, modifier = Modifier.weight(1f), valueRange = 1f..32f, steps = 30)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("最大同时任务", style = MiuixTheme.textStyles.body1, color = cs.onSurface, modifier = Modifier.width(124.dp))
                Text("$concurrent", style = MiuixTheme.textStyles.body1, color = cs.primary, fontWeight = FontWeight.Bold, modifier = Modifier.width(34.dp))
                Slider(value = concurrent.toFloat(), onValueChange = { concurrent = it.roundToInt().coerceIn(1, 8) }, modifier = Modifier.weight(1f), valueRange = 1f..8f, steps = 6)
            }
            Row(
                Modifier.fillMaxWidth().clickable { silentStart = !silentStart }.padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("静默启动（启动时隐藏到托盘）", style = MiuixTheme.textStyles.body1, color = cs.onSurface, modifier = Modifier.weight(1f))
                Text(if (silentStart) "已开启" else "已关闭", style = MiuixTheme.textStyles.body1, color = if (silentStart) cs.primary else cs.onSurfaceVariantSummary, fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.height(6.dp))
            Card(Modifier.fillMaxWidth(), cornerRadius = 14.dp, insideMargin = PaddingValues(12.dp), colors = CardDefaults.defaultColors(color = cs.secondaryContainer)) {
                Text("提示：HLS 下载需要 ffmpeg 才能自动转封装为 MP4（未检测到时保存为 .ts）；AES-128 加密与直播流暂不支持。", style = MiuixTheme.textStyles.footnote1, color = cs.onSecondaryContainer)
            }
            Spacer(Modifier.height(18.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton("取消", onClick = onDismiss)
                Spacer(Modifier.width(10.dp))
                Button(
                    onClick = {
                        val dir = dirState.text.toString().trim()
                        if (dir.isEmpty()) return@Button
                        manager.saveConfig(manager.config.copy(saveDir = dir, connections = connections, maxConcurrent = concurrent, silentStart = silentStart))
                        onToast("设置已保存"); onDismiss()
                    },
                    colors = ButtonDefaults.buttonColorsPrimary(),
                    insideMargin = PaddingValues(horizontal = 22.dp, vertical = 12.dp),
                ) { Text("保存", style = MiuixTheme.textStyles.button) }
            }
        }
    }
}

@Composable
private fun DeleteDialog(t: TaskSnapshot, onDismiss: () -> Unit, onConfirm: (Boolean) -> Unit) {
    val fileExists = t.status == "finished" && t.finishedPath.isNotBlank() && File(t.finishedPath).exists()
    OverlayDialog(
        show = true,
        title = "删除任务",
        summary = "「${t.filename}」\n${if (fileExists) "可只移除任务，或同时删除已下载文件（不可恢复）。" else "未完成的临时文件会一并清理，此操作不可恢复。"}",
        onDismissRequest = onDismiss,
        maxWidth = 480.dp,
    ) {
        Column(Modifier.fillMaxWidth().padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (fileExists) {
                Button(onClick = { onConfirm(true) }, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(color = Color(0xFFE5484D), contentColor = Color.White)) {
                    Text("删除任务和文件", style = MiuixTheme.textStyles.button, color = Color.White)
                }
            }
            Button(onClick = { onConfirm(false) }, modifier = Modifier.fillMaxWidth()) {
                Text(if (fileExists) "仅移除任务（保留文件）" else "确认删除任务", style = MiuixTheme.textStyles.button)
            }
            TextButton("取消", onClick = onDismiss, modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun DetailDialog(t: TaskSnapshot, onDismiss: () -> Unit, onCopy: (String) -> Unit) {
    val cs = MiuixTheme.colorScheme
    OverlayDialog(
        show = true,
        title = "任务详情",
        summary = statusLabel(t.status),
        onDismissRequest = onDismiss,
        maxWidth = 640.dp,
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
            DetailRow("文件名", t.filename)
            DetailRow("状态", "${statusLabel(t.status)}  ·  ${(if (t.status == "finished") 1f else t.progress).let { (it * 100).toInt() }}%")
            DetailRow("已下载", "${humanSize(t.downloaded)} / ${if (t.totalSize > 0) humanSize(t.totalSize) else "未知"}")
            DetailRow("下载方式", if (t.kind == "hls") "HLS 点播流（${t.partsDone}/${t.partsTotal} 分片）" else "${t.connections} 线程 · ${if (t.supportsRange) "Range 分段" else "单连接"}")
            if (t.segProgress.size > 1) {
                val segDone = t.segProgress.count { it >= 0.999f }
                DetailRow("每段进度", "$segDone/${t.segProgress.size} 段完成")
                SegmentProgressBars(
                    progress = t.segProgress,
                    accent = cs.primary,
                    track = cs.onSurface.copy(alpha = 0.09f),
                )
                Spacer(Modifier.height(8.dp))
                t.segProgress.chunked(8).forEachIndexed { rowIdx, row ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                        row.forEachIndexed { col, p ->
                            Text(
                                "#%02d %3.0f%%".format(rowIdx * 8 + col + 1, p.coerceIn(0f, 1f) * 100),
                                style = MiuixTheme.textStyles.footnote2,
                                color = cs.onSurfaceSecondary,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        repeat(8 - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
                Spacer(Modifier.height(6.dp))
            }
            DetailRow("保存目录", t.saveDir)
            if (t.finishedPath.isNotBlank()) DetailRow("输出文件", t.finishedPath)
            if (t.error.isNotBlank()) DetailRow("错误信息", t.error)
            Spacer(Modifier.height(8.dp))
            SelectionContainer { Text(t.url, style = MiuixTheme.textStyles.footnote1, color = cs.onSurfaceSecondary) }
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton("复制链接", onClick = { onCopy(t.url) })
                Spacer(Modifier.width(8.dp))
                Button(onClick = onDismiss, colors = ButtonDefaults.buttonColorsPrimary()) { Text("关闭", style = MiuixTheme.textStyles.button) }
            }
        }
    }
}

@Composable
private fun DetailRow(label: String, value: String) {
    val cs = MiuixTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
        Text(label, style = MiuixTheme.textStyles.footnote1, color = cs.onSurfaceVariantSummary, modifier = Modifier.width(78.dp))
        SelectionContainer { Text(value, style = MiuixTheme.textStyles.footnote1, color = cs.onSurface, modifier = Modifier.weight(1f)) }
    }
}
