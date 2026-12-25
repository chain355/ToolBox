package com.guangmu.duo.frame

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.nfc.Tag
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.guangmu.duo.NfcBus
import com.guangmu.duo.ui.GText
import com.guangmu.duo.ui.DropdownRow
import com.guangmu.duo.ui.PageScaffold
import com.guangmu.duo.ui.PageScaffoldWithFixedHeader
import com.guangmu.duo.ui.RowTitle
import com.guangmu.duo.ui.RowValue
import com.guangmu.duo.ui.VSpace
import com.itos.coui.button.CouiButtonStyle
import com.itos.coui.layout.CouiPageDefaults
import com.itos.coui.layout.Divider
import com.itos.coui.layout.Group
import com.itos.coui.layout.Item
import com.itos.coui.switch.Switch
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text
import com.itos.coui.textfield.TextField
import com.itos.coui.theme.CouiTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.first
import java.io.File
import java.io.FileOutputStream

private fun cardDims(): Pair<Int, Int> {
    val info = FrameSession.info
    return if (info != null && info.valid) info.width to info.height else 480 to 480
}

// ---------------- 文字卡片 ----------------

@Composable
fun FrameTextScreen(onBack: () -> Unit, onDone: (String) -> Unit) {
    val context = LocalContext.current
    var text by remember { mutableStateOf("光幕") }
    var sizeScale by remember { mutableFloatStateOf(0.5f) } // 0..1 → 相对画布高度
    var bold by remember { mutableStateOf(true) }
    var invert by remember { mutableStateOf(false) }
    var align by remember { mutableStateOf(1) } // 0 左 1 中 2 右

    val (cw, ch) = remember { cardDims() }
    val bitmap by produceState<Bitmap?>(null, text, sizeScale, bold, invert, align) {
        value = withContext(Dispatchers.Default) { renderTextCard(text, cw, ch, sizeScale, bold, invert, align) }
    }

    PageScaffoldWithFixedHeader(title = "文字卡片", onBack = onBack, header = {
        Box(Modifier.padding(top = 6.dp, bottom = 6.dp).fillMaxWidth(), contentAlignment = Alignment.Center) {
            Box(
                Modifier.fillMaxWidth(2f / 3f).aspectRatio(cw.toFloat() / ch)
                    .clip(RoundedCornerShape(18.dp)).background(Color(0xFFDFE3E6)),
                contentAlignment = Alignment.Center,
            ) {
                bitmap?.let { Image(it.asImageBitmap(), contentDescription = "文字预览", modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
            }
        }
    }) {
        Group(title = "文字内容", colors = CouiPageDefaults.themeColors()) {
            Box(Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
                TextField(
                    value = text, onValueChange = { text = it.take(120) },
                    placeholder = "输入要显示在画框上的文字…", minLines = 2, maxLines = 4,
                )
            }
        }
        Group(title = "排版", colors = CouiPageDefaults.themeColors()) {
            SliderRow("字号", "${(sizeScale * 100).toInt()}%", sizeScale, { sizeScale = it }, 0.15f..1f)
            Divider()
            SwitchRow("加粗", bold) { bold = it }
            Divider()
            SwitchRow("黑底白字", invert) { invert = it }
            Divider()
            DropdownRow(
                title = "对齐方式",
                valueText = when (align) { 0 -> "左对齐"; 2 -> "右对齐"; else -> "居中" },
                options = listOf(0 to "左对齐", 1 to "居中", 2 to "右对齐"),
                selected = align,
                onSelect = { align = it },
            )
        }
        VSpace(8)
        Box(Modifier.padding(horizontal = 16.dp)) {
            com.itos.coui.button.Button(
                modifier = Modifier.fillMaxWidth(), style = CouiButtonStyle.Primary,
                enabled = text.isNotBlank() && bitmap != null,
                onClick = {
                    val bmp = bitmap
                    if (bmp != null) {
                        val f = File(context.cacheDir, "text_card_${System.currentTimeMillis()}.png")
                        runCatching {
                            FileOutputStream(f).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                        }.onSuccess { onDone(f.absolutePath) }
                    }
                },
            ) {
                Text(text = "下一步：进入预览与写入", kind = CouiTextKind.Button)
            }
        }
        Text(
            text = "按卡片分辨率 ${cw}×${ch} 排版，文字过长时自动缩小字号。",
            kind = CouiTextKind.ItemSummary, color = CouiTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 32.dp, vertical = 10.dp),
        )
    }
}

private fun renderTextCard(text: String, w: Int, h: Int, sizeScale: Float, bold: Boolean, invert: Boolean, align: Int): Bitmap {
    val bg = if (invert) android.graphics.Color.BLACK else android.graphics.Color.WHITE
    val fg = if (invert) android.graphics.Color.WHITE else android.graphics.Color.BLACK
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    canvas.drawColor(bg)
    if (text.isBlank()) return bmp
    var fontSize = (h * (0.12f + sizeScale * 0.55f)).coerceAtLeast(12f)
    val margin = w * 0.06f
    val maxW = w - margin * 2
    var paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = fg
        textSize = fontSize
        typeface = Typeface.create(Typeface.DEFAULT, if (bold) Typeface.BOLD else Typeface.NORMAL)
    }
    fun wrap(p: Paint): List<String> {
        val out = ArrayList<String>()
        for (para in text.split("\n")) {
            if (para.isEmpty()) { out.add(""); continue }
            var line = StringBuilder()
            for (ch in para) {
                val test = line.toString() + ch
                if (p.measureText(test) > maxW && line.isNotEmpty()) {
                    out.add(line.toString()); line = StringBuilder().append(ch)
                } else line.append(ch)
            }
            out.add(line.toString())
        }
        return out
    }
    var lines = wrap(paint)
    val lineH = paint.fontMetrics.let { it.descent - it.ascent } * 1.18f
    while (lines.size * lineH > h * 0.92f && fontSize > 10f) {
        fontSize *= 0.9f
        paint = Paint(paint).apply { textSize = fontSize }
        lines = wrap(paint)
    }
    val fm = paint.fontMetrics
    val blockH = lines.size * lineH
    var y = (h - blockH) / 2f - fm.ascent
    val alignInt = when (align) { 0 -> Paint.Align.LEFT; 2 -> Paint.Align.RIGHT; else -> Paint.Align.CENTER }
    paint.textAlign = alignInt
    val x = when (align) { 0 -> margin; 2 -> w - margin; else -> w / 2f }
    for (line in lines) {
        canvas.drawText(line, x, y, paint)
        y += lineH
    }
    return bmp
}

// ---------------- 涂鸦画板 ----------------

data class DrawStroke(val width: Float, val points: List<Offset>)

@Composable
fun FrameDrawScreen(onBack: () -> Unit, onDone: (String) -> Unit) {
    val context = LocalContext.current
    val (cw, ch) = remember { cardDims() }
    val strokes = remember { mutableStateListOf<DrawStroke>() }
    var current by remember { mutableStateOf<DrawStroke?>(null) }
    var brush by remember { mutableFloatStateOf(0.35f) }
    var viewSize by remember { mutableStateOf(IntSize.Zero) }
    var invert by remember { mutableStateOf(false) }

    PageScaffoldWithFixedHeader(title = "涂鸦画板", onBack = onBack, header = {
        val bg = if (invert) Color.Black else Color.White
        val fg = if (invert) Color.White else Color.Black
        Box(Modifier.padding(top = 6.dp, bottom = 6.dp).fillMaxWidth(), contentAlignment = Alignment.Center) {
        Box(
            Modifier.fillMaxWidth(2f / 3f)
                .aspectRatio(cw.toFloat() / ch).clip(RoundedCornerShape(18.dp)).background(bg)
                .onSizeChanged { viewSize = it }
                .pointerInput(cw, ch, brush) {
                    detectDragGestures(
                        onDragStart = { off ->
                            val sx = cw.toFloat() / size.width; val sy = ch.toFloat() / size.height
                            current = DrawStroke(brush, listOf(Offset(off.x * sx, off.y * sy)))
                        },
                        onDrag = { change, _ ->
                            change.consume()
                            val sx = cw.toFloat() / size.width; val sy = ch.toFloat() / size.height
                            val p = change.position
                            current?.let { c -> current = c.copy(points = c.points + Offset(p.x * sx, p.y * sy)) }
                        },
                        onDragEnd = { current?.let { strokes.add(it) }; current = null },
                        onDragCancel = { current?.let { strokes.add(it) }; current = null },
                    )
                },
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val sx = size.width / cw.toFloat(); val sy = size.height / ch.toFloat()
                fun drawStroke(st: DrawStroke) {
                    val path = Path()
                    st.points.forEachIndexed { i, p ->
                        val x = p.x * sx; val y = p.y * sy
                        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                    }
                    if (st.points.size == 1) {
                        val p = st.points[0]
                        drawCircle(fg, radius = st.width * sx / 2f, center = Offset(p.x * sx, p.y * sy))
                    } else {
                        drawPath(path, fg, style = Stroke(width = st.width * sx, cap = StrokeCap.Round, join = StrokeJoin.Round))
                    }
                }
                strokes.forEach { drawStroke(it) }
                current?.let { drawStroke(it) }
            }
        }
        }
    }) {
        Group(title = "画笔", colors = CouiPageDefaults.themeColors()) {
            SliderRow("笔画粗细", "${(brush * 100).toInt()}", brush, { brush = it }, 0.08f..1f)
            Divider()
            SwitchRow("黑底白字", invert) { invert = it }
            Divider()
            Item(title = { RowTitle("撤销上一笔") }, trailing = { RowValue("${strokes.size} 笔") }, onClick = {
                if (strokes.isNotEmpty()) strokes.removeAt(strokes.size - 1)
            })
            Divider()
            Item(title = { RowTitle("清空画布") }, onClick = { strokes.clear(); current = null })
        }
        VSpace(8)
        Box(Modifier.padding(horizontal = 16.dp)) {
            com.itos.coui.button.Button(
                modifier = Modifier.fillMaxWidth(), style = CouiButtonStyle.Primary,
                enabled = strokes.isNotEmpty(),
                onClick = {
                    val bmp = Bitmap.createBitmap(cw, ch, Bitmap.Config.ARGB_8888)
                    val canvas = Canvas(bmp)
                    canvas.drawColor(if (invert) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
                    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = if (invert) android.graphics.Color.WHITE else android.graphics.Color.BLACK
                        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
                    }
                    for (st in strokes) {
                        if (st.points.size == 1) {
                            val p = st.points[0]
                            paint.style = Paint.Style.FILL
                            canvas.drawCircle(p.x, p.y, st.width / 2f, paint)
                            paint.style = Paint.Style.STROKE
                        } else {
                            val path = android.graphics.Path()
                            st.points.forEachIndexed { i, p -> if (i == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y) }
                            paint.strokeWidth = st.width
                            canvas.drawPath(path, paint)
                        }
                    }
                    val f = File(context.cacheDir, "draw_card_${System.currentTimeMillis()}.png")
                    runCatching { FileOutputStream(f).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) } }
                        .onSuccess { onDone(f.absolutePath) }
                },
            ) {
                Text(text = "下一步：进入预览与写入", kind = CouiTextKind.Button)
            }
        }
        VSpace(12)
    }
}

// ---------------- 工具页：修改 PIN / APDU 控制台 ----------------

@Composable
fun FrameToolsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var oldPin by remember { mutableStateOf("") }
    var newPin by remember { mutableStateOf("") }
    var pinResult by remember { mutableStateOf<String?>(null) }
    var apdu by remember { mutableStateOf("") }
    var apduResult by remember { mutableStateOf<String?>(null) }
    var waitingWhat by remember { mutableStateOf<String?>(null) } // "pin" / "apdu"
    var job by remember { mutableStateOf<Job?>(null) }
    var busy by remember { mutableStateOf(false) }

    fun awaitTag(what: String, block: (Tag) -> Unit) {
        job?.cancel()
        waitingWhat = what
        job = scope.launch {
            val tag = withTimeoutOrNull(25000) { NfcBus.tags.first() }
            waitingWhat = null
            if (tag == null) {
                if (what == "pin") pinResult = "等待超时，请重试" else apduResult = "等待超时，请重试"
            } else {
                busy = true
                withContext(Dispatchers.Main) { block(tag) }
            }
        }
    }

    PageScaffold(title = "卡片工具", onBack = onBack) {
        if (waitingWhat != null) {
            PaddedCard {
                Text(
                    text = if (waitingWhat == "pin") "请把手机贴近卡片以修改 PIN…" else "请把手机贴近卡片以发送指令…",
                    kind = CouiTextKind.ItemTitle,
                )
                Text(text = "等待中，点下方按钮可取消", kind = CouiTextKind.ItemSummary, color = CouiTheme.colorScheme.onSurfaceVariant)
                VSpace(10)
                com.itos.coui.button.Button(onClick = { job?.cancel(); waitingWhat = null }) {
                    Text(text = "取消等待", kind = CouiTextKind.Button)
                }
            }
        }

        Group(
            title = "修改 PIN",
            footer = "PIN 为 HEX 字符串；指令 80 D9 01 02，数据区 = 旧PIN + FF + 新PIN。成功返回 9000。",
            colors = CouiPageDefaults.themeColors(),
        ) {
            Box(Modifier.padding(horizontal = 8.dp, vertical = 2.dp)) {
                TextField(value = oldPin, onValueChange = { oldPin = it.filter { c -> c.isLetterOrDigit() }.uppercase().take(32) }, title = "当前 PIN", placeholder = "HEX，如 123456")
            }
            Divider()
            Box(Modifier.padding(horizontal = 8.dp, vertical = 2.dp)) {
                TextField(value = newPin, onValueChange = { newPin = it.filter { c -> c.isLetterOrDigit() }.uppercase().take(32) }, title = "新 PIN", placeholder = "HEX，如 ABCDEF")
            }
        }
        if (pinResult != null) {
            Text(text = "结果：$pinResult", kind = CouiTextKind.ItemSummary, color = CouiTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 32.dp, vertical = 6.dp))
        }
        Box(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            com.itos.coui.button.Button(
                modifier = Modifier.fillMaxWidth(), enabled = oldPin.isNotBlank() && newPin.isNotBlank() && waitingWhat == null && !busy,
                style = CouiButtonStyle.Primary,
                onClick = {
                    pinResult = "等待卡片…"
                    awaitTag("pin") { tag ->
                        scope.launch {
                            val r = withContext(Dispatchers.IO) { runCatching { EInkNfc.updatePin(tag, oldPin, newPin) } }
                            busy = false
                            pinResult = r.fold({ if (it.endsWith("9000")) "成功 (9000)" else it }, { it.message ?: "失败" })
                        }
                    }
                },
            ) {
                Text(text = "贴近卡片并修改 PIN", kind = CouiTextKind.Button)
            }
        }

        Group(
            title = "APDU 控制台",
            footer = "发送前会自动执行 F0D801FE050000000000 初始化。十六进制，可带空格。",
            colors = CouiPageDefaults.themeColors(),
        ) {
            Box(Modifier.padding(horizontal = 8.dp, vertical = 2.dp)) {
                TextField(value = apdu, onValueChange = { apdu = it.uppercase().take(560) }, title = "APDU", placeholder = "如 00D1000000", minLines = 2, maxLines = 4)
            }
        }
        if (apduResult != null) {
            PaddedCard {
                Text(text = "返回", kind = CouiTextKind.ItemSummary, color = CouiTheme.colorScheme.onSurfaceVariant)
                GText(text = apduResult!!, size = 13.sp, color = CouiPageDefaults.themeColors().title)
            }
        }
        Box(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            com.itos.coui.button.Button(
                modifier = Modifier.fillMaxWidth(), enabled = apdu.isNotBlank() && waitingWhat == null && !busy,
                onClick = {
                    val clean = apdu.replace(" ", "").replace("\n", "")
                    if (clean.length % 2 != 0 || !clean.matches(Regex("^[0-9A-F]+$"))) {
                        apduResult = "HEX 格式不正确"
                    } else {
                        apduResult = "等待卡片…"
                        awaitTag("apdu") { tag ->
                            scope.launch {
                                val r = withContext(Dispatchers.IO) { runCatching { EInkNfc.rawApdu(tag, clean) } }
                                busy = false
                                apduResult = r.fold({ it.ifEmpty { "（空响应）" } }, { it.message ?: "发送失败" })
                            }
                        }
                    }
                },
            ) {
                Text(text = "贴近卡片并发送 APDU", kind = CouiTextKind.Button)
            }
        }
        VSpace(20)
    }
}