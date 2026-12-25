package com.guangmu.duo.led

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.guangmu.duo.LogBus
import com.guangmu.duo.ui.GText
import com.guangmu.duo.ui.InfoRow
import com.guangmu.duo.ui.PageScaffold
import com.guangmu.duo.ui.RowSummary
import com.guangmu.duo.ui.RowTitle
import com.guangmu.duo.ui.VSpace
import com.itos.coui.button.Button
import com.itos.coui.button.CouiButtonStyle
import com.itos.coui.layout.CouiPageDefaults
import com.itos.coui.layout.Divider
import com.itos.coui.layout.Group
import com.itos.coui.layout.Item
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text
import com.itos.coui.textfield.TextField
import com.itos.coui.theme.CouiTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.charset.Charset

@Composable
fun LedHomeScreen(onBack: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var scanning by remember { mutableStateOf(false) }
    var devices by remember { mutableStateOf<List<FkDevice>>(emptyList()) }
    var selected by remember { mutableStateOf<FkDevice?>(null) }
    var scannedOnce by remember { mutableStateOf(false) }
    var manualIp by remember { mutableStateOf("192.168.1.188") }
    var errorText by remember { mutableStateOf<String?>(null) }

    fun doScan() {
        if (scanning) return
        scanning = true
        errorText = null
        scope.launch {
            val list = withContext(Dispatchers.IO) { runCatching { FkDiscovery.scan(context, 4000) }.getOrDefault(emptyList()) }
            devices = list
            selected = when {
                list.isEmpty() -> null
                list.any { it.ip == selected?.ip } -> list.first { it.ip == selected?.ip }
                else -> list.first()
            }
            scannedOnce = true
            scanning = false
            if (list.isEmpty()) errorText = "未发现设备：请确认已连接滚动屏 WiFi，并允许本应用访问本地网络。"
        }
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { doScan() }
    fun scan() {
        val permissions = buildList {
            if (android.os.Build.VERSION.SDK_INT >= 33) add(android.Manifest.permission.NEARBY_WIFI_DEVICES)
            if (android.os.Build.VERSION.SDK_INT >= 37) add("android.permission.ACCESS_LOCAL_NETWORK")
        }.filter {
            androidx.core.content.ContextCompat.checkSelfPermission(context, it) != android.content.pm.PackageManager.PERMISSION_GRANTED
        }
        if (permissions.isEmpty()) doScan() else {
            errorText = "需要本地网络权限才能发现滚动屏"
            permissionLauncher.launch(permissions.toTypedArray())
        }
    }

    LaunchedEffect(Unit) { scan() }

    PageScaffold(title = "霓虹滚动屏", onBack = onBack) {
        val colors = CouiPageDefaults.themeColors()
        if (devices.isEmpty() && selected == null) {
            Group(
                title = "附近的滚动屏",
                footer = if (errorText != null) errorText else if (scannedOnce) "共发现 0 台" else null,
                colors = colors,
            ) {
                Item(
                    title = { RowTitle(if (scanning) "正在搜索…" else "未发现设备") },
                    summary = { RowSummary(if (scanning) "正在搜索滚动屏，约 4 秒" else "确认已连接滚动屏 WiFi 后重试") },
                    trailing = {
                        Text(
                            text = if (scanning) "扫描中" else "重新扫描",
                            kind = CouiTextKind.ItemTitle,
                            color = CouiTheme.colorScheme.accent,
                        )
                    },
                    enabled = !scanning,
                    onClick = { scan() },
                )
            }
            Group(
                title = "手动连接",
                footer = "若自动扫描不到，可直接填写控制卡的 IP（默认热点网关常见为 192.168.1.188）。",
                colors = colors,
            ) {
                Box(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    TextField(
                        value = manualIp,
                        onValueChange = { manualIp = it.trim().take(32) },
                        title = "设备 IP",
                        placeholder = "192.168.1.188",
                        minLines = 1,
                        maxLines = 1,
                    )
                }
                Divider()
                Box(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                    Button(
                        modifier = Modifier.fillMaxWidth(),
                        style = CouiButtonStyle.Primary,
                        enabled = manualIp.count { it == '.' } == 3 && !scanning,
                        onClick = { selected = FkDevice(manualIp.trim(), "手动设备", "", "手动") },
                    ) {
                        Text(text = "连接手动 IP", kind = CouiTextKind.Button)
                    }
                }
            }
            VSpace(20)
        } else {
            val current = selected ?: devices.first()
            if (devices.size > 1) {
                Group(title = "附近的滚动屏（${devices.size} 台）", colors = colors) {
                    devices.forEachIndexed { i, d ->
                        if (i > 0) Divider()
                        Item(
                            title = { RowTitle(d.name.ifBlank { d.ip }) },
                            summary = { RowSummary(d.ip + if (d.source.isNotBlank()) " · ${d.source}" else "") },
                            trailing = {
                                Text(
                                    text = if (d.ip == current.ip) "当前" else "切换",
                                    kind = CouiTextKind.ItemTitle,
                                    color = CouiTheme.colorScheme.accent,
                                )
                            },
                            onClick = { selected = d },
                        )
                    }
                }
            }
            key(current.ip) {
                LedDeviceContent(
                    ip = current.ip,
                    name = current.name,
                    onDisconnect = {
                        devices = emptyList()
                        selected = null
                        scannedOnce = false
                        doScan()
                    },
                )
            }
            VSpace(20)
        }
    }
}

private enum class LedConn { Connecting, Ready, Failed }

/** 用抓包还原的 FXD 单文本节目模板，替换其中的 UTF-16LE 文本字段生成可显示的节目包。 */
private fun buildTextProgram(context: android.content.Context, text: String): ByteArray {
    val template = context.assets.open("fk_text_template.bin").use { it.readBytes() }
    val start = 17730
    val slot = 302
    val out = template.copyOf()
    java.util.Arrays.fill(out, start, start + slot, 0)
    val raw = text.toByteArray(Charsets.UTF_16LE)
    val n = minOf(raw.size, slot - 2) // 至少保留 2 字节 0 终止
    System.arraycopy(raw, 0, out, start, n)
    // 保持 UTF-16 字符边界，避免截断半个字符。
    if (n < raw.size && (n and 1) == 1) out[start + n - 1] = 0
    return out
}

private fun decodeProgramText(data: ByteArray): String {
    fun clean(s: String) = s.trim { it == '\u0000' || it == '\r' || it == '\n' || it == ' ' || it == '\t' }
    // FXD 节目包（55 55 02 03）里的文字是 UTF-16LE，二进制区同时混有大量位图数据，按可读长串提取。
    if (data.size > 48 && data[0] == 0x55.toByte() && data[1] == 0x55.toByte() && data[2] == 0x02.toByte()) {
        val out = ArrayList<String>()
        var i = 0
        val sb = StringBuilder()
        fun flush() {
            // 只接受成段的 UTF-16 文本（不少于 24 个字符），过滤二进制区里零散的伪字符噪声。
            if (sb.length >= 24) {
                val t = sb.toString().trim()
                val cjk = t.count { it.code in 0x4E00..0x9FFF }
                val ascii = t.count { it in ' '..'~' || it == '\n' }
                val looksJson = t.contains("openid") || t.contains("nickname") || (t.contains('{') && t.contains('}'))
                if (!looksJson && t.isNotBlank() && cjk >= 4 && ascii + cjk >= (t.length * 3) / 4) out.add(t)
            }
            sb.setLength(0)
        }
        while (i + 1 < data.size) {
            val lo = data[i].toInt() and 0xFF
            val hi = data[i + 1].toInt() and 0xFF
            val ch = lo or (hi shl 8)
            val ok = (hi == 0 && (lo == 10 || lo == 13 || lo in 32..126)) ||
                    (ch in 0x4E00..0x9FFF) || (ch in 0x3000..0x303F) || (ch in 0xFF00..0xFFEF)
            if (ok) {
                sb.append(if (ch == 10 || ch == 13) '\n' else ch.toChar())
                i += 2
            } else {
                flush(); i += 1
            }
        }
        flush()
        // 去掉相邻重复（扫描起点错位可能产生重影）和过短的噪声。
        val lines = out.distinct().joinToString("\n\n").trim()
        if (lines.isNotBlank()) return lines
    }
    val utf = String(data, Charsets.UTF_8)
    if (!utf.contains('\uFFFD')) return clean(utf).ifBlank { "（内容为空）" }
    val gb = runCatching { String(data, Charset.forName("GB18030")) }.getOrNull()
    if (!gb.isNullOrBlank()) return clean(gb).ifBlank { "（内容为空）" }
    return clean(utf).ifBlank { "（没有可显示的文本内容）" }
}

@Composable
fun LedDeviceScreen(ip: String, name: String, onBack: () -> Unit) {
    PageScaffold(title = name.ifBlank { ip }, onBack = onBack) {
        LedDeviceContent(ip = ip, name = name, onDisconnect = onBack)
        VSpace(20)
    }
}

@Composable
private fun LedDeviceContent(ip: String, name: String, onDisconnect: () -> Unit) {
    val scope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current
    val client = remember(ip) { FkClient(ip, network = FkDiscovery.wifiNetwork(context)) }
    val mainHandler = remember { android.os.Handler(android.os.Looper.getMainLooper()) }
    var conn by remember { mutableStateOf(LedConn.Connecting) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var info by remember { mutableStateOf<FkDeviceInfo?>(null) }
    var config by remember { mutableStateOf<FkConfig?>(null) }
    var actionMsg by remember { mutableStateOf<String?>(null) }
    var logText by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var reconnectTick by remember { mutableStateOf(0) }
    var programMsg by remember { mutableStateOf<String?>(null) }
    var readbackText by remember { mutableStateOf<String?>(null) }
    var sendText by remember { mutableStateOf("") }

    val colors = CouiPageDefaults.themeColors()
    fun refreshLog() { logText = client.logText() }
    DisposableEffect(client) {
        client.onDisconnected = {
            mainHandler.post {
                if (conn == LedConn.Ready) {
                    conn = LedConn.Failed
                    errorText = "设备已断开连接。请点击「重新连接并刷新」后再试。"
                    refreshLog()
                }
            }
        }
        onDispose { client.onDisconnected = null }
    }

    fun uploadBytes(bytes: ByteArray) {
        if (busy || bytes.isEmpty()) return
        if (!client.isConnected()) {
            conn = LedConn.Failed
            programMsg = "发送失败：连接已断开，请点击「重新连接并刷新」"
            return
        }
        busy = true
        programMsg = "正在发送：0 / ${bytes.size} 字节"
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    var lastPost = 0L
                    client.uploadProgramFile(bytes) { done, total ->
                        val now = System.currentTimeMillis()
                        if (now - lastPost > 80 || done >= total) {
                            lastPost = now
                            scope.launch { programMsg = "正在发送：$done / $total 字节" }
                        }
                    }
                    bytes.size
                }
            }
            busy = false
            programMsg = res.fold({ "发送完成：$it 字节" }, { "发送失败：${it.message}" })
            refreshLog()
        }
    }

    fun readbackContent() {
        if (busy) return
        if (!client.isConnected()) {
            conn = LedConn.Failed
            programMsg = "回读失败：连接已断开，请点击「重新连接并刷新」"
            return
        }
        busy = true
        programMsg = "正在查询文件长度…"
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val data = client.readProgramFile { done, total ->
                        scope.launch { programMsg = "正在回读：$done / $total 字节" }
                    }
                    decodeProgramText(data) to data.size
                }
            }
            busy = false
            result.fold({ (text, size) ->
                readbackText = text
                programMsg = "回读完成：$size 字节"
            }, { programMsg = "回读失败：${it.message}" })
            refreshLog()
        }
    }

    LaunchedEffect(reconnectTick) {
        conn = LedConn.Connecting
        errorText = null
        info = null
        config = null
        val ok = client.connect()
        if (!ok) {
            conn = LedConn.Failed
            errorText = "无法连接 $ip:5858。请确认手机已连上滚动屏的热点，并且设备已上电。"
            refreshLog()
            return@LaunchedEffect
        }
        client.ping()
        info = client.deviceInfo()
        config = client.readConfig()
        conn = LedConn.Ready
        refreshLog()
    }

    DisposableEffect(ip) { onDispose { client.close() } }

    fun runAction(msg: String, block: suspend () -> Boolean) {
        if (busy || conn != LedConn.Ready) return
        busy = true
        actionMsg = null
        scope.launch {
            val ok = withContext(Dispatchers.IO) { runCatching { block() }.getOrDefault(false) }
            busy = false
            actionMsg = if (ok) msg else "$msg 失败：设备未响应"
            refreshLog()
        }
    }
    fun toast(msg: String) { android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show() }

    val ready = conn == LedConn.Ready

    // 1. 屏幕控制
    Group(title = "屏幕控制", footer = actionMsg, colors = colors) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Button(
                modifier = Modifier.weight(1f), enabled = !busy && ready,
                style = CouiButtonStyle.Primary,
                onClick = { runAction("已发送「打开屏幕」") { client.setPower(true) } },
            ) {
                Text(text = "打开屏幕", kind = CouiTextKind.Button)
            }
            Button(
                modifier = Modifier.weight(1f), enabled = !busy && ready,
                onClick = { runAction("已发送「关闭屏幕」") { client.setPower(false) } },
            ) {
                Text(text = "关闭屏幕", kind = CouiTextKind.Button)
            }
        }
        Divider()
        Box(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
            Button(
                modifier = Modifier.fillMaxWidth(), enabled = !busy && ready,
                onClick = { runAction("已发送「校准时间」") { client.syncTime() } },
            ) {
                Text(text = "把设备时间校准为当前时间", kind = CouiTextKind.Button)
            }
        }
    }

    // 2. 显示内容
    Group(title = "显示内容", footer = programMsg, colors = colors) {
        if (readbackText != null) {
            GText(
                text = "回读内容",
                size = 13.sp,
                color = CouiTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
            )
            SelectionContainer {
                GText(
                    text = readbackText!!,
                    size = 13.sp,
                    lineHeight = 19.sp,
                    color = CouiTheme.colorScheme.onSurface,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                )
            }
            Divider()
        }
        Box(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            TextField(
                value = sendText,
                onValueChange = { sendText = it },
                enabled = ready && !busy,
                title = "发送内容",
                placeholder = "输入要发送到滚动屏的文字",
                minLines = 1,
                maxLines = 4,
            )
        }
        Divider()
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Button(
                modifier = Modifier.weight(1f),
                style = CouiButtonStyle.Primary,
                enabled = ready && !busy,
                onClick = { readbackContent() },
            ) {
                Text(text = if (busy) "处理中…" else "回读", kind = CouiTextKind.Button)
            }
            Button(
                modifier = Modifier.weight(1f),
                style = CouiButtonStyle.Primary,
                enabled = ready && !busy && sendText.isNotBlank(),
                onClick = {
                    if (sendText.isBlank()) {
                        toast("请输入要发送的内容")
                    } else {
                        val clipped = if (sendText.length > 150) sendText.take(150).also { toast("单条文字最多 150 字，已截断") } else sendText
                        val bytes = runCatching { buildTextProgram(context, clipped) }.getOrNull()
                        if (bytes == null) toast("节目模板读取失败") else uploadBytes(bytes)
                    }
                },
            ) {
                Text(text = "发送", kind = CouiTextKind.Button)
            }
        }
    }

    // 3. 操作
    Group(title = "操作", colors = colors) {
        Item(
            title = { RowTitle(if (conn == LedConn.Connecting) "正在连接…" else "重新连接并刷新") },
            enabled = conn != LedConn.Connecting && !busy,
            onClick = { reconnectTick++ },
        )
        Divider()
        Item(
            title = { RowTitle("断开连接") },
            onClick = { client.close(); onDisconnect() },
        )
    }

    // 4. 连接
    Group(title = "连接", colors = colors) {
        InfoRow("地址", "$ip : 5858")
        Divider()
        InfoRow(
            "状态",
            when (conn) {
                LedConn.Connecting -> "正在连接…"
                LedConn.Ready -> "已连接"
                LedConn.Failed -> "连接失败"
            },
        )
        if (errorText != null) {
            Divider()
            Text(
                text = errorText!!, kind = CouiTextKind.ItemSummary, color = Color(0xFFD14343),
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            )
        }
    }

    // 5. 设备信息
    Group(title = "设备信息", colors = colors) {
        val i = info
        if (i == null) {
            Item(title = { RowTitle(if (ready) "未读取到设备信息" else "连接后读取") })
        } else {
            InfoRow("硬件版本", i.hwVersion())
            Divider()
            InfoRow("软件版本", i.swVersion())
            Divider()
            InfoRow("卡片类型", "${i.cardType}")
            Divider()
            InfoRow("MAC", i.mac.ifBlank { "—" })
            Divider()
            InfoRow("参数", "a=${i.a} b=${i.b} c=${i.c} d=${i.d} e=${i.e}")
        }
    }

    // 6. 网络配置
    Group(title = "网络配置", colors = colors) {
        val c = config
        if (c == null) {
            Item(title = { RowTitle(if (ready) "未读取到网络配置" else "连接后读取") })
        } else {
            InfoRow("IP", c.ip.ifBlank { "—" })
            Divider()
            InfoRow("子网掩码", c.mask.ifBlank { "—" })
            Divider()
            InfoRow("网关", c.gateway.ifBlank { "—" })
            Divider()
            InfoRow("DNS", c.dns.ifBlank { "—" })
            Divider()
            InfoRow("DHCP", if (c.dhcp) "开启" else "关闭")
            Divider()
            InfoRow("端口", "${c.port}")
            Divider()
            InfoRow("WiFi 名称", c.wifiName.ifBlank { "—" })
            if (c.hasServer) {
                Divider()
                InfoRow("服务器", "${c.serverIp}:${c.serverPort}")
            }
            if (c.domain1.isNotBlank()) {
                Divider()
                InfoRow("域名 1", c.domain1)
            }
            if (c.domain2.isNotBlank()) {
                Divider()
                InfoRow("域名 2", c.domain2)
            }
        }
    }

    // 7. 通信日志
    Group(title = "通信日志", colors = colors) {
        GText(
            text = logText.ifBlank { "暂无日志" },
            size = 11.sp,
            color = CouiTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
        )
    }
}
