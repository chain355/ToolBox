package com.guangmu.duo.youtube

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.StrictMode
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.guangmu.duo.MainActivity
import com.guangmu.duo.R
import coil.compose.AsyncImage
import com.guangmu.duo.dedupe.DedupeScanner
import com.guangmu.duo.dedupe.DupFile
import com.guangmu.duo.ui.GText
import com.guangmu.duo.ui.LoadingOverlay
import com.guangmu.duo.ui.PillButton
import com.guangmu.duo.ui.AppMenu
import com.guangmu.duo.ui.IconAction
import com.guangmu.duo.ui.RowSummary
import com.guangmu.duo.ui.RowTitle
import com.guangmu.duo.ui.VSpace
import com.itos.coui.backdrop.couiBackdrop
import com.itos.coui.backdrop.rememberCouiBackdrop
import com.itos.coui.button.Button
import com.itos.coui.button.CouiButtonStyle
import com.itos.coui.checkbox.Checkbox
import com.itos.coui.dialog.CouiDialogAction
import com.itos.coui.dialog.CouiDialogActionStyle
import com.itos.coui.dialog.CouiDialogDefaults
import com.itos.coui.dialog.Dialog
import com.itos.coui.effect.CouiFloatingRenderer
import com.itos.coui.floatingtoolbar.CouiFloatingToolbarItem
import com.itos.coui.floatingtoolbar.FloatingToolbar
import com.itos.coui.icon.Icon
import com.itos.coui.icons.CouiIcons
import com.itos.coui.layout.CouiPageDefaults
import com.itos.coui.layout.Divider
import com.itos.coui.layout.Group
import com.itos.coui.layout.Item
import com.itos.coui.menu.CouiMenuItem

import com.itos.coui.menu.couiMenuAnchor
import com.itos.coui.menu.rememberCouiMenuAnchor
import com.itos.coui.menu.rememberCouiWindowBackdrop
import com.itos.coui.progressbar.ProgressBar
import com.itos.coui.progressbar.CouiConicProgressRenderer
import com.itos.coui.segmentbutton.SegmentedControl
import com.itos.coui.sheet.BottomSheet
import com.itos.coui.sheet.CouiSheetButton
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text
import com.itos.coui.textfield.TextField
import com.itos.coui.theme.CouiTheme
import com.itos.coui.topappbar.TopAppBar
import com.itos.coui.topappbar.TopAppBarButton
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class YtRecordAction { Redownload, Share, Copy, Move, Rename, Delete }

private data class YtDownloadJob(
    val id: String,
    val selector: String,
    val label: String,
    val mergeExt: String?,
    val fallbacks: List<String> = emptyList(),
    val height: Int = 0,
    val info: YtVideoInfo? = null,
    val title: String = "",
    val videoUrl: String = "",
    val cover: String = "",
    val meta: String = "",
)

/** status: 0 等待中，1 下载中，2 已完成，3 失败 */
private data class YtDownloadTask(
    val id: String,
    val title: String,
    val detail: String,
    val progress: Float = 0f,
    val status: Int = 0,
    val message: String = "",
    val cover: String = "",
    val meta: String = "",
)

private fun taskStatusText(t: YtDownloadTask): String = when (t.status) {
    1 -> buildString {
        append("下载中")
        if (t.progress > 0f) append(" ${t.progress.toInt()}%")
        if (t.message.isNotBlank()) append(" · ").append(t.message)
    }
    2 -> "已完成" + if (t.message.isNotBlank()) " · ${t.message}" else ""
    3 -> "下载失败" + if (t.message.isNotBlank()) "：${t.message}" else ""
    else -> "等待下载"
}

private fun ytVector(path: String): ImageVector =
    ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
        .addPath(addPathNodes(path), fill = SolidColor(Color.Black)).build()

private val YtCopyIcon: ImageVector by lazy {
    ytVector("M16,1H4C2.9,1 2,1.9 2,3v14h2V3h12V1zM19,5H8C6.9,5 6,5.9 6,7v14c0,1.1 0.9,2 2,2h11c1.1,0 2,-0.9 2,-2V7c0,-1.1 -0.9,-2 -2,-2zM19,21H8V7h11v14z")
}

private val YtMoveIcon: ImageVector by lazy {
    ytVector("M20,6h-8l-2,-2H4C2.9,4 2,4.9 2,6v12c0,1.1 0.9,2 2,2h16c1.1,0 2,-0.9 2,-2V8c0,-1.1 -0.9,-2 -2,-2zM20,18H4V6h5.17l1.41,1.41L11.17,8H20V18zM12.16,12H8v2h4.16l-1.59,1.59L11.99,17L16,13.01L11.99,9l-1.41,1.41L12.16,12z")
}

