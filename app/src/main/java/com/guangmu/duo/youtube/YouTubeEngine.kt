package com.guangmu.duo.youtube

import android.content.Context
import com.guangmu.duo.LogBus
import org.json.JSONObject
import java.io.File
import kotlin.math.roundToInt

data class YtFormat(
    val formatId: String,
    val ext: String,
    val vcodec: String,
    val acodec: String,
    val width: Int,
    val height: Int,
    val fps: Double,
    val tbr: Double,
    val abr: Double,
    val size: Long,
    val note: String,
) {
    val hasVideo: Boolean get() = vcodec.isNotBlank() && vcodec != "none"
    val hasAudio: Boolean get() = acodec.isNotBlank() && acodec != "none"
    val videoOnly: Boolean get() = hasVideo && !hasAudio
    val audioOnly: Boolean get() = !hasVideo && hasAudio
    val progressive: Boolean get() = hasVideo && hasAudio

    val qualityText: String
        get() = when {
            audioOnly -> buildString {
                if (abr > 0) append("${abr.roundToInt()} kbps") else append("音频")
                append(" · ${ext.uppercase()}")
            }
            else -> buildString {
                append(if (height > 0) "${height}p" else note.ifBlank { "视频" })
                if (fps >= 48) append(" ${fps.roundToInt()}fps")
                append(" · ${ext.uppercase()}")
                append(" · ").append(vcodec.substringBefore('.').ifBlank { "视频" })
            }
        }

    val detailText: String
        get() = buildString {
            append(formatId)
            if (note.isNotBlank()) append(" · ").append(note)
            if (size > 0) append(" · ").append(YouTubeEngine.formatSize(size))
        }
}

data class YtVideoInfo(
    val id: String,
    val title: String,
    val uploader: String,
    val duration: Long,
    val thumbnail: String,
    val webpageUrl: String,
    val videoFormats: List<YtFormat>,
    val audioFormats: List<YtFormat>,
) {
    val bestAudio: YtFormat? get() = audioFormats.maxByOrNull { it.abr }
    val bestVideo: YtFormat? get() = videoFormats.firstOrNull()
}

data class YtPlaylistEntry(
    val id: String,
    val title: String,
    val url: String,
    val duration: Long,
    val uploader: String,
    val thumbnail: String = "",
)

data class YtPlaylistInfo(
    val id: String,
    val title: String,
    val uploader: String,
    val entries: List<YtPlaylistEntry>,
)

sealed interface YtParseResult {
    data class Video(val info: YtVideoInfo) : YtParseResult
    data class Playlist(val info: YtPlaylistInfo) : YtParseResult
}

object YouTubeEngine {
    fun ensureInit(context: Context) {
        YouTubeRuntime.ensureInstalled(context)
    }

    private fun cookieArgs(context: Context, args: MutableList<String>) {
        val f = YouTubeCookies.file(context)
        if (f.exists() && f.length() > 64) {
            args.add("--cookies")
            args.add(f.absolutePath)
        }
    }

    fun isPlaylistUrl(url: String): Boolean {
        val u = url.trim().lowercase()
        return u.contains("/playlist") || (u.contains("list=") && !u.contains("v="))
    }

