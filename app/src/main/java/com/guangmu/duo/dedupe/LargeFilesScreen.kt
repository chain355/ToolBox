package com.guangmu.duo.dedupe

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.StrictMode
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.itemsIndexed
import com.itos.coui.text.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.guangmu.duo.LogBus
import com.guangmu.duo.Prefs
import com.guangmu.duo.frame.SwitchRow
import com.guangmu.duo.shell.ShizukuAccess
import com.guangmu.duo.ui.AndroidDataAccessRow
import com.guangmu.duo.ui.AppMenu
import com.guangmu.duo.ui.GText
import com.guangmu.duo.ui.LoadingOverlay
import com.guangmu.duo.ui.PageScaffold
import com.guangmu.duo.ui.PageScaffoldLazy
import com.guangmu.duo.ui.PillButton
import com.guangmu.duo.ui.RowSummary
import com.guangmu.duo.ui.RowTitle
import com.guangmu.duo.ui.VSpace
import com.guangmu.duo.ui.ensureAndroidDataReady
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
import com.itos.coui.text.CouiTextKind
import com.itos.coui.textfield.TextField
import com.itos.coui.theme.CouiTheme
import com.itos.coui.topappbar.TopAppBarButton
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class LargeAction { Share, Copy, Move, Rename, Whitelist, Delete }

private fun largeVector(path: String): ImageVector =
    ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
        .addPath(addPathNodes(path), fill = SolidColor(Color.Black)).build()

private val LargeCopyIcon: ImageVector by lazy {
    largeVector("M16,1H4C2.9,1 2,1.9 2,3v14h2V3h12V1zM19,5H8C6.9,5 6,5.9 6,7v14c0,1.1 0.9,2 2,2h11c1.1,0 2,-0.9 2,-2V7c0,-1.1 -0.9,-2 -2,-2zM19,21H8V7h11v14z")
}

private val LargeMoveIcon: ImageVector by lazy {
    largeVector("M20,6h-8l-2,-2H4C2.9,4 2,4.9 2,6v12c0,1.1 0.9,2 2,2h16c1.1,0 2,-0.9 2,-2V8c0,-1.1 -0.9,-2 -2,-2zM20,18H4V6h5.17l1.41,1.41L11.17,8H20V18zM12.16,12H8v2h4.16l-1.59,1.59L11.99,17L16,13.01L11.99,9l-1.41,1.41L12.16,12z")
}

private val LargeHideIcon: ImageVector by lazy {
    largeVector("M12 6c3.79 0 7.17 2.13 8.82 5.5-.59 1.22-1.42 2.27-2.41 3.12l1.41 1.41c1.39-1.23 2.49-2.77 3.18-4.53C21.27 7.11 17 4 12 4c-1.27 0-2.49.2-3.64.57l1.65 1.65C10.66 6.09 11.32 6 12 6zm-1.07 1.14L13 9.21c.57.25 1.03.71 1.28 1.28l2.07 2.07c.08-.34.14-.7.14-1.07C16.5 9.01 14.48 7 12 7c-.37 0-.72.05-1.07.14zM2.01 3.87l2.68 2.68C3.06 7.83 1.77 9.53 1 11.5 2.73 15.89 7 19 12 19c1.52 0 2.98-.29 4.32-.82l3.42 3.42 1.41-1.41L3.42 2.45 2.01 3.87zm7.5 7.5l2.61 2.61c-.04.01-.08.02-.12.02-1.38 0-2.5-1.12-2.5-2.5 0-.05.01-.08.01-.13zm-3.4-3.4l1.75 1.75c-.23.55-.36 1.15-.36 1.78 0 2.48 2.02 4.5 4.5 4.5.63 0 1.23-.13 1.77-.36l.98.98c-.88.24-1.8.38-2.75.38-3.79 0-7.17-2.13-8.82-5.5.7-1.43 1.72-2.61 2.93-3.53z")
}