private val YtRefreshIcon: ImageVector by lazy {
    ytVector("M17.65,6.35C16.2,4.9 14.21,4 12,4c-4.42,0 -7.99,3.58 -7.99,8s3.57,8 7.99,8c3.73,0 6.84,-2.55 7.73,-6h-2.08c-0.82,2.33 -3.04,4 -5.65,4 -3.31,0 -6,-2.69 -6,-6s2.69,-6 6,-6c1.66,0 3.14,0.69 4.22,1.78L13,11h7V4l-2.35,2.35z")
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun YouTubeScreen(onBack: () -> Unit, onLogin: () -> Unit, sharedUrl: String? = null) {
    val context = LocalContext.current
    var moduleReady by remember { mutableStateOf(YouTubeModule.isInstalled(context)) }
    if (!moduleReady) {
        YouTubeModuleGate(onBack = onBack, onInstalled = { moduleReady = true })
        return
    }
    val scope = rememberCoroutineScope()
    val colors = CouiPageDefaults.themeColors()
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val backdrop = rememberCouiWindowBackdrop()
    val material = if (CouiDialogDefaults.isMaterialSupported() && backdrop != null)
        CouiDialogDefaults.material(CouiTheme.isDark) else null

    val pagerState = rememberPagerState(initialPage = 0) { 2 }
    val currentPage = pagerState.currentPage

    var url by rememberSaveable { mutableStateOf("") }
    val sheetVisible = rememberSaveable { mutableStateOf(false) }
    var parsing by remember { mutableStateOf(false) }
    var parseInfo by remember { mutableStateOf<YtVideoInfo?>(null) }
    var playlistInfo by remember { mutableStateOf<YtPlaylistInfo?>(null) }
    // 播放列表逐条复用单视频流程：解析进度 → 选择质量 → 下载。
    var wizardEntries by remember { mutableStateOf<List<YtPlaylistEntry>>(emptyList()) }
    var wizardIndex by remember { mutableStateOf(0) }
    var parseProgress by remember { mutableStateOf("正在准备解析…") }
    var parseError by remember { mutableStateOf<String?>(null) }
    val selectedFormats = remember { mutableStateMapOf<String, Boolean>() }
    val selectedEntries = remember { mutableStateMapOf<String, Boolean>() }
    val downloadTasks = remember { mutableStateListOf<YtDownloadTask>() }
    val jobById = remember { mutableStateMapOf<String, YtDownloadJob>() }
    var downloading by remember { mutableStateOf(false) }
    var cookieDialog by remember { mutableStateOf(false) }
    var errorDialog by remember { mutableStateOf<String?>(null) }
    var lastErrorDialog by remember { mutableStateOf("") }
    LaunchedEffect(errorDialog) { if (errorDialog != null) lastErrorDialog = errorDialog!! }

    val records = remember { mutableStateListOf<YtRecord>().also { it.addAll(YouTubeStore.load(context)) } }
    val recordSelected = remember { mutableStateMapOf<String, Boolean>() }
    var recordSelectMode by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var busyText by remember { mutableStateOf("正在处理…") }
    val notifManager = remember { context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager }
    val notifPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { }
    val ytNotifChannel = "youtube_download"
    val ytNotifId = 4301
    fun ensureNotifChannel() {
        val nm = notifManager ?: return
        if (Build.VERSION.SDK_INT >= 26) {
            runCatching {
                nm.createNotificationChannel(
                    NotificationChannel(ytNotifChannel, "YouTube 下载", NotificationManager.IMPORTANCE_LOW).apply {
                        description = "显示 YouTube 视频下载进度"
                        setShowBadge(false)
                    },
                )
            }
        }
    }
    fun canPostNotif(): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    fun notificationIntent(): PendingIntent? = runCatching {
        PendingIntent.getActivity(
            context, 0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }.getOrNull()
    fun postDownloadProgressNotification() {
        if (!canPostNotif()) return
        val nm = notifManager ?: return
        if (downloadTasks.isEmpty()) return
        ensureNotifChannel()
        runCatching {
            val running = downloadTasks.firstOrNull { it.status == 1 }
            val all = downloadTasks.size
            val percent = (downloadTasks.sumOf { t ->
                when (t.status) { 2 -> 100.0; else -> t.progress.toDouble().coerceIn(0.0, 100.0) }
            } / all).toInt().coerceIn(0, 100)
            val title = running?.title ?: downloadTasks.firstOrNull()?.title.orEmpty()
            val detail = running?.detail.orEmpty()
            val indeterminate = running != null && running.progress <= 0f
            val builder = Notification.Builder(context, ytNotifChannel)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle("正在下载 YouTube 视频")
                .setContentText(buildString {
                    if (title.isNotBlank()) append(title).append(" · ")
                    append("$percent%")
                })
                .setSubText(detail.takeIf { it.isNotBlank() })
                .setProgress(100, percent, indeterminate)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setCategory(Notification.CATEGORY_PROGRESS)
            if (Build.VERSION.SDK_INT >= 36) {
                // Android 16+ 实时活动通知（Live Updates）：进度样式 + 请求提升 + 状态栏短文本。
                runCatching {
                    val style = Notification.ProgressStyle()
                        .setProgress(percent)
                        .setProgressIndeterminate(indeterminate)
                    builder.setStyle(style)
                        .setRequestPromotedOngoing(true)
                        .setShortCriticalText("$percent%")
                }
            }
            notificationIntent()?.let { builder.setContentIntent(it) }
            nm.notify(ytNotifId, builder.build())
        }
    }
    fun finishDownloadNotification() {
        if (!canPostNotif()) return
        val nm = notifManager ?: return
        ensureNotifChannel()
        runCatching {
            val ok = downloadTasks.count { it.status == 2 }
            val failed = downloadTasks.count { it.status == 3 }
            val builder = Notification.Builder(context, ytNotifChannel)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(if (failed == 0) "YouTube 下载完成" else "YouTube 下载结束")
                .setContentText(if (failed == 0) "已完成 $ok 个文件" else "完成 $ok 个，失败 $failed 个")
                .setAutoCancel(true)
                .setOngoing(false)
            notificationIntent()?.let { builder.setContentIntent(it) }
            nm.notify(ytNotifId, builder.build())
        }
    }
    fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33 && !canPostNotif()) {
            runCatching { notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }
        }
    }

    var pendingOp by remember { mutableStateOf<String?>(null) }
    var pendingRecords by remember { mutableStateOf<List<YtRecord>>(emptyList()) }
    var renameTarget by remember { mutableStateOf<YtRecord?>(null) }
    var renameDraft by remember { mutableStateOf("") }
    var lastRenameName by remember { mutableStateOf("") }
    LaunchedEffect(renameTarget) { if (renameTarget != null) lastRenameName = renameTarget!!.name }

    fun toast(msg: String, long: Boolean = false) {
        Toast.makeText(context, msg, if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()
    }

    fun saveRecords() {
        runCatching { YouTubeStore.save(context, records.toList()) }
    }

    fun applyDefaultFormats(info: YtVideoInfo) {
        selectedFormats.clear()
        info.bestVideo?.let { selectedFormats[it.formatId] = true }
        info.bestAudio?.let { selectedFormats[it.formatId] = true }
    }

    fun updateTask(id: String, transform: (YtDownloadTask) -> YtDownloadTask) {
        val idx = downloadTasks.indexOfFirst { it.id == id }
        if (idx >= 0) {
            downloadTasks[idx] = transform(downloadTasks[idx])
            if (downloading) postDownloadProgressNotification()
        }
    }

    fun youtubeOutDir(): File {
        val sharedBase = File("/sdcard/Download/QingChai")
        return if ((sharedBase.exists() || sharedBase.mkdirs()) && sharedBase.canWrite()) sharedBase
        else File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "QingChai").apply { mkdirs() }
    }

    fun beginParse(target: String) {
        val u = target.trim()
        if (u.isBlank()) { toast("请先输入或粘贴视频链接"); return }
        if (parsing) return
        parsing = true
        parseError = null
        parseInfo = null
        playlistInfo = null
        wizardEntries = emptyList()
        wizardIndex = 0
        selectedFormats.clear()
        selectedEntries.clear()
        downloadTasks.clear()
        jobById.clear()
        sheetVisible.value = true
        parseProgress = "正在准备解析组件…"
        val processId = "yt_parse_${System.currentTimeMillis()}"
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    YouTubeEngine.parse(context, u, processId) { line ->
                        mainHandler.post { parseProgress = line.take(140) }
                    }
                }
            }
            parsing = false
            res.onSuccess { result ->
                when (result) {
                    is YtParseResult.Video -> {
                        parseInfo = result.info; playlistInfo = null
                        applyDefaultFormats(result.info)
                    }
                    is YtParseResult.Playlist -> { playlistInfo = result.info; parseInfo = null }
                }
                parseProgress = ""
                sheetVisible.value = true
            }.onFailure { e ->
                val msg = buildString {
                    append(e.message ?: e.javaClass.simpleName)
                    val cause = e.cause
                    if (cause != null && cause.message != null && cause.message != e.message) {
                        append("：").append(cause.message)
                    }
                }
                com.guangmu.duo.LogBus.w("YT", "解析异常：$msg")
                parseError = msg
                parseProgress = ""
                sheetVisible.value = false
                if (YouTubeEngine.looksLikeNeedCookie(msg)) {
                    YouTubeFlow.pendingUrl = u
                    cookieDialog = true
                }
            }
        }
    }

    // 从 WebView 登录页保存 Cookie 返回后自动继续解析。
    LaunchedEffect(Unit) {
        if (YouTubeFlow.pendingAutoParse) {
            val pending = YouTubeFlow.pendingUrl
            YouTubeFlow.pendingAutoParse = false
            if (pending.isNotBlank()) {
                url = pending
                beginParse(pending)
            }
        } else {
            YouTubeFlow.pendingUrl = ""
        }
    }

    fun selectedFormatsList(info: YtVideoInfo): List<YtFormat> =
        info.videoFormats.filter { selectedFormats[it.formatId] == true } +
            info.audioFormats.filter { selectedFormats[it.formatId] == true }

    fun parseWizardEntry(idx: Int) {
        val entries = wizardEntries
        if (idx >= entries.size) {
            wizardEntries = emptyList(); wizardIndex = 0
            playlistInfo = null; parseInfo = null; parsing = false
            sheetVisible.value = false
            return
        }
        wizardIndex = idx
        val entry = entries[idx]
        parsing = true
        parseError = null
        parseInfo = null
        playlistInfo = null
        selectedFormats.clear()
        sheetVisible.value = true
        parseProgress = "正在解析第 ${idx + 1}/${entries.size} 个视频：${entry.title}"
        val processId = "yt_pl_parse_${System.currentTimeMillis()}_$idx"
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    YouTubeEngine.parse(context, entry.url, processId) { line ->
                        mainHandler.post { parseProgress = "第 ${idx + 1}/${entries.size} 个：${line.take(100)}" }
                    }
                }
            }
            parsing = false
            res.onSuccess { result ->
                val video = when (result) {
                    is YtParseResult.Video -> result.info
                    is YtParseResult.Playlist -> result.info.entries.firstOrNull()?.let { e ->
                        wizardEntries = wizardEntries.toMutableList().also { if (idx < it.size) it[idx] = e }
                        null
                    }
                }
                if (video != null) {
                    parseInfo = video
                    applyDefaultFormats(video)
                    parseProgress = ""
                    sheetVisible.value = true
                } else if (result is YtParseResult.Playlist) {
                    parseWizardEntry(idx)
                } else {
                    toast("第 ${idx + 1} 个视频解析失败", true)
                    parseWizardEntry(idx + 1)
                }
            }.onFailure { e ->
                val msg = e.message ?: e.javaClass.simpleName
                com.guangmu.duo.LogBus.w("YT", "播放列表条目解析失败（${entry.title}）：$msg")
                parseProgress = ""
                toast("第 ${idx + 1} 个视频解析失败：${msg.take(80)}", true)
                parseWizardEntry(idx + 1)
            }
        }
    }

    fun beginPlaylistWizard(pl: YtPlaylistInfo) {
        if (parsing || downloading) { toast("当前有任务进行中，请稍候"); return }
        val chosen = pl.entries.filter { selectedEntries[it.id] == true }
        if (chosen.isEmpty()) { toast("请先勾选要下载的播放列表视频"); return }
        downloadTasks.clear()
        jobById.clear()
        wizardEntries = chosen
        wizardIndex = 0
        parseWizardEntry(0)
    }


    LaunchedEffect(sharedUrl) {
        val target = sharedUrl?.trim().orEmpty()
        if (target.isNotEmpty()) {
            url = target
            beginParse(target)
        }
    }

    fun runPlaylistEntries(entries: List<YtPlaylistEntry>, pl: YtPlaylistInfo) {
        if (entries.isEmpty() || downloading) return
        val outDir = youtubeOutDir()
        scope.launch {
            downloading = true
            postDownloadProgressNotification()
            for ((idx, entry) in entries.withIndex()) {
                val taskId = "pl_${pl.id}_${entry.id}"
                val existingIdx = downloadTasks.indexOfFirst { it.id == taskId }
                if (existingIdx < 0) {
                    downloadTasks.add(
                        YtDownloadTask(
                            taskId, entry.title, "自动合并音视频",
                            cover = entry.thumbnail,
                            meta = buildString {
                                val d = YouTubeEngine.formatDuration(entry.duration)
                                if (d.isNotBlank()) append(d).append(" · ")
                                append(entry.uploader.ifBlank { "YouTube" })
                            },
                        ),
                    )
                } else {
                    downloadTasks[existingIdx] = downloadTasks[existingIdx].copy(status = 0, progress = 0f, message = "")
                }
                updateTask(taskId) { it.copy(status = 1, progress = 0f, message = "正在准备 ${idx + 1}/${entries.size}") }
                val safe = YouTubeEngine.safeFileName(entry.title, 40)
                val eid = YouTubeEngine.safeFileName(entry.id, 24)
                val prefix = YouTubeEngine.safeFileName("$safe [$eid]", 80)
                val pid = "yt_pl_${System.currentTimeMillis()}_$idx"
                val res = withContext(Dispatchers.IO) {
                    runCatching {
                        YouTubeEngine.download(
                            context = context,
                            url = entry.url,
                            selector = "bestvideo+bestaudio/best",
                            outDir = outDir,
                            outputPrefix = prefix,
                            mergeOutput = "mkv",
                            processId = pid,
                            fallbackSelectors = listOf("bestvideo[height<=1080]+bestaudio/best[height<=1080]/best", "best"),
                        ) { p, line ->
                            val clean = line.trim().take(100)
                            mainHandler.post {
                                updateTask(taskId) {
                                    it.copy(status = 1, progress = if (p > 0f) p else it.progress, message = clean)
                                }
                            }
                        }
                    }
                }
                res.onSuccess { files ->
                    files.forEach { f ->
                        records.add(
                            YtRecord(
                                title = entry.title,
                                filePath = DedupeScanner.normalizePath(f.absolutePath),
                                formatLabel = "播放列表 · 自动合并",
                                cover = entry.thumbnail,
                                url = entry.url,
                                size = f.length(),
                                savedAt = System.currentTimeMillis(),
                            ),
                        )
                    }
                    if (files.isNotEmpty()) saveRecords()
                    val savedName = files.firstOrNull()?.name.orEmpty()
                    updateTask(taskId) { it.copy(status = 2, progress = 100f, message = savedName) }
                }.onFailure { e ->
                    val msg = e.message ?: "下载失败"
                    updateTask(taskId) { it.copy(status = 3, message = msg) }
                }
            }
            downloading = false
            finishDownloadNotification()
            val failed = downloadTasks.count { it.id.startsWith("pl_${pl.id}_") && it.status == 3 }
            val ok = downloadTasks.count { it.id.startsWith("pl_${pl.id}_") && it.status == 2 }
            toast(if (failed == 0) "播放列表已下载 $ok 个视频" else "已下载 $ok 个，失败 $failed 个，可点击“重新下载”重试", true)
        }
    }

    fun startPlaylistDownload(pl: YtPlaylistInfo) {
        val chosen = pl.entries.filter { selectedEntries[it.id] == true }
        if (chosen.isEmpty()) { toast("请先勾选要下载的播放列表视频"); return }
        if (downloading) { toast("当前有下载任务进行中，请稍候"); return }
        sheetVisible.value = false
        requestNotificationPermissionIfNeeded()
        runPlaylistEntries(chosen, pl)
    }

    fun buildSingleJobs(info: YtVideoInfo): List<YtDownloadJob> {
        val chosen = selectedFormatsList(info)
        if (chosen.isEmpty()) { toast("请先勾选要下载的格式"); return emptyList() }
        val selectedVideo = chosen.filter { it.hasVideo }
        val selectedAudio = chosen.filter { it.audioOnly }
        val videoOnlySelected = selectedVideo.filter { it.videoOnly }
        val chosenAudio = selectedAudio.firstOrNull() ?: info.bestAudio
        val jobs = ArrayList<YtDownloadJob>()
        for (v in selectedVideo) {
            val h = v.height
            if (v.progressive) {
                val fb = buildList {
                    if (h > 0) add("best[height<=$h]/bestvideo[height<=$h]+bestaudio/best")
                    add("bestvideo+bestaudio/best")
                    add("best")
                }
                jobs.add(YtDownloadJob("", v.formatId, "${v.qualityText} · 含音频", null, fb, h))
            } else {
                val audioSel = chosenAudio?.formatId ?: "bestaudio[ext=m4a]/bestaudio"
                val audioLabel = chosenAudio?.qualityText ?: "bestaudio"
                val merge = when {
                    v.ext == "mp4" && (chosenAudio == null || chosenAudio.ext == "m4a") -> "mp4"
                    v.ext == "webm" && (chosenAudio == null || chosenAudio.ext == "webm") -> "webm"
                    else -> "mkv"
                }
                val fb = buildList {
                    if (h > 0) add("bestvideo[height<=$h]+bestaudio/best[height<=$h]/best")
                    add("bestvideo+bestaudio/best")
                    add("best")
                }
                jobs.add(YtDownloadJob("", "${v.formatId}+$audioSel", "${v.qualityText} + $audioLabel", merge, fb, h))
            }
        }
        if (selectedVideo.isEmpty() || videoOnlySelected.isEmpty()) {
            for (a in selectedAudio) jobs.add(YtDownloadJob("", a.formatId, a.qualityText, null, listOf("bestaudio/best", "best")))
        }
        val cover = info.thumbnail.ifBlank { "https://i.ytimg.com/vi/${info.id}/hqdefault.jpg" }
        val meta = buildString {
            if (info.uploader.isNotBlank()) append(info.uploader)
            val d = YouTubeEngine.formatDuration(info.duration)
            if (d.isNotBlank()) { if (isNotEmpty()) append(" · "); append(d) }
        }
        return jobs.map { it.copy(info = info, title = info.title, videoUrl = info.webpageUrl, cover = cover, meta = meta) }
    }

    fun runSingleJobs(jobIds: List<String>, fallbackInfo: YtVideoInfo) {
        if (jobIds.isEmpty() || downloading) return
        val outDir = youtubeOutDir()
        scope.launch {
            downloading = true
            postDownloadProgressNotification()
            for ((idx, jobId) in jobIds.withIndex()) {
                val job = jobById[jobId] ?: continue
                val info = job.info ?: fallbackInfo
                val safeTitle = YouTubeEngine.safeFileName(job.title.ifBlank { info.title }, 40)
                val infoId = info.id.ifBlank { System.currentTimeMillis().toString() }
                val cover = job.cover.ifBlank { info.thumbnail.ifBlank { "https://i.ytimg.com/vi/${info.id}/hqdefault.jpg" } }
                val meta = job.meta
                val existingIdx = downloadTasks.indexOfFirst { it.id == jobId }
                if (existingIdx < 0) {
                    downloadTasks.add(YtDownloadTask(jobId, job.title.ifBlank { info.title }, job.label, cover = cover, meta = meta))
                } else {
                    downloadTasks[existingIdx] = downloadTasks[existingIdx].copy(status = 0, progress = 0f, message = "")
                }
                updateTask(jobId) { it.copy(status = 1, progress = 0f, message = "正在准备 ${idx + 1}/${jobIds.size}") }
                val prefix = YouTubeEngine.safeFileName("$safeTitle [$infoId] ${job.label}", 80)
                val pid = "yt_dl_${System.currentTimeMillis()}_$idx"
                val res = withContext(Dispatchers.IO) {
                    runCatching {
                        YouTubeEngine.download(
                            context = context,
                            url = job.videoUrl.ifBlank { info.webpageUrl }.ifBlank { url },
                            selector = job.selector,
                            outDir = outDir,
                            outputPrefix = prefix,
                            mergeOutput = job.mergeExt,
                            processId = pid,
                            fallbackSelectors = job.fallbacks,
                        ) { p, line ->
                            val clean = line.trim().take(100)
                            mainHandler.post {
                                updateTask(jobId) {
                                    it.copy(status = 1, progress = if (p > 0f) p else it.progress, message = clean)
                                }
                            }
                        }
                    }
                }
                res.onSuccess { files ->
                    files.forEach { f ->
                        records.add(
                            YtRecord(
                                title = job.title.ifBlank { info.title },
                                filePath = DedupeScanner.normalizePath(f.absolutePath),
                                formatLabel = job.label,
                                cover = cover,
                                url = job.videoUrl.ifBlank { info.webpageUrl }.ifBlank { url },
                                size = f.length(),
                                savedAt = System.currentTimeMillis(),
                            ),
                        )
                    }
                    if (files.isNotEmpty()) saveRecords()
                    val savedName = files.firstOrNull()?.name.orEmpty()
                    updateTask(jobId) { it.copy(status = 2, progress = 100f, message = savedName) }
                }.onFailure { e ->
                    updateTask(jobId) { it.copy(status = 3, message = e.message ?: "下载失败") }
                }
            }
            downloading = false
            finishDownloadNotification()
            val failed = jobIds.count { id -> downloadTasks.firstOrNull { it.id == id }?.status == 3 }
            val ok = jobIds.count { id -> downloadTasks.firstOrNull { it.id == id }?.status == 2 }
            toast(if (failed == 0) "已下载 $ok 个文件" else "已下载 $ok 个，失败 $failed 个，可点击“重新下载”重试", true)
            // 播放列表逐条向导：当前视频下载结束后，自动弹出下一条的解析进度/质量选择面板。
            if (wizardEntries.isNotEmpty()) {
                val next = wizardIndex + 1
                if (next < wizardEntries.size) parseWizardEntry(next)
                else { wizardEntries = emptyList(); wizardIndex = 0 }
            }
        }
    }

    fun startDownload() {
        val info = parseInfo ?: return
        if (downloading) { toast("当前有下载任务进行中，请稍候"); return }
        val built = buildSingleJobs(info)
        if (built.isEmpty()) return
        sheetVisible.value = false
        downloadTasks.clear()
        jobById.clear()
        val cover = info.thumbnail.ifBlank { "https://i.ytimg.com/vi/${info.id}/hqdefault.jpg" }
        val meta = buildString {
            if (info.uploader.isNotBlank()) append(info.uploader)
            val d = YouTubeEngine.formatDuration(info.duration)
            if (d.isNotBlank()) { if (isNotEmpty()) append(" · "); append(d) }
        }
        requestNotificationPermissionIfNeeded()
        val ids = ArrayList<String>()
        built.forEachIndexed { i, j ->
            val id = "single_${info.id}_${System.currentTimeMillis()}_$i"
            val withId = j.copy(id = id)
            jobById[id] = withId
            downloadTasks.add(YtDownloadTask(id, info.title, withId.label, cover = cover, meta = meta))
            ids.add(id)
        }
        runSingleJobs(ids, info)
    }

    fun retryTask(task: YtDownloadTask) {
        if (downloading) { toast("当前有下载任务进行中，请稍候"); return }
        val job = jobById[task.id]
        val info = job?.info ?: parseInfo
        if (job != null && info != null) {
            updateTask(task.id) { it.copy(status = 0, progress = 0f, message = "") }
            runSingleJobs(listOf(task.id), info)
            return
        }
        val pl = playlistInfo
        if (pl != null && task.id.startsWith("pl_${pl.id}_")) {
            val entryId = task.id.removePrefix("pl_${pl.id}_")
            val entry = pl.entries.firstOrNull { it.id == entryId }
            if (entry != null) {
                updateTask(task.id) { it.copy(status = 0, progress = 0f, message = "") }
                runPlaylistEntries(listOf(entry), pl)
            }
        }
    }

    // ---------- 下载记录选择与操作 ----------
    fun selectedRecordList(): List<YtRecord> = records.filter { recordSelected[it.id] == true }

    fun toggleRecordSelection(id: String) {
        val now = !(recordSelected[id] ?: false)
        if (now) recordSelected[id] = true else recordSelected.remove(id)
    }

    fun exitRecordSelection() {
        recordSelectMode = false
        recordSelected.clear()
    }

    BackHandler(enabled = recordSelectMode && currentPage == 1) { exitRecordSelection() }
    LaunchedEffect(currentPage) {
        if (currentPage != 1 && recordSelectMode) exitRecordSelection()
    }

    fun toggleSelectAllRecords() {
        if (records.isEmpty()) return
        val allSelected = records.all { recordSelected[it.id] == true }
        if (allSelected) recordSelected.clear()
        else records.forEach { recordSelected[it.id] = true }
    }

    fun recordToDup(r: YtRecord): DupFile {
        val f = File(r.filePath)
        return DupFile("yt:${r.id}", f.name, DedupeScanner.normalizePath(f.absolutePath), f.length(), f, file = f)
    }

    fun shareRecords(list: List<YtRecord>) {
        if (list.isEmpty()) return
        runCatching {
            val files = list.map { File(it.filePath) }.filter { it.exists() }
            if (files.isEmpty()) error("文件不存在")
            val uris = files.map { Uri.fromFile(it) }
            val mimes = list.map { DedupeScanner.guessMime(it.name) }.distinct()
            val type = if (mimes.size == 1) mimes.first() else "*/*"
            val intent = if (uris.size == 1) {
                Intent(Intent.ACTION_SEND).apply {
                    this.type = type
                    putExtra(Intent.EXTRA_STREAM, uris.first())
                }
            } else {
                Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                    this.type = type
                    putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
                }
            }
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            intent.clipData = ClipData.newUri(context.contentResolver, "files", uris.first()).apply {
                uris.drop(1).forEach { addItem(ClipData.Item(it)) }
            }
            val oldPolicy = StrictMode.getVmPolicy()
            try {
                StrictMode.setVmPolicy(StrictMode.VmPolicy.Builder().build())
                context.startActivity(Intent.createChooser(intent, "分享 ${files.size} 个文件"))
            } finally {
                runCatching { StrictMode.setVmPolicy(oldPolicy) }
            }
        }.onFailure { toast("分享失败：${it.message}") }
    }

    fun performCopyMove(destTree: Uri) {
        val op = pendingOp ?: return
        val list = pendingRecords
        if (list.isEmpty()) return
        busy = true
        busyText = if (op == "move") "正在移动 ${list.size} 个文件…" else "正在复制 ${list.size} 个文件…"
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    DedupeScanner.copyToTree(context, list.map { recordToDup(it) }, destTree, move = op == "move")
                }
            }
            busy = false
            res.onSuccess { (ok, total) ->
                if (op == "move" && ok > 0) {
                    val done = list.take(ok)
                    val ids = list.take(ok).map { it.id }.toSet()
                    val remaining = records.filter { it.id !in ids }
                    records.clear(); records.addAll(remaining)
                    ids.forEach { recordSelected.remove(it) }
                    saveRecords()
                    if (done.isEmpty()) Unit
                }
                toast(if (op == "move") "已移动 $ok/$total 个文件" else "已复制 $ok/$total 个文件", true)
            }.onFailure { toast("操作失败：${it.message}", true) }
            pendingOp = null; pendingRecords = emptyList()
        }
    }

    val destLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri == null) {
            pendingOp = null; pendingRecords = emptyList()
        } else {
            runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
            performCopyMove(uri)
        }
    }

    fun requestCopyMove(op: String, list: List<YtRecord>) {
        if (list.isEmpty()) { toast("请先选择文件"); return }
        pendingOp = op
        pendingRecords = list
        destLauncher.launch(null)
    }

    fun performRename() {
        val target = renameTarget ?: return
        val newName = renameDraft.trim()
        if (newName.isEmpty() || newName == target.name) { renameTarget = null; return }
        if (newName.contains('/')) { toast("文件名不能包含 /"); return }
        renameTarget = null
        busy = true
        busyText = "正在重命名…"
        scope.launch {
            val renamed = withContext(Dispatchers.IO) {
                DedupeScanner.rename(context, recordToDup(target), newName)
            }
            busy = false
            if (renamed != null) {
                val idx = records.indexOfFirst { it.id == target.id }
                if (idx >= 0) {
                    val old = records[idx]
                    records[idx] = old.copy(
                        filePath = DedupeScanner.normalizePath(renamed.path),
                        size = renamed.size,
                    )
                    saveRecords()
                }
                toast("已重命名为 $newName")
            } else toast("重命名失败", true)
        }
    }

    fun deleteRecords(list: List<YtRecord>) {
        if (list.isEmpty()) return
        busy = true
        busyText = "正在删除 ${list.size} 个文件…"
        scope.launch {
            var ok = 0
            val deletedIds = HashSet<String>()
            withContext(Dispatchers.IO) {
                list.forEach { r ->
                    if (runCatching { DedupeScanner.delete(context, recordToDup(r)) }.getOrDefault(false)) {
                        ok++; deletedIds.add(r.id)
                    }
                }
            }
            val remaining = records.filter { it.id !in deletedIds }
            records.clear(); records.addAll(remaining)
            deletedIds.forEach { recordSelected.remove(it) }
            saveRecords()
            busy = false
            toast("已删除 $ok 个文件")
        }
    }

    fun openRecord(r: YtRecord) {
        runCatching {
            val f = File(r.filePath)
            if (!f.exists()) error("文件不存在")
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", f)
            val mime = context.contentResolver.getType(uri) ?: DedupeScanner.guessMime(r.name)
            context.startActivity(
                Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
            )
        }.onFailure { toast("无法打开：${it.message}") }
    }

    fun redownloadRecord(r: YtRecord) {
        val saved = r.url.trim()
        val link = saved.ifBlank {
            if (r.title.isNotBlank()) "ytsearch1:${r.title}" else ""
        }
        if (link.isBlank()) { toast("该记录缺少可用的原视频信息"); return }
        if (saved.isBlank()) toast("旧记录未保存原链接，正在按标题搜索原视频")
        exitRecordSelection()
        url = link
        scope.launch { pagerState.scrollToPage(0) }
        beginParse(link)
    }

    fun handleRecordAction(action: YtRecordAction, list: List<YtRecord>) {
        if (list.isEmpty()) { toast("请先选择文件"); return }
        when (action) {
            YtRecordAction.Redownload -> {
                if (list.size != 1) toast("重新下载仅支持单个视频")
                else redownloadRecord(list.first())
            }
            YtRecordAction.Share -> shareRecords(list)
            YtRecordAction.Copy -> requestCopyMove("copy", list)
            YtRecordAction.Move -> requestCopyMove("move", list)
            YtRecordAction.Rename -> {
                if (list.size != 1) toast("重命名仅支持单个文件，请只勾选一个文件")
                else { renameTarget = list.first(); renameDraft = list.first().name }
            }
            YtRecordAction.Delete -> deleteRecords(list)
        }
    }

    val selectedRecords = records.filter { recordSelected[it.id] == true }
    val selectedCount = selectedRecords.size
    val allSelected = records.isNotEmpty() && records.all { recordSelected[it.id] == true }
    val toolbarRenderer = remember { runCatching { CouiFloatingRenderer.standalone() }.getOrNull() }
    val toolbarItems = listOf(
        CouiFloatingToolbarItem(YtRecordAction.Share, "分享", CouiIcons.Outlined.Share),
        CouiFloatingToolbarItem(YtRecordAction.Copy, "复制", YtCopyIcon),
        CouiFloatingToolbarItem(YtRecordAction.Move, "移动", YtMoveIcon),
        CouiFloatingToolbarItem(YtRecordAction.Rename, "重命名", CouiIcons.Outlined.Pen, enabled = selectedCount == 1),
        CouiFloatingToolbarItem(YtRecordAction.Delete, "删除", CouiIcons.Outlined.Delete, enabled = selectedCount > 0, iconTint = Color(0xFFE5484D)),
    )

    val pageBackdrop = rememberCouiBackdrop()
    val activeBackdrop = if (Build.VERSION.SDK_INT >= 34) pageBackdrop else null
    Box(Modifier.fillMaxSize()) {
        // 顶栏直接采样 Scaffold 自动录制的正文背景源；页面背景源改挂到分页内容自身，
        // 供分段选择器与底部悬浮栏作为兄弟节点安全采样，避免嵌套整页源导致顶栏采样失效。
        com.itos.coui.layout.Scaffold(
                containerColor = colors.background,
                topBar = {
                    TopAppBar(
                        title = { Text(text = "YouTube 视频下载", kind = CouiTextKind.TopBar, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        navigationIcon = {
                            TopAppBarButton(onClick = { if (recordSelectMode && currentPage == 1) exitRecordSelection() else onBack() }) {
                                Icon(imageVector = CouiIcons.Outlined.Back, contentDescription = "返回", modifier = Modifier.size(22.dp))
                            }
                        },
                        useCouiBlur = true,
                        actions = {
                            if (currentPage == 1 && recordSelectMode && records.isNotEmpty()) {
                                TopAppBarButton(onClick = { toggleSelectAllRecords() }, text = true) {
                                    Text(text = if (allSelected) "取消全选" else "全选", kind = CouiTextKind.ItemTitle)
                                }
                            } else {
                                TopAppBarButton(onClick = onLogin) {
                                    Icon(
                                        painter = painterResource(id = com.guangmu.duo.R.drawable.ic_contacts),
                                        contentDescription = "登录 YouTube 更新 Cookie",
                                        modifier = Modifier.size(22.dp),
                                    )
                                }
                            }
                        },
                    )
                },
            ) { padding ->
                val topInset = padding.calculateTopPadding()
                val bottomInset = padding.calculateBottomPadding()
                val labels = listOf("解析", "下载记录")
                val headerHeight = if (Build.VERSION.SDK_INT >= 34) 56.dp else 80.dp
                val pageTopPadding = topInset + headerHeight
                // 分页列表铺满顶栏后方，顶部留白放进列表 contentPadding，
                // 内容滚动时才能进入顶栏采样区，COUI 原生渐进模糊才可见。
                Box(Modifier.fillMaxSize().padding(bottom = bottomInset)) {
                    HorizontalPager(
                        state = pagerState,
                        modifier = Modifier.fillMaxSize()
                            .couiBackdrop(pageBackdrop)
                            .background(colors.background),
                        key = { it },
                    ) { page ->
                        if (page == 0) {
                            ParsePage(
                                url = url,
                                onUrlChange = { url = it },
                                parseError = parseError,
                                info = parseInfo,
                                playlist = playlistInfo,
                                tasks = downloadTasks,
                                downloading = downloading,
                                colors = colors,
                                contentTopPadding = pageTopPadding,
                                onRetryTask = { retryTask(it) },
                                onParseAgain = { beginParse(url) },
                            )
                        } else {
                            RecordsPage(
                                records = records,
                                selected = recordSelected,
                                selectionMode = recordSelectMode,
                                colors = colors,
                                contentTopPadding = pageTopPadding,
                                onToggle = { r ->
                                    if (recordSelectMode) toggleRecordSelection(r.id)
                                    else openRecord(r)
                                },
                                onLongPress = { r ->
                                    recordSelectMode = true
                                    recordSelected[r.id] = true
                                },
                                onAction = { action, r -> handleRecordAction(action, listOf(r)) },
                            )
                        }
                    }
                    // 分段切换悬浮在列表上方，直接采样分页背景源，使用 COUI 原生模糊材质。
                    Box(
                        modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth()
                            .padding(top = topInset)
                            .height(headerHeight),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (Build.VERSION.SDK_INT >= 34) {
                            SegmentedControl(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                                labels = labels,
                                selectedIndex = pagerState.currentPage.coerceIn(0, labels.lastIndex),
                                onSelected = { idx -> scope.launch { pagerState.animateScrollToPage(idx) } },
                                backdrop = activeBackdrop,
                            )
                        } else {
                            Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                labels.forEachIndexed { i, label ->
                                    Button(
                                        modifier = Modifier.weight(1f),
                                        onClick = { scope.launch { pagerState.animateScrollToPage(i) } },
                                        backdrop = activeBackdrop,
                                        style = if (pagerState.currentPage == i) CouiButtonStyle.Primary else CouiButtonStyle.Secondary,
                                    ) {
                                        Text(text = label, kind = CouiTextKind.Button)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        // 底部操作区悬浮在页面内容之上而不是占用 Scaffold.bottomBar，避免底部预留区域挡住列表。
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
            if (currentPage == 0) {
                Row(
                    Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Button(
                        modifier = Modifier.weight(1f),
                        onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            val text = cm?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()
                            if (text.isNullOrBlank()) toast("剪贴板里没有链接")
                            else {
                                url = text.trim().let { if (it.contains("http")) it.substring(it.indexOf("http")) else it }
                                toast("已粘贴链接")
                            }
                        },
                        backdrop = activeBackdrop,
                        style = CouiButtonStyle.Secondary,
                    ) {
                        Text(text = "粘贴链接", kind = CouiTextKind.Button)
                    }
                    val hasOptions = parseInfo != null || playlistInfo != null
                    Button(
                        modifier = Modifier.weight(1f),
                        onClick = {
                            if (hasOptions && !parsing) sheetVisible.value = true
                            else beginParse(url)
                        },
                        enabled = !parsing,
                        backdrop = activeBackdrop,
                        style = CouiButtonStyle.Primary,
                    ) {
                        Text(text = if (hasOptions && !parsing) "查看解析结果" else "开始解析", kind = CouiTextKind.Button)
                    }
                }
            } else {
                // FloatingToolbar 常驻组合，未选择时折叠为 0 高度，不占位也不画底部遮罩。
                if (Build.VERSION.SDK_INT >= 34 && toolbarRenderer != null) {
                    val showToolbar = selectedCount > 0
                    FloatingToolbar(
                        modifier = if (showToolbar) Modifier.fillMaxWidth() else Modifier.height(0.dp),
                        items = toolbarItems,
                        onItemClick = { action -> handleRecordAction(action, selectedRecords) },
                        visible = showToolbar,
                        backdrop = pageBackdrop,
                        renderer = toolbarRenderer,
                    )
                } else if (selectedCount > 0) {
                    Row(
                        Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        PillButton("分享", { handleRecordAction(YtRecordAction.Share, selectedRecords) }, Modifier.weight(1f), backdrop = activeBackdrop)
                        PillButton("复制", { handleRecordAction(YtRecordAction.Copy, selectedRecords) }, Modifier.weight(1f), backdrop = activeBackdrop)
                        PillButton("移动", { handleRecordAction(YtRecordAction.Move, selectedRecords) }, Modifier.weight(1f), backdrop = activeBackdrop)
                        PillButton("重命名", { handleRecordAction(YtRecordAction.Rename, selectedRecords) }, Modifier.weight(1f), enabled = selectedCount == 1, backdrop = activeBackdrop)
                        PillButton("删除", { handleRecordAction(YtRecordAction.Delete, selectedRecords) }, Modifier.weight(1f), primary = true, backdrop = activeBackdrop)
                    }
                }
            }
        }
    }

    // ---------- 解析结果 Overlay BottomSheet ----------
    val info = parseInfo
    val plInfo = playlistInfo
    val infoSelectedCount = info?.let { selectedFormatsList(it).size } ?: 0
    val playlistSelectedCount = plInfo?.entries?.count { selectedEntries[it.id] == true } ?: 0
    val totalSelectedCount = if (plInfo != null) playlistSelectedCount else infoSelectedCount
    BottomSheet(
        visible = sheetVisible,
        leadingButton = CouiSheetButton(label = "关闭", onClick = { sheetVisible.value = false }),
        titleContent = {
            Text(
                text = when {
                    wizardEntries.isNotEmpty() -> if (info != null && !parsing) "选择下载质量" else "解析结果"
                    plInfo != null -> "播放列表解析结果"
                    else -> "解析结果"
                },
                kind = CouiTextKind.SheetTitle,
            )
        },
        trailingButton = CouiSheetButton(
            label = if (totalSelectedCount > 0) "下载 ($totalSelectedCount)" else "下载",
            enabled = !parsing && !downloading && totalSelectedCount > 0,
            onClick = { if (plInfo != null) beginPlaylistWizard(plInfo) else startDownload() },
        ),
        content = {
            if (parsing || (info == null && plInfo == null)) {
                SheetLoading(parseProgress)
            } else if (plInfo != null) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp)) {
                    GText(
                        text = plInfo.title, size = 17.sp, weight = FontWeight.Medium,
                        color = CouiTheme.colorScheme.onSurface, maxLines = Int.MAX_VALUE,
                    )
                    Spacer(Modifier.height(4.dp))
                    val meta = buildString {
                        if (plInfo.uploader.isNotBlank()) append(plInfo.uploader).append(" · ")
                        append("${plInfo.entries.size} 个视频")
                    }
                    GText(text = meta, size = 13.sp, color = CouiTheme.colorScheme.onSurfaceVariant)
                }
                VSpace(4)
                val allSelected = plInfo.entries.isNotEmpty() && plInfo.entries.all { selectedEntries[it.id] == true }
                Group(colors = colors) {
                    Item(
                        title = { RowTitle(if (allSelected) "取消全选" else "全选") },
                        summary = { RowSummary("已选 $playlistSelectedCount / ${plInfo.entries.size}") },
                        trailing = { Checkbox(checked = allSelected) },
                        onClick = {
                            if (allSelected) selectedEntries.clear()
                            else plInfo.entries.forEach { selectedEntries[it.id] = true }
                        },
                    )
                    Divider()
                    plInfo.entries.forEachIndexed { i, e ->
                        if (i > 0) Divider()
                        Item(
                            title = { RowTitle(e.title) },
                            summary = {
                                RowSummary(buildString {
                                    val d = YouTubeEngine.formatDuration(e.duration)
                                    if (d.isNotBlank()) append(d).append(" · ")
                                    append(e.uploader.ifBlank { "YouTube" })
                                })
                            },
                            trailing = { Checkbox(checked = selectedEntries[e.id] == true) },
                            onClick = { selectedEntries[e.id] = !(selectedEntries[e.id] ?: false) },
                        )
                    }
                }
                Text(
                    text = "支持多选；下载时逐条自动合并音视频为单个视频。",
                    kind = CouiTextKind.ItemSummary,
                    color = CouiTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                )
                VSpace(12)
            } else if (info != null) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp)) {
                    GText(
                        text = info.title, size = 17.sp, weight = FontWeight.Medium,
                        color = CouiTheme.colorScheme.onSurface, maxLines = Int.MAX_VALUE,
                    )
                    Spacer(Modifier.height(4.dp))
                    val meta = buildString {
                        if (info.uploader.isNotBlank()) append(info.uploader)
                        val d = YouTubeEngine.formatDuration(info.duration)
                        if (d.isNotBlank()) { if (isNotEmpty()) append(" · "); append(d) }
                    }
                    if (meta.isNotBlank()) {
                        GText(text = meta, size = 13.sp, color = CouiTheme.colorScheme.onSurfaceVariant)
                    }
                }
                VSpace(4)
                val progressive = info.videoFormats.filter { it.progressive }
                val videoOnly = info.videoFormats.filter { it.videoOnly }
                if (progressive.isNotEmpty()) {
                    FormatGroup(
                        title = "视频 · 含音频",
                        formats = progressive,
                        selected = selectedFormats,
                        onToggle = { id -> selectedFormats[id] = !(selectedFormats[id] ?: false) },
                        colors = colors,
                    )
                }
                if (videoOnly.isNotEmpty()) {
                    FormatGroup(
                        title = "视频 · 仅画面（自动搭配所选音频）",
                        formats = videoOnly,
                        selected = selectedFormats,
                        onToggle = { id -> selectedFormats[id] = !(selectedFormats[id] ?: false) },
                        colors = colors,
                    )
                }
                if (info.audioFormats.isNotEmpty()) {
                    FormatGroup(
                        title = "音频 · 仅声音",
                        formats = info.audioFormats,
                        selected = selectedFormats,
                        onToggle = { id -> selectedFormats[id] = !(selectedFormats[id] ?: false) },
                        colors = colors,
                    )
                }
                Text(
                    text = "支持多选；下载时自动用 FFmpeg 把所选音视频合并为单个视频。",
                    kind = CouiTextKind.ItemSummary,
                    color = CouiTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                )
                VSpace(12)
            }
        },
    )

    // ---------- 需要 Cookie 的确认弹窗 ----------
    Dialog(
        visible = cookieDialog,
        onDismissRequest = { cookieDialog = false; YouTubeFlow.pendingUrl = "" },
        title = "需要登录 Cookie",
        message = "YouTube 要求登录后才能继续解析或下载。是否前往 WebView 登录并保存 Cookie？",
        confirmAction = CouiDialogAction(
            "去登录",
            { cookieDialog = false; onLogin() },
            style = CouiDialogActionStyle.Primary,
        ),
        dismissAction = CouiDialogAction("取消", { cookieDialog = false; YouTubeFlow.pendingUrl = "" }),
        material = material,
        backdrop = backdrop,
    )

    // ---------- 解析失败提示（常驻调用，关闭时播放退场动画） ----------
    Dialog(
        visible = errorDialog != null,
        onDismissRequest = { errorDialog = null },
        title = "解析失败",
        message = lastErrorDialog,
        confirmAction = CouiDialogAction("知道了", { errorDialog = null }, style = CouiDialogActionStyle.Primary),
        material = material,
        backdrop = backdrop,
    )

    // ---------- 重命名弹窗 ----------
    Dialog(
        visible = renameTarget != null,
        onDismissRequest = { renameTarget = null },
        title = "重命名",
        message = "为“$lastRenameName”输入新的文件名",
        confirmAction = CouiDialogAction("确定", { performRename() }, style = CouiDialogActionStyle.Primary),
        dismissAction = CouiDialogAction("取消", { renameTarget = null }),
        material = material,
        backdrop = backdrop,
    ) {
        VSpace(6)
        TextField(
            value = renameDraft,
            onValueChange = { renameDraft = it },
            placeholder = "文件名",
            title = "文件名",
            minLines = 1,
            maxLines = 1,
        )
    }

    LoadingOverlay(visible = busy, message = busyText)
}

