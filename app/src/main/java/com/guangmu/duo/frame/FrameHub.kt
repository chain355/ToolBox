package com.guangmu.duo.frame

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.guangmu.duo.NfcBus
import com.guangmu.duo.Prefs
import com.guangmu.duo.ui.InfoRow
import com.guangmu.duo.ui.NavRow
import com.guangmu.duo.ui.PageScaffold
import com.guangmu.duo.ui.RowSummary
import com.guangmu.duo.ui.RowTitle
import com.guangmu.duo.ui.SectionHint
import com.guangmu.duo.ui.Tag
import com.guangmu.duo.ui.VSpace
import com.itos.coui.button.CouiButtonStyle
import com.itos.coui.dialog.CouiDialogAction
import com.itos.coui.dialog.CouiDialogDefaults
import com.itos.coui.dialog.CouiDialogMaterial
import com.itos.coui.layout.CouiPageDefaults
import com.itos.coui.layout.Divider
import com.itos.coui.layout.Footer
import com.itos.coui.layout.Group
import com.itos.coui.layout.Item
import com.itos.coui.backdrop.CouiBackdrop
import com.itos.coui.menu.rememberCouiWindowBackdrop
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text
import com.itos.coui.textfield.TextField
import com.itos.coui.theme.CouiTheme
import com.itos.coui.dialog.Dialog
import com.itos.coui.icon.Icon
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.first

/** 会话内最近一次读到的卡片信息（编辑页写入时复用分辨率/色彩模式） */
object FrameSession {
    var info by mutableStateOf<EInkInfo?>(null)
}

@Composable
fun rememberDialogChrome(): Pair<CouiDialogMaterial?, CouiBackdrop?> {
    val backdrop = rememberCouiWindowBackdrop()
    val dark = CouiTheme.isDark
    val material = if (CouiDialogDefaults.isMaterialSupported() && backdrop != null) CouiDialogDefaults.material(dark) else null
    return material to backdrop
}

@Composable
fun PinInputDialog(
    visible: Boolean,
    title: String,
    message: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var draft by remember(visible) { mutableStateOf("") }
    LaunchedEffect(visible) { if (visible) draft = "" }
    val (material, backdrop) = rememberDialogChrome()
    Dialog(
        visible = visible,
        onDismissRequest = onDismiss,
        title = title,
        message = message,
        confirmAction = CouiDialogAction("确定", { if (draft.isNotBlank()) onConfirm(draft.trim()) }, style = com.itos.coui.dialog.CouiDialogActionStyle.Primary),
        dismissAction = CouiDialogAction("取消", onDismiss),
        material = material,
        backdrop = backdrop,
    ) {
        VSpace(6)
        TextField(
            value = draft,
            onValueChange = { draft = it.filter { c -> c.isLetterOrDigit() }.take(32).uppercase() },
            placeholder = "PIN（HEX，如 123456）",
            title = "卡片 PIN",
            minLines = 1,
            maxLines = 1,
        )
    }
}

