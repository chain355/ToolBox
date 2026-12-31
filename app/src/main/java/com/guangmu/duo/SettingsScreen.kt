package com.guangmu.duo

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.guangmu.duo.backup.DataBackup
import com.guangmu.duo.frame.SwitchRow
import com.guangmu.duo.frame.rememberDialogChrome
import com.guangmu.duo.multitts.MttsBgm
import com.guangmu.duo.multitts.MultiTtsStore
import com.guangmu.duo.ui.DropdownRow
import com.guangmu.duo.ui.LargeTitlePage
import com.guangmu.duo.ui.RowSummary
import com.guangmu.duo.ui.RowTitle
import com.guangmu.duo.ui.VSpace
import com.guangmu.duo.youtube.YouTubeModule
import com.itos.coui.dialog.CouiDialogAction
import com.itos.coui.dialog.CouiDialogActionStyle
import com.itos.coui.dialog.CouiDialogDefaults
import com.itos.coui.dialog.Dialog
import com.itos.coui.dialog.LoadingDialog
import com.itos.coui.theme.CouiTheme
import com.itos.coui.layout.CouiPageDefaults
import com.itos.coui.layout.Divider
import com.itos.coui.layout.Footer
import com.itos.coui.layout.Group
import com.itos.coui.layout.Item
import kotlinx.coroutines.Dispatchers
import java.util.Locale
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext


@Composable
fun SettingsScreen() {
    val colors = CouiPageDefaults.themeColors()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val (material, backdrop) = rememberDialogChrome()
    var busy by remember { mutableStateOf(false) }
    var busyText by remember { mutableStateOf("") }
    var backupMsg by remember { mutableStateOf("") }
    var pendingImport by remember { mutableStateOf<Uri?>(null) }
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    var ytModuleInstalled by remember { mutableStateOf(YouTubeModule.isInstalled(context)) }
    var ytModuleDialog by remember { mutableStateOf(false) }

    fun startExport() {
        if (busy) return
        if (Build.VERSION.SDK_INT >= 30 && !Environment.isExternalStorageManager()) {
            Toast.makeText(context, "请允许“所有文件访问”后重试导出", Toast.LENGTH_LONG).show()
            runCatching {
                context.startActivity(Intent(
                    Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:${context.packageName}"),
                ))
            }
            return
        }
        busy = true; busyText = "正在导出备份…"
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { DataBackup.exportToPublicDir(context) }
            }
            busy = false
            result.fold(
                onSuccess = { r ->
                    val size = "%.1f MB".format(Locale.US, r.bytes / 1024.0 / 1024.0)
                    val path = r.output?.absolutePath ?: DataBackup.EXPORT_PATH
                    backupMsg = "已导出：$path（${r.prefs} 个配置、${r.files} 个文件 · $size）"
                    Toast.makeText(context, "备份已导出到 $path", Toast.LENGTH_LONG).show()
                },
                onFailure = {
                    backupMsg = "导出失败：${it.message ?: "未知错误"}"
                    Toast.makeText(context, backupMsg, Toast.LENGTH_LONG).show()
                },
            )
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) pendingImport = uri }

    LargeTitlePage(title = "设置", scrollKey = "root:settings") {
        Group(title = "外观", colors = colors) {
            DropdownRow(
                title = "深色模式",
                valueText = AppSettings.themeLabel(),
                options = listOf("system" to "跟随系统", "light" to "亮色", "dark" to "深色"),
                selected = AppSettings.themeMode,
                onSelect = { AppSettings.applyThemeMode(it) },
            )
            if (AppSettings.themeMode != "light") {
                Divider()
                SwitchRow("高对比度模式", AppSettings.highContrast) { AppSettings.applyHighContrast(it) }
            }
        }

        VSpace(4)
        Group(
            title = "功能模块",
            footer = "YouTube 下载器改为独立可选模块：主 APK 不再内置 Python、FFmpeg 与 yt-dlp，需要时按需下载安装（${YouTubeModule.APPROX_SIZE_TEXT}）。卸载模块不会删除已下载的视频与下载记录。",
            colors = colors,
        ) {
            Item(
                title = { RowTitle("YouTube 下载模块") },
                summary = {
                    RowSummary(
                        if (ytModuleInstalled) "已安装 · 点击管理或卸载模块"
                        else "未安装 · 下载并安装后可使用 YouTube 视频下载（${YouTubeModule.APPROX_SIZE_TEXT}）"
                    )
                },
                onClick = {
                    if (!busy) {
                        ytModuleInstalled = YouTubeModule.isInstalled(context)
                        ytModuleDialog = true
                    }
                },
            )
        }

        VSpace(4)
        Group(
            title = "数据备份",
            footer = "备份包含应用全套持久化数据：所有共享设置、MultiTTS 配置、离线语音模型、背景音乐、记录、Cookie 与本地文件；导出的 zip 保存到 /sdcard/000/AppData/Backup/青柴工具箱。导入会覆盖当前数据，请确认后再操作。",
            colors = colors,
        ) {
            Item(
                title = { RowTitle("导出数据备份") },
                summary = { RowSummary(backupMsg.ifBlank { "导出到 ${DataBackup.EXPORT_PATH}" }) },
                onClick = { startExport() },
            )
            Divider()
            Item(
                title = { RowTitle("导入数据备份") },
                summary = { RowSummary("选择之前导出的 zip 备份并恢复") },
                onClick = {
                    if (!busy) importLauncher.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"))
                },
            )
        }

        Footer(text = "关闭高对比度后，深色模式将使用跟随壁纸的 Material 中性色作为背景与卡片底色，降低明暗反差，更利于长时间阅读。")
        VSpace(12)
    }

    Dialog(
        visible = pendingImport != null,
        onDismissRequest = { pendingImport = null },
        title = "导入数据备份",
        message = "导入会覆盖当前设置、MultiTTS 配置与本地文件，且无法撤销。确定继续吗？",
        confirmAction = CouiDialogAction("导入", {
            val uri = pendingImport
            pendingImport = null
            if (uri != null) {
                busy = true; busyText = "正在导入备份…"
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        runCatching { DataBackup.import(context, uri) }
                    }
                    busy = false
                    result.fold(
                        onSuccess = { r ->
                            backupMsg = "上次导入：${r.prefs} 个配置、${r.files} 个文件"
                            runCatching { MttsBgm.stop() }
                            runCatching { AppSettings.init(context) }
                            runCatching { MultiTtsStore.load() }
                            Toast.makeText(context, "导入完成，页面将刷新", Toast.LENGTH_LONG).show()
                            context.findActivity()?.recreate()
                        },
                        onFailure = {
                            backupMsg = "导入失败：${it.message ?: "备份文件无效"}"
                            Toast.makeText(context, backupMsg, Toast.LENGTH_LONG).show()
                        },
                    )
                }
            }
        }, style = CouiDialogActionStyle.Primary),
        dismissAction = CouiDialogAction("取消", { pendingImport = null }),
        material = material,
        backdrop = backdrop,
    )

    Dialog(
        visible = ytModuleDialog,
        onDismissRequest = { ytModuleDialog = false },
        title = if (ytModuleInstalled) "卸载 YouTube 下载模块" else "下载 YouTube 下载模块",
        message = if (ytModuleInstalled) {
            "卸载后再次使用 YouTube 视频下载需重新下载模块（${YouTubeModule.APPROX_SIZE_TEXT}），已下载的视频和记录不受影响。"
        } else {
            "将从 GitHub 下载独立模块（${YouTubeModule.APPROX_SIZE_TEXT}），包含 Python 运行时、FFmpeg 与 yt-dlp，安装后可离线使用 YouTube 视频解析与下载。"
        },
        confirmAction = CouiDialogAction(if (ytModuleInstalled) "卸载" else "下载并安装", {
            ytModuleDialog = false
            if (ytModuleInstalled) {
                busy = true; busyText = "正在卸载 YouTube 模块…"
                scope.launch {
                    val result = withContext(Dispatchers.IO) { runCatching { YouTubeModule.uninstall(context) } }
                    busy = false
                    ytModuleInstalled = YouTubeModule.isInstalled(context)
                    result.fold(
                        onSuccess = { Toast.makeText(context, "已卸载 YouTube 下载模块", Toast.LENGTH_SHORT).show() },
                        onFailure = { Toast.makeText(context, "卸载失败：${it.message ?: "未知错误"}", Toast.LENGTH_LONG).show() },
                    )
                }
            } else {
                busy = true; busyText = "正在连接模块下载地址…"
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        runCatching {
                            YouTubeModule.downloadAndInstall(context) { p, m ->
                                mainHandler.post { busyText = "$m（$p%）" }
                            }
                        }
                    }
                    busy = false
                    ytModuleInstalled = YouTubeModule.isInstalled(context)
                    result.fold(
                        onSuccess = { Toast.makeText(context, "YouTube 下载模块安装完成", Toast.LENGTH_LONG).show() },
                        onFailure = { Toast.makeText(context, "模块下载失败：${it.message ?: "未知错误"}", Toast.LENGTH_LONG).show() },
                    )
                }
            }
        }, style = CouiDialogActionStyle.Primary),
        dismissAction = CouiDialogAction("取消", { ytModuleDialog = false }),
        material = material,
        backdrop = backdrop,
    )

    LoadingDialog(
        visible = busy,
        message = busyText.ifBlank { "正在处理，请稍候…" },
        onDismissRequest = {},
        dark = CouiTheme.isDark,
        colors = CouiDialogDefaults.themeColors(CouiTheme.isDark).copy(dimAmount = 0.35f),
        material = material,
        backdrop = backdrop,
        dismissOnClickOutside = false,
    )
}

private fun Context.findActivity(): Activity? {
    var c: Context = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}