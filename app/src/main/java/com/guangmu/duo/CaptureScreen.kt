package com.guangmu.duo

import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.guangmu.duo.capture.PcapAppSummary
import com.guangmu.duo.capture.PcapBus
import com.guangmu.duo.ui.GText
import com.guangmu.duo.ui.InfoRow
import com.guangmu.duo.ui.PageScaffold
import com.guangmu.duo.ui.PillButton
import com.guangmu.duo.ui.RowSummary
import com.guangmu.duo.ui.RowTitle
import com.guangmu.duo.ui.SectionHint
import com.guangmu.duo.ui.VSpace
import com.itos.coui.icon.Icon
import com.itos.coui.icons.CouiIcons
import com.itos.coui.layout.CouiPageDefaults
import com.itos.coui.layout.Divider
import com.itos.coui.layout.Group
import com.itos.coui.layout.Item
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text
import com.itos.coui.topappbar.TopAppBarButton
import java.io.File
import androidx.core.graphics.drawable.toBitmap
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

fun sharePcapFile(context: Context, f: File) {
    runCatching {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", f)
        val share = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
            type = "application/vnd.tcpdump.pcap"
            putExtra(android.content.Intent.EXTRA_STREAM, uri)
            putExtra(android.content.Intent.EXTRA_SUBJECT, f.name)
            addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(android.content.Intent.createChooser(share, "导出 PCAP"))
    }.onFailure {
        Toast.makeText(context, "导出失败：${it.message}", Toast.LENGTH_SHORT).show()
    }
}

private fun appIconBitmap(context: Context, pkg: String): androidx.compose.ui.graphics.ImageBitmap? {
    if (pkg.isBlank()) return null
    return runCatching {
        context.packageManager.getApplicationIcon(pkg).toBitmap().asImageBitmap()
    }.getOrNull()
}

private fun timeText(ms: Long): String =
    if (ms <= 0) "--" else SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(ms))

@Composable
fun CaptureScreen(onBack: () -> Unit, onOpenApp: (String) -> Unit) {
    val context = LocalContext.current
    val colors = CouiPageDefaults.themeColors()
    var status by remember { mutableStateOf(PcapBus.status) }
    var packets by remember { mutableStateOf(PcapBus.packets) }
    var running by remember { mutableStateOf(PcapBus.running) }
    var file by remember { mutableStateOf(PcapBus.lastFile) }
    var apps by remember { mutableStateOf(PcapBus.appsSnapshot()) }
    val vpnLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode == android.app.Activity.RESULT_OK) PcapBus.start(context)
        else Toast.makeText(context, "未获得 VPN 抓包权限", Toast.LENGTH_SHORT).show()
    }
    LaunchedEffect(Unit) {
        while (true) {
            status = PcapBus.status; packets = PcapBus.packets; running = PcapBus.running; file = PcapBus.lastFile
            apps = PcapBus.appsSnapshot()
            kotlinx.coroutines.delay(400)
        }
    }

    PageScaffold(
        title = "网络抓包",
        onBack = onBack,
        floatingBottomBar = { buttonBackdrop ->
            Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                com.itos.coui.button.Button(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        if (running) PcapBus.stop(context) else {
                            val permission = android.net.VpnService.prepare(context)
                            if (permission != null) vpnLauncher.launch(permission) else PcapBus.start(context)
                        }
                    },
                    backdrop = buttonBackdrop,
                    style = if (running) com.itos.coui.button.CouiButtonStyle.Secondary else com.itos.coui.button.CouiButtonStyle.Primary,
                ) {
                    Text(text = if (running) "停止抓包" else "开始抓包", kind = CouiTextKind.Button)
                }
            }
        },
    ) {
        VSpace(6)
        Group(title = "抓包状态", colors = colors) {
            InfoRow("状态", status)
            Divider()
            InfoRow("已记录数据包", "$packets")
        }

        Group(title = "按应用查看", colors = colors) {
            if (apps.isEmpty()) {
                Item(
                    title = { RowTitle("暂无应用流量") },
                    summary = { RowSummary(if (running) "正在识别各应用的网络连接…" else "开始抓包后，这里会按应用汇总抓包结果") },
                )
            } else {
                apps.forEachIndexed { index, app ->
                    if (index > 0) Divider()
                    val icon = remember(app.packageName) { appIconBitmap(context, app.packageName) }
                    Item(
                        icon = if (icon != null) {
                            {
                                Icon(
                                    bitmap = icon,
                                    contentDescription = null,
                                    modifier = Modifier.size(36.dp),
                                    tint = androidx.compose.ui.graphics.Color.Unspecified,
                                )
                            }
                        } else null,
                        title = { RowTitle(app.label) },
                        summary = {
                            RowSummary(buildString {
                                if (app.packageName.isNotBlank()) append(app.packageName).append(" · ")
                                append(if (app.uid > 0) "UID ${app.uid}" else "系统流量")
                                append(" · ${app.packets} 个数据包 · 最近 ${timeText(app.lastAt)}")
                            })
                        },
                        trailing = {
                            Icon(
                                imageVector = CouiIcons.Outlined.Next,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                                tint = com.itos.coui.theme.CouiTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                            )
                        },
                        onClick = { onOpenApp(app.key) },
                    )
                }
            }
        }

        Group(title = "抓包文件", colors = colors) {
            Item(
                title = { RowTitle("导出到 /sdcard/000/Cache/") },
                summary = { RowSummary(file?.let { "${it.name} · ${it.length() / 1024} KB · 点击手动导出" } ?: "停止抓包后可手动导出（抓包过程不自动写盘）") },
                enabled = file != null,
                onClick = {
                    val f = PcapBus.exportMain(context)
                    if (f == null) {
                        Toast.makeText(context, "暂无可导出的抓包记录", Toast.LENGTH_LONG).show()
                    } else {
                        Toast.makeText(context, "已导出至 ${f.absolutePath}", Toast.LENGTH_LONG).show()
                    }
                },
            )
        }
        SectionHint("会同时抓取局域网与广播流量（包括原版 FkShow 的发现、读取与发送），转发不会中断应用自身的网络连接。")
    }
}

