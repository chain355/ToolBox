package com.guangmu.duo.youtube

import android.content.Context
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.util.concurrent.ConcurrentHashMap

data class YtRunResult(val exitCode: Int, val out: String, val err: String)

/**
 * 直接驱动 youtubedl-android 同款微型启动器（libpython.so / libqjs.so / libffmpeg.so），
 * Python、FFmpeg 与 yt-dlp 本体来自按需下载的 [YouTubeModule]。
 */
object YouTubeRuntime {
    private val processes = ConcurrentHashMap<String, Process>()
    private val percentRegex = Regex("""(?<!\d)(\d{1,3}(?:\.\d+)?)%""")

    fun ensureInstalled(context: Context) {
        if (!YouTubeModule.isInstalled(context)) {
            throw IllegalStateException("未安装 YouTube 下载模块，请先到「设置 → 功能模块」下载安装")
        }
    }

    fun run(
        context: Context,
        processId: String,
        args: List<String>,
        onProgress: ((Float, String) -> Unit)? = null,
    ): YtRunResult {
        val ctx = context.applicationContext
        ensureInstalled(ctx)
        val root = YouTubeModule.rootDir(ctx)
        val pythonDir = YouTubeModule.pythonDir(ctx)
        val ffmpegDir = YouTubeModule.ffmpegDir(ctx)
        val binDir = File(ctx.applicationInfo.nativeLibraryDir)
        val pythonExe = File(binDir, "libpython.so")
        val quickJsExe = File(binDir, "libqjs.so")
        val ffmpegExe = File(binDir, "libffmpeg.so")
        val ytdlp = YouTubeModule.ytdlpFile(ctx)

        val cmd = ArrayList<String>(args.size + 10)
        cmd.add(pythonExe.absolutePath)
        cmd.add(ytdlp.absolutePath)
        cmd.add("--no-cache-dir")
        cmd.add("--js-runtimes")
        cmd.add("quickjs:${quickJsExe.absolutePath}")
        cmd.add("--ffmpeg-location")
        cmd.add(ffmpegExe.absolutePath)
        cmd.addAll(args)

        val pb = ProcessBuilder(cmd)
        pb.directory(ctx.cacheDir)
        val env = pb.environment()
        env["LD_LIBRARY_PATH"] = listOf(
            File(pythonDir, "usr/lib").absolutePath,
            File(ffmpegDir, "usr/lib").absolutePath,
        ).joinToString(":")
        env["SSL_CERT_FILE"] = File(pythonDir, "usr/etc/tls/cert.pem").absolutePath
        env["PYTHONHOME"] = File(pythonDir, "usr").absolutePath
        env["HOME"] = File(pythonDir, "usr").absolutePath
        env["TMPDIR"] = ctx.cacheDir.absolutePath
        env["PATH"] = env["PATH"]?.let { "$it:$binDir" } ?: binDir.absolutePath

        val proc = pb.start()
        if (processId.isNotBlank()) processes[processId] = proc
        val outBuf = StringBuilder()
        val errBuf = StringBuilder()
        val outThread = Thread {
            try {
                BufferedReader(InputStreamReader(proc.inputStream)).use { reader ->
                    while (true) {
                        val line = reader.readLine() ?: break
                        outBuf.append(line).append('\n')
                        val msg = line.substringBefore('\r')
                        val pct = percentRegex.find(msg)?.groupValues?.get(1)?.toFloatOrNull() ?: 0f
                        onProgress?.invoke(pct, msg)
                    }
                }
            } catch (_: Throwable) {
            }
        }.apply { name = "yt-stdout"; isDaemon = true }
        val errThread = Thread {
            try {
                BufferedReader(InputStreamReader(proc.errorStream)).use { reader ->
                    while (true) {
                        val line = reader.readLine() ?: break
                        errBuf.append(line).append('\n')
                    }
                }
            } catch (_: Throwable) {
            }
        }.apply { name = "yt-stderr"; isDaemon = true }
        outThread.start()
        errThread.start()
        return try {
            val code = proc.waitFor()
            outThread.join(3000)
            errThread.join(3000)
            YtRunResult(code, outBuf.toString(), errBuf.toString())
        } finally {
            if (processId.isNotBlank()) processes.remove(processId, proc)
        }
    }

    fun cancel(processId: String) {
        processes.remove(processId)?.let { runCatching { it.destroy() } }
    }
}
