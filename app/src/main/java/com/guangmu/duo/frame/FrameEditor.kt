package com.guangmu.duo.frame

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.nfc.Tag
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.guangmu.duo.NfcBus
import com.guangmu.duo.Prefs
import com.guangmu.duo.Screen
import com.guangmu.duo.ui.GText
import com.guangmu.duo.ui.DropdownRow
import com.guangmu.duo.ui.LoadingOverlay
import com.guangmu.duo.ui.PageScaffold
import com.guangmu.duo.ui.PageScaffoldWithFixedHeader
import com.guangmu.duo.ui.RowTitle
import com.guangmu.duo.ui.RowValue
import com.guangmu.duo.ui.VSpace
import com.itos.coui.button.CouiButtonStyle
import com.itos.coui.dialog.CouiDialogAction
import com.itos.coui.dialog.CouiDialogActionStyle
import com.itos.coui.dialog.Dialog
import com.itos.coui.layout.CouiPageDefaults
import com.itos.coui.layout.Divider
import com.itos.coui.layout.Group
import com.itos.coui.layout.Item
import com.itos.coui.effect.couiButtonFeedback
import com.itos.coui.input.CouiHapticFeedback
import com.itos.coui.input.performCouiHapticFeedback
import com.itos.coui.slider.Slider
import com.itos.coui.switch.Switch
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text
import com.itos.coui.theme.CouiTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.first

fun buildAdjusted(
    src: Bitmap,
    rotate: Int,
    flipH: Boolean,
    flipV: Boolean,
    invert: Boolean,
    brightness: Float,
    contrast: Float,
    saturation: Float,
): Bitmap {
    val m = Matrix()
    if (rotate != 0) m.postRotate(rotate.toFloat())
    if (flipH) m.postScale(-1f, 1f)
    if (flipV) m.postScale(1f, -1f)
    val rotated = if (rotate != 0 || flipH || flipV)
        Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true) else src

    val cm = ColorMatrix()
    cm.setSaturation(saturation)
    val c = contrast
    val t = (1f - c) * 127.5f + brightness * 120f
    val scale = ColorMatrix(floatArrayOf(
        c, 0f, 0f, 0f, t,
        0f, c, 0f, 0f, t,
        0f, 0f, c, 0f, t,
        0f, 0f, 0f, 1f, 0f,
    ))
    cm.postConcat(scale)
    if (invert) {
        cm.postConcat(ColorMatrix(floatArrayOf(
            -1f, 0f, 0f, 0f, 255f,
            0f, -1f, 0f, 0f, 255f,
            0f, 0f, -1f, 0f, 255f,
            0f, 0f, 0f, 1f, 0f,
        )))
    }
    val out = Bitmap.createBitmap(rotated.width, rotated.height, Bitmap.Config.ARGB_8888)
    val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = ColorMatrixColorFilter(cm) }
    Canvas(out).drawBitmap(rotated, 0f, 0f, paint)
    return out
}