    fun parse(
        context: Context,
        url: String,
        processId: String,
        onLine: (String) -> Unit = {},
    ): YtParseResult {
        ensureInit(context)
        val cleanUrl = url.trim()
        val playlist = isPlaylistUrl(cleanUrl)
        val args = mutableListOf<String>()
        args.add("--dump-single-json")
        args.add("--skip-download")
        args.add("--no-warnings")
        args.add("--socket-timeout")
        args.add("20")
        if (playlist) {
            args.add("--flat-playlist")
            args.add("--ignore-errors")
            args.add("--playlist-end")
            args.add("200")
        } else {
            args.add("--no-playlist")
            args.add("--retries")
            args.add("2")
        }
        cookieArgs(context, args)
        args.add(cleanUrl)
        val recent = java.util.ArrayDeque<String>()
        val resp = YouTubeRuntime.run(context, processId, args) { _, line ->
            if (line.isNotBlank()) {
                if (recent.size >= 12) recent.removeFirst()
                recent.addLast(line.take(300))
                onLine(line)
            }
        }
        if (resp.exitCode != 0) {
            val detail = resp.err.trim().ifBlank { recent.lastOrNull().orEmpty() }.ifBlank { "解析失败（退出码 ${resp.exitCode}）" }
            LogBus.w("YT", "解析失败：$detail")
            throw IllegalStateException(detail)
        }
        val out = resp.out.trim()
        val start = out.indexOf('{')
        val end = out.lastIndexOf('}')
        if (start < 0 || end <= start) throw IllegalStateException(resp.err.ifBlank { "无法读取解析结果" })
        val json = JSONObject(out.substring(start, end + 1))
        if (playlist && (json.optString("_type") == "playlist" || json.has("entries"))) {
            val entries = ArrayList<YtPlaylistEntry>()
            val arr = json.optJSONArray("entries")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optString("id", "")
                    var entryUrl = o.optString("webpage_url", "").ifBlank { o.optString("url", "") }
                    // --flat-playlist 输出里的 url 往往只是视频 ID，不是可下载地址；统一用 ID 组装标准 watch 链接。
                    if (id.isNotBlank()) entryUrl = "https://www.youtube.com/watch?v=$id"
                    else if (entryUrl.startsWith("/")) entryUrl = "https://www.youtube.com$entryUrl"
                    if (entryUrl.isBlank() || !entryUrl.contains("://")) continue
                    var thumb = o.optString("thumbnail", "")
                    if (thumb.isBlank()) {
                        val thumbs = o.optJSONArray("thumbnails")
                        if (thumbs != null && thumbs.length() > 0) {
                            thumb = thumbs.optJSONObject(thumbs.length() - 1)?.optString("url", "").orEmpty()
                        }
                    }
                    if (thumb.isBlank() && id.isNotBlank()) thumb = "https://i.ytimg.com/vi/$id/hqdefault.jpg"
                    entries.add(
                        YtPlaylistEntry(
                            id = id.ifBlank { entryUrl },
                            title = o.optString("title", "未命名视频"),
                            url = entryUrl,
                            duration = o.optDouble("duration", 0.0).let { if (it.isNaN()) 0L else it.toLong() },
                            uploader = o.optString("uploader", o.optString("channel", json.optString("uploader", json.optString("channel", "")))),
                            thumbnail = thumb,
                        ),
                    )
                }
            }
            if (entries.isEmpty()) throw IllegalStateException("播放列表为空或无法读取条目")
            return YtParseResult.Playlist(
                YtPlaylistInfo(
                    id = json.optString("id", ""),
                    title = json.optString("title", "YouTube 播放列表"),
                    uploader = json.optString("uploader", json.optString("channel", "")),
                    entries = entries,
                ),
            )
        }
        return YtParseResult.Video(parseJson(json, cleanUrl))
    }

    internal fun parseJson(json: JSONObject, fallbackUrl: String): YtVideoInfo {
        val id = json.optString("id", "")
        val title = json.optString("title", "YouTube 视频")
        val uploader = json.optString("uploader", json.optString("channel", ""))
        val duration = json.optDouble("duration", 0.0).let { if (it.isNaN()) 0L else it.toLong() }
        val thumbnail = json.optString("thumbnail", "")
        val webpage = json.optString("webpage_url", fallbackUrl).ifBlank { fallbackUrl }
        val raw = ArrayList<YtFormat>()
        val arr = json.optJSONArray("formats")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val fid = o.optString("format_id", "")
                val ext = o.optString("ext", "")
                if (fid.isBlank() || ext.isBlank() || ext.equals("mhtml", true)) continue
                fun normCodec(v: String): String = if (v.isBlank() || v == "none" || v == "null") "none" else v
                val vcodec = normCodec(o.optString("vcodec", "none"))
                val acodec = normCodec(o.optString("acodec", "none"))
                val note = o.optString("format_note", "")
                if (vcodec == "none" && acodec == "none") continue
                if (note.contains("storyboard", true) || fid.startsWith("sb")) continue
                if (o.optString("protocol", "").contains("mhtml", true)) continue
                val size = when {
                    !o.isNull("filesize") && o.optLong("filesize", 0L) > 0 -> o.optLong("filesize", 0L)
                    !o.isNull("filesize_approx") -> o.optLong("filesize_approx", 0L)
                    else -> 0L
                }
                raw.add(
                    YtFormat(
                        formatId = fid, ext = ext, vcodec = vcodec, acodec = acodec,
                        width = o.optInt("width", 0), height = o.optInt("height", 0),
                        fps = o.optDouble("fps", 0.0).let { if (it.isNaN()) 0.0 else it },
                        tbr = o.optDouble("tbr", 0.0).let { if (it.isNaN()) 0.0 else it },
                        abr = o.optDouble("abr", 0.0).let { if (it.isNaN()) 0.0 else it },
                        size = size.coerceAtLeast(0L), note = note,
                    ),
                )
            }
        }
        // 优先只展示 video-only 高画质视频，由应用自动搭配最高质量音频；含音频的 progressive 档多为低清，隐藏。
        // 仅当视频没有任何 video-only 格式时才回退展示 progressive。
        val allVideos = raw.filter { it.hasVideo && it.ext in setOf("mp4", "webm", "mkv") }
        val videoOnly = allVideos.filter { it.videoOnly }
        val videoPool = if (videoOnly.isNotEmpty()) videoOnly else allVideos
        // 同清晰度 / 同格式只保留码率最高的一档，避免 YouTube 的 HLS/DASH 重复清单刷屏。
        val videos = videoPool
            .groupBy { it.height to it.ext }
            .values.map { list -> list.maxByOrNull { it.tbr }!! }
            .sortedWith(
                compareByDescending<YtFormat> { it.height }
                    .thenByDescending { it.tbr }
                    .thenByDescending { it.fps },
            )
        val audios = raw.filter { it.audioOnly && it.ext in setOf("m4a", "webm", "mp3", "opus", "aac") }
            .groupBy { it.abr.roundToInt() to it.ext }
            .values.map { list -> list.maxByOrNull { it.abr }!! }
            .sortedByDescending { it.abr }
        return YtVideoInfo(id, title, uploader, duration, thumbnail, webpage, videos, audios)
    }

    /** 下载单个已选格式；若 selector 为视频+音频组合，yt-dlp 会自动调用 FFmpeg 合并。 */
    fun download(
        context: Context,
        url: String,
        selector: String,
        outDir: File,
        outputPrefix: String,
        mergeOutput: String?,
        processId: String,
        fallbackSelectors: List<String> = emptyList(),
        onProgress: (Float, String) -> Unit,
    ): List<File> {
        ensureInit(context)
        if (!outDir.exists()) outDir.mkdirs()
        fun visibleFiles(): Set<String> = outDir.listFiles()
            ?.filter { it.isFile && !it.name.endsWith(".part") && !it.name.endsWith(".ytdl") && !it.name.endsWith(".temp") }
            ?.map { it.absolutePath }?.toSet() ?: emptySet()
        val before = visibleFiles()
        val selectors = (listOf(selector) + fallbackSelectors).map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        var lastError = "下载失败"
        for ((attempt, sel) in selectors.withIndex()) {
            val args = mutableListOf<String>()
            args.add("-f"); args.add(sel)
            args.add("-P"); args.add(outDir.absolutePath)
            args.add("-o"); args.add("$outputPrefix.%(ext)s")
            args.add("--no-playlist")
            args.add("--newline")
            args.add("--no-warnings")
            args.add("--no-part")
            args.add("--socket-timeout"); args.add("20")
            args.add("--retries"); args.add("2")
            if (!mergeOutput.isNullOrBlank()) {
                args.add("--merge-output-format")
                args.add(mergeOutput)
            }
            cookieArgs(context, args)
            args.add(url.trim())
            val recent = java.util.ArrayDeque<String>()
            val resp = YouTubeRuntime.run(context, "${processId}_$attempt", args) { p, line ->
                val msg = line.substringBefore('\r')
                if (msg.isNotBlank()) {
                    if (recent.size >= 12) recent.removeFirst()
                    recent.addLast(msg.take(300))
                }
                onProgress(p, msg)
            }
            if (resp.exitCode == 0) {
                val after = visibleFiles()
                val newly = after.filter { it !in before }.map { File(it) }.filter { it.exists() && it.length() > 0 }
                if (newly.isNotEmpty()) return newly
                val matched = outDir.listFiles()?.filter {
                    it.isFile && it.length() > 0 && it.name.startsWith(outputPrefix)
                }.orEmpty()
                if (matched.isNotEmpty()) return matched
            } else {
                lastError = resp.err.trim().ifBlank { recent.lastOrNull().orEmpty() }.ifBlank { "下载失败（退出码 ${resp.exitCode}）" }
                LogBus.w("YT", "下载失败（$sel）：$lastError")
            }
        }
        throw IllegalStateException(lastError)
    }

    fun looksLikeNeedCookie(message: String): Boolean {
        val m = message.lowercase()
        return listOf(
            "sign in", "log in", "login", "cookies", "cookie", "bot", "not a robot",
            "confirm you", "age-restricted", "age restricted", "members-only", "requires authentication",
            "private video", "authentication", "account",
        ).any { m.contains(it) }
    }

    fun formatSize(bytes: Long): String = when {
        bytes >= 1L shl 30 -> String.format("%.1f GB", bytes / (1L shl 30).toDouble())
        bytes >= 1L shl 20 -> String.format("%.1f MB", bytes / (1L shl 20).toDouble())
        bytes >= 1L shl 10 -> String.format("%.0f KB", bytes / 1024.0)
        else -> "$bytes B"
    }

    fun formatDuration(sec: Long): String {
        if (sec <= 0) return ""
        val h = sec / 3600; val m = (sec % 3600) / 60; val s = sec % 60
        return if (h > 0) String.format("%d:%02d:%02d", h, m, s) else String.format("%d:%02d", m, s)
    }

    fun safeFileName(name: String, max: Int = 70): String =
        name.replace(Regex("[\\\\/:*?\"<>|%\\r\\n\\t]"), "_").replace(Regex("\\s+"), " ").trim().take(max).ifBlank { "video" }
}
