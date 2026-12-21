package dmini

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.net.URLDecoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.Duration
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicLongArray

const val APP_VERSION = "1.3.0"
private const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Safari/537.36 DMini/1.1"
private const val MIN_SEG = 256L * 1024
private const val CHUNK = 64 * 1024

class DownloadError(message: String) : Exception(message)
private class PauseException : Exception()

class ProbeInfo(
    val url: String, val isHls: Boolean, val totalSize: Long, val supportsRange: Boolean,
    val filename: String, val playlist: String = "",
)

@Serializable
data class AppConfig(
    @SerialName("save_dir") val saveDir: String = defaultSaveDir(),
    val connections: Int = 8,
    @SerialName("max_concurrent") val maxConcurrent: Int = 2,
    val theme: String = "light",
    @SerialName("silent_start") val silentStart: Boolean = false,
)

@Serializable
data class SessionFile(val version: Int = 1, val tasks: List<TaskSnapshot> = emptyList())

@Serializable
data class TaskSnapshot(
    val id: String = "", val url: String = "",
    @SerialName("save_dir") val saveDir: String = "",
    val filename: String = "download", val connections: Int = 8, val kind: String = "http",
    val status: String = "queued",
    @SerialName("total_size") val totalSize: Long = 0,
    val downloaded: Long = 0,
    val speed: Double = 0.0, val eta: Double? = null,
    val error: String = "",
    val progress: Float = 0f,
    @SerialName("seg_progress") val segProgress: List<Float> = emptyList(),
    val resumable: Boolean = true,
    @SerialName("supports_range") val supportsRange: Boolean = false,
    @SerialName("parts_done") val partsDone: Int = 0,
    @SerialName("parts_total") val partsTotal: Int = 0,
    @SerialName("finished_path") val finishedPath: String = "",
    @SerialName("created_at") val createdAt: Double = 0.0,
    @SerialName("custom_filename") val customFilename: Boolean = false,
)

@Serializable
data class SegState(val start: Long, val end: Long)

@Serializable
private data class TaskStateFile(
    val version: Int = 1, val id: String = "", val url: String = "", val resolvedUrl: String = "",
    val kind: String = "http", val filename: String = "",
    val totalSize: Long = 0, val supportsRange: Boolean = false,
    val segments: List<SegState> = emptyList(),
    val partsDone: Int = 0, val partsTotal: Int = 0,
)

private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = true }

private fun defaultSaveDir(): String = File(System.getProperty("user.home"), "Downloads").absolutePath

private fun appHome(): File {
    val override = System.getenv("DMINI_HOME")
    return if (!override.isNullOrBlank()) File(override) else File(System.getProperty("user.home"), ".dmini")
}

private fun sanitizeFilename(raw: String): String {
    var name = URLDecoder.decode(raw, StandardCharsets.UTF_8).trim().trim('"', '\'')
    name = name.replace(Regex("[<>:\"/\\\\|?*\\x00-\\x1f]"), "_").trim().trimEnd('.').trim()
    if (name.isEmpty()) name = "download"
    if (name.length > 160) {
        val dot = name.lastIndexOf('.')
        val ext = if (dot > 0) name.substring(dot).take(16) else ""
        name = name.substring(0, 160 - ext.length) + ext
    }
    return name
}

private fun filenameFromUrl(url: String): String {
    val path = try { URI(url).path } catch (_: Exception) { "" } ?: ""
    val base = path.trimEnd('/').substringAfterLast('/')
    return sanitizeFilename(base.ifEmpty { "download" })
}

private fun filenameFromHeaders(url: String, headers: java.net.http.HttpHeaders): String {
    val cd = headers.firstValue("content-disposition").orElse("")
    if (cd.isNotBlank()) {
        Regex("filename\\*\\s*=\\s*([^;]+)", RegexOption.IGNORE_CASE).find(cd)?.let {
            var v = it.groupValues[1].trim().trim('"')
            if (v.lowercase().startsWith("utf-8''")) v = v.substring(7)
            return sanitizeFilename(v)
        }
        Regex("filename\\s*=\\s*\"([^\"]+)\"", RegexOption.IGNORE_CASE).find(cd)?.let { return sanitizeFilename(it.groupValues[1]) }
        Regex("filename\\s*=\\s*([^;]+)", RegexOption.IGNORE_CASE).find(cd)?.let { return sanitizeFilename(it.groupValues[1].trim()) }
    }
    return filenameFromUrl(url)
}

private fun cleanupStateRoot(saveDir: String) {
    val p = File(saveDir, ".dmini")
    if (p.isDirectory && p.list()?.isEmpty() == true) p.delete()
}

private fun uniqueFile(dir: File, filename: String): File {
    var f = File(dir, filename)
    if (!f.exists()) return f
    val dot = filename.lastIndexOf('.')
    val stem = if (dot > 0) filename.substring(0, dot) else filename
    val ext = if (dot > 0) filename.substring(dot) else ""
    for (i in 1..9999) {
        f = File(dir, "$stem ($i)$ext")
        if (!f.exists()) return f
    }
    return File(dir, "$stem-${UUID.randomUUID().toString().take(6)}$ext")
}