@Composable
private fun ParsePage(
    url: String,
    onUrlChange: (String) -> Unit,
    parseError: String?,
    info: YtVideoInfo?,
    playlist: YtPlaylistInfo?,
    tasks: List<YtDownloadTask>,
    downloading: Boolean,
    colors: com.itos.coui.layout.CouiPageColors,
    contentTopPadding: androidx.compose.ui.unit.Dp,
    onRetryTask: (YtDownloadTask) -> Unit,
    onParseAgain: () -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = contentTopPadding, bottom = 112.dp),
    ) {
        // 链接输入框位于页面顶部，使用与分段选择器一致的 16dp 屏幕边距（Group 自带 horizontalMargin）。
        item(key = "input") {
            Group(Modifier.padding(vertical = 8.dp), colors = colors) {
                Column(Modifier.padding(vertical = 2.dp)) {
                    TextField(
                        modifier = Modifier.fillMaxWidth(),
                        value = url,
                        onValueChange = onUrlChange,
                        title = "视频 / 播放列表链接",
                        placeholder = "粘贴 YouTube 视频或播放列表链接",
                        minLines = 3,
                        maxLines = 6,
                    )
                }
            }
        }

        if (parseError != null) {
            item(key = "parse_error") {
                Group(title = "解析失败", colors = colors) {
                    Item(
                        title = {
                            GText(
                                text = "无法解析该链接", size = 15.sp, weight = FontWeight.Medium,
                                color = CouiTheme.colorScheme.onSurface, maxLines = Int.MAX_VALUE,
                            )
                        },
                        summary = {
                            GText(
                                text = parseError,
                                size = 12.sp, lineHeight = 17.sp,
                                color = CouiTheme.colorScheme.onSurfaceVariant,
                                maxLines = Int.MAX_VALUE,
                            )
                        },
                        trailing = {
                            IconAction(
                                icon = YtRefreshIcon,
                                contentDescription = "重试",
                                onClick = onParseAgain,
                                tint = CouiTheme.colorScheme.accent,
                            )
                        },
                    )
                }
            }
        }

        if (tasks.isEmpty()) {
            item(key = "hint") {
                GText(
                    text = "粘贴链接后点击底部“开始解析”，解析进度与可选格式会在底部面板中展示；选择好后点击下载，视频卡片与下载进度会显示在输入框下方。",
                    size = 13.sp, color = CouiTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 18.dp),
                )
            }
        } else if (info != null && playlist == null) {
            item(key = "single_video_card") {
                val cover = info.thumbnail.ifBlank { "https://i.ytimg.com/vi/${info.id}/hqdefault.jpg" }
                val meta = buildString {
                    if (info.uploader.isNotBlank()) append(info.uploader)
                    val d = YouTubeEngine.formatDuration(info.duration)
                    if (d.isNotBlank()) { if (isNotEmpty()) append(" · "); append(d) }
                }
                VSpace(2)
                DownloadVideoCard(
                    coverUrl = cover,
                    title = info.title,
                    meta = meta,
                    tasks = tasks,
                    colors = colors,
                    onRetry = onRetryTask,
                )
                VSpace(12)
            }
        } else if (playlist != null) {
            itemsIndexed(tasks, key = { _, t -> t.id }) { _, t ->
                DownloadVideoCard(
                    coverUrl = t.cover,
                    title = t.title.ifBlank { "YouTube 视频" },
                    meta = t.meta,
                    tasks = listOf(t),
                    colors = colors,
                    onRetry = onRetryTask,
                )
                VSpace(12)
            }
        }
    }
}

