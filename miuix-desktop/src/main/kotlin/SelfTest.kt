import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import dmini.DownloadManager
import dmini.TaskSnapshot
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.Random
import kotlin.system.exitProcess

private fun bytesOf(size: Int, seed: Long): ByteArray {
    val b = ByteArray(size); Random(seed).nextBytes(b); return b
}

private fun serve(ex: HttpExchange, data: ByteArray, ranges: Boolean, slow: Boolean = false) {
    val range = ex.requestHeaders.getFirst("Range")
    ex.responseHeaders.add("Content-Type", "application/octet-stream")
    ex.responseHeaders.add("Accept-Ranges", if (ranges) "bytes" else "none")
    ex.responseHeaders.add("Content-Disposition", "attachment; filename=\"sample-${data.size}.bin\"")
    var start = 0; var end = data.size - 1; var status = 200
    if (ranges && range != null) {
        val m = Regex("bytes=(\\d+)-(\\d*)").find(range)
        if (m != null) {
            start = m.groupValues[1].toInt()
            val e = m.groupValues[2].toIntOrNull() ?: (data.size - 1)
            end = minOf(e, data.size - 1)
            status = 206
            ex.responseHeaders.add("Content-Range", "bytes $start-$end/${data.size}")
        }
    } else if (ranges && range != null) {
        status = 200
    } else if (range != null && !ranges) {
        // 不支持 Range：仍返回 200 全量
        status = 200; start = 0; end = data.size - 1
    }
    val len = end - start + 1
    ex.sendResponseHeaders(status, len.toLong())
    ex.responseBody.use { out ->
        var pos = start
        while (pos <= end) {
            if (ex.requestMethod == "HEAD") break
            val n = minOf(if (slow) 4 * 1024 else 16 * 1024, end - pos + 1)
            try { out.write(data, pos, n); out.flush() } catch (_: Exception) { break }
            pos += n
            if (slow) Thread.sleep(40)
            if (ex.requestMethod == "GET" && range != null && range == "bytes=0-0") break
        }
    }
    ex.close()
}

