package com.guangmu.duo

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.guangmu.duo.ui.AppNavCapsule
import com.guangmu.duo.ui.GText
import com.itos.coui.effect.couiButtonFeedback
import com.itos.coui.layout.CouiPageDefaults
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text
import com.itos.coui.theme.CouiTheme

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(
    onFrame: () -> Unit,
    onLed: () -> Unit,
    onCapture: () -> Unit,
    onDedupe: () -> Unit,
    onYouTube: () -> Unit,
    onMultiTts: () -> Unit = {},
    onLargeFiles: () -> Unit = {},
) {
    val colors = CouiPageDefaults.themeColors()
    val dark = CouiTheme.isDark
    val context = LocalContext.current
    var exportMsg by remember { mutableStateOf<String?>(null) }

    com.guangmu.duo.ui.LargeTitlePage(
        title = "青柴工具箱",
        scrollKey = "root:home",
        onTitleLongClick = {
            if (android.os.Build.VERSION.SDK_INT >= 30 && !android.os.Environment.isExternalStorageManager()) {
                exportMsg = "请允许“所有文件访问”，再长按标题导出到 /sdcard/000/Cache/"
                runCatching {
                    context.startActivity(android.content.Intent(
                        android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        android.net.Uri.parse("package:${context.packageName}"),
                    ))
                }
            } else {
                val f = runCatching { LogBus.export(context) }
                exportMsg = f.fold({ "日志已导出：${it.absolutePath}" }, { "导出失败：${it.message}" })
                android.widget.Toast.makeText(context, exportMsg, android.widget.Toast.LENGTH_LONG).show()
            }
        },
    ) {
        if (exportMsg != null) {
            Text(
                text = exportMsg!!, kind = CouiTextKind.ItemSummary,
                color = CouiTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
            )
        }

            Row(
                Modifier.fillMaxWidth().padding(horizontal = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                CompactCard(
                    modifier = Modifier.weight(1f), onClick = onFrame, badge = "NFC", title = "墨水屏画框",
                    subtitle = "图片 · 文字 · 涂鸦写卡",
                    gradient = if (dark) listOf(Color(0xFF2C2F36), Color(0xFF1C1E22))
                    else listOf(Color(0xFF1F2228), Color(0xFF3A404B)),
                    icon = { EInkGlyph() },
                )
                CompactCard(
                    modifier = Modifier.weight(1f), onClick = onLed, badge = "Wi-Fi", title = "霓虹滚动屏",
                    subtitle = "局域网发现与控制",
                    gradient = if (dark) listOf(Color(0xFF3A1E16), Color(0xFF24120E))
                    else listOf(Color(0xFFF2572B), Color(0xFFC93A12)),
                    icon = { NeonGlyph() },
                )
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 14.dp).padding(top = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                CompactCard(
                    modifier = Modifier.weight(1f), onClick = onCapture, badge = "PCAP", title = "网络抓包",
                    subtitle = if (com.guangmu.duo.capture.PcapBus.running) "正在抓包 · ${com.guangmu.duo.capture.PcapBus.packets} 包" else "无需 Root 导出 PCAP",
                    gradient = if (dark) listOf(Color(0xFF17352B), Color(0xFF0E211B))
                    else listOf(Color(0xFF1F8A63), Color(0xFF136047)),
                    icon = { CaptureGlyph() },
                )
                CompactCard(
                    modifier = Modifier.weight(1f), onClick = onDedupe, badge = "SHA-256", title = "文件查重",
                    subtitle = "快速找出完全相同的文件",
                    gradient = if (dark) listOf(Color(0xFF2A2440), Color(0xFF191527))
                    else listOf(Color(0xFF5B4BC4), Color(0xFF3F3298)),
                    icon = { DedupeGlyph() },
                )
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 14.dp).padding(top = 10.dp),
            ) {
                CompactCard(
                    modifier = Modifier.weight(1f), onClick = onYouTube, badge = "yt-dlp", title = "YouTube 视频下载",
                    subtitle = "解析链接 · 按清晰度选择 · 自动合并音视频",
                    gradient = if (dark) listOf(Color(0xFF4A1C1C), Color(0xFF2A1111))
                    else listOf(Color(0xFFE53935), Color(0xFFB71C1C)),
                    icon = { YouTubeGlyph() },
                )
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 14.dp).padding(top = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                CompactCard(
                    modifier = Modifier.weight(1f), onClick = onMultiTts, badge = "TTS", title = "MultiTTS",
                    subtitle = "发音人 · 编辑替换 · 角色 · 声音池 · 引擎 · 语音包",
                    gradient = if (dark) listOf(Color(0xFF1C3A4A), Color(0xFF10212A))
                    else listOf(Color(0xFF247BA0), Color(0xFF16556F)),
                    icon = { MttsGlyph() },
                )
                CompactCard(
                    modifier = Modifier.weight(1f), onClick = onLargeFiles, badge = "SCAN", title = "大文件",
                    subtitle = "按大小筛选 · 阈值过滤 · 清理占用",
                    gradient = if (dark) listOf(Color(0xFF3A2E16), Color(0xFF221A0C))
                    else listOf(Color(0xFFD98917), Color(0xFFA65E08)),
                    icon = { LargeFilesGlyph() },
                )
            }
    }
}