@Composable
fun LargeFilesScreen(onBack: () -> Unit, onWhitelist: () -> Unit = {}) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences(Prefs.NAME, Context.MODE_PRIVATE) }
    val allFiles = remember { mutableStateListOf<DupFile>() }
    val files = remember { mutableStateListOf<DupFile>() }
    val selected = remember { mutableStateMapOf<String, Boolean>() }
    var scanning by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf("准备扫描…") }
    var folderOnly by remember { mutableStateOf(prefs.getBoolean(Prefs.KEY_LARGE_FOLDER_ONLY, true)) }
    var treeUri by remember {
        mutableStateOf(prefs.getString(Prefs.KEY_LARGE_SCAN_TREE, null)?.let { runCatching { Uri.parse(it) }.getOrNull() })
    }
    var includeAndroidData by remember { mutableStateOf(prefs.getBoolean(Prefs.KEY_LARGE_INCLUDE_ANDROID_DATA, false)) }
    var whitelistBusyMessage by remember { mutableStateOf<String?>(null) }
    val verifyBusy = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    var thresholdMb by remember { mutableStateOf(prefs.getInt(Prefs.KEY_LARGE_THRESHOLD_MB, 50).takeIf { it in LARGE_FILE_THRESHOLD_OPTIONS_MB } ?: 50) }
    var thresholdExpanded by remember { mutableStateOf(false) }
    val thresholdAnchor = rememberCouiMenuAnchor()
    var summary by remember { mutableStateOf("") }
    var scanned by remember { mutableStateOf(false) }
    var showResults by remember { mutableStateOf(false) }
    var pendingOp by remember { mutableStateOf<String?>(null) }
    var pendingFiles by remember { mutableStateOf<List<DupFile>>(emptyList()) }
    var renameTarget by remember { mutableStateOf<DupFile?>(null) }
    var renameDraft by remember { mutableStateOf("") }
    var lastRenameTarget by remember { mutableStateOf<DupFile?>(null) }
    val lifecycleOwner = LocalLifecycleOwner.current
    val dialogBackdrop = rememberCouiWindowBackdrop()
    val dialogMaterial = if (CouiDialogDefaults.isMaterialSupported() && dialogBackdrop != null)
        CouiDialogDefaults.material(CouiTheme.isDark) else null
    LaunchedEffect(renameTarget) { if (renameTarget != null) lastRenameTarget = renameTarget }
    LaunchedEffect(ShizukuAccess.serviceReady) {
        if (ShizukuAccess.serviceReady && !prefs.contains(Prefs.KEY_LARGE_INCLUDE_ANDROID_DATA)) {
            includeAndroidData = true
            prefs.edit().putBoolean(Prefs.KEY_LARGE_INCLUDE_ANDROID_DATA, true).apply()
        }
    }
    LaunchedEffect(Unit) {
        allFiles.clear(); files.clear(); selected.clear(); scanning = false; summary = ""; scanned = false; showResults = false
    }

    fun toast(msg: String, long: Boolean = false) {
        Toast.makeText(context, msg, if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()
    }

    fun selectedFiles(): List<DupFile> = files.filter { selected[it.key] == true }

    fun recomputeSummary() {
        summary = if (files.isEmpty()) "未发现超过 ${thresholdLabel(thresholdMb)} 的大文件"
        else "共 ${files.size} 个大文件，合计 ${DedupeScanner.formatSize(files.sumOf { it.size })} · 已按大小从高到低排序"
    }

    fun applyVisible(showEmptySummary: Boolean = false) {
        val whitelist = LargeFileWhitelist.load(context)
        val visible = allFiles.filter {
            it.size > thresholdBytes(thresholdMb) && !LargeFileWhitelist.contains(whitelist, it.path)
        }.sortedByDescending { it.size }
        files.clear(); files.addAll(visible)
        val validKeys = visible.map { it.key }.toSet()
        selected.entries.removeAll { it.key !in validKeys }
        if (showEmptySummary) {
            summary = if (visible.isEmpty()) "未发现超过 ${thresholdLabel(thresholdMb)} 的大文件"
            else "共 ${visible.size} 个大文件，合计 ${DedupeScanner.formatSize(visible.sumOf { it.size })} · 已按大小从高到低排序"
        }
    }

    fun removeFiles(keys: Set<String>) {
        allFiles.removeAll { it.key in keys }
        files.removeAll { it.key in keys }
        keys.forEach { selected.remove(it) }
        recomputeSummary()
        if (files.isEmpty() && showResults) {
            LogBus.d("LargeFiles", "大文件结果已为空，退回扫描页")
            showResults = false
        }
    }

    suspend fun verifyExternalChanges() {
        if (scanning || !verifyBusy.compareAndSet(false, true)) return
        try {
            val snapshot = files.toList()
            if (snapshot.isEmpty()) return
            val missing = withContext(Dispatchers.IO) {
                snapshot.filter { f -> !runCatching { DedupeScanner.exists(context, f) }.getOrDefault(true) }
            }
            if (missing.isNotEmpty()) {
                val keys = missing.map { it.key }.toSet()
                removeFiles(keys)
                toast("检测到 ${missing.size} 个文件已被其他应用删除或移动，已更新结果")
            }
        } finally {
            verifyBusy.set(false)
        }
    }

    val treeLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
            treeUri = uri
            prefs.edit().putString(Prefs.KEY_LARGE_SCAN_TREE, uri.toString()).apply()
        }
    }

    val destLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri == null) {
            pendingOp = null; pendingFiles = emptyList()
        } else {
            runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
            val op = pendingOp ?: return@rememberLauncherForActivityResult
            val targets = pendingFiles
            if (targets.isEmpty()) return@rememberLauncherForActivityResult
            pendingOp = null; pendingFiles = emptyList()
            scanning = true
            progress = if (op == "move") "正在移动 ${targets.size} 个文件…" else "正在复制 ${targets.size} 个文件…"
            scope.launch {
                val res = runCatching { DedupeScanner.copyToTree(context, targets, uri, move = op == "move") }
                scanning = false
                res.onSuccess { (ok, total) ->
                    if (op == "move" && ok > 0) removeFiles(targets.map { it.key }.toSet())
                    toast(if (op == "move") "已移动 $ok/$total 个文件" else "已复制 $ok/$total 个文件", true)
                }.onFailure { toast("操作失败：${it.message}", true) }
            }
        }
    }

    fun startScan() {
        if (scanning) return
        // 开启“扫描指定文件夹”但尚未选择路径时，按关闭该开关的方案执行全盘扫描。
        val useFolder = folderOnly && treeUri != null
        if (!useFolder && Build.VERSION.SDK_INT >= 30 && !android.os.Environment.isExternalStorageManager()) {
            toast("请允许“所有文件访问”后再开始全盘扫描", true)
            runCatching {
                context.startActivity(Intent(
                    android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:${context.packageName}"),
                ))
            }
            return
        }
        scope.launch {
            if (includeAndroidData && !ShizukuAccess.serviceReady && ShizukuAccess.permissionGranted) {
                if (!ensureAndroidDataReady(context)) return@launch
            }
            scanning = true
            progress = "准备扫描…"
            summary = ""
            showResults = false
            allFiles.clear(); files.clear(); selected.clear()
            val res = runCatching {
                DedupeScanner.collectFiles(
                    context,
                    if (useFolder) treeUri else null,
                    includeAndroidData && ShizukuAccess.serviceReady,
                    { progress = it },
                )
            }
            scanning = false
            scanned = true
            res.onSuccess { list ->
                val whitelist = LargeFileWhitelist.load(context)
                allFiles.clear()
                allFiles.addAll(list.filter { !LargeFileWhitelist.contains(whitelist, it.path) }
                    .sortedByDescending { it.size })
                applyVisible(showEmptySummary = true)
                if (files.isEmpty()) {
                    showResults = false
                } else {
                    recomputeSummary()
                    showResults = true
                }
            }.onFailure { e ->
                summary = "扫描失败：${e.message}"
                toast(summary, true)
            }
        }
    }

    fun toggleSelectAll() {
        if (files.isEmpty()) return
        val allSelected = files.all { selected[it.key] == true }
        if (allSelected) {
            selected.clear()
        } else {
            files.forEach { selected[it.key] = true }
        }
    }

    fun deleteSelected() {
        val targets = selectedFiles()
        if (targets.isEmpty()) { toast("请先勾选要删除的文件"); return }
        scanning = true
        progress = "正在删除 ${targets.size} 个文件…"
        scope.launch {
            var ok = 0
            val deleted = HashSet<String>()
            targets.forEach { f ->
                if (runCatching { DedupeScanner.delete(context, f) }.getOrDefault(false)) {
                    deleted.add(f.key); ok++
                }
            }
            removeFiles(deleted)
            scanning = false
            toast("已删除 $ok 个文件")
        }
    }

    fun openFile(f: DupFile) {
        fun launchUri(uri: Uri) {
            val mime = context.contentResolver.getType(uri) ?: DedupeScanner.guessMime(f.name)
            val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            context.startActivity(intent)
        }
        if (f.viaShell) {
            scope.launch {
                val staged = withContext(Dispatchers.IO) {
                    ShizukuAccess.stageToLocalBlocking(context, f.path, f.size)
                }
                if (staged == null) { toast("无法打开：读取 Android/data 文件失败"); return@launch }
                runCatching {
                    launchUri(FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", staged))
                }.onFailure { toast("无法打开：${it.message}") }
            }
            return
        }
        runCatching {
            val uri = f.uri ?: f.file?.let { FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", it) }
                ?: error("没有可打开的文件")
            launchUri(uri)
        }.onFailure { toast("无法打开：${it.message}") }
    }

    fun shareSelected() {
        val targets = selectedFiles()
        if (targets.isEmpty()) return
        scope.launch {
            val shareFiles = withContext(Dispatchers.IO) {
                targets.map { f ->
                    if (f.viaShell) ShizukuAccess.stageToLocalBlocking(context, f.path, f.size)
                    else if (f.file != null) f.file
                    else File(DedupeScanner.normalizePath(f.path))
                }
            }
            if (shareFiles.any { it == null }) { toast("部分文件读取失败，无法分享"); return@launch }
            runCatching {
                val originalFiles = shareFiles.filterNotNull()
                val uris = originalFiles.map { Uri.fromFile(it) }
                val mimes = targets.map { DedupeScanner.guessMime(it.name) }.distinct()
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
                    context.startActivity(Intent.createChooser(intent, "分享 ${originalFiles.size} 个文件"))
                } finally {
                    runCatching { StrictMode.setVmPolicy(oldPolicy) }
                }
            }.onFailure { toast("分享失败：${it.message}") }
        }
    }

    fun addWhitelistFiles() {
        if (whitelistBusyMessage != null) return
        val targets = selectedFiles()
        if (targets.isEmpty()) { toast("请先勾选要加入白名单的文件"); return }
        val paths = targets.map { it.path }
        val keys = targets.map { it.key }.toSet()
        scope.launch {
            whitelistBusyMessage = "正在将 ${targets.size} 个文件加入白名单…"
            try {
                val added = withContext(Dispatchers.IO) {
                    runCatching { LargeFileWhitelist.addPaths(context, paths) }.getOrDefault(0)
                }
                removeFiles(keys)
                toast("已将 ${targets.size} 个文件加入大文件白名单")
                LogBus.d("LargeFiles", "添加文件白名单 $added 条，剩余 ${files.size} 个")
            } finally {
                whitelistBusyMessage = null
            }
        }
    }

    fun addWhitelistFolder() {
        if (whitelistBusyMessage != null) return
        val targets = selectedFiles()
        if (targets.isEmpty()) { toast("请先勾选文件"); return }
        val targetKeys = targets.map { it.key }.toSet()
        val folders = targets.map { it.path.substringBeforeLast('/', "") }.filter { it.isNotBlank() }.toSet()
        val candidates = allFiles.filter { f ->
            f.key in targetKeys || folders.any { folder -> f.path.startsWith("$folder/") }
        }
        if (candidates.isEmpty()) { toast("未找到所属文件夹内的文件"); return }
        val paths = candidates.map { it.path }
        val keys = candidates.map { it.key }.toSet()
        val count = candidates.size
        scope.launch {
            // 文件夹可能包含数千个文件，写入白名单放到 IO 线程并展示加载弹窗，避免主线程卡顿。
            whitelistBusyMessage = "正在将所属文件夹内的 $count 个文件加入白名单…"
            try {
                val added = withContext(Dispatchers.IO) {
                    runCatching { LargeFileWhitelist.addPaths(context, paths) }.getOrDefault(0)
                }
                removeFiles(keys)
                toast("已将所属文件夹内的 $count 个文件加入大文件白名单")
                LogBus.d("LargeFiles", "添加文件夹白名单 $added 条，剩余 ${files.size} 个")
            } finally {
                whitelistBusyMessage = null
            }
        }
    }

    fun performRename() {
        val target = renameTarget ?: return
        val newName = renameDraft.trim()
        if (newName.isEmpty() || newName == target.name) { renameTarget = null; return }
        if (newName.contains('/')) { toast("文件名不能包含 /"); return }
        renameTarget = null
        scanning = true
        progress = "正在重命名…"
        scope.launch {
            val renamed = DedupeScanner.rename(context, target, newName)
            scanning = false
            if (renamed != null) {
                val updated = allFiles.map { if (it.key == target.key) renamed else it }.sortedByDescending { it.size }
                allFiles.clear(); allFiles.addAll(updated)
                selected.remove(target.key)
                applyVisible()
                recomputeSummary()
                toast("已重命名为 $newName")
            } else toast("重命名失败", true)
        }
    }

    val selectedCount = selected.count { it.value }
    val allSelected = files.isNotEmpty() && files.all { selected[it.key] == true }

    val onToolbarAction: (LargeAction) -> Unit = { action ->
        when (action) {
            LargeAction.Share -> shareSelected()
            LargeAction.Copy, LargeAction.Move -> {
                val targets = selectedFiles()
                if (targets.isEmpty()) toast("请先勾选文件") else {
                    pendingFiles = targets
                    pendingOp = if (action == LargeAction.Move) "move" else "copy"
                    destLauncher.launch(null)
                }
            }
            LargeAction.Rename -> {
                val targets = selectedFiles()
                if (targets.size != 1) toast("重命名仅支持单个文件，请只勾选一个文件") else {
                    renameTarget = targets.first()
                    renameDraft = targets.first().name
                }
            }
            LargeAction.Whitelist -> { /* 由结果页弹出原生菜单后选择文件/文件夹 */ }
            LargeAction.Delete -> deleteSelected()
        }
    }

    LaunchedEffect(showResults) {
        if (!showResults) return@LaunchedEffect
        while (showResults) {
            delay(1500)
            if (files.isNotEmpty()) verifyExternalChanges()
        }
    }
    DisposableEffect(lifecycleOwner, showResults) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && showResults) scope.launch { verifyExternalChanges() }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LoadingOverlay(
        visible = scanning || whitelistBusyMessage != null,
        message = whitelistBusyMessage ?: progress,
    )

    if (showResults) {
        LargeFilesResultsPage(
            files = files,
            selected = selected,
            selectedCount = selectedCount,
            allSelected = allSelected,
            summary = summary,
            thresholdMb = thresholdMb,
            onBack = { showResults = false },
            onToggleAll = { toggleSelectAll() },
            onToggle = { f ->
                val next = !(selected[f.key] ?: false)
                selected[f.key] = next
                LogBus.d("LargeFiles", "切换选中 ${f.name}: $next，已选 ${selected.count { it.value }}")
            },
            onOpen = { f -> openFile(f) },
            onAction = onToolbarAction,
            onWhitelistFile = { addWhitelistFiles() },
            onWhitelistFolder = { addWhitelistFolder() },
        )
    } else {
        val colors = CouiPageDefaults.themeColors()
        PageScaffold(
            title = "大文件",
            onBack = onBack,
            actions = {
                TopAppBarButton(onClick = onWhitelist) {
                    Icon(
                        painter = painterResource(id = com.guangmu.duo.R.drawable.ic_notes),
                        contentDescription = "大文件白名单管理",
                        modifier = Modifier.size(22.dp),
                    )
                }
            },
            floatingBottomBar = { buttonBackdrop ->
                Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                    Button(
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { startScan() },
                        enabled = !scanning,
                        backdrop = buttonBackdrop,
                        style = CouiButtonStyle.Primary,
                    ) {
                        Text(text = if (scanned) "重新扫描" else "开始扫描", kind = CouiTextKind.Button)
                    }
                }
            },
        ) {
            VSpace(6)
            Group(title = "扫描范围", colors = colors) {
                SwitchRow("扫描指定文件夹", folderOnly) {
                    folderOnly = it
                    prefs.edit().putBoolean(Prefs.KEY_LARGE_FOLDER_ONLY, it).apply()
                }
                if (folderOnly) {
                    Divider()
                    Item(
                        title = { RowTitle("扫描路径") },
                        summary = { RowSummary(DedupeScanner.treeDisplayPath(treeUri) ?: "未选择路径", maxLines = Int.MAX_VALUE) },
                        trailing = { PillButton(text = "选择", onClick = { treeLauncher.launch(null) }) },
                    )
                }
                Divider()
                Box {
                    Item(
                        modifier = Modifier.couiMenuAnchor(thresholdAnchor),
                        title = { RowTitle("大文件阈值") },
                        summary = { RowSummary("仅显示大于 ${thresholdLabel(thresholdMb)} 的文件", maxLines = Int.MAX_VALUE) },
                        trailing = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                GText(text = thresholdLabel(thresholdMb), size = 14.sp, color = CouiTheme.colorScheme.onSurfaceVariant)
                                Spacer(Modifier.width(2.dp))
                                Icon(
                                    imageVector = CouiIcons.Outlined.Popup,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                    tint = CouiTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        },
                        onClick = { thresholdAnchor.open { thresholdExpanded = true } },
                    )
                    AppMenu(
                        expanded = thresholdExpanded,
                        onDismissRequest = { thresholdExpanded = false },
                        items = LARGE_FILE_THRESHOLD_OPTIONS_MB.map { mb ->
                            CouiMenuItem(mb, thresholdLabel(mb), selected = mb == thresholdMb)
                        },
                        onItemClick = { item ->
                            thresholdExpanded = false
                            thresholdMb = item.value
                            prefs.edit().putInt(Prefs.KEY_LARGE_THRESHOLD_MB, item.value).apply()
                            if (allFiles.isNotEmpty()) {
                                applyVisible(showEmptySummary = true)
                                if (showResults) recomputeSummary()
                            }
                        },
                        anchor = thresholdAnchor,
                    )
                }
                Divider()
                AndroidDataAccessRow()
                if (ShizukuAccess.serviceReady) {
                    Divider()
                    SwitchRow("包含 Android/data", includeAndroidData) {
                        includeAndroidData = it
                        prefs.edit().putBoolean(Prefs.KEY_LARGE_INCLUDE_ANDROID_DATA, it).apply()
                    }
                }
            }
            if (summary.isNotEmpty()) {
                GText(
                    text = summary, size = 13.sp, color = CouiTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                    maxLines = Int.MAX_VALUE,
                )
            }
            VSpace(12)
        }
    }

    Dialog(
        visible = renameTarget != null,
        onDismissRequest = { renameTarget = null },
        title = "重命名",
        message = "为“${lastRenameTarget?.name.orEmpty()}”输入新的文件名",
        confirmAction = CouiDialogAction("确定", { performRename() }, style = CouiDialogActionStyle.Primary),
        dismissAction = CouiDialogAction("取消", { renameTarget = null }),
        material = dialogMaterial,
        backdrop = dialogBackdrop,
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
}

