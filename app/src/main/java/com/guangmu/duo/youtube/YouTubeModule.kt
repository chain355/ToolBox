package com.guangmu.duo.youtube

import android.content.Context
import android.system.Os
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipFile

/**
 * YouTube 下载器的独立可选模块。
 *
 * 主 APK 只保留极小的启动器（libpython/libqjs/libffmpeg/libffprobe），
 * Python 运行时、FFmpeg 与 yt-dlp 通过设置页按需下载并解压到应用私有目录，
 * 不再把 50MB+ 的运行时塞进安装包。
 */
object YouTubeModule {
    const val VERSION = 1
    const val DOWNLOAD_URL =
        "https://github.com/chain355/ToolBox/releases/download/yt-module-v1/YouTubeModule_v1.zip"
    const val APPROX_SIZE_TEXT = "约 50 MB"

    private const val DIR_NAME = "ytdl-module"

    fun rootDir(context: Context): File = File(context.applicationContext.noBackupFilesDir, DIR_NAME)

    fun pythonDir(context: Context): File = File(rootDir(context), "python")

    fun ffmpegDir(context: Context): File = File(rootDir(context), "ffmpeg")

    fun ytdlpFile(context: Context): File = File(rootDir(context), "yt-dlp")

    fun markUnavailable() {
        // 仅用于测试/诊断时强制刷新，无持久化状态
    }

    fun isInstalled(context: Context): Boolean {
        val ctx = context.applicationContext
        val root = rootDir(ctx)
        val marker = File(root, ".installed")
        if (!marker.isFile || marker.readText().trim() != VERSION.toString()) return false
        val pythonLib = File(pythonDir(ctx), "usr/lib/libpython3.12.so.1.0")
        val ffmpegLib = File(ffmpegDir(ctx), "usr/lib/libavcodec.so.61")
        if (!pythonLib.exists() || !ffmpegLib.exists()) return false
        if (ytdlpFile(ctx).length() < 1_000_000L) return false
        val binDir = File(ctx.applicationInfo.nativeLibraryDir)
        return listOf("libpython.so", "libqjs.so", "libffmpeg.so", "libffprobe.so")
            .all { File(binDir, it).exists() }
    }

    fun uninstall(context: Context) {
        val root = rootDir(context)
        deleteRecursive(root)
        deleteRecursive(File(root.parentFile, "$DIR_NAME.tmp"))
    }

    fun downloadAndInstall(context: Context, onProgress: (Int, String) -> Unit) {
        val ctx = context.applicationContext
        val cacheDir = ctx.cacheDir
        if (!cacheDir.exists()) cacheDir.mkdirs()
        val tmpZip = File(cacheDir, "yt-module-download.zip")
        val tmpDir = File(ctx.noBackupFilesDir, "$DIR_NAME.tmp")
        val root = rootDir(ctx)
        try {
            deleteRecursive(tmpZip)
            onProgress(0, "正在连接模块下载地址…")
            downloadToFile(DOWNLOAD_URL, tmpZip) { copied, total ->
                val pct = if (total > 0) ((copied * 80L) / total).toInt().coerceIn(1, 80) else 0
                val mb = copied / 1048576.0
                val text = if (total > 0) {
                    val totalMb = total / 1048576.0
                    "正在下载 YouTube 模块 %.1f / %.1f MB".format(mb, totalMb)
                } else {
                    "正在下载 YouTube 模块 %.1f MB".format(mb)
                }
                onProgress(pct, text)
            }
            onProgress(82, "正在校验模块压缩包…")
            deleteRecursive(tmpDir)
            if (!tmpDir.mkdirs()) throw IOException("无法创建模块目录")
            extractZip(tmpZip, tmpDir) { pct ->
                onProgress(82 + (pct * 16 / 100), "正在解压 YouTube 模块 $pct%")
            }
            val links = File(tmpDir, "symlinks.tsv")
            if (links.isFile) {
                for (raw in links.readLines()) {
                    val line = raw.trim()
                    if (line.isEmpty()) continue
                    val parts = line.split('\t', limit = 2)
                    if (parts.size != 2) continue
                    val linkFile = File(tmpDir, parts[0])
                    linkFile.parentFile?.mkdirs()
                    runCatching {
                        if (linkFile.exists()) linkFile.delete()
                        Os.symlink(parts[1], linkFile.absolutePath)
                    }
                }
                runCatching { links.delete() }
            }
            File(tmpDir, ".installed").writeText(VERSION.toString())
            deleteRecursive(root)
            if (!tmpDir.renameTo(root)) {
                tmpDir.copyRecursively(root, overwrite = true)
                deleteRecursive(tmpDir)
            }
            if (!isInstalled(ctx)) throw IOException("模块文件不完整，请重试下载")
            onProgress(100, "YouTube 下载模块安装完成")
        } finally {
            runCatching { if (tmpZip.exists()) tmpZip.delete() }
            runCatching { if (tmpDir.exists()) deleteRecursive(tmpDir) }
        }
    }

