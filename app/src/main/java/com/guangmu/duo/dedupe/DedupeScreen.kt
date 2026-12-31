package com.guangmu.duo.dedupe

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.StrictMode
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.guangmu.duo.LogBus
import com.guangmu.duo.Prefs
import com.guangmu.duo.shell.ShizukuAccess
import com.guangmu.duo.frame.SwitchRow
import com.guangmu.duo.ui.AndroidDataAccessRow
import com.guangmu.duo.ui.GText
import com.guangmu.duo.ui.ensureAndroidDataReady
import com.guangmu.duo.ui.AppMenu
import com.guangmu.duo.ui.LoadingOverlay
import com.guangmu.duo.ui.PageScaffold
import com.guangmu.duo.ui.PageScaffoldLazy
import com.guangmu.duo.ui.PillButton
import com.guangmu.duo.ui.RowSummary
import com.guangmu.duo.ui.RowTitle
import com.guangmu.duo.ui.VSpace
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
import com.itos.coui.text.Text
import com.itos.coui.textfield.TextField
import com.itos.coui.topappbar.TopAppBarButton
import com.itos.coui.theme.CouiTheme
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val FILTER_OPTIONS = listOf(
    "longest_path" to "保留最长路径",
    "shortest_path" to "保留最短路径",
    "longest_name" to "保留最长文件名",
    "shortest_name" to "保留最短文件名",
)

private enum class DedupeAction { Share, Copy, Move, Rename, Whitelist, Delete }

private fun vector(path: String): ImageVector =
    ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
        .addPath(addPathNodes(path), fill = SolidColor(Color.Black)).build()

// 与 COUI 线性图标一致的 24dp 轮廓样式：复制、移动文件、隐藏（白名单）
private val CopyIcon: ImageVector by lazy {
    vector("M16,1H4C2.9,1 2,1.9 2,3v14h2V3h12V1zM19,5H8C6.9,5 6,5.9 6,7v14c0,1.1 0.9,2 2,2h11c1.1,0 2,-0.9 2,-2V7c0,-1.1 -0.9,-2 -2,-2zM19,21H8V7h11v14z")
}

private val MoveFileIcon: ImageVector by lazy {
    vector("M20,6h-8l-2,-2H4C2.9,4 2,4.9 2,6v12c0,1.1 0.9,2 2,2h16c1.1,0 2,-0.9 2,-2V8c0,-1.1 -0.9,-2 -2,-2zM20,18H4V6h5.17l1.41,1.41L11.17,8H20V18zM12.16,12H8v2h4.16l-1.59,1.59L11.99,17L16,13.01L11.99,9l-1.41,1.41L12.16,12z")
}

private val HideIcon: ImageVector by lazy {
    vector("M12 6c3.79 0 7.17 2.13 8.82 5.5-.59 1.22-1.42 2.27-2.41 3.12l1.41 1.41c1.39-1.23 2.49-2.77 3.18-4.53C21.27 7.11 17 4 12 4c-1.27 0-2.49.2-3.64.57l1.65 1.65C10.66 6.09 11.32 6 12 6zm-1.07 1.14L13 9.21c.57.25 1.03.71 1.28 1.28l2.07 2.07c.08-.34.14-.7.14-1.07C16.5 9.01 14.48 7 12 7c-.37 0-.72.05-1.07.14zM2.01 3.87l2.68 2.68C3.06 7.83 1.77 9.53 1 11.5 2.73 15.89 7 19 12 19c1.52 0 2.98-.29 4.32-.82l3.42 3.42 1.41-1.41L3.42 2.45 2.01 3.87zm7.5 7.5l2.61 2.61c-.04.01-.08.02-.12.02-1.38 0-2.5-1.12-2.5-2.5 0-.05.01-.08.01-.13zm-3.4-3.4l1.75 1.75c-.23.55-.36 1.15-.36 1.78 0 2.48 2.02 4.5 4.5 4.5.63 0 1.23-.13 1.77-.36l.98.98c-.88.24-1.8.38-2.75.38-3.79 0-7.17-2.13-8.82-5.5.7-1.43 1.72-2.61 2.93-3.53z")
}

@Composable
fun DedupeScreen(onBack: () -> Unit, onWhitelist: () -> Unit = {}) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences(Prefs.NAME, Context.MODE_PRIVATE) }
    val groups = remember { mutableStateListOf<DupGroup>() }
    val selected = remember { mutableStateMapOf<String, Boolean>() }
    var scanning by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf("准备扫描…") }
    var folderOnly by remember { mutableStateOf(prefs.getBoolean(Prefs.KEY_SCAN_FOLDER_ONLY, true)) }
    var treeUri by remember { mutableStateOf(prefs.getString(Prefs.KEY_SCAN_TREE, null)?.let { runCatching { Uri.parse(it) }.getOrNull() }) }
    var summary by remember { mutableStateOf("") }
    var includeAndroidData by remember { mutableStateOf(prefs.getBoolean(Prefs.KEY_SCAN_INCLUDE_ANDROID_DATA, false)) }
    var scanned by remember { mutableStateOf(false) }
    val verifyBusy = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    LaunchedEffect(ShizukuAccess.serviceReady) {
        if (ShizukuAccess.serviceReady && !prefs.contains(Prefs.KEY_SCAN_INCLUDE_ANDROID_DATA)) {
            includeAndroidData = true
            prefs.edit().putBoolean(Prefs.KEY_SCAN_INCLUDE_ANDROID_DATA, true).apply()
        }
    }
    var showResults by remember { mutableStateOf(false) }
    var pendingOp by remember { mutableStateOf<String?>(null) }
    var pendingFiles by remember { mutableStateOf<List<DupFile>>(emptyList()) }
    var renameTarget by remember { mutableStateOf<DupFile?>(null) }
    var renameDraft by remember { mutableStateOf("") }
    var lastRenameTarget by remember { mutableStateOf<DupFile?>(null) }
    LaunchedEffect(renameTarget) { if (renameTarget != null) lastRenameTarget = renameTarget }

    LaunchedEffect(Unit) {
        groups.clear(); selected.clear(); scanning = false; summary = ""; scanned = false; showResults = false
    }

    fun toast(msg: String, long: Boolean = false) {
        android.widget.Toast.makeText(context, msg, if (long) android.widget.Toast.LENGTH_LONG else android.widget.Toast.LENGTH_SHORT).show()
    }

    val treeLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
            treeUri = uri
            prefs.edit().putString(Prefs.KEY_SCAN_TREE, uri.toString()).apply()
        }
    }

    fun selectedFiles(): List<DupFile> = groups.flatMap { it.files }.filter { selected[it.key] == true }

    fun removeFiles(keys: Set<String>) {
        val leftGroups = groups.mapNotNull { g ->
            val left = g.files.filter { it.key !in keys }
            if (left.size >= 2) DupGroup(g.id, left) else null
        }
        groups.clear(); groups.addAll(leftGroups)
        keys.forEach { selected.remove(it) }
        // 不论因删除、加入白名单、移动还是第三方删除导致结果清空，都退回扫描页
        if (groups.isEmpty() && showResults) {
            LogBus.d("Dedupe", "查重结果已为空，退回扫描页")
            showResults = false
        }
    }

    fun recomputeSummary() {
        val total = groups.sumOf { it.files.size }
        summary = if (groups.isEmpty()) "重复文件已全部处理，无剩余重复项"
        else "发现 ${groups.size} 组重复文件，共 $total 个文件"
    }

    suspend fun verifyExternalChanges() {
        if (scanning || !verifyBusy.compareAndSet(false, true)) return
        try {
            val snapshot = groups.flatMap { it.files }
            if (snapshot.isEmpty()) return
            val missing = withContext(Dispatchers.IO) {
                snapshot.filter { f -> !runCatching { DedupeScanner.exists(context, f) }.getOrDefault(true) }
            }
            if (missing.isNotEmpty()) {
                val keys = missing.map { it.key }.toSet()
                removeFiles(keys)
                recomputeSummary()
                toast("检测到 ${missing.size} 个文件已被其他应用删除或移动，已更新结果")
            }
        } finally {
            verifyBusy.set(false)
        }
    }

    fun addWhitelist() {
        val files = selectedFiles()
        if (files.isEmpty()) { toast("请先勾选要加入白名单的文件"); return }
        LogBus.d("Dedupe", "加入白名单：${files.size} 个文件")
        runCatching { ScanWhitelist.add(context, files) }
            .onFailure { LogBus.e("Dedupe", "写入白名单失败", it) }
        runCatching { removeFiles(files.map { it.key }.toSet()) }
            .onFailure { LogBus.e("Dedupe", "更新白名单后的结果失败", it) }
        recomputeSummary()
        toast("已将 ${files.size} 个文件加入扫描白名单，后续扫描不再参与查重")
        LogBus.d("Dedupe", "加入白名单完成，剩余 ${groups.size} 组，showResults=$showResults")
    }

    fun doCopyMove(destTree: Uri) {
        val op = pendingOp ?: return
        val files = pendingFiles
        if (files.isEmpty()) return
        scanning = true
        progress = if (op == "move") "正在移动 ${files.size} 个文件…" else "正在复制 ${files.size} 个文件…"
        scope.launch {
            val res = runCatching { DedupeScanner.copyToTree(context, files, destTree, move = op == "move") }
            scanning = false
            res.onSuccess { (ok, total) ->
                if (op == "move" && ok > 0) { removeFiles(files.map { it.key }.toSet()); recomputeSummary() }
                toast(if (op == "move") "已移动 $ok/$total 个文件" else "已复制 $ok/$total 个文件", true)
            }.onFailure { toast("操作失败：${it.message}", true) }
            pendingOp = null; pendingFiles = emptyList()
        }
    }

    val destLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri == null) {
            pendingOp = null; pendingFiles = emptyList()
        } else {
            runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
            doCopyMove(uri)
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
            val useAndroidData = includeAndroidData && ShizukuAccess.serviceReady
            if (includeAndroidData && !ShizukuAccess.serviceReady && ShizukuAccess.permissionGranted) {
                if (!ensureAndroidDataReady(context)) return@launch
            }
            scanning = true
            progress = "准备扫描…"
            summary = ""
            showResults = false
            groups.clear(); selected.clear()
            val res = runCatching {
                DedupeScanner.scanWithContext(context, if (useFolder) treeUri else null, { progress = it }, useAndroidData || (includeAndroidData && ShizukuAccess.serviceReady))
            }
            scanning = false
            scanned = true
            res.onSuccess { list ->
                if (list.isEmpty()) {
                    summary = "未发现完全一致的重复文件"
                } else {
                    groups.addAll(list)
                    val totalFiles = list.sumOf { it.files.size }
                    summary = "发现 ${list.size} 组重复文件，共 $totalFiles 个文件"
                    showResults = true
                }
            }.onFailure { e ->
                summary = "扫描失败：${e.message}"
                toast(summary, true)
            }
        }
    }

    fun applyFilter(mode: String) {
        selected.clear()
        var count = 0
        for (g in groups) {
            val keep = g.keepBy(mode)
            for (f in g.files) if (f.key != keep.key) { selected[f.key] = true; count++ }
        }
        val label = FILTER_OPTIONS.firstOrNull { it.first == mode }?.second ?: ""
        toast("$label：已选中 $count 个待删除文件")
    }

    fun toggleSelectAll() {
        val all = groups.flatMap { it.files }
        if (all.isEmpty()) return
        val allSelected = all.all { selected[it.key] == true }
        if (allSelected) {
            selected.clear()
        } else {
            all.forEach { selected[it.key] = true }
        }
    }

    fun deleteSelected() {
        val cfiles = selectedFiles()
        if (cfiles.isEmpty()) { toast("请先勾选要删除的文件"); return }
        scanning = true
        progress = "正在删除 ${cfiles.size} 个文件…"
        scope.launch {
            var ok = 0
            val deleted = HashSet<String>()
            cfiles.forEach { f ->
                if (runCatching { DedupeScanner.delete(context, f) }.getOrDefault(false)) {
                    deleted.add(f.key); ok++
                }
            }
            removeFiles(deleted)
            scanning = false
            recomputeSummary()
            toast("已删除 $ok 个文件")
        }
    }

    fun openFile(f: DupFile) {
        fun launchUri(uri: Uri) {
            val mime = context.contentResolver.getType(uri) ?: DedupeScanner.guessMime(f.name)
            val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            // 直接交给系统默认应用打开，不弹应用选择面板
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
        val files = selectedFiles()
        if (files.isEmpty()) return
        scope.launch {
        val shareFiles = withContext(Dispatchers.IO) {
            files.map { f ->
                if (f.viaShell) ShizukuAccess.stageToLocalBlocking(context, f.path, f.size)
                else if (f.file != null) f.file
                else File(DedupeScanner.normalizePath(f.path))
            }
        }
        if (shareFiles.any { it == null }) { toast("部分文件读取失败，无法分享"); return@launch }
        runCatching {
            // 分享原始文件本身，但使用指向 /sdcard/... 原文件的 file:// URI，
            // 接收方拿到的 Uri.path 就是 /sdcard/... 原路径，而不是 content:// 树路径。
            val originalFiles = shareFiles.filterNotNull()
            val uris = originalFiles.map { Uri.fromFile(it) }
            val mimes = files.map { DedupeScanner.guessMime(it.name) }.distinct()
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
            // Android 7+ 默认禁止跨应用暴露 file:// URI；本次分享临时关闭该致命检查，
            // 启动系统分享面板后恢复原有 VmPolicy。
            val oldPolicy = StrictMode.getVmPolicy()
            try {
                StrictMode.setVmPolicy(StrictMode.VmPolicy.Builder().build())
                context.startActivity(Intent.createChooser(intent, "分享 ${files.size} 个文件"))
            } finally {
                runCatching { StrictMode.setVmPolicy(oldPolicy) }
            }
        }.onFailure { toast("分享失败：${it.message}") }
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
                val updated = groups.map { g -> DupGroup(g.id, g.files.map { if (it.key == target.key) renamed else it }) }
                groups.clear(); groups.addAll(updated)
                toast("已重命名为 $newName")
            } else toast("重命名失败", true)
        }
    }

    val selectedCount = selected.count { it.value }
    val allSelected = groups.isNotEmpty() && groups.all { g -> g.files.all { selected[it.key] == true } }
    val backdrop = rememberCouiWindowBackdrop()
    val darkTheme = CouiTheme.isDark
    val material = if (CouiDialogDefaults.isMaterialSupported() && backdrop != null) CouiDialogDefaults.material(darkTheme) else null

    val onToolbarAction: (DedupeAction) -> Unit = { action ->
        when (action) {
            DedupeAction.Share -> shareSelected()
            DedupeAction.Copy, DedupeAction.Move -> {
                val files = selectedFiles()
                if (files.isEmpty()) toast("请先勾选文件") else {
                    pendingFiles = files
                    pendingOp = if (action == DedupeAction.Move) "move" else "copy"
                    destLauncher.launch(null)
                }
            }
            DedupeAction.Rename -> {
                val files = selectedFiles()
                if (files.size != 1) toast("重命名仅支持单个文件，请只勾选一个文件") else {
                    renameTarget = files.first()
                    renameDraft = files.first().name
                }
            }
            DedupeAction.Whitelist -> addWhitelist()
            DedupeAction.Delete -> deleteSelected()
        }
    }

    // 结果页实时监测：返回前台立即校验，停留在页面时每 1.5 秒校验一次文件是否被第三方应用删除/移动。
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(showResults) {
        if (!showResults) return@LaunchedEffect
        while (showResults) {
            delay(1500)
            if (groups.isNotEmpty()) verifyExternalChanges()
        }
    }
    DisposableEffect(lifecycleOwner, showResults) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && showResults) scope.launch { verifyExternalChanges() }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LoadingOverlay(visible = scanning, message = progress)

    if (showResults) {
        DedupeResultsPage(
            groups = groups,
            selected = selected,
            selectedCount = selectedCount,
            allSelected = allSelected,
            onToggleAll = { toggleSelectAll() },
            summary = summary,
            onBack = { showResults = false },
            onToggle = { f -> selected[f.key] = !(selected[f.key] ?: false) },
            onOpen = { f -> openFile(f) },
            onFilter = { mode -> applyFilter(mode) },
            onAction = onToolbarAction,
        )
    } else {
        val colors = CouiPageDefaults.themeColors()
        PageScaffold(
            title = "文件查重",
            onBack = onBack,
            actions = {
                TopAppBarButton(onClick = onWhitelist) {
                    Icon(
                        painter = painterResource(id = com.guangmu.duo.R.drawable.ic_notes),
                        contentDescription = "白名单管理",
                        modifier = Modifier.size(22.dp),
                    )
                }
            },
            floatingBottomBar = { buttonBackdrop ->
                Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                    com.itos.coui.button.Button(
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
                    prefs.edit().putBoolean(Prefs.KEY_SCAN_FOLDER_ONLY, it).apply()
                }
                if (folderOnly) {
                    Divider()
                    Item(
                        title = { RowTitle("扫描路径") },
                        summary = {
                            RowSummary(
                                DedupeScanner.treeDisplayPath(treeUri) ?: "未选择路径",
                                maxLines = Int.MAX_VALUE,
                            )
                        },
                        trailing = { PillButton(text = "选择", onClick = { treeLauncher.launch(null) }) },
                    )
                }
                Divider()
                AndroidDataAccessRow()
                if (ShizukuAccess.serviceReady) {
                    Divider()
                    SwitchRow("包含 Android/data", includeAndroidData) {
                        includeAndroidData = it
                        prefs.edit().putBoolean(Prefs.KEY_SCAN_INCLUDE_ANDROID_DATA, it).apply()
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
}

@Composable
private fun DedupeResultsPage(
    groups: List<DupGroup>,
    selected: Map<String, Boolean>,
    selectedCount: Int,
    allSelected: Boolean,
    onToggleAll: () -> Unit,
    summary: String,
    onBack: () -> Unit,
    onToggle: (DupFile) -> Unit,
    onOpen: (DupFile) -> Unit,
    onFilter: (String) -> Unit,
    onAction: (DedupeAction) -> Unit,
) {
    val colors = CouiPageDefaults.themeColors()
    var filterExpanded by remember { mutableStateOf(false) }
    val filterAnchor = rememberCouiMenuAnchor()
    // 渲染器初始化失败时不让页面崩溃，退回到同风格的原生 COUI 按钮
    val renderer = remember { runCatching { CouiFloatingRenderer.standalone() }.getOrNull() }
    val toolbarItems = listOf(
        CouiFloatingToolbarItem(DedupeAction.Share, "分享", CouiIcons.Outlined.Share),
        CouiFloatingToolbarItem(DedupeAction.Copy, "复制", CopyIcon),
        CouiFloatingToolbarItem(DedupeAction.Move, "移动", MoveFileIcon),
        CouiFloatingToolbarItem(DedupeAction.Rename, "重命名", CouiIcons.Outlined.Pen, enabled = selectedCount == 1),
        CouiFloatingToolbarItem(DedupeAction.Whitelist, "加入白名单", HideIcon),
        CouiFloatingToolbarItem(DedupeAction.Delete, "删除", CouiIcons.Outlined.Delete, enabled = selectedCount > 0, iconTint = Color(0xFFE5484D)),
    )
    PageScaffoldLazy(
        title = "查重结果",
        onBack = onBack,
        actions = {
            TopAppBarButton(onClick = onToggleAll, text = true) {
                Text(text = if (allSelected) "取消全选" else "全选", kind = CouiTextKind.ItemTitle)
            }
        },
        bottomOverlay = { buttonBackdrop ->
            val fallbackBackdrop = rememberCouiBackdrop()
            val toolbarBackdrop = buttonBackdrop ?: fallbackBackdrop
            // 悬浮在列表上方，不放入 Scaffold.bottomBar，避免底部预留区域形成遮罩挡住列表。
            if (Build.VERSION.SDK_INT >= 34 && renderer != null) {
                FloatingToolbar(
                    modifier = if (selectedCount > 0) Modifier else Modifier.height(0.dp),
                    items = toolbarItems,
                    onItemClick = onAction,
                    visible = selectedCount > 0,
                    backdrop = toolbarBackdrop,
                    renderer = renderer,
                )
            } else if (selectedCount > 0) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PillButton("分享", { onAction(DedupeAction.Share) }, Modifier.weight(1f), backdrop = buttonBackdrop)
                    PillButton("复制", { onAction(DedupeAction.Copy) }, Modifier.weight(1f), backdrop = buttonBackdrop)
                    PillButton("移动", { onAction(DedupeAction.Move) }, Modifier.weight(1f), backdrop = buttonBackdrop)
                    PillButton("重命名", { onAction(DedupeAction.Rename) }, Modifier.weight(1f), enabled = selectedCount == 1, backdrop = buttonBackdrop)
                    PillButton("白名单", { onAction(DedupeAction.Whitelist) }, Modifier.weight(1f), backdrop = buttonBackdrop)
                    PillButton("删除", { onAction(DedupeAction.Delete) }, Modifier.weight(1f), primary = true, enabled = selectedCount > 0, backdrop = buttonBackdrop)
                }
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
                if (groups.isNotEmpty()) {
                    Spacer(Modifier.width(8.dp))
                    Box {
                        Button(
                            modifier = Modifier.couiMenuAnchor(filterAnchor),
                            onClick = { filterAnchor.open { filterExpanded = true } },
                            style = CouiButtonStyle.Transparent,
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        ) {
                            Icon(
                                imageVector = CouiIcons.Outlined.Popup,
                                contentDescription = null,
                                tint = CouiTheme.colorScheme.accent,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = "筛选",
                                kind = CouiTextKind.Button,
                                color = CouiTheme.colorScheme.accent,
                            )
                        }
                        AppMenu(
                            expanded = filterExpanded,
                            onDismissRequest = { filterExpanded = false },
                            items = FILTER_OPTIONS.map { CouiMenuItem(it.first, it.second) },
                            onItemClick = { item ->
                                filterExpanded = false
                                onFilter(item.value)
                            },
                            anchor = filterAnchor,
                        )
                    }
                }
            }
        }
        itemsIndexed(groups, key = { _, g -> g.id }) { gi, g ->
            Group(
                title = "重复组 ${gi + 1} · ${g.files.size} 个文件 · 共 ${DedupeScanner.formatSize(g.totalSize)}",
                colors = colors,
            ) {
                g.files.forEachIndexed { fi, f ->
                    if (fi > 0) Divider()
                    Item(
                        iconSize = 92.dp,
                        onClick = { onToggle(f) },
                        icon = {
                            FilePreviewBox(f = f, onClick = { onOpen(f) })
                        },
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
                            // 整行已由 Item.onClick 负责切换选中，这里只保留复选框视觉并扩大触控区域
                            Box(
                                Modifier.size(44.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Checkbox(checked = selected[f.key] == true)
                            }
                        },
                    )
                }
            }
        }
        item(key = "bottom_space") { VSpace(12) }
    }
}
