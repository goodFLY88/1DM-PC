import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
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
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController
import java.awt.Desktop
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.io.File

private val ACTIVE = setOf("probing", "downloading")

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

private fun clipboardText(): String = try {
    val data = Toolkit.getDefaultToolkit().systemClipboard.getData(DataFlavor.stringFlavor)
    data as? String ?: ""
} catch (_: Exception) { "" }

fun main() = application {
    val manager = remember { DownloadManager() }
    val themeController = remember { ThemeController(ColorSchemeMode.System) }
    val state = rememberWindowState(
        size = DpSize(1160.dp, 760.dp),
        position = WindowPosition.Aligned(Alignment.Center),
    )
    Window(
        onCloseRequest = { manager.shutdown(); exitApplication() },
        title = "DMini · 1DM+ 电脑版",
        icon = androidx.compose.ui.res.painterResource("icon.png"),
        state = state,
    ) {
        MiuixTheme(controller = themeController) {
            App(manager)
        }
    }
}

@Composable
private fun App(manager: DownloadManager) {
    val snapshots by manager.snapshotsFlow.collectAsState()
    var filter by remember { mutableStateOf("all") }
    val searchState = rememberTextFieldState()
    val query = searchState.text.toString()
    var showNew by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var deleteTarget by remember { mutableStateOf<TaskSnapshot?>(null) }
    var detailTarget by remember { mutableStateOf<TaskSnapshot?>(null) }
    var toast by remember { mutableStateOf<String?>(null) }
    val cs = MiuixTheme.colorScheme

    LaunchedEffect(toast) { if (toast != null) { delay(2600); toast = null } }

    val active = snapshots.count { it.status in ACTIVE }
    val downloading = snapshots.count { it.status == "downloading" }
    val finished = snapshots.count { it.status == "finished" }
    val failed = snapshots.count { it.status == "error" }
    val totalSpeed = snapshots.filter { it.status == "downloading" }.sumOf { it.speed }

    val filtered = snapshots.filter { t ->
        val okFilter = when (filter) {
            "downloading" -> t.status == "downloading" || t.status == "probing"
            "finished" -> t.status == "finished"
            "paused" -> t.status == "paused" || t.status == "queued"
            "error" -> t.status == "error"
            else -> true
        }
        val okQuery = query.isBlank() || t.filename.contains(query, true) || t.url.contains(query, true)
        okFilter && okQuery
    }

    Box(Modifier.fillMaxSize().background(cs.surface)) {
        Scaffold(
            containerColor = cs.surface,
            topBar = {
                SmallTopAppBar(
                    title = "DMini",
                    subtitle = "1DM+ 风格电脑版 · v$APP_VERSION  ·  Miuix Compose Desktop",
                    actions = {
                        IconButton(onClick = { showNew = true }) { Icon(MiuixIcons.Add, "新建下载", Modifier.size(24.dp)) }
                        IconButton(onClick = { showSettings = true }) { Icon(MiuixIcons.Settings, "设置", Modifier.size(24.dp)) }
                        Spacer(Modifier.width(6.dp))
                    },
                )
            },
        ) { padding ->
            Row(Modifier.fillMaxSize().padding(padding).padding(horizontal = 20.dp, vertical = 6.dp)) {
                Sidebar(
                    filter = filter, onFilter = { filter = it },
                    total = snapshots.size, downloading = downloading, finished = finished, failed = failed,
                    onNew = { showNew = true }, onSettings = { showSettings = true },
                )
                Spacer(Modifier.width(20.dp))
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextField(
                            state = searchState,
                            modifier = Modifier.weight(1f),
                            label = "搜索任务（文件名或链接）",
                            useLabelAsPlaceholder = true,
                        )
                        Spacer(Modifier.width(12.dp))
                        Button(
                            onClick = { showNew = true },
                            colors = ButtonDefaults.buttonColorsPrimary(),
                            minWidth = 132.dp,
                            insideMargin = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
                        ) {
                            Icon(MiuixIcons.Add, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("新建下载", style = MiuixTheme.textStyles.button)
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.fillMaxWidth()) {
                        StatCard("正在下载", downloading.toString(), cs.primary, Modifier.weight(1f))
                        StatCard("当前速度", humanSpeed(totalSpeed), Color(0xFF34A853), Modifier.weight(1f))
                        StatCard("已完成", finished.toString(), Color(0xFF8B5CF6), Modifier.weight(1f))
                        StatCard("失败任务", failed.toString(), Color(0xFFE5484D), Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(14.dp))
                    if (filtered.isEmpty()) {
                        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Box(
                                    Modifier.size(78.dp).clip(CircleShape).background(cs.secondaryContainer),
                                    contentAlignment = Alignment.Center,
                                ) { Icon(MiuixIcons.Download, null, Modifier.size(38.dp), tint = cs.primary) }
                                Spacer(Modifier.height(16.dp))
                                Text(if (snapshots.isEmpty()) "还没有下载任务" else "没有符合条件的任务", style = MiuixTheme.textStyles.title3, color = cs.onSurface)
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    if (snapshots.isEmpty()) "点击右上角「新建下载」，粘贴 HTTP/HTTPS 或 HLS(m3u8) 链接开始" else "换个筛选条件或搜索关键词试试",
                                    style = MiuixTheme.textStyles.body2, color = cs.onSurfaceVariantSummary,
                                )
                                if (snapshots.isEmpty()) {
                                    Spacer(Modifier.height(18.dp))
                                    Button(onClick = { showNew = true }, colors = ButtonDefaults.buttonColorsPrimary()) {
                                        Text("新建下载", style = MiuixTheme.textStyles.button)
                                    }
                                }
                            }
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxWidth().weight(1f),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            contentPadding = PaddingValues(bottom = 18.dp),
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
                }
            }
    if (showNew) NewDownloadDialog(manager, onDismiss = { showNew = false }) { msg -> toast = msg }
    if (showSettings) SettingsDialog(manager, onDismiss = { showSettings = false }) { msg -> toast = msg }
    deleteTarget?.let { t -> DeleteDialog(t, onDismiss = { deleteTarget = null }, onConfirm = { removeFile ->
        manager.remove(t.id, removeFile); deleteTarget = null; toast = "已删除任务：${t.filename}"
    }) }
    detailTarget?.let { t -> DetailDialog(t, onDismiss = { detailTarget = null }, onCopy = { text ->
        try { Toolkit.getDefaultToolkit().systemClipboard.setContents(java.awt.datatransfer.StringSelection(text), null); toast = "已复制链接" } catch (_: Exception) { toast = "复制失败" }
    }) }
        }
        toast?.let { msg ->
            Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 28.dp)) {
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
        if (active > 0) {
            LaunchedEffect(Unit) { while (true) { delay(500); manager.refresh() } }
        }
    }

}

@Composable
private fun Sidebar(
    filter: String, onFilter: (String) -> Unit, total: Int, downloading: Int, finished: Int, failed: Int,
    onNew: () -> Unit, onSettings: () -> Unit,
) {
    val cs = MiuixTheme.colorScheme
    Column(Modifier.width(206.dp).fillMaxHeight().padding(bottom = 18.dp)) {
        Card(Modifier.fillMaxWidth(), cornerRadius = 20.dp, insideMargin = PaddingValues(16.dp), colors = CardDefaults.defaultColors(color = cs.primary)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(cs.onPrimary.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
                    Icon(MiuixIcons.Download, null, Modifier.size(24.dp), tint = cs.onPrimary)
                }
                Spacer(Modifier.width(10.dp))
                Column {
                    Text("DMini", style = MiuixTheme.textStyles.title3, color = cs.onPrimary, fontWeight = FontWeight.Bold)
                    Text("1DM+ 电脑版", style = MiuixTheme.textStyles.footnote2, color = cs.onPrimary.copy(alpha = 0.85f))
                }
            }
            Spacer(Modifier.height(12.dp))
            Text("多线程分段 · 断点续传 · HLS 流下载", style = MiuixTheme.textStyles.footnote2, color = cs.onPrimary.copy(alpha = 0.88f))
        }
        Spacer(Modifier.height(14.dp))
        Card(Modifier.fillMaxWidth(), cornerRadius = 18.dp, insideMargin = PaddingValues(8.dp), colors = CardDefaults.defaultColors(color = cs.surfaceContainer)) {
            NavItem("全部任务", total.toString(), MiuixIcons.File, filter == "all") { onFilter("all") }
            NavItem("正在下载", downloading.toString(), MiuixIcons.Download, filter == "downloading") { onFilter("downloading") }
            NavItem("已完成", finished.toString(), MiuixIcons.Play, filter == "finished") { onFilter("finished") }
            NavItem("已暂停 / 排队", "", MiuixIcons.Pause, filter == "paused") { onFilter("paused") }
            NavItem("失败", failed.toString(), MiuixIcons.Info, filter == "error") { onFilter("error") }
        }
        Spacer(Modifier.height(14.dp))
        Card(Modifier.fillMaxWidth(), cornerRadius = 18.dp, insideMargin = PaddingValues(8.dp), colors = CardDefaults.defaultColors(color = cs.surfaceContainer)) {
            NavItem("新建下载", "", MiuixIcons.Add, false) { onNew() }
            NavItem("设置", "", MiuixIcons.Settings, false) { onSettings() }
        }
        Spacer(Modifier.weight(1f))
        Text(
            "保存目录\n${DownloadManager.previewSaveDir()}",
            style = MiuixTheme.textStyles.footnote2, color = cs.onSurfaceVariantSummary,
            modifier = Modifier.padding(horizontal = 8.dp), maxLines = 3, overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun NavItem(label: String, badge: String, icon: androidx.compose.ui.graphics.vector.ImageVector, selected: Boolean, onClick: () -> Unit) {
    val cs = MiuixTheme.colorScheme
    val bg = if (selected) cs.primary.copy(alpha = 0.14f) else Color.Transparent
    val fg = if (selected) cs.primary else cs.onSurface
    Row(
        Modifier.fillMaxWidth().padding(vertical = 2.dp).clip(RoundedCornerShape(12.dp)).background(bg).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(20.dp), tint = fg)
        Spacer(Modifier.width(10.dp))
        Text(label, style = MiuixTheme.textStyles.body1, color = fg, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal, modifier = Modifier.weight(1f))
        if (badge.isNotEmpty()) {
            Text(badge, style = MiuixTheme.textStyles.footnote2, color = if (selected) cs.primary else cs.onSurfaceVariantSummary)
        }
    }
}

@Composable
private fun StatCard(title: String, value: String, accent: Color, modifier: Modifier = Modifier) {
    val cs = MiuixTheme.colorScheme
    Card(modifier, cornerRadius = 18.dp, insideMargin = PaddingValues(horizontal = 16.dp, vertical = 13.dp), colors = CardDefaults.defaultColors(color = cs.surfaceContainer)) {
        Column {
            Text(title, style = MiuixTheme.textStyles.footnote2, color = cs.onSurfaceVariantSummary)
            Spacer(Modifier.height(4.dp))
            Text(value, style = MiuixTheme.textStyles.title2, color = accent, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
        cornerRadius = 20.dp,
        insideMargin = PaddingValues(16.dp),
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
private fun NewDownloadDialog(manager: DownloadManager, onDismiss: () -> Unit, onToast: (String) -> Unit) {
    val cs = MiuixTheme.colorScheme
    val clip = remember { clipboardText().trim() }
    var urlText by remember { mutableStateOf(if (Regex("^https?://\\S+$", RegexOption.IGNORE_CASE).matches(clip)) clip else "") }
    var saveDir by remember { mutableStateOf(manager.config.saveDir) }
    var filename by remember { mutableStateOf("") }
    var connections by remember { mutableStateOf(manager.config.connections) }
    var error by remember { mutableStateOf("") }
    val urlState = rememberTextFieldState(urlText)
    val dirState = rememberTextFieldState(saveDir)
    val nameState = rememberTextFieldState(filename)

    OverlayDialog(
        show = true,
        title = "新建下载",
        summary = "支持 HTTP / HTTPS 直链与 HLS（m3u8）点播流；批量添加时每行一个链接",
        onDismissRequest = onDismiss,
        maxWidth = 640.dp,
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
            TextField(state = urlState, modifier = Modifier.fillMaxWidth(), label = "下载链接（每行一个）", useLabelAsPlaceholder = true,
                lineLimits = androidx.compose.foundation.text.input.TextFieldLineLimits.MultiLine(maxHeightInLines = 5))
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
                    onValueChange = { connections = it.toInt().coerceIn(1, 16) },
                    modifier = Modifier.weight(1f),
                    valueRange = 1f..16f,
                    steps = 14,
                )
            }
            Text("线程越多不一定越快，建议 4–8；服务器不支持分段时自动改为单线程。", style = MiuixTheme.textStyles.footnote2, color = cs.onSurfaceVariantSummary)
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
                Slider(value = connections.toFloat(), onValueChange = { connections = it.toInt().coerceIn(1, 16) }, modifier = Modifier.weight(1f), valueRange = 1f..16f, steps = 14)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("最大同时任务", style = MiuixTheme.textStyles.body1, color = cs.onSurface, modifier = Modifier.width(124.dp))
                Text("$concurrent", style = MiuixTheme.textStyles.body1, color = cs.primary, fontWeight = FontWeight.Bold, modifier = Modifier.width(34.dp))
                Slider(value = concurrent.toFloat(), onValueChange = { concurrent = it.toInt().coerceIn(1, 8) }, modifier = Modifier.weight(1f), valueRange = 1f..8f, steps = 6)
            }
            Spacer(Modifier.height(10.dp))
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
                        manager.saveConfig(AppConfig(saveDir = dir, connections = connections, maxConcurrent = concurrent))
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
    val cs = MiuixTheme.colorScheme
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