fun main() {
    val home = Files.createTempDirectory("dmini-selftest-home").toFile()
    val out = Files.createTempDirectory("dmini-selftest-out").toFile()
    val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    val fileA = bytesOf(3 * 1024 * 1024 + 123, 1)
    val fileB = bytesOf(700 * 1024 + 7, 2)
    val bigFile = bytesOf(9 * 1024 * 1024 + 7, 5)
    val segs = listOf(bytesOf(180_000, 11), bytesOf(220_000, 12), bytesOf(150_000, 13), bytesOf(300_000, 14))
    server.createContext("/a.bin") { serve(it, fileA, true) }
    server.createContext("/big32.bin") { serve(it, bigFile, true) }
    server.createContext("/b.bin") { serve(it, fileB, false) }
    server.createContext("/slow.bin") { serve(it, fileB, true, true) }
    server.createContext("/video.m3u8") { ex ->
        val base = "http://127.0.0.1:${server.address.port}"
        val body = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=800000\nlow.m3u8\n#EXT-X-STREAM-INF:BANDWIDTH=2400000\nhigh.m3u8\n".toByteArray()
        ex.responseHeaders.add("Content-Type", "application/vnd.apple.mpegurl"); ex.sendResponseHeaders(200, body.size.toLong()); ex.responseBody.use { it.write(body) }; ex.close()
    }
    for ((name, idxs) in listOf("low.m3u8" to listOf(0, 1), "high.m3u8" to segs.indices.toList())) {
        server.createContext("/$name") { ex ->
            val base = "http://127.0.0.1:${server.address.port}"
            val sb = StringBuilder("#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:4\n#EXT-X-MEDIA-SEQUENCE:0\n")
            idxs.forEachIndexed { i, si -> sb.append("#EXTINF:4.0,\n/seg$si.ts\n") }
            sb.append("#EXT-X-ENDLIST\n")
            val body = sb.toString().toByteArray()
            ex.responseHeaders.add("Content-Type", "application/vnd.apple.mpegurl"); ex.sendResponseHeaders(200, body.size.toLong()); ex.responseBody.use { it.write(body) }; ex.close()
        }
    }
    segs.forEachIndexed { i, d -> server.createContext("/seg$i.ts") { serve(it, d, false) } }
    server.start()
    val base = "http://127.0.0.1:${server.address.port}"
    val mgr = DownloadManager(home)
    fun waitFor(id: String, timeoutMs: Long = 90_000): TaskSnapshot {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            val s = mgr.snapshotsFlow.value.firstOrNull { it.id == id }
            if (s != null && (s.status == "finished" || s.status == "error")) return s
            Thread.sleep(100)
        }
        throw RuntimeException("timeout waiting $id")
    }
    var failures = 0
    fun check(name: String, cond: Boolean, detail: String = "") {
        if (cond) println("PASS  $name") else { failures++; println("FAIL  $name  $detail") }
    }
    try {
        // 1. Range 多线程下载
        val t1 = mgr.add("$base/a.bin", out.absolutePath, "a-test.bin", 4)
        check("task1 connections=4", t1.connections == 4)
        val r1 = waitFor(t1.id)
        check("range download finished", r1.status == "finished", "status=${r1.status} err=${r1.error}")
        val f1 = File(r1.finishedPath)
        check("range file bytes match", f1.exists() && f1.readBytes().contentEquals(fileA), "len=${if (f1.exists()) f1.length() else -1}")
        check("task1 per-segment progress complete", r1.segProgress.size == 4 && r1.segProgress.all { it >= 0.999f }, "seg=${r1.segProgress.size}")

        // 2. 不支持 Range：单连接
        val t2 = mgr.add("$base/b.bin", out.absolutePath, "b-test.bin", 4)
        val r2 = waitFor(t2.id)
        check("single download finished", r2.status == "finished", "status=${r2.status} err=${r2.error}")
        val f2 = File(r2.finishedPath)
        check("single file bytes match", f2.exists() && f2.readBytes().contentEquals(fileB), "len=${if (f2.exists()) f2.length() else -1}")
        check("single fallback supportsRange=false", !r2.supportsRange)

        // 3. HLS 选最高码率 + 分片合并
        val t3 = mgr.add("$base/video.m3u8", out.absolutePath, null, 4)
        val r3 = waitFor(t3.id)
        check("hls finished", r3.status == "finished", "status=${r3.status} err=${r3.error}")
        val f3 = File(r3.finishedPath)
        val expected = segs.fold(ByteArray(0)) { acc, b -> acc + b }
        check("hls merged bytes match", f3.exists() && f3.readBytes().contentEquals(expected), "name=${f3.name} len=${if (f3.exists()) f3.length() else -1} expected=${expected.size}")

        // 4. 暂停后继续（断点续传）
        val t4 = mgr.add("$base/slow.bin", out.absolutePath, "slow-test.bin", 2)
        Thread.sleep(700)
        mgr.pause(t4.id)
        var paused: TaskSnapshot? = null
        repeat(80) {
            if (paused == null) {
                val s = mgr.snapshotsFlow.value.firstOrNull { it.id == t4.id }
                if (s?.status == "paused") paused = s else Thread.sleep(100)
            }
        }
        check("pause works", paused != null && paused!!.downloaded > 0 && paused!!.downloaded < fileB.size, "status=${paused?.status} dl=${paused?.downloaded} size=${fileB.size}")
        check("paused per-segment progress partial", paused != null && paused!!.segProgress.size == 2 && paused!!.segProgress.any { it > 0f && it < 1f }, "seg=${paused?.segProgress}")
        mgr.resume(t4.id)
        val r4 = waitFor(t4.id)
        check("resume finished", r4.status == "finished", "status=${r4.status} err=${r4.error}")
        val f4 = File(r4.finishedPath)
        check("resumed file bytes match", f4.exists() && f4.readBytes().contentEquals(fileB), "len=${if (f4.exists()) f4.length() else -1}")

        // 5. 最大 32 线程（超过上限自动收敛到 32）
        val t5 = mgr.add("$base/big32.bin", out.absolutePath, "big32-test.bin", 99)
        check("connections clamp to 32", t5.connections == 32, "connections=${t5.connections}")
        val r5 = waitFor(t5.id)
        check("32-thread download finished", r5.status == "finished", "status=${r5.status} err=${r5.error}")
        val f5 = File(r5.finishedPath)
        check("32-thread file bytes match", f5.exists() && f5.readBytes().contentEquals(bigFile), "len=${if (f5.exists()) f5.length() else -1}")
        check("32-thread per-segment progress complete", r5.segProgress.size == 32 && r5.segProgress.all { it >= 0.999f }, "seg=${r5.segProgress.size}")

        // 6. 重启恢复会话
        val mgr2 = DownloadManager(home)
        val restored = mgr2.snapshotsFlow.value
        check("session restored", restored.size >= 4 && restored.any { it.filename == "b-test.bin" && it.status == "finished" }, "restored=${restored.size}")
        mgr2.shutdown()
        mgr.shutdown()
    } catch (e: Exception) {
        failures++; println("FAIL  exception: ${e.stackTraceToString().take(1500)}")
    } finally { server.stop(0) }
    println(if (failures == 0) "ALL TESTS PASSED" else "FAILED: $failures")
    if (failures > 0) exitProcess(1)
}
