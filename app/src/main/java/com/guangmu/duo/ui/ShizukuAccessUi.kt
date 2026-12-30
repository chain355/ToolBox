package com.guangmu.duo.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.guangmu.duo.dedupe.DupFile
import com.guangmu.duo.shell.ShizukuAccess
import com.itos.coui.dialog.CouiDialogAction
import com.itos.coui.dialog.CouiDialogActionStyle
import com.itos.coui.dialog.CouiDialogDefaults
import com.itos.coui.dialog.Dialog
import com.itos.coui.layout.Item
import com.itos.coui.menu.rememberCouiWindowBackdrop
import com.itos.coui.theme.CouiTheme

/** 扫描页中的 Android/data 访问入口与 Shizuku 授权引导。必须放在 COUI Group 内使用。 */
@Composable
fun AndroidDataAccessRow() {
    val context = LocalContext.current
    var showGuide by remember { mutableStateOf(false) }
    val installed = remember { ShizukuAccess.isShizukuInstalled(context) }
    val binder = ShizukuAccess.binderAlive
    val granted = ShizukuAccess.permissionGranted
    val ready = ShizukuAccess.serviceReady
    val summary = when {
        ready -> "已通过 Shizuku 获得 /sdcard/Android/data 读写权限（免 Root）"
        !binder && installed -> "检测到 Shizuku，但服务尚未启动；启动后点击右侧授权，或再次点按状态查看步骤"
        !binder -> "未检测到运行中的 Shizuku；点击右侧查看免 Root 启用步骤"
        !granted -> "Shizuku 已运行，点击右侧授权本应用访问"
        else -> "正在连接 Shizuku 文件服务…" + (ShizukuAccess.lastError?.let { "（$it）" } ?: "")
    }
    Item(
        title = { RowTitle("Android/data 访问") },
        summary = { RowSummary(summary, maxLines = Int.MAX_VALUE) },
        trailing = {
            PillButton(
                text = when {
                    ready -> "已授权"
                    !binder -> "去启用"
                    !granted -> "去授权"
                    else -> "重试"
                },
                onClick = {
                    if (!binder) {
                        showGuide = true
                    } else if (!granted) {
                        if (!ShizukuAccess.requestPermission()) showGuide = true
                    } else {
                        ShizukuAccess.bindService()
                    }
                },
            )
        },
    )

    if (showGuide) {
        val windowBackdrop = rememberCouiWindowBackdrop()
        val dark = CouiTheme.isDark
        val material = remember(dark) {
            if (CouiDialogDefaults.isMaterialSupported()) CouiDialogDefaults.material(dark) else null
        }
        Dialog(
            visible = true,
            onDismissRequest = { showGuide = false },
            title = "免 Root 启用 Android/data 访问",
            message = "Android 11 及以上系统禁止应用直接读写 /sdcard/Android/data，需要借助免 Root 的 Shizuku（以无线调试启动）：\n\n" +
                "1. 安装并打开 Shizuku，开启开发者选项中的“无线调试”并连接 Wi-Fi。\n" +
                "2. 在 Shizuku 中选择“通过无线调试启动”，按提示完成配对。\n" +
                "3. 回到本应用点击“去授权”，在 Shizuku 弹窗中允许本应用。\n" +
                "4. 授权后勾选“包含 Android/data”，即可扫描、预览、重命名、删除与复制该目录内的文件。\n\n" +
                "下载地址：${ShizukuAccess.DOWNLOAD_URL}",
            confirmAction = CouiDialogAction("打开 Shizuku", {
                showGuide = false
                val intent = context.packageManager.getLaunchIntentForPackage(ShizukuAccess.SHIZUKU_PACKAGE)
                if (intent != null) {
                    runCatching { context.startActivity(intent) }.onFailure {
                        Toast.makeText(context, "无法打开 Shizuku", Toast.LENGTH_SHORT).show()
                    }
                } else {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    cm?.setPrimaryClip(ClipData.newPlainText("Shizuku 下载地址", ShizukuAccess.DOWNLOAD_URL))
                    Toast.makeText(context, "已复制 Shizuku 下载地址", Toast.LENGTH_LONG).show()
                }
            }, style = CouiDialogActionStyle.Primary),
            dismissAction = CouiDialogAction("知道了", { showGuide = false }),
            material = material,
            backdrop = windowBackdrop,
        )
    }
}

/** 扫描前校验 Android/data 访问；返回 false 时已在界面层给出提示或授权引导。 */
suspend fun ensureAndroidDataReady(context: Context): Boolean {
    if (ShizukuAccess.serviceReady) return true
    if (!ShizukuAccess.binderAlive) {
        Toast.makeText(context, "请先安装并启动 Shizuku，再启用 Android/data 访问", Toast.LENGTH_LONG).show()
        return false
    }
    if (!ShizukuAccess.permissionGranted) {
        ShizukuAccess.requestPermission()
        Toast.makeText(context, "请在 Shizuku 弹窗中允许授权，然后重试扫描", Toast.LENGTH_LONG).show()
        return false
    }
    val ok = ShizukuAccess.awaitService(context)
    if (!ok) {
        Toast.makeText(context, "Android/data 文件服务启动失败，请检查 Shizuku 状态后重试", Toast.LENGTH_LONG).show()
    }
    return ok
}