@Composable
private fun DownloadVideoCard(
    coverUrl: String,
    title: String,
    meta: String,
    tasks: List<YtDownloadTask>,
    colors: com.itos.coui.layout.CouiPageColors,
    onRetry: (YtDownloadTask) -> Unit,
) {
    Group(colors = colors) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AsyncImage(
                model = coverUrl,
                contentDescription = "视频封面",
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(width = 132.dp, height = 74.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color.Black.copy(alpha = 0.08f)),
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                GText(
                    text = title, size = 15.sp, weight = FontWeight.Medium,
                    color = CouiTheme.colorScheme.onSurface, maxLines = Int.MAX_VALUE,
                )
                if (meta.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    GText(
                        text = meta, size = 12.sp,
                        color = CouiTheme.colorScheme.onSurfaceVariant, maxLines = Int.MAX_VALUE,
                    )
                }
            }
        }
        val running = tasks.any { it.status == 1 }
        val avgProgress = if (tasks.isEmpty()) 0f else tasks.map {
            when (it.status) {
                2 -> 100f
                else -> it.progress.coerceIn(0f, 100f)
            }
        }.average().toFloat()
        ProgressBar(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp),
            progress = (avgProgress / 100f).coerceIn(0f, 1f),
            playing = running,
            showConicLight = true,
            dark = CouiTheme.isDark,
            thickness = 4.dp,
            color = CouiTheme.colorScheme.accent,
            trackColor = CouiTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.16f),
        )
        tasks.forEach { t ->
            Divider()
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    GText(
                        text = t.detail.ifBlank { t.title },
                        size = 13.sp, weight = FontWeight.Medium,
                        color = if (t.status == 3) Color(0xFFE5484D) else CouiTheme.colorScheme.onSurface,
                        maxLines = Int.MAX_VALUE,
                    )
                    Spacer(Modifier.height(2.dp))
                    GText(
                        text = taskStatusText(t),
                        size = 12.sp, lineHeight = 17.sp,
                        color = CouiTheme.colorScheme.onSurfaceVariant,
                        maxLines = Int.MAX_VALUE,
                    )
                }
                if (t.status == 3) {
                    Spacer(Modifier.width(8.dp))
                    IconAction(
                        icon = YtRefreshIcon,
                        contentDescription = "重新下载",
                        onClick = { onRetry(t) },
                        tint = CouiTheme.colorScheme.accent,
                    )
                }
            }
        }
    }
}

@Composable
private fun FormatGroup(
    title: String,
    formats: List<YtFormat>,
    selected: Map<String, Boolean>,
    onToggle: (String) -> Unit,
    colors: com.itos.coui.layout.CouiPageColors,
) {
    Group(title = title, colors = colors) {
        formats.forEachIndexed { index, f ->
            if (index > 0) Divider()
            Item(
                onClick = { onToggle(f.formatId) },
                title = {
                    GText(
                        text = f.qualityText, size = 15.sp, weight = FontWeight.Medium,
                        color = CouiTheme.colorScheme.onSurface, maxLines = Int.MAX_VALUE,
                    )
                },
                summary = {
                    GText(
                        text = f.detailText, size = 12.sp, lineHeight = 16.sp,
                        color = CouiTheme.colorScheme.onSurfaceVariant, maxLines = Int.MAX_VALUE,
                    )
                },
                trailing = {
                    Checkbox(checked = selected[f.formatId] == true)
                },
            )
        }
    }
}

@Composable
private fun SheetLoading(progress: String) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 34.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        var canShowConic = Build.VERSION.SDK_INT >= 33
        if (canShowConic) {
            val renderer = remember { runCatching { CouiConicProgressRenderer() }.getOrNull() }
            if (renderer != null) {
                val transition = rememberInfiniteTransition(label = "ytSheetLoading")
                val p by transition.animateFloat(
                    initialValue = 0f,
                    targetValue = 1f,
                    animationSpec = infiniteRepeatable(tween(1400, easing = LinearEasing), RepeatMode.Restart),
                    label = "ytSheetProgress",
                )
                ProgressBar(
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    progress = p,
                    playing = true,
                    onSeek = null,
                    showConicLight = true,
                    renderer = renderer,
                    dark = CouiTheme.isDark,
                )
            } else {
                canShowConic = false
            }
        }
        if (!canShowConic) {
            GText(text = "● ● ●", size = 18.sp, color = CouiTheme.colorScheme.accent)
        }
        Spacer(Modifier.height(8.dp))
        Text(text = "正在解析视频", kind = CouiTextKind.ItemTitle)
        Spacer(Modifier.height(6.dp))
        GText(
            text = progress.ifBlank { "正在获取视频信息…" },
            size = 12.sp, color = CouiTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 12.dp),
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RecordsPage(
    records: List<YtRecord>,
    selected: Map<String, Boolean>,
    selectionMode: Boolean,
    colors: com.itos.coui.layout.CouiPageColors,
    contentTopPadding: androidx.compose.ui.unit.Dp,
    onToggle: (YtRecord) -> Unit,
    onLongPress: (YtRecord) -> Unit,
    onAction: (YtRecordAction, YtRecord) -> Unit,
) {
    if (records.isEmpty()) {
        Box(
            Modifier.fillMaxSize().padding(top = contentTopPadding).padding(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            GText(
                text = "暂无下载记录\n在“解析”页解析并下载视频后会显示在这里",
                size = 14.sp, color = CouiTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
            )
        }
        return
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            top = contentTopPadding,
            bottom = if (selectionMode) 136.dp else 24.dp,
        ),
    ) {
        itemsIndexed(records, key = { _, r -> r.id }) { _, r ->
            Group(colors = colors) {
                DownloadRecordRow(
                    record = r,
                    checked = selected[r.id] == true,
                    selectionMode = selectionMode,
                    onToggle = { onToggle(r) },
                    onLongPress = { onLongPress(r) },
                    onAction = { action -> onAction(action, r) },
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DownloadRecordRow(
    record: YtRecord,
    checked: Boolean,
    selectionMode: Boolean,
    onToggle: () -> Unit,
    onLongPress: () -> Unit,
    onAction: (YtRecordAction) -> Unit,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val anchor = rememberCouiMenuAnchor()
    Box(Modifier.fillMaxWidth()) {
        Box(
            Modifier.fillMaxWidth().combinedClickable(
                onClick = onToggle,
                onLongClick = onLongPress,
            ),
        ) {
            Item(
                title = {
                    Row(
                        Modifier.fillMaxWidth().padding(end = 36.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (record.cover.isNotBlank()) {
                            AsyncImage(
                                model = record.cover,
                                contentDescription = "视频封面",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.size(72.dp).clip(RoundedCornerShape(8.dp))
                                    .background(Color.Black.copy(alpha = 0.08f)),
                            )
                            Spacer(Modifier.width(12.dp))
                        }
                        GText(
                            text = record.name, size = 15.sp, weight = FontWeight.Medium,
                            color = CouiTheme.colorScheme.onSurface, maxLines = Int.MAX_VALUE,
                            modifier = Modifier.weight(1f),
                        )
                    }
                },
                summary = {
                    Column(Modifier.padding(top = 4.dp, end = 36.dp)) {
                        GText(
                            text = record.filePath, size = 12.sp, lineHeight = 16.sp,
                            color = CouiTheme.colorScheme.onSurfaceVariant, maxLines = Int.MAX_VALUE,
                        )
                        GText(
                            text = buildString {
                                if (record.formatLabel.isNotBlank()) append(record.formatLabel).append(" · ")
                                append(YouTubeEngine.formatSize(record.size))
                            },
                            size = 12.sp, color = CouiTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                            maxLines = Int.MAX_VALUE,
                        )
                    }
                },
                trailing = {
                    if (selectionMode || checked) Checkbox(checked = checked) else Spacer(Modifier.width(8.dp))
                },
            )
        }
        // 右下角 more 按钮，点击展开 COUI OverlayDropdownMenu；选择模式下隐藏
        if (!selectionMode) {
            IconAction(
                icon = CouiIcons.Outlined.More,
                contentDescription = "更多操作",
                onClick = { anchor.open { menuExpanded = true } },
                modifier = Modifier.align(Alignment.BottomEnd)
                    .padding(end = 6.dp, bottom = 6.dp)
                    .couiMenuAnchor(anchor),
                tint = CouiTheme.colorScheme.onSurfaceVariant,
            )
        }
        AppMenu(
            expanded = menuExpanded,
            onDismissRequest = { menuExpanded = false },
            items = listOf(
                CouiMenuItem(YtRecordAction.Redownload, "重新下载", icon = YtRefreshIcon),
                CouiMenuItem(YtRecordAction.Share, "分享", icon = CouiIcons.Outlined.Share),
                CouiMenuItem(YtRecordAction.Copy, "复制", icon = YtCopyIcon),
                CouiMenuItem(YtRecordAction.Move, "移动", icon = YtMoveIcon),
                CouiMenuItem(YtRecordAction.Rename, "重命名", icon = CouiIcons.Outlined.Pen),
                CouiMenuItem(YtRecordAction.Delete, "删除", icon = CouiIcons.Outlined.Delete),
            ),
            onItemClick = { item ->
                menuExpanded = false
                onAction(item.value)
            },
            anchor = anchor,
        )
    }
}