@Composable
fun CaptureAppScreen(key: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val colors = CouiPageDefaults.themeColors()
    var app by remember { mutableStateOf(PcapBus.appSummary(key)) }
    LaunchedEffect(key) {
        while (true) {
            app = PcapBus.appSummary(key)
            kotlinx.coroutines.delay(500)
        }
    }
    val summary = app
    PageScaffold(
        title = summary?.label ?: "应用抓包",
        onBack = onBack,
        actions = {
            TopAppBarButton(
                enabled = summary?.filePath != null,
                onClick = {
                    val f = PcapBus.exportApp(context, key)
                    if (f == null) {
                        Toast.makeText(context, "暂无可导出的抓包记录", Toast.LENGTH_LONG).show()
                    } else {
                        Toast.makeText(context, "已导出至 ${f.absolutePath}", Toast.LENGTH_LONG).show()
                    }
                },
                text = true,
            ) {
                Text(text = "导出", kind = CouiTextKind.ItemTitle)
            }
        },
    ) {
        VSpace(6)
        if (summary == null) {
            SectionHint("该应用的抓包记录已随着新一轮抓包重置。")
            return@PageScaffold
        }
        Group(title = "应用抓包统计", colors = colors) {
            InfoRow("应用", summary.label)
            Divider()
            InfoRow("UID", if (summary.uid > 0) "${summary.uid}" else "系统归类")
            Divider()
            InfoRow("数据包数量", "${summary.packets}")
            Divider()
            InfoRow("最近活动", timeText(summary.lastAt))
            Divider()
            InfoRow("导出目录", "/sdcard/000/Cache/")
            if (summary.packageName.isNotBlank()) {
                Divider()
                InfoRow("包名", summary.packageName)
            }
        }
        Group(title = "最近数据包（${summary.recent.size}）", colors = colors) {
            if (summary.recent.isEmpty()) {
                Item(
                    title = { RowTitle("暂无数据包") },
                    summary = { RowSummary("该应用在本次抓包中还没有记录到数据包") },
                )
            } else {
                summary.recent.asReversed().forEachIndexed { index, p ->
                    if (index > 0) Divider()
                    Item(
                        title = {
                            GText(
                                text = "${p.protocol}  ${p.src} → ${p.dst}",
                                size = 13.sp, color = com.itos.coui.theme.CouiTheme.colorScheme.onSurface,
                                maxLines = Int.MAX_VALUE,
                            )
                        },
                        summary = {
                            GText(
                                text = "${timeText(p.time)} · ${p.length} 字节",
                                size = 12.sp, color = com.itos.coui.theme.CouiTheme.colorScheme.onSurfaceVariant,
                                maxLines = Int.MAX_VALUE,
                            )
                        },
                    )
                }
            }
        }
        VSpace(12)
    }
}