fun humanSize(bytes: Long): String {
    if (bytes < 0) return "—"
    var v = bytes.toDouble()
    val units = listOf("B", "KB", "MB", "GB", "TB")
    for (i in units.indices) {
        if (v < 1024.0 || i == units.lastIndex) {
            return if (i == 0) "${v.toLong()} B" else String.format("%.1f %s", v, units[i])
        }
        v /= 1024.0
    }
    return "${v.toLong()} B"
}

fun humanSpeed(bytesPerSec: Double): String = if (bytesPerSec <= 0.5) "0 B/s" else humanSize(bytesPerSec.toLong()) + "/s"

fun humanEta(seconds: Double?): String {
    if (seconds == null || seconds < 0) return "—"
    val s = seconds.toLong().coerceAtLeast(0)
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, (s % 3600) / 60, s % 60) else "%02d:%02d".format(s / 60, s % 60)
}

private fun findFfmpeg(): String? {
    val path = System.getenv("PATH") ?: return null
    for (dir in path.split(File.pathSeparator)) {
        val f = File(dir, if (System.getProperty("os.name").lowercase().contains("win")) "ffmpeg.exe" else "ffmpeg")
        if (f.canExecute()) return f.absolutePath
    }
    return null
}

class DownloadManager(home: File = appHome()) {
    val homeDir: File = home.also { it.mkdirs() }
    private val configFile = File(homeDir, "config.json")
    private val sessionFile = File(homeDir, "tasks.json")
    private val stateJson = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = true }

    var config: AppConfig = AppConfig()
        private set

    private val tasks = ConcurrentHashMap<String, Task>()
    private val http: HttpClient = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(20))
        .followRedirects(HttpClient.Redirect.NORMAL)
        .version(HttpClient.Version.HTTP_1_1)
        .build()

    private val _snapshots = MutableStateFlow<List<TaskSnapshot>>(emptyList())
    val snapshotsFlow: StateFlow<List<TaskSnapshot>> = _snapshots

    init {
        loadConfig()
        loadSession()
        publish()
    }

    fun loadConfig() {
        try {
            if (configFile.exists()) config = stateJson.decodeFromString<AppConfig>(configFile.readText())
        } catch (_: Exception) { }
        config = config.copy(
            connections = config.connections.coerceIn(1, 32),
            maxConcurrent = config.maxConcurrent.coerceIn(1, 10),
            saveDir = File(config.saveDir).absolutePath,
        )
    }

    fun saveConfig(cfg: AppConfig) {
        config = cfg.copy(
            connections = cfg.connections.coerceIn(1, 32),
            maxConcurrent = cfg.maxConcurrent.coerceIn(1, 10),
            saveDir = File(cfg.saveDir).absolutePath,
        )
        try { configFile.writeText(stateJson.encodeToString(config)) } catch (_: Exception) { }
        synchronized(this) { schedule() }
    }

    fun add(url: String, saveDir: String? = null, filename: String? = null, connections: Int? = null, start: Boolean = true): TaskSnapshot {
        val clean = url.trim()
        if (!Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(clean)) throw IllegalArgumentException("仅支持 http / https 链接")
        val dir = File(saveDir ?: config.saveDir).absoluteFile
        if (!dir.exists() && !dir.mkdirs()) throw IllegalArgumentException("无法创建保存目录：${dir.absolutePath}")
        if (!dir.canWrite()) throw IllegalArgumentException("保存目录不可写：${dir.absolutePath}")
        val task = Task(
            id = UUID.randomUUID().toString().replace("-", "").take(12),
            url = clean, saveDir = dir.absolutePath,
            filename = if (filename != null) sanitizeFilename(filename) else filenameFromUrl(clean),
            connections = (connections ?: config.connections).coerceIn(1, 32),
            customFilename = filename != null,
            createdAt = System.currentTimeMillis() / 1000.0,
        )
        task.status = if (start) "queued" else "paused"
        tasks[task.id] = task
        saveSession(); publish()
        if (start) synchronized(this) { schedule() }
        return task.snapshot()
    }

    fun pause(id: String) {
        val t = tasks[id] ?: return
        if (t.status == "queued") {
            t.status = "paused"
        } else if (t.status in ACTIVE) {
            t.pauseRequested = true
            t.closeActiveStreams()
        }
        saveSession(); publish()
    }

    fun resume(id: String) {
        val t = tasks[id] ?: return
        if (t.status == "paused" || t.status == "error") {
            t.pauseRequested = false; t.abortRequested = false; t.error = ""; t.status = "queued"
            saveSession(); publish()
            synchronized(this) { schedule() }
        }
    }

    fun remove(id: String, deleteFile: Boolean = false) {
        val t = tasks[id] ?: return
        t.removed = true; t.abortRequested = true; t.closeActiveStreams()
        t.thread?.join(2500)
        tasks.remove(id)
        t.stateDir.deleteRecursively()
        cleanupStateRoot(t.saveDir)
        if (deleteFile && t.finishedPath.isNotBlank()) File(t.finishedPath).delete()
        saveSession(); publish()
        synchronized(this) { schedule() }
    }

    fun shutdown() {
        val active = tasks.values.filter { it.status in ACTIVE }
        active.forEach { it.pauseRequested = true; it.closeActiveStreams() }
        active.forEach { it.thread?.join(2500); if (it.status in ACTIVE) it.status = "paused"; it.saveState() }
        saveSession(); publish()
    }

    private fun schedule() {
        synchronized(this) {
            var active = tasks.values.count { it.status in ACTIVE }
            if (active >= config.maxConcurrent) return
            val queued = tasks.values.filter { it.status == "queued" && it.thread?.isAlive != true }.sortedBy { it.createdAt }
            for (t in queued) {
                if (active >= config.maxConcurrent) break
                t.pauseRequested = false; t.abortRequested = false; t.error = ""; t.status = "probing"
                val th = Thread({ runTask(t) }, "task-${t.id}").also { it.isDaemon = true }
                t.thread = th; th.start(); active++
            }
            saveSession(); publish()
        }
    }

    private fun onTaskFinished(t: Task) {
        synchronized(this) { saveSession(); publish(); schedule() }
    }

    private fun publish() {
        _snapshots.value = tasks.values.sortedByDescending { it.createdAt }.map { it.snapshot() }
    }

    fun refresh() = publish()

    companion object {
        val ACTIVE = setOf("probing", "downloading")
        fun previewSaveDir(): String = defaultSaveDir()
    }

    private fun runTask(t: Task) {
        try {
            t.status = "probing"
            val info = probe(t.url)
            checkStop(t)
            if (t.removed) return
            t.resolvedUrl = info.url
            if (!t.customFilename) t.filename = info.filename
            if (info.isHls) runHls(t, info) else runHttp(t, info)
        } catch (_: PauseException) {
            t.status = if (t.removed) t.status else "paused"
        } catch (e: DownloadError) {
            if (!t.removed) { t.status = "error"; t.error = e.message ?: "下载失败" }
        } catch (e: Exception) {
            if (!t.removed) {
                if (t.pauseRequested) t.status = "paused" else { t.status = "error"; t.error = e.message ?: e.toString() }
            }
        } finally {
            t.speed = 0.0; t.eta = null
            if (!t.removed && t.status != "finished") t.saveState()
            t.thread = null
            if (!t.removed) onTaskFinished(t)
        }
    }

    private fun probe(url: String): ProbeInfo {
        val req = HttpRequest.newBuilder(URI.create(url))
            .timeout(Duration.ofSeconds(25))
            .header("User-Agent", UA).header("Accept", "*/*").header("Accept-Encoding", "identity")
            .header("Range", "bytes=0-0").GET().build()
        val resp: HttpResponse<InputStream> = try {
            http.send(req, HttpResponse.BodyHandlers.ofInputStream())
        } catch (e: Exception) {
            throw DownloadError("网络错误：${e.message ?: e.javaClass.simpleName}")
        }
        resp.body().use { body ->
            val status = resp.statusCode()
            if (status >= 400) throw DownloadError("服务器返回 HTTP $status")
            val headers = resp.headers()
            val finalUrl = resp.uri().toString()
            val ctype = headers.firstValue("content-type").orElse("").lowercase()
            val fname = filenameFromHeaders(finalUrl, headers)
            val path = try { URI(finalUrl).path.lowercase() } catch (_: Exception) { "" }
            if (path.endsWith(".m3u8") || ctype.contains("mpegurl")) {
                val text = if (status == 200) String(body.readNBytes(6 * 1024 * 1024), StandardCharsets.UTF_8) else fetchText(finalUrl)
                return ProbeInfo(finalUrl, true, 0, false, fname, text)
            }
            if (status == 206) {
                val cr = headers.firstValue("content-range").orElse("")
                val total = Regex("/(\\d+)\\s*$").find(cr)?.groupValues?.get(1)?.toLongOrNull() ?: 0
                return ProbeInfo(finalUrl, false, total, total > 0, fname)
            }
            val total = headers.firstValue("content-length").orElse("0").toLongOrNull() ?: 0
            return ProbeInfo(finalUrl, false, total, false, fname)
        }
    }

    private fun fetchText(url: String, limit: Int = 6 * 1024 * 1024): String {
        val req = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(25))
            .header("User-Agent", UA).GET().build()
        val resp = http.send(req, HttpResponse.BodyHandlers.ofInputStream())
        resp.body().use { body ->
            if (resp.statusCode() >= 400) throw DownloadError("服务器返回 HTTP ${resp.statusCode()}")
            val bytes = body.readNBytes(limit + 1)
            if (bytes.size > limit) throw DownloadError("播放列表过大")
            return String(bytes, StandardCharsets.UTF_8)
        }
    }

    private fun checkStop(t: Task) { if (t.pauseRequested || t.abortRequested) throw PauseException() }

    // ---------------- HTTP ----------------
    private fun runHttp(t: Task, info: ProbeInfo) {
        t.kind = "http"
        t.totalSize = info.totalSize
        t.supportsRange = info.supportsRange && info.totalSize > 0
        if (t.supportsRange) runHttpSegmented(t) else runHttpSingle(t)
    }

    private fun planSegments(total: Long, connections: Int): List<SegState> {
        val n = maxOf(1, minOf(connections.toLong(), total / MIN_SEG)).toInt()
        val size = total / n; val rem = total % n
        var start = 0L
        val list = ArrayList<SegState>(n)
        for (i in 0 until n) {
            val len = size + if (i < rem) 1 else 0
            if (len <= 0) break
            val end = start + len - 1
            list.add(SegState(start, end)); start = end + 1
        }
        return list
    }

    private fun loadTaskState(t: Task): TaskStateFile? = try {
        if (t.stateFile.exists()) stateJson.decodeFromString<TaskStateFile>(t.stateFile.readText()) else null
    } catch (_: Exception) { null }

    private fun runHttpSegmented(t: Task) {
        t.stateDir.mkdirs()
        val prev = loadTaskState(t)
        val reuse = prev != null && prev.kind == "http" && prev.totalSize == t.totalSize && prev.segments.isNotEmpty()
        val segments: List<SegState>
        if (reuse) {
            segments = prev!!.segments
        } else {
            t.stateDir.deleteRecursively(); t.stateDir.mkdirs()
            segments = planSegments(t.totalSize, t.connections)
            t.downloaded.set(0)
        }
        t.segSizes = LongArray(segments.size) { segments[it].end - segments[it].start + 1 }
        for (i in 0 until t.segBytes.length()) t.segBytes.set(i, 0)
        var already = 0L
        segments.forEachIndexed { i, seg ->
            val p = File(t.stateDir, "seg_%04d.part".format(i))
            if (p.exists()) {
                val exp = seg.end - seg.start + 1
                if (p.length() > exp) p.delete() else {
                    already += p.length()
                    t.segBytes.set(i, p.length())
                }
            }
        }
        t.downloaded.set(already); t.resumable = true; t.error = ""
        t.saveState(segments)
        checkStop(t)
        t.status = "downloading"; publish()

        val errors = CopyOnWriteArrayList<String>()
        val threads = segments.mapIndexed { i, seg ->
            Thread({ segmentWorker(t, i, seg, errors) }, "seg-${t.id}-$i").also { it.isDaemon = true; it.start() }
        }
        monitor(t, threads) { Thread.currentThread().interrupt() }
        if (errors.isNotEmpty()) throw DownloadError(errors.first())
        checkStop(t)
        finishSegmented(t, segments)
    }

    private fun segmentWorker(t: Task, idx: Int, seg: SegState, errors: CopyOnWriteArrayList<String>) {
        val part = File(t.stateDir, "seg_%04d.part".format(idx))
        val expected = seg.end - seg.start + 1
        var existing = if (part.exists()) part.length() else 0L
        if (existing > expected) { part.delete(); existing = 0 }
        var pos = seg.start + existing
        if (pos > seg.end) return
        var attempts = 0
        while (pos <= seg.end && !t.stopRequested()) {
            try {
                val req = HttpRequest.newBuilder(URI.create(t.resolvedUrl)).timeout(Duration.ofSeconds(30))
                    .header("User-Agent", UA).header("Accept-Encoding", "identity")
                    .header("Range", "bytes=$pos-${seg.end}").GET().build()
                val resp = http.send(req, HttpResponse.BodyHandlers.ofInputStream())
                if (resp.statusCode() != 206) { resp.body().close(); throw DownloadError("服务器未返回分段数据（HTTP ${resp.statusCode()}）") }
                val cr = resp.headers().firstValue("content-range").orElse("")
                Regex("bytes\\s+(\\d+)-").find(cr)?.let { if (it.groupValues[1].toLong() != pos) throw DownloadError("服务器返回的分段范围不匹配") }
                resp.body().use { input ->
                    t.activeStreams.add(input)
                    try {
                        FileOutputStream(part, true).use { out ->
                            val buf = ByteArray(CHUNK)
                            while (pos <= seg.end) {
                                if (t.stopRequested()) return
                                val want = minOf(CHUNK.toLong(), seg.end - pos + 1).toInt()
                                val n = input.read(buf, 0, want)
                                if (n < 0) break
                                if (n == 0) continue
                                out.write(buf, 0, n); pos += n
                                t.downloaded.addAndGet(n.toLong()); t.segBytes.addAndGet(idx, n.toLong()); attempts = 0
                            }
                        }
                    } finally { t.activeStreams.remove(input) }
                }
                if (pos > seg.end) return
                if (t.stopRequested()) return
                attempts++
                if (attempts >= 6) throw DownloadError("连接中断，重试多次后仍失败")
                Thread.sleep(minOf(2000L, 400L * attempts))
            } catch (e: DownloadError) {
                if (t.stopRequested()) return
                t.fail(e.message ?: "下载失败", errors); return
            } catch (e: Exception) {
                if (t.stopRequested()) return
                attempts++
                if (attempts >= 6) { t.fail("下载失败：${e.message ?: e.javaClass.simpleName}", errors); return }
                try { Thread.sleep(minOf(3000L, 500L * attempts)) } catch (_: InterruptedException) { return }
            }
        }
    }

    private fun Task.fail(msg: String, errors: MutableList<String>?) {
        if (error.isBlank()) error = msg
        abortRequested = true
        errors?.add(msg)
        closeActiveStreams()
    }

    private fun runHttpSingle(t: Task) {
        t.kind = "http"; t.segSizes = LongArray(0)
        t.stateDir.mkdirs(); t.stateDir.deleteRecursively(); t.stateDir.mkdirs()
        val part = File(t.stateDir, "single.part")
        t.downloaded.set(0); t.resumable = false; t.supportsRange = false; t.error = ""
        t.status = "downloading"; publish()
        var attempts = 0
        while (true) {
            checkStop(t)
            try {
                val req = HttpRequest.newBuilder(URI.create(t.resolvedUrl)).timeout(Duration.ofSeconds(30))
                    .header("User-Agent", UA).header("Accept-Encoding", "identity").GET().build()
                val resp = http.send(req, HttpResponse.BodyHandlers.ofInputStream())
                if (resp.statusCode() >= 400) { resp.body().close(); throw DownloadError("服务器返回 HTTP ${resp.statusCode()}") }
                resp.body().use { input ->
                    t.activeStreams.add(input)
                    try {
                        FileOutputStream(part, false).use { out ->
                            val buf = ByteArray(CHUNK)
                            var lastBytes = 0L; var lastT = System.nanoTime(); var ema = 0.0
                            while (true) {
                                checkStop(t)
                                val n = try { input.read(buf) } catch (e: IOException) { if (t.stopRequested()) throw PauseException() else throw e }
                                if (n < 0) break
                                if (n == 0) continue
                                out.write(buf, 0, n)
                                val cur = t.downloaded.addAndGet(n.toLong()); attempts = 0
                                val now = System.nanoTime(); val dt = (now - lastT) / 1e9
                                if (dt >= 0.3) {
                                    val inst = maxOf(0.0, (cur - lastBytes) / dt)
                                    ema = if (ema <= 0) inst else ema * 0.6 + inst * 0.4
                                    t.speed = ema
                                    t.eta = if (t.totalSize > 0 && ema > 1) (t.totalSize - cur) / ema else null
                                    lastBytes = cur; lastT = now
                                    publish()
                                }
                            }
                        }
                    } finally { t.activeStreams.remove(input) }
                }
                if (t.totalSize > 0 && t.downloaded.get() < t.totalSize) {
                    attempts++
                    if (attempts >= 5) throw DownloadError("连接中断，重试多次后仍失败")
                    continue
                }
                break
            } catch (e: PauseException) { throw e
            } catch (e: DownloadError) { throw e
            } catch (e: Exception) {
                if (t.stopRequested()) throw PauseException()
                attempts++
                if (attempts >= 5) throw DownloadError("下载失败：${e.message ?: e.javaClass.simpleName}")
                Thread.sleep(800)
            }
        }
        checkStop(t)
        File(t.saveDir).mkdirs()
        val finalFile = uniqueFile(File(t.saveDir), t.filename)
        val tmp = File(finalFile.parentFile, finalFile.name + ".dmini_merge")
        Files.move(part.toPath(), tmp.toPath(), StandardCopyOption.REPLACE_EXISTING)
        Files.move(tmp.toPath(), finalFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
        if (t.totalSize <= 0) t.totalSize = t.downloaded.get()
        finishOk(t, finalFile)
    }

    private fun finishSegmented(t: Task, segments: List<SegState>) {
        val parts = segments.indices.map { File(t.stateDir, "seg_%04d.part".format(it)) }
        if (parts.any { !it.exists() }) throw DownloadError("分段文件缺失")
        File(t.saveDir).mkdirs()
        val finalFile = uniqueFile(File(t.saveDir), t.filename)
        val tmp = File(finalFile.parentFile, finalFile.name + ".dmini_merge")
        tmp.outputStream().use { out ->
            parts.forEach { p -> p.inputStream().use { it.copyTo(out, 1024 * 1024) } }
        }
        Files.move(tmp.toPath(), finalFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
        finishOk(t, finalFile)
    }

    private fun finishOk(t: Task, file: File) {
        t.finishedPath = file.absolutePath
        t.filename = file.name
        if (t.totalSize > 0) t.downloaded.set(t.totalSize)
        t.speed = 0.0; t.eta = null; t.error = ""; t.status = "finished"
        t.stateDir.deleteRecursively()
        cleanupStateRoot(t.saveDir)
        publish()
    }

    private fun monitor(t: Task, threads: List<Thread>, onPause: () -> Unit) {
        var lastBytes = t.downloaded.get(); var lastT = System.nanoTime(); var ema = 0.0
        var lastSave = System.nanoTime()
        while (threads.any { it.isAlive }) {
            if (t.pauseRequested || t.abortRequested) {
                t.closeActiveStreams()
                val deadline = System.currentTimeMillis() + 3000
                threads.forEach { it.join(maxOf(0L, deadline - System.currentTimeMillis())) }
                break
            }
            val now = System.nanoTime(); val dt = (now - lastT) / 1e9
            if (dt >= 0.3) {
                val cur = t.downloaded.get()
                val inst = maxOf(0.0, (cur - lastBytes) / dt)
                ema = if (ema <= 0) inst else ema * 0.6 + inst * 0.4
                t.speed = ema
                t.eta = if (t.totalSize > 0 && ema > 1) maxOf(0.0, (t.totalSize - cur) / ema) else null
                lastBytes = cur; lastT = now
                publish()
            }
            if (now - lastSave >= 2_000_000_000L) { t.saveState(); lastSave = now }
            try { Thread.sleep(200) } catch (_: InterruptedException) { }
        }
        t.speed = 0.0
    }

    // ---------------- HLS ----------------
    private fun runHls(t: Task, info: ProbeInfo) {
        t.kind = "hls"; t.segSizes = LongArray(0); t.resumable = true; t.supportsRange = false; t.totalSize = 0
        t.speed = 0.0; t.eta = null; t.error = ""; publish()
        var text = info.playlist; var baseUrl = info.url
        var loops = 0
        while (Regex("#EXT-X-STREAM-INF").containsMatchIn(text)) {
            if (++loops > 4) throw DownloadError("m3u8 嵌套层级过深")
            val lines = text.lines().map { it.trim() }
            val candidates = ArrayList<Pair<Long, String>>()
            for (i in lines.indices) {
                if (lines[i].startsWith("#EXT-X-STREAM-INF")) {
                    val bw = Regex("BANDWIDTH=(\\d+)").find(lines[i])?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                    for (j in i + 1 until lines.size) {
                        val ln = lines[j]; if (ln.isEmpty()) continue
                        if (ln.startsWith("#")) continue
                        candidates.add(bw to URI(baseUrl).resolve(ln).toString()); break
                    }
                }
            }
            if (candidates.isEmpty()) throw DownloadError("无法解析 m3u8 清晰度列表")
            baseUrl = candidates.maxByOrNull { it.first }!!.second
            text = fetchText(baseUrl)
        }
        if (!text.contains("#EXT-X-ENDLIST")) throw DownloadError("仅支持点播 HLS，直播流暂不支持")
        val segments = ArrayList<String>(); var initUrl: String? = null
        for (raw in text.lines()) {
            val ln = raw.trim(); if (ln.isEmpty()) continue
            if (ln.startsWith("#EXT-X-KEY")) {
                val method = Regex("METHOD=([^,\"]+)").find(ln)?.groupValues?.get(1)?.uppercase() ?: "NONE"
                if (method != "NONE") throw DownloadError("HLS 加密流（$method）暂不支持")
            } else if (ln.startsWith("#EXT-X-MAP")) {
                Regex("URI=\"([^\"]+)\"").find(ln)?.let { initUrl = URI(baseUrl).resolve(it.groupValues[1]).toString() }
            } else if (!ln.startsWith("#")) {
                segments.add(URI(baseUrl).resolve(ln).toString())
            }
        }
        if (segments.isEmpty()) throw DownloadError("m3u8 中没有找到分片")

        val ffmpeg = findFfmpeg()
        val hlsDir = File(t.stateDir, "hls"); hlsDir.mkdirs()
        val prev = loadTaskState(t)
        val reuse = prev != null && prev.kind == "hls" && prev.partsTotal == segments.size
        if (!reuse) { hlsDir.deleteRecursively(); hlsDir.mkdirs() }
        val baseName = t.filename.substringBeforeLast('.').ifBlank { "video" }
        val outExt = if (initUrl != null || ffmpeg != null) ".mp4" else ".ts"
        t.filename = if (t.customFilename && t.filename.contains('.')) t.filename else "$baseName$outExt"
        t.partsTotal = segments.size; t.partsDone = 0; t.downloaded.set(0)
        t.saveState()
        checkStop(t)
        t.status = "downloading"; publish()

        val next = AtomicInteger(0); val errors = CopyOnWriteArrayList<String>()
        fun worker() {
            while (true) {
                if (t.stopRequested()) return
                val idx = next.getAndIncrement(); if (idx >= segments.size) return
                val segFile = File(hlsDir, "%05d.seg".format(idx))
                if (segFile.exists() && segFile.length() > 0) {
                    t.partsDone++; t.downloaded.addAndGet(segFile.length()); continue
                }
                if (!downloadTo(t, segments[idx], segFile, "seg", errors)) return
                t.partsDone++
            }
        }
        val workers = minOf(t.connections, 32, segments.size)
        val threads = (0 until workers).map { Thread({ worker() }, "hls-${t.id}-$it").also { it.isDaemon = true; it.start() } }
        monitor(t, threads) { }
        if (t.error.isNotBlank()) throw DownloadError(t.error)
        checkStop(t)
        t.partsDone = segments.size

        File(t.saveDir).mkdirs()
        val tsFile = File(t.stateDir, "merged.ts")
        tsFile.outputStream().use { out ->
            if (initUrl != null) {
                val initFile = File(t.stateDir, "init.mp4")
                if (!initFile.exists() || initFile.length() == 0L) {
                    if (!downloadTo(t, initUrl!!, initFile, "init", errors)) throw DownloadError(t.error.ifBlank { "HLS 初始化分片下载失败" })
                }
                initFile.inputStream().use { it.copyTo(out, 1024 * 1024) }
            }
            for (i in segments.indices) {
                val p = File(hlsDir, "%05d.seg".format(i))
                if (!p.exists()) throw DownloadError("HLS 分片缺失")
                p.inputStream().use { it.copyTo(out, 1024 * 1024) }
            }
        }
        val baseFinal = uniqueFile(File(t.saveDir), if (initUrl != null) "$baseName.mp4" else t.filename)
        var finalFile: File? = null
        if (initUrl == null && ffmpeg != null && baseFinal.name.endsWith(".mp4")) {
            val tmpMp4 = File(t.saveDir, baseFinal.name + ".remux.mp4")
            val ok = try {
                val pb = ProcessBuilder(ffmpeg, "-y", "-hide_banner", "-loglevel", "error", "-i", tsFile.absolutePath, "-c", "copy", "-movflags", "+faststart", tmpMp4.absolutePath)
                pb.redirectErrorStream(true); pb.redirectOutput(ProcessBuilder.Redirect.DISCARD)
                val proc = pb.start(); val finished = proc.waitFor(15, java.util.concurrent.TimeUnit.MINUTES)
                val good = finished && proc.exitValue() == 0 && tmpMp4.exists() && tmpMp4.length() > 0
                if (good) { Files.move(tmpMp4.toPath(), baseFinal.toPath(), StandardCopyOption.REPLACE_EXISTING); finalFile = baseFinal }
                tmpMp4.delete(); good
            } catch (_: Exception) { tmpMp4.delete(); false }
            if (!ok) {
                val tsFinal = uniqueFile(File(t.saveDir), "$baseName.ts")
                Files.move(tsFile.toPath(), tsFinal.toPath(), StandardCopyOption.REPLACE_EXISTING); finalFile = tsFinal
            }
        } else {
            val f = if (initUrl != null) baseFinal else uniqueFile(File(t.saveDir), t.filename)
            Files.move(tsFile.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING); finalFile = f
        }
        val done = finalFile!!
        t.totalSize = done.length(); t.downloaded.set(done.length())
        finishOk(t, done)
    }

    private fun downloadTo(t: Task, url: String, target: File, field: String, errors: MutableList<String>): Boolean {
        val tmp = File(target.parentFile, target.name + ".tmp")
        var attempts = 0
        while (!t.stopRequested()) {
            try {
                val req = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(30))
                    .header("User-Agent", UA).header("Accept-Encoding", "identity").GET().build()
                val resp = http.send(req, HttpResponse.BodyHandlers.ofInputStream())
                if (resp.statusCode() >= 400) { resp.body().close(); throw DownloadError("HTTP ${resp.statusCode()}") }
                resp.body().use { input ->
                    t.activeStreams.add(input)
                    try {
                        FileOutputStream(tmp, false).use { out ->
                            val buf = ByteArray(CHUNK)
                            while (true) {
                                if (t.stopRequested()) { tmp.delete(); return false }
                                val n = try { input.read(buf) } catch (e: IOException) { if (t.stopRequested()) return false else throw e }
                                if (n < 0) break
                                if (n == 0) continue
                                out.write(buf, 0, n); t.downloaded.addAndGet(n.toLong())
                            }
                        }
                    } finally { t.activeStreams.remove(input) }
                }
                Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
                return true
            } catch (e: Exception) {
                tmp.delete()
                if (t.stopRequested()) return false
                attempts++
                if (attempts >= 6) {
                    val msg = if (field == "init") "HLS 初始化分片下载失败：${e.message ?: "网络错误"}" else "HLS 分片下载失败：${e.message ?: "网络错误"}"
                    t.fail(msg, errors); return false
                }
                try { Thread.sleep(minOf(3000L, 500L * attempts)) } catch (_: InterruptedException) { return false }
            }
        }
        return false
    }

    // ---------------- 持久化 ----------------
    private fun loadSession() {
        try {
            if (!sessionFile.exists()) return
            val session = stateJson.decodeFromString<SessionFile>(sessionFile.readText())
            for (s in session.tasks.take(100)) {
                if (s.url.isBlank() || s.saveDir.isBlank()) continue
                val t = Task(
                    id = s.id.ifBlank { UUID.randomUUID().toString().replace("-", "").take(12) },
                    url = s.url, saveDir = s.saveDir, filename = s.filename.ifBlank { filenameFromUrl(s.url) },
                    connections = s.connections.coerceIn(1, 32), customFilename = s.customFilename,
                    createdAt = if (s.createdAt > 0) s.createdAt else System.currentTimeMillis() / 1000.0,
                )
                t.status = if (s.status in ACTIVE || s.status == "queued") "paused" else s.status
                t.kind = s.kind.ifBlank { "http" }; t.finishedPath = s.finishedPath; t.error = s.error
                t.totalSize = s.totalSize; t.downloaded.set(s.downloaded); t.supportsRange = s.supportsRange; t.resumable = s.resumable
                if (s.segProgress.isNotEmpty()) t.segSizes = LongArray(s.segProgress.size) { 1L }
                if (t.status != "finished") t.recompute()
                tasks[t.id] = t
            }
        } catch (_: Exception) { }
    }

    private fun saveSession() {
        try {
            val list = tasks.values.sortedByDescending { it.createdAt }.take(100).map { it.snapshot() }
            sessionFile.writeText(stateJson.encodeToString(SessionFile(tasks = list)))
        } catch (_: Exception) { }
    }

    private fun activeStatus() = setOf("probing", "downloading")

    // ---------------- Task ----------------
    inner class Task(
        val id: String, val url: String, val saveDir: String, var filename: String,
        val connections: Int, var customFilename: Boolean, val createdAt: Double,
    ) {
        @Volatile var status: String = "queued"
        @Volatile var kind: String = "http"
        @Volatile var totalSize: Long = 0
        val downloaded = AtomicLong(0)
        @Volatile var speed: Double = 0.0
        @Volatile var eta: Double? = null
        @Volatile var error: String = ""
        @Volatile var resumable: Boolean = true
        @Volatile var supportsRange: Boolean = false
        @Volatile var partsDone: Int = 0
        @Volatile var partsTotal: Int = 0
        val segBytes = AtomicLongArray(32)
        @Volatile var segSizes: LongArray = LongArray(0)
        @Volatile var finishedPath: String = ""
        @Volatile var resolvedUrl: String = ""
        @Volatile var pauseRequested: Boolean = false
        @Volatile var abortRequested: Boolean = false
        @Volatile var removed: Boolean = false
        @Volatile var thread: Thread? = null
        val activeStreams: MutableSet<InputStream> = ConcurrentHashMap.newKeySet()

        val saveDirFile: File get() = File(saveDir)
        val stateDir: File get() = File(File(saveDir, ".dmini"), id)
        val stateFile: File get() = File(stateDir, "state.json")

        fun stopRequested(): Boolean = pauseRequested || abortRequested

        fun closeActiveStreams() {
            activeStreams.toList().forEach { try { it.close() } catch (_: Exception) { } }
        }

        fun saveState(segments: List<SegState>? = null) {
            if (removed) return
            try {
                stateDir.mkdirs()
                val prev = try { if (stateFile.exists()) stateJson.decodeFromString<TaskStateFile>(stateFile.readText()) else null } catch (_: Exception) { null }
                val data = TaskStateFile(
                    id = id, url = url, resolvedUrl = resolvedUrl, kind = kind, filename = filename,
                    totalSize = totalSize, supportsRange = supportsRange,
                    segments = segments ?: prev?.segments ?: emptyList(),
                    partsDone = partsDone, partsTotal = partsTotal,
                )
                val tmp = File(stateDir, "state.json.tmp")
                tmp.writeText(stateJson.encodeToString(data))
                Files.move(tmp.toPath(), stateFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
            } catch (_: Exception) { }
        }

        fun recompute() {
            val st = loadTaskState(this) ?: return
            kind = st.kind; totalSize = st.totalSize; supportsRange = st.supportsRange; partsTotal = st.partsTotal
            segSizes = if (kind == "http" && st.segments.isNotEmpty()) {
                LongArray(st.segments.size) { st.segments[it].end - st.segments[it].start + 1 }
            } else LongArray(0)
            for (i in 0 until segBytes.length()) segBytes.set(i, 0)
            var total = 0L
            if (kind == "hls") {
                val dir = File(stateDir, "hls")
                val files = dir.listFiles { f -> f.name.endsWith(".seg") } ?: emptyArray()
                partsDone = files.size; total = files.sumOf { it.length() }
            } else if (st.segments.isNotEmpty()) {
                st.segments.forEachIndexed { i, seg ->
                    val p = File(stateDir, "seg_%04d.part".format(i))
                    if (p.exists()) {
                        val len = minOf(p.length(), seg.end - seg.start + 1)
                        total += len
                        if (i < segBytes.length()) segBytes.set(i, len)
                    }
                }
            } else {
                val p = File(stateDir, "single.part")
                if (p.exists()) total = p.length()
            }
            downloaded.set(total)
        }

        fun snapshot(): TaskSnapshot {
            val dl = downloaded.get(); val total = totalSize
            val prog = when {
                kind == "hls" && partsTotal > 0 -> partsDone.toFloat() / partsTotal
                total > 0 -> (dl.toFloat() / total).coerceIn(0f, 1f)
                else -> 0f
            }
            val sizes = segSizes
            val segProg: List<Float> = when {
                status == "finished" && sizes.isNotEmpty() -> List(sizes.size) { 1f }
                sizes.isNotEmpty() -> sizes.indices.map { i ->
                    val exp = sizes[i]
                    if (exp <= 0 || i >= segBytes.length()) 0f
                    else (segBytes.get(i).toFloat() / exp.toFloat()).coerceIn(0f, 1f)
                }
                else -> emptyList()
            }
            return TaskSnapshot(
                id = id, url = url, saveDir = saveDir, filename = filename, connections = connections, kind = kind,
                status = status, totalSize = total, downloaded = dl, speed = speed, eta = eta, error = error,
                progress = prog, segProgress = segProg, resumable = resumable, supportsRange = supportsRange,
                partsDone = partsDone, partsTotal = partsTotal, finishedPath = finishedPath,
                createdAt = createdAt, customFilename = customFilename,
            )
        }
    }

}