    private fun downloadToFile(urlText: String, dest: File, onBytes: (Long, Long) -> Unit) {
        var currentUrl = URL(urlText)
        var redirects = 0
        var connection: HttpURLConnection? = null
        while (true) {
            val conn = currentUrl.openConnection() as HttpURLConnection
            conn.connectTimeout = 20_000
            conn.readTimeout = 30_000
            conn.instanceFollowRedirects = false
            conn.setRequestProperty("User-Agent", "QingChaiToolBox")
            conn.connect()
            val code = conn.responseCode
            if (code in 301..308) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank()) throw IOException("模块下载重定向失败")
                currentUrl = URL(currentUrl, location)
                redirects++
                if (redirects > 6) throw IOException("模块下载重定向过多")
                continue
            }
            if (code !in 200..299) {
                conn.disconnect()
                throw IOException("模块下载失败（HTTP $code）")
            }
            connection = conn
            break
        }
        val conn = connection ?: throw IOException("模块连接失败")
        val total = conn.contentLengthLong
        try {
            conn.inputStream.use { input ->
                dest.outputStream().use { output ->
                    val buf = ByteArray(64 * 1024)
                    var copied = 0L
                    var lastReport = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        output.write(buf, 0, n)
                        copied += n
                        if (copied - lastReport >= 256 * 1024 || (total > 0 && copied >= total)) {
                            lastReport = copied
                            onBytes(copied, total)
                        }
                    }
                    output.flush()
                    onBytes(copied, total)
                    if (total > 0 && copied < total) throw IOException("模块下载中断（$copied / $total）")
                }
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun extractZip(zipFile: File, targetDir: File, onPercent: (Int) -> Unit) {
        val targetPath = targetDir.canonicalPath + File.separator
        var count = 0
        var lastPct = -1
        ZipFile(zipFile).use { zf ->
            val entries = zf.entries()
            val totalEntries = zf.size().coerceAtLeast(1)
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                val outFile = File(targetDir, entry.name)
                if (!outFile.canonicalPath.startsWith(targetPath)) {
                    throw IOException("模块压缩包包含非法路径：${entry.name}")
                }
                if (entry.isDirectory) {
                    outFile.mkdirs()
                } else {
                    outFile.parentFile?.mkdirs()
                    zf.getInputStream(entry).use { input ->
                        outFile.outputStream().use { output -> input.copyTo(output) }
                    }
                }
                count++
                val pct = (count * 100 / totalEntries).coerceIn(0, 100)
                if (pct != lastPct) {
                    lastPct = pct
                    onPercent(pct)
                }
            }
        }
    }

    private fun deleteRecursive(file: File) {
        if (!file.exists() && !java.nio.file.Files.isSymbolicLink(file.toPath())) return
        if (java.nio.file.Files.isSymbolicLink(file.toPath())) {
            file.delete()
            return
        }
        val children = file.listFiles()
        if (!file.isDirectory || children == null) {
            file.delete()
            return
        }
        for (c in children) deleteRecursive(c)
        file.delete()
    }
}