@Composable
private fun LargeFilesGlyph() {
    androidx.compose.foundation.Canvas(Modifier.size(28.dp)) {
        val w = size.width; val h = size.height
        val c = Color(0xFFFFE9C2)
        drawRoundRect(
            color = c.copy(alpha = 0.55f),
            topLeft = androidx.compose.ui.geometry.Offset(w * 0.18f, h * 0.42f),
            size = androidx.compose.ui.geometry.Size(w * 0.64f, h * 0.44f),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(w * 0.10f, w * 0.10f),
            style = androidx.compose.ui.graphics.drawscope.Stroke(width = w * 0.075f),
        )
        val path = androidx.compose.ui.graphics.Path().apply {
            moveTo(w * 0.34f, h * 0.42f)
            lineTo(w * 0.34f, h * 0.22f)
            lineTo(w * 0.52f, h * 0.14f)
            lineTo(w * 0.72f, h * 0.20f)
            lineTo(w * 0.72f, h * 0.42f)
        }
        drawPath(path, color = c, style = androidx.compose.ui.graphics.drawscope.Stroke(width = w * 0.075f, cap = androidx.compose.ui.graphics.StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round))
    }
}

@Composable
private fun MttsGlyph() {
    Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) {
        GText("TT", size = 18.sp, weight = FontWeight.Bold, color = Color.White)
    }
}

@Composable
private fun CompactCard(
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    badge: String,
    title: String,
    subtitle: String,
    gradient: List<Color>,
    icon: @Composable () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    Box(
        modifier
            .height(124.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(Brush.linearGradient(gradient))
            .couiButtonFeedback(CouiTheme.isDark, source, enabled = true, list = false)
            .clickable(
                interactionSource = source,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            ),
    ) {
        Column(Modifier.fillMaxSize().padding(14.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(30.dp), contentAlignment = Alignment.Center) { icon() }
                Spacer(Modifier.weight(1f))
                Box(
                    Modifier.clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.16f))
                        .padding(horizontal = 7.dp, vertical = 2.dp),
                ) {
                    GText(text = badge, size = 9.sp, weight = FontWeight.Medium, color = Color.White.copy(alpha = 0.92f))
                }
            }
            Spacer(Modifier.weight(1f))
            GText(text = title, size = 17.sp, weight = FontWeight.Bold, color = Color.White, maxLines = 1)
            Spacer(Modifier.height(3.dp))
            GText(text = subtitle, size = 11.sp, lineHeight = 15.sp, color = Color.White.copy(alpha = 0.76f), maxLines = 2)
        }
    }
}

@Composable
private fun EInkGlyph() {
    androidx.compose.foundation.Canvas(Modifier.size(28.dp)) {
        val w = size.width; val h = size.height
        drawRoundRect(
            color = Color(0xFFE9E4D8), cornerRadius = androidx.compose.ui.geometry.CornerRadius(6f, 6f),
            topLeft = androidx.compose.ui.geometry.Offset(w * 0.14f, h * 0.12f),
            size = androidx.compose.ui.geometry.Size(w * 0.72f, h * 0.76f),
        )
        val path = androidx.compose.ui.graphics.Path().apply {
            moveTo(w * 0.24f, h * 0.56f)
            cubicTo(w * 0.36f, h * 0.32f, w * 0.48f, h * 0.78f, w * 0.62f, h * 0.44f)
            cubicTo(w * 0.68f, h * 0.30f, w * 0.76f, h * 0.36f, w * 0.78f, h * 0.40f)
        }
        drawPath(path, color = Color(0xFF1F2228), style = androidx.compose.ui.graphics.drawscope.Stroke(width = w * 0.07f, cap = androidx.compose.ui.graphics.StrokeCap.Round))
    }
}

@Composable
private fun NeonGlyph() {
    androidx.compose.foundation.Canvas(Modifier.size(28.dp)) {
        val w = size.width; val h = size.height
        val glow = Color(0xFFFFE6B3); val tube = Color(0xFFFFF7E0)
        listOf(0.30f to 0.78f, 0.50f to 0.62f, 0.70f to 0.86f).forEach { (y, endX) ->
            drawLine(glow.copy(alpha = 0.25f), androidx.compose.ui.geometry.Offset(w * 0.12f, h * y), androidx.compose.ui.geometry.Offset(w * endX, h * y), strokeWidth = w * 0.20f, cap = androidx.compose.ui.graphics.StrokeCap.Round)
            drawLine(tube, androidx.compose.ui.geometry.Offset(w * 0.12f, h * y), androidx.compose.ui.geometry.Offset(w * endX, h * y), strokeWidth = w * 0.075f, cap = androidx.compose.ui.graphics.StrokeCap.Round)
        }
    }
}

@Composable
private fun CaptureGlyph() {
    androidx.compose.foundation.Canvas(Modifier.size(28.dp)) {
        val w = size.width; val h = size.height
        val c = Color(0xFFB9F6D9)
        drawCircle(c.copy(alpha = 0.9f), radius = w * 0.06f, center = androidx.compose.ui.geometry.Offset(w * 0.5f, h * 0.5f))
        for (r in listOf(0.22f, 0.36f, 0.46f)) {
            drawArc(c.copy(alpha = 0.8f - r * 0.7f), -55f, 110f, false,
                topLeft = androidx.compose.ui.geometry.Offset(w * (0.5f - r), h * (0.5f - r)),
                size = androidx.compose.ui.geometry.Size(w * r * 2, h * r * 2),
                style = androidx.compose.ui.graphics.drawscope.Stroke(width = w * 0.08f, cap = androidx.compose.ui.graphics.StrokeCap.Round))
        }
    }
}

@Composable
private fun DedupeGlyph() {
    androidx.compose.foundation.Canvas(Modifier.size(28.dp)) {
        val w = size.width; val h = size.height
        val a = Color(0xFFD9D2FF)
        drawRoundRect(a.copy(alpha = 0.55f), androidx.compose.ui.geometry.Offset(w * 0.16f, h * 0.16f),
            androidx.compose.ui.geometry.Size(w * 0.52f, h * 0.62f), androidx.compose.ui.geometry.CornerRadius(4f, 4f),
            style = androidx.compose.ui.graphics.drawscope.Stroke(width = w * 0.075f))
        drawRoundRect(a, androidx.compose.ui.geometry.Offset(w * 0.32f, h * 0.24f),
            androidx.compose.ui.geometry.Size(w * 0.52f, h * 0.62f), androidx.compose.ui.geometry.CornerRadius(4f, 4f),
            style = androidx.compose.ui.graphics.drawscope.Stroke(width = w * 0.075f))
    }
}


@Composable
private fun YouTubeGlyph() {
    androidx.compose.foundation.Canvas(Modifier.size(28.dp)) {
        val w = size.width; val h = size.height
        val red = Color(0xFFFFE4E4)
        drawRoundRect(
            color = red.copy(alpha = 0.22f),
            topLeft = androidx.compose.ui.geometry.Offset(w * 0.08f, h * 0.18f),
            size = androidx.compose.ui.geometry.Size(w * 0.84f, h * 0.64f),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(w * 0.18f, w * 0.18f),
        )
        drawRoundRect(
            color = red,
            topLeft = androidx.compose.ui.geometry.Offset(w * 0.08f, h * 0.18f),
            size = androidx.compose.ui.geometry.Size(w * 0.84f, h * 0.64f),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(w * 0.18f, w * 0.18f),
            style = androidx.compose.ui.graphics.drawscope.Stroke(width = w * 0.075f),
        )
        val path = androidx.compose.ui.graphics.Path().apply {
            moveTo(w * 0.42f, h * 0.36f)
            lineTo(w * 0.42f, h * 0.64f)
            lineTo(w * 0.66f, h * 0.50f)
            close()
        }
        drawPath(path, color = red)
    }
}