@Composable
fun FrameHubScreen(
    onBack: () -> Unit,
    onPickImage: (String) -> Unit,
    onText: () -> Unit,
    onDraw: () -> Unit,
    onTools: () -> Unit,
) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences(Prefs.NAME, Context.MODE_PRIVATE) }
    val scope = rememberCoroutineScope()
    var info by remember { mutableStateOf(FrameSession.info) }
    var waiting by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var awaitJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var status by remember { mutableStateOf("点击「读取卡片信息」，然后把手机贴近墨水屏画框") }
    var errorText by remember { mutableStateOf<String?>(null) }
    var pinDialog by remember { mutableStateOf(false) }
    var lastTag by remember { mutableStateOf<android.nfc.Tag?>(null) }
    var savedPin by remember { mutableStateOf(prefs.getString(Prefs.KEY_PIN, "") ?: "") }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? ->
        if (uri != null) onPickImage(uri.toString())
    }

    fun doRead(tag: android.nfc.Tag, pin: String?) {
        busy = true
        status = "正在读取卡片信息…"
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { EInkNfc.readInfo(tag, pin) } }
            busy = false
            result.onSuccess {
                FrameSession.info = it
                info = it
                errorText = null
                status = "已读取卡片：${it.screen} · ${it.modeLabel()}"
            }.onFailure { e ->
                when (e) {
                    is PinRequiredException -> {
                        lastTag = tag
                        pinDialog = true
                        status = "该卡片已开启 PIN 校验"
                    }
                    is PinWrongException -> {
                        lastTag = tag
                        pinDialog = true
                        errorText = "PIN 不正确，请重试"
                    }
                    else -> errorText = e.message ?: "读取失败"
                }
            }
        }
    }
    val startAwait: (String?) -> Unit = { pin ->
        awaitJob?.cancel()
        waiting = true
        errorText = null
        status = "请把手机贴近墨水屏画框…"
        awaitJob = scope.launch {
            val tag = withTimeoutOrNull(25000) { NfcBus.tags.first() }
            waiting = false
            if (tag != null) doRead(tag, pin) else status = "等待超时，请重试"
        }
    }

    PageScaffold(title = "墨水屏画框", onBack = onBack) {
        // 读卡状态卡
        PaddedCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(painter = painterResource(android.R.drawable.ic_menu_compass), contentDescription = null, modifier = Modifier.size(28.dp))
                Spacer(Modifier.size(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(text = if (waiting) "等待卡片…" else if (busy) "读取中…" else "NFC 读取", kind = CouiTextKind.ItemTitle)
                    Text(text = status, kind = CouiTextKind.ItemSummary, color = CouiTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (errorText != null) {
                Text(text = errorText!!, kind = CouiTextKind.ItemSummary, color = Color(0xFFD14343), modifier = Modifier.padding(top = 6.dp))
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                com.itos.coui.button.Button(
                    modifier = Modifier.weight(1f),
                    onClick = {
                        if (waiting) { awaitJob?.cancel(); waiting = false; status = "已取消" }
                        else startAwait(savedPin.ifEmpty { null })
                    },
                    enabled = !busy,
                    style = CouiButtonStyle.Primary,
                ) {
                    Text(text = if (waiting) "取消读取" else "读取卡片信息", kind = CouiTextKind.Button)
                }
                com.itos.coui.button.Button(
                    modifier = Modifier.weight(1f),
                    onClick = onTools,
                ) {
                    Text(text = "修改 PIN", kind = CouiTextKind.Button)
                }
            }
            if (savedPin.isNotEmpty()) {
                Text(
                    text = "已保存 PIN（${savedPin.length} 位），读卡与写入时自动校验",
                    kind = CouiTextKind.ItemSummary, color = CouiTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }

        Group(
            title = "写入内容",
            footer = "写入前可调整亮度、对比度、饱和度与抖动；写入时再次贴近画框。",
            colors = CouiPageDefaults.themeColors(),
        ) {
            NavRow(title = "从相册选图", summary = "自动裁剪为卡片比例并做墨水屏抖动", onClick = {
                picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            })
            Divider()
            NavRow(title = "文字卡片", summary = "输入文字，生成黑白文字画面", onClick = onText)
            Divider()
            NavRow(title = "涂鸦画板", summary = "手指绘制手写便签", onClick = onDraw)
        }

        if (info != null) {
            val ci = info!!
            Group(title = "卡片信息", colors = CouiPageDefaults.themeColors()) {
                InfoRow("屏幕分辨率", ci.screen)
                Divider()
                InfoRow("色彩", ci.colorLabel + if (ci.colorType.isNotEmpty()) " · ${ci.colorType}" else "")
                Divider()
                InfoRow("设备类型", ci.modeLabel())
                Divider()
                InfoRow("扫描方式", ci.scanLabel() + " · 分包 ${ci.size}")
                Divider()
                InfoRow("压缩传输", if (ci.compress) "LZO 压缩" else "原始 250B 分包")
                Divider()
                InfoRow("翻转", "水平 ${if (ci.flipHorizontal) "是" else "否"} · 垂直 ${if (ci.flipVertical) "是" else "否"}")
                Divider()
                InfoRow("厂商 / 固件", ci.manufacturer + (" v${ci.cosVersion}".takeIf { ci.cosVersion > 0 } ?: ""))
                Divider()
                InfoRow("卡片容量 / 用户区", "${ci.pictureCapacity} 张 / ${ci.userData}")
                Divider()
                InfoRow("电池", if (ci.battery) "支持" else "无")
                if (ci.uid.isNotEmpty()) { Divider(); InfoRow("UID", ci.uid) }
                if (ci.appId.isNotEmpty()) { Divider(); InfoRow("APP ID", ci.appId) }
                if (ci.specialScreen.isNotEmpty()) { Divider(); InfoRow("特殊屏", ci.specialScreen) }
                if (ci.colorDesc != null && ci.colorDesc != "4_color Screen") { Divider(); InfoRow("描述", ci.colorDesc!!) }
            }
        }

    }

    PinInputDialog(
        visible = pinDialog,
        title = "输入卡片 PIN",
        message = "该卡片受 PIN 保护。请输入 HEX 格式的 PIN（原 App 中保存的那一串）。",
        onDismiss = { pinDialog = false },
        onConfirm = { pin ->
            pinDialog = false
            prefs.edit().putString(Prefs.KEY_PIN, pin).apply()
            lastTag?.let { tag -> doRead(tag, pin) }
        },
    )
}

@Composable
fun PaddedCard(content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    val colors = CouiPageDefaults.themeColors()
    Box(Modifier.padding(horizontal = 16.dp, vertical = 10.dp).fillMaxWidth()) {
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(colors.card).padding(16.dp),
            content = content,
        )
    }
}

fun loadBitmapFromSource(context: Context, source: String): Bitmap? {
    return try {
        if (source.startsWith("content://") || source.startsWith("file://")) {
            context.contentResolver.openInputStream(Uri.parse(source))?.use { android.graphics.BitmapFactory.decodeStream(it) }
        } else {
            android.graphics.BitmapFactory.decodeFile(source)
        }
    } catch (_: Throwable) { null }
}