@Composable
private fun LargeFilesResultsPage(
    files: List<DupFile>,
    selected: Map<String, Boolean>,
    selectedCount: Int,
    allSelected: Boolean,
    summary: String,
    thresholdMb: Int,
    onBack: () -> Unit,
    onToggleAll: () -> Unit,
    onToggle: (DupFile) -> Unit,
    onOpen: (DupFile) -> Unit,
    onAction: (LargeAction) -> Unit,
    onWhitelistFile: () -> Unit,
    onWhitelistFolder: () -> Unit,
) {
    val colors = CouiPageDefaults.themeColors()
    var whitelistMenuExpanded by remember { mutableStateOf(false) }
    val whitelistAnchor = rememberCouiMenuAnchor()
    val renderer = remember { runCatching { CouiFloatingRenderer.standalone() }.getOrNull() }
    val toolbarItems = listOf(
        CouiFloatingToolbarItem(LargeAction.Share, "分享", CouiIcons.Outlined.Share),
        CouiFloatingToolbarItem(LargeAction.Copy, "复制", LargeCopyIcon),
        CouiFloatingToolbarItem(LargeAction.Move, "移动", LargeMoveIcon),
        CouiFloatingToolbarItem(LargeAction.Rename, "重命名", CouiIcons.Outlined.Pen, enabled = selectedCount == 1),
        CouiFloatingToolbarItem(LargeAction.Whitelist, "加入白名单", LargeHideIcon, enabled = selectedCount > 0),
        CouiFloatingToolbarItem(LargeAction.Delete, "删除", CouiIcons.Outlined.Delete, enabled = selectedCount > 0, iconTint = Color(0xFFE5484D)),
    )
    PageScaffoldLazy(
        title = "大文件",
        onBack = onBack,
        actions = {
            TopAppBarButton(onClick = onToggleAll, text = true) {
                Text(text = if (allSelected) "取消全选" else "全选", kind = CouiTextKind.ItemTitle)
            }
        },
        // 悬浮在列表上方而不是占用 Scaffold.bottomBar，操作栏背后不再出现底色条；
        // 只采样列表录制的背景源，操作栏位于源节点之外，避免自采样。
        bottomOverlay = { buttonBackdrop ->
            Box(Modifier.fillMaxWidth().couiMenuAnchor(whitelistAnchor)) {
                if (selectedCount > 0) {
                    if (Build.VERSION.SDK_INT >= 34 && renderer != null && buttonBackdrop != null) {
                        FloatingToolbar(
                            modifier = Modifier.fillMaxWidth(),
                            items = toolbarItems,
                            onItemClick = { action ->
                                if (action == LargeAction.Whitelist) {
                                    whitelistAnchor.open { whitelistMenuExpanded = true }
                                } else {
                                    onAction(action)
                                }
                            },
                            visible = true,
                            backdrop = buttonBackdrop,
                            renderer = renderer,
                        )
                    } else {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            PillButton("分享", { onAction(LargeAction.Share) }, Modifier.weight(1f), backdrop = buttonBackdrop)
                            PillButton("复制", { onAction(LargeAction.Copy) }, Modifier.weight(1f), backdrop = buttonBackdrop)
                            PillButton("移动", { onAction(LargeAction.Move) }, Modifier.weight(1f), backdrop = buttonBackdrop)
                            PillButton("重命名", { onAction(LargeAction.Rename) }, Modifier.weight(1f), enabled = selectedCount == 1, backdrop = buttonBackdrop)
                            PillButton("白名单", { whitelistAnchor.open { whitelistMenuExpanded = true } }, Modifier.weight(1f), backdrop = buttonBackdrop)
                            PillButton("删除", { onAction(LargeAction.Delete) }, Modifier.weight(1f), primary = true, backdrop = buttonBackdrop)
                        }
                    }
                }
                AppMenu(
                    expanded = whitelistMenuExpanded,
                    onDismissRequest = { whitelistMenuExpanded = false },
                    items = listOf(
                        CouiMenuItem("file", "添加此文件"),
                        CouiMenuItem("folder", "添加此文件所属文件夹"),
                    ),
                    onItemClick = { item ->
                        whitelistMenuExpanded = false
                        if (item.value == "file") onWhitelistFile() else onWhitelistFolder()
                    },
                    anchor = whitelistAnchor,
                )
            }
        },
    ) {
        item(key = "summary") {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GText(
                    text = summary, size = 13.sp, color = CouiTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f), maxLines = Int.MAX_VALUE,
                )
            }
        }
        if (files.isEmpty()) {
            item(key = "empty") {
                GText(
                    text = "没有超过 ${thresholdLabel(thresholdMb)} 的大文件",
                    size = 14.sp, color = CouiTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 24.dp),
                )
            }
        }
        files.chunked(8).forEachIndexed { ci, chunk ->
            item(key = "chunk_${ci}_${chunk.size}_${chunk.first().key.hashCode()}") {
                Group(
                    title = if (ci == 0) "大文件 · ${files.size} 个" else null,
                    colors = colors,
                ) {
                    chunk.forEachIndexed { fi, f ->
                        if (fi > 0) Divider()
                        Item(
                            iconSize = 92.dp,
                            onClick = { onToggle(f) },
                            icon = { FilePreviewBox(f = f, onClick = { onOpen(f) }) },
                            title = {
                                GText(
                                    text = f.name, size = 15.sp, weight = FontWeight.Medium,
                                    color = CouiTheme.colorScheme.onSurface, maxLines = Int.MAX_VALUE,
                                )
                            },
                            summary = {
                                Column(Modifier.padding(top = 2.dp)) {
                                    GText(
                                        text = f.path, size = 12.sp, lineHeight = 16.sp,
                                        color = CouiTheme.colorScheme.onSurfaceVariant, maxLines = Int.MAX_VALUE,
                                    )
                                    GText(
                                        text = DedupeScanner.formatSize(f.size), size = 12.sp,
                                        color = CouiTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                                        maxLines = Int.MAX_VALUE,
                                    )
                                }
                            },
                            trailing = {
                                val checked = selected[f.key] == true
                                val checkboxInteraction = remember(f.key) { MutableInteractionSource() }
                                Box(
                                    Modifier.size(44.dp)
                                        .toggleable(
                                            value = checked,
                                            interactionSource = checkboxInteraction,
                                            indication = null,
                                            role = Role.Checkbox,
                                            onValueChange = { onToggle(f) },
                                        ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Checkbox(checked = checked)
                                }
                            },
                        )
                    }
                }
            }
        }
        item(key = "bottom_space") { VSpace(12) }
    }
}