@Composable
fun FrameEditorScreen(screen: Screen.FrameEditor, onBack: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences(Prefs.NAME, Context.MODE_PRIVATE) }
    val scope = rememberCoroutineScope()
    val mainHandler = remember { Handler(Looper.getMainLooper()) }

    var source by remember { mutableStateOf<Bitmap?>(null) }
    var loadError by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(screen.source) {
        val bmp = withContext(Dispatchers.IO) { loadBitmapFromSource(context, screen.source) }
        source = bmp
        if (bmp == null) loadError = "无法读取图片"
    }

    var rotate by remember { mutableIntStateOf(0) }
    var flipH by remember { mutableStateOf(false) }
    var flipV by remember { mutableStateOf(false) }
    var invert by remember { mutableStateOf(false) }
    var dither by remember { mutableStateOf(true) }
    var sharp by remember { mutableStateOf(false) } // 锐利阈值模式（isLvl）
    var brightness by remember { mutableFloatStateOf(0f) }
    var contrast by remember { mutableFloatStateOf(1f) }
    var saturation by remember { mutableFloatStateOf(1f) }

    val info = FrameSession.info

    val adjusted by produceState<Bitmap?>(null, source, rotate, flipH, flipV, invert, brightness, contrast, saturation) {
        val s = source ?: return@produceState
        value = withContext(Dispatchers.Default) { buildAdjusted(s, rotate, flipH, flipV, invert, brightness, contrast, saturation) }
    }

    val preview by produceState<Bitmap?>(null, adjusted, dither, sharp, info) {
        val bmp = adjusted ?: return@produceState
        value = withContext(Dispatchers.Default) {
            val w = info?.width?.takeIf { it > 0 } ?: 480
            val h = info?.height?.takeIf { it > 0 } ?: 480
            val cropped = EInkEncoder.centerCrop(bmp, w, h)
            // 预览始终显示真正会写进卡片的量化/抖动结果，避免“预览正常、屏幕花屏”。
            if (info != null) EInkEncoder.previewBitmap(cropped, info.deviceType, !dither || sharp) else cropped
        }
    }

    // ---------- 写入状态机 ----------
    var writing by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    var progressLabel by remember { mutableStateOf("请将手机贴近墨水屏画框") }
    var progressValue by remember { mutableStateOf(0f) }
    var writeJob by remember { mutableStateOf<Job?>(null) }
    var lastTag by remember { mutableStateOf<Tag?>(null) }
    var askPin by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var successInfo by remember { mutableStateOf<EInkInfo?>(null) }
    var lastSuccessInfo by remember { mutableStateOf<EInkInfo?>(null) }
    var lastErrorText by remember { mutableStateOf("") }
    LaunchedEffect(successInfo) { if (successInfo != null) lastSuccessInfo = successInfo }
    LaunchedEffect(errorText) { if (errorText != null) lastErrorText = errorText!! }
    var savedPin by remember { mutableStateOf(prefs.getString(Prefs.KEY_PIN, "") ?: "") }

    fun runWrite(tag: Tag, pin: String?) {
        working = true
        progressLabel = "读取卡片信息…"
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    EInkNfc.writeImage(tag, pin, { p ->
                        mainHandler.post {
                            progressLabel = "${p.label}  ${(p.current * 100 / p.total.coerceAtLeast(1)).coerceIn(0, 100)}%"
                            progressValue = p.current.toFloat() / p.total.coerceAtLeast(1)
                        }
                    }) { cardInfo ->
                        FrameSession.info = cardInfo
                        mainHandler.post { progressLabel = "正在编码图像…" }
                        val srcBmp = source ?: throw EInkWriteException("图片尚未加载")
                        val adj = buildAdjusted(srcBmp, rotate, flipH, flipV, invert, brightness, contrast, saturation)
                        val cropped = EInkEncoder.centerCrop(adj, cardInfo.width, cardInfo.height)
                        EInkEncoder.encode(cardInfo, cropped, !dither || sharp)
                    }
                }
            }
            writing = false
            working = false
            result.onSuccess {
                FrameSession.info = it
                successInfo = it
            }.onFailure { e ->
                when (e) {
                    is PinRequiredException -> { lastTag = tag; askPin = true; }
                    is PinWrongException -> { lastTag = tag; askPin = true; errorText = "PIN 不正确，请重新输入" }
                    else -> {
                        com.guangmu.duo.LogBus.e("NFC", "写入失败", e)
                        errorText = e.message ?: "写入失败"
                    }
                }
            }
        }
    }

    val startWrite: () -> Unit = {
        writeJob?.cancel()
        writing = true
        working = false
        progressValue = 0f
        progressLabel = "请将手机贴近墨水屏画框…"
        errorText = null
        writeJob = scope.launch {
            val tag = withTimeoutOrNull(30000) { NfcBus.tags.first() }
            if (tag == null) {
                writing = false
                errorText = "等待卡片超时，请重试"
            } else {
                lastTag = tag
                runWrite(tag, savedPin.ifEmpty { null })
            }
        }
    }

    val (material, backdrop) = rememberDialogChrome()

    Box(Modifier.fillMaxSize()) {
        PageScaffoldWithFixedHeader(
            title = screen.title,
            onBack = onBack,
            header = {
                val p = preview
                Box(
                    Modifier.padding(top = 6.dp, bottom = 2.dp).fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier.fillMaxWidth(2f / 3f)
                            .aspectRatio(if (info != null && info.height > 0) info.width.toFloat() / info.height else 1f)
                            .clip(RoundedCornerShape(18.dp)).background(Color(0xFFDFE3E6)),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (p != null) {
                            Image(p.asImageBitmap(), contentDescription = "墨水屏预览", modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                        } else {
                            Text(text = "正在生成预览…", kind = CouiTextKind.ItemSummary, color = Color(0xFF5A6068))
                        }
                    }
                }
                Box(Modifier.fillMaxWidth().padding(bottom = 4.dp), contentAlignment = Alignment.Center) {
                    Text(
                        text = if (info != null) "${info.screen} · ${info.modeLabel()}" else "写入时会先读取卡片参数",
                        kind = CouiTextKind.ItemSummary, color = CouiTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
        ) {
            if (loadError != null) {
                GText(text = loadError!!, color = Color(0xFFD14343), modifier = Modifier.padding(horizontal = 32.dp, vertical = 8.dp))
            }

            Group(title = "图像调整", colors = CouiPageDefaults.themeColors()) {
                SliderRow("亮度", "${(brightness * 100).toInt()}", brightness, { brightness = it }, -1f..1f)
                Divider()
                SliderRow("对比度", String.format("%.2f", contrast), contrast, { contrast = it }, 0.5f..2.5f)
                Divider()
                SliderRow("饱和度", String.format("%.2f", saturation), saturation, { saturation = it }, 0f..2f)
            }

            Group(
                title = "适配选项",
                footer = "抖动处理按 Floyd–Steinberg 扩散误差，适合六色照片；关闭后为纯色阶量化。预览会按最终写入效果显示。",
                colors = CouiPageDefaults.themeColors(),
            ) {
                SwitchRow("抖动处理", dither) { dither = it }
                Divider()
                SwitchRow("锐利阈值", sharp) { sharp = it }
                Divider()
                SwitchRow("水平翻转", flipH) { flipH = it }
                Divider()
                SwitchRow("垂直翻转", flipV) { flipV = it }
                Divider()
                SwitchRow("反色", invert) { invert = it }
                Divider()
                DropdownRow(
                    title = "旋转角度",
                    valueText = "${((rotate % 360) + 360) % 360}°",
                    options = listOf(0 to "0°", 90 to "90°", 180 to "180°", 270 to "270°"),
                    selected = ((rotate % 360) + 360) % 360,
                    onSelect = { rotate = it },
                )
            }

            VSpace(10)
            Box(Modifier.padding(horizontal = 16.dp)) {
                com.itos.coui.button.Button(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = startWrite,
                    enabled = source != null && !writing,
                    style = CouiButtonStyle.Primary,
                ) {
                    Text(text = if (info != null) "写入画框（${info.screen}）" else "写入画框", kind = CouiTextKind.Button)
                }
            }
            VSpace(8)
        }

        LoadingOverlay(
            visible = writing,
            message = if (working) progressLabel else "请贴近画框…",
            onDismiss = {
                writeJob?.cancel(); writing = false; working = false
            },
        )
        if (writing && working) {
            Box(Modifier.fillMaxWidth().padding(top = 110.dp), contentAlignment = Alignment.TopCenter) {
                Text(
                    text = "${(progressValue * 100).toInt()}%",
                    kind = CouiTextKind.ItemSummary, color = CouiTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    // 成功弹窗（常驻调用，关闭时保留内容播放退场动画）
    Dialog(
        visible = successInfo != null,
        onDismissRequest = { successInfo = null },
        title = "写入成功",
        message = lastSuccessInfo?.let { si ->
            "画面已写入并完成刷屏。\n${si.screen} · ${si.modeLabel()} · ${if (si.compress) "LZO 压缩" else "原始分包"}"
        }.orEmpty(),
        confirmAction = CouiDialogAction("好的", { successInfo = null }, style = CouiDialogActionStyle.Primary),
        material = material, backdrop = backdrop,
    )
    // 错误弹窗
    Dialog(
        visible = errorText != null,
        onDismissRequest = { errorText = null },
        title = "写入中断",
        message = lastErrorText,
        confirmAction = CouiDialogAction("知道了", { errorText = null }, style = CouiDialogActionStyle.Primary),
        material = material, backdrop = backdrop,
    )
    // PIN 弹窗
    PinInputDialog(
        visible = askPin,
        title = "输入卡片 PIN",
        message = "卡片开启了 PIN 校验，输入后会自动继续写入。",
        onDismiss = { askPin = false },
        onConfirm = { pin ->
            askPin = false
            prefs.edit().putString(Prefs.KEY_PIN, pin).apply()
            savedPin = pin
            lastTag?.let { runWrite(it, pin) }
        },
    )
}

@Composable
fun SliderRow(
    title: String,
    valueText: String,
    value: Float,
    onValueChange: (Float) -> Unit,
    range: ClosedFloatingPointRange<Float>,
) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            RowTitle(title)
            Spacer(Modifier.weight(1f))
            RowValue(valueText)
        }
        Slider(modifier = Modifier.fillMaxWidth(), value = value, onValueChange = onValueChange, valueRange = range)
    }
}

@Composable
fun SwitchRow(title: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    val source = remember { MutableInteractionSource() }
    val view = LocalView.current
    Item(
        modifier = Modifier
            .couiButtonFeedback(CouiTheme.isDark, source, enabled = true, list = true)
            .toggleable(
                value = checked,
                interactionSource = source,
                indication = null,
                enabled = true,
                role = Role.Switch,
            ) { target ->
                view.performCouiHapticFeedback(CouiHapticFeedback.Switch)
                onChange(target)
            },
        title = { RowTitle(title) },
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 0.dp),
        trailing = {
            Switch(
                checked = checked,
                onCheckedChange = null,
                onDragCheckedChange = onChange,
                interactionSource = source,
            )
        },
    )
}