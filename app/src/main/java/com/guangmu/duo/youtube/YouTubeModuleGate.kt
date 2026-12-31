package com.guangmu.duo.youtube

import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.guangmu.duo.ui.GText
import com.guangmu.duo.ui.PageScaffold
import com.guangmu.duo.ui.PillButton
import com.guangmu.duo.ui.VSpace
import com.itos.coui.backdrop.rememberCouiBackdrop
import com.itos.coui.theme.CouiTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** YouTube 页面在模块未安装时的下载引导页。 */
@Composable
fun YouTubeModuleGate(onBack: () -> Unit, onInstalled: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val backdrop = rememberCouiBackdrop()
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    var downloading by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }

    PageScaffold(title = "YouTube 视频下载", onBack = onBack) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
            VSpace(28)
            GText("YouTube 下载器是独立可选模块", size = 20.sp, weight = FontWeight.SemiBold)
            VSpace(10)
            GText(
                "为避免安装包过大，Python 运行时、FFmpeg 与 yt-dlp 不内置在 APK 中。首次使用需下载模块（${YouTubeModule.APPROX_SIZE_TEXT}），安装后即可解析和下载视频；也可以随时在「设置 → 功能模块」中下载或卸载。",
                size = 14.sp,
                color = CouiTheme.colorScheme.onSurfaceVariant,
                lineHeight = 21.sp,
            )
            VSpace(24)
            if (downloading) {
                GText(status.ifBlank { "正在准备下载模块…" }, size = 14.sp, color = CouiTheme.colorScheme.onSurfaceVariant)
                VSpace(12)
            }
            PillButton(
                text = if (downloading) "正在下载安装…" else "下载并安装模块（${YouTubeModule.APPROX_SIZE_TEXT}）",
                onClick = {
                    if (downloading) return@PillButton
                    downloading = true
                    status = "正在连接模块下载地址…"
                    error = ""
                    scope.launch {
                        val result = withContext(Dispatchers.IO) {
                            runCatching {
                                YouTubeModule.downloadAndInstall(context) { p, m ->
                                    mainHandler.post { status = "$m（$p%）" }
                                }
                            }
                        }
                        downloading = false
                        result.fold(
                            onSuccess = {
                                Toast.makeText(context, "YouTube 下载模块安装完成", Toast.LENGTH_LONG).show()
                                onInstalled()
                            },
                            onFailure = {
                                error = it.message ?: "未知错误"
                                Toast.makeText(context, "模块下载失败：$error", Toast.LENGTH_LONG).show()
                            },
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                primary = true,
                enabled = !downloading,
                backdrop = backdrop,
            )
            if (error.isNotBlank()) {
                VSpace(12)
                GText("下载失败：$error", size = 13.sp, color = CouiTheme.colorScheme.accent)
            }
            VSpace(20)
            GText(
                "模块下载地址：GitHub Releases（青柴工具箱仓库）",
                size = 12.sp,
                color = CouiTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
