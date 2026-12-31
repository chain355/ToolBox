package com.guangmu.duo.multitts

import android.content.Context
import android.net.Uri
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.guangmu.duo.ui.AppMenu
import com.guangmu.duo.ui.GText
import com.guangmu.duo.ui.PillButton
import com.guangmu.duo.ui.RowSummary
import com.guangmu.duo.ui.RowTitle
import com.guangmu.duo.ui.SectionHint
import com.guangmu.duo.ui.VSpace
import com.guangmu.duo.ui.rememberPageScrollState
import com.itos.coui.radiobutton.RadioButton
import com.itos.coui.menu.CouiMenuItem
import com.itos.coui.menu.couiMenuAnchor
import com.itos.coui.menu.rememberCouiMenuAnchor
import com.itos.coui.button.Button
import com.itos.coui.button.CouiButtonStyle
import com.itos.coui.checkbox.Checkbox
import com.itos.coui.dialog.CouiDialogAction
import com.itos.coui.dialog.CouiDialogActionStyle
import com.itos.coui.dialog.Dialog
import com.itos.coui.layout.CouiPageDefaults
import com.itos.coui.layout.Divider
import com.itos.coui.layout.Group
import com.itos.coui.layout.Item
import com.itos.coui.layout.Scaffold
import com.itos.coui.slider.Slider
import com.itos.coui.switch.Switch
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text
import com.itos.coui.textfield.UnderlinedTextField
import com.itos.coui.theme.CouiTheme
import com.itos.coui.topappbar.TopAppBar
import com.itos.coui.topappbar.TopAppBarButton
import com.itos.coui.icon.Icon
import com.guangmu.duo.frame.SwitchRow
import com.itos.coui.icons.CouiIcons
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipInputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private enum class MttsPage(val title: String) {
    Home("MultiTTS"), Speakers("发音人管理"), Replace("编辑替换"), Roles("角色管理"),
    VoicePool("声音池"), Engines("引擎管理"), Settings("设置"), Logs("运行日志"), Help("使用帮助"),
}

private fun parseWav(wav: ByteArray): Quadruple<ByteArray, Int, Int, Int>? {
var pos = 12
var channels = 1; var sampleRate = 16000; var bits = 16; var dataOff = -1; var dataLen = 0
while (pos + 8 <= wav.size) {
    val id = String(wav, pos, 4, Charsets.US_ASCII)
    val len = (wav[pos + 4].toInt() and 0xFF) or ((wav[pos + 5].toInt() and 0xFF) shl 8) or
            ((wav[pos + 6].toInt() and 0xFF) shl 16) or ((wav[pos + 7].toInt() and 0xFF) shl 24)
    if (id == "fmt " && pos + 8 + 16 <= wav.size) {
        channels = ((wav[pos + 10].toInt() and 0xFF) or ((wav[pos + 11].toInt() and 0xFF) shl 8)).coerceAtLeast(1)
        sampleRate = (wav[pos + 12].toInt() and 0xFF) or ((wav[pos + 13].toInt() and 0xFF) shl 8) or
                ((wav[pos + 14].toInt() and 0xFF) shl 16) or ((wav[pos + 15].toInt() and 0xFF) shl 24)
        bits = ((wav[pos + 22].toInt() and 0xFF) or ((wav[pos + 23].toInt() and 0xFF) shl 8))
    } else if (id == "data") {
        dataOff = pos + 8
        dataLen = minOf(len, wav.size - dataOff)
        break
    }
    pos += 8 + len + (len and 1)
}
if (dataOff < 0 || dataLen <= 0) return null
return Quadruple(wav.copyOfRange(dataOff, dataOff + dataLen), sampleRate, channels, bits)
}

@Composable
fun MultiTtsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    MultiTtsStore.init(context)
    var page by remember { mutableStateOf(MttsPage.Home) }
    var forward by remember { mutableStateOf(true) }
    var speaking by remember { mutableStateOf(false) }
    var tts by remember { mutableStateOf<TextToSpeech?>(null) }
    var ttsReady by remember { mutableStateOf(false) }
    var moreExpanded by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }
    val moreAnchor = rememberCouiMenuAnchor()
    val scope = rememberCoroutineScope()
    val synthWaiters = remember { ConcurrentHashMap<String, CompletableDeferred<Boolean>>() }
    var playbackJob by remember { mutableStateOf<Job?>(null) }
    var playbackGen by remember { mutableStateOf(0) }

    fun toast(msg: String) = Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
    fun bgmName(uri: String): String = MultiTtsStore.displayNameFor(context, uri.toString())

    DisposableEffect(Unit) {
        val engine = TextToSpeech(context) { status ->
            ttsReady = status == TextToSpeech.SUCCESS
            if (ttsReady) {
                tts?.language = java.util.Locale.CHINA
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {}
                    override fun onDone(utteranceId: String?) { synthWaiters.remove(utteranceId)?.complete(true) }
                    @Deprecated("deprecated") override fun onError(utteranceId: String?) { synthWaiters.remove(utteranceId)?.complete(false) }
                    override fun onError(utteranceId: String?, errorCode: Int) { synthWaiters.remove(utteranceId)?.complete(false) }
                })
            }
        }
        tts = engine
        onDispose {
            playbackJob?.cancel()
            MicrosoftTts.cancel()
            MttsBgm.stop()
                        runCatching { engine.stop(); engine.shutdown() }
        }
    }

    suspend fun synthesizeSystemWav(sp: MttsSpeaker, text: String, rate: Float, pitch: Float, vol: Float, idx: Int): ByteArray {
        val engine = tts
        if (!ttsReady || engine == null) throw IllegalStateException("系统 TTS 尚未就绪")
        val uid = "mtts-${System.currentTimeMillis()}-${idx}"
        val file = File(context.cacheDir, "$uid.wav")
        val waiter = CompletableDeferred<Boolean>()
        synthWaiters[uid] = waiter
        try {
            val voices = engine.voices?.filter { !it.isNetworkConnectionRequired && (it.locale.language == "zh" || it.locale.language == "cmn") }?.sortedBy { it.name }.orEmpty()
            val paramVoice = Regex("(?:\"voice\"|voiceName)\\s*[:=]\\s*\"?([^\",}\\s]+)").find(sp.param)?.groupValues?.getOrNull(1)
            val chosenVoice = voices.firstOrNull { paramVoice != null && it.name.contains(paramVoice, ignoreCase = true) }
                ?: voices.takeIf { it.isNotEmpty() }?.get(idx % voices.size)
            val fallbackPitch = if (sp.pitch == 1f && sp.param.isBlank()) ((idx % 5) - 2) * 0.035f else 0f
            val spPitch = pitch + fallbackPitch
            val res = withContext(Dispatchers.Main) {
                runCatching {
                    engine.language = java.util.Locale.CHINA
                    if (chosenVoice != null) engine.voice = chosenVoice
                    engine.setSpeechRate(rate.coerceIn(0.3f, 3f))
                    engine.setPitch(spPitch.coerceIn(0.3f, 3f))
                    val params = android.os.Bundle().apply { putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, vol.coerceIn(0f, 1f)) }
                    engine.synthesizeToFile(text, params, file, uid)
                }.getOrDefault(TextToSpeech.ERROR)
            }
            if (res != TextToSpeech.SUCCESS) throw IllegalStateException("系统 TTS 无法合成音频")
            val ok = withTimeoutOrNull(30_000) { waiter.await() } ?: false
            if (!ok || !file.exists() || file.length() < 44) throw IllegalStateException("系统 TTS 合成失败或超时")
            return file.readBytes()
        } finally {
            synthWaiters.remove(uid)
            runCatching { file.delete() }
        }
    }

    fun speakText(raw: String) {
        val text = raw.trim()
        if (text.isEmpty()) { toast("请输入要朗读的文本"); return }
        val processed = MultiTtsStore.applyReplaces(text)
        // 角色规则把文本按行拆成多个朗读段，每一段使用该角色绑定的发音人（可跨微软离线/系统 TTS）
        val segments = MultiTtsStore.buildRoleSegments(processed)
        playbackJob?.cancel()
        MicrosoftTts.cancel()
        runCatching { tts?.stop() }
        val gen = ++playbackGen
        playbackJob = scope.launch {
            var error: String? = null
            try {
                speaking = true
                MicrosoftTts.resetCancel()
                MttsBgm.start(context)
                segments.forEachIndexed { idx, (sp, segText) ->
                    val rate = (MultiTtsStore.speed * if (MultiTtsStore.useSpeakerParams) sp.speed else 1f).coerceIn(0.3f, 3f)
                    val spVol = (MultiTtsStore.volume * if (MultiTtsStore.useSpeakerParams) sp.volume else 1f).coerceIn(0f, 2f)
                    val spPitch = (MultiTtsStore.pitch * if (MultiTtsStore.useSpeakerParams) sp.pitch else 1f).coerceIn(0.3f, 3f)
                    val isMs = sp.engine.equals("microsoft", ignoreCase = true)
                    if (isMs) {
                        if (!MultiTtsStore.hasMicrosoftModel(context, sp)) {
                            throw IllegalStateException("「${sp.name}」缺少微软离线模型，请重新导入语音包")
                        }
                        val pcm = withContext(Dispatchers.IO) {
                            MicrosoftTts.synthesize(context, sp, segText, rate, spPitch, spVol)
                        }
                        withContext(Dispatchers.IO) { MicrosoftTts.playPcm(pcm, 24000, 1, 16) }
                        MultiTtsStore.log("试听（微软离线）：${sp.name} 语速 ${"%.2f".format(rate)} 音调 ${"%.2f".format(spPitch)}｜$segText")
                    } else {
                        val wav = synthesizeSystemWav(sp, segText, rate, spPitch, spVol, idx)
                        val p = parseWav(wav) ?: throw IllegalStateException("无法解析系统 TTS 音频")
                        withContext(Dispatchers.IO) { MicrosoftTts.playPcm(p.first, p.second, p.third, p.fourth) }
                        MultiTtsStore.log("试听（系统 TTS）：${sp.name} 语速 ${"%.2f".format(rate)} 音调 ${"%.2f".format(spPitch)}｜$segText")
                    }
                }
            } catch (e: CancellationException) {
                // 用户主动停止
            } catch (e: Throwable) {
                error = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
                MultiTtsStore.log("试听失败：$error")
                com.guangmu.duo.LogBus.e("MultiTTS", "试听失败：${e.javaClass.name}: $error", e)
            } finally {
                withContext(NonCancellable + Dispatchers.Main) {
                    if (gen == playbackGen) {
                        speaking = false
                        MttsBgm.stop()
                        error?.let { toast("试听失败：$it") }
                    }
                }
            }
        }
    }
    fun stopSpeak() {
        playbackGen++
        playbackJob?.cancel(); playbackJob = null
        MicrosoftTts.cancel()
        runCatching { tts?.stop() }
        speaking = false
        MttsBgm.stop()
    }

    fun importZip(uri: Uri) {
        if (importing) { toast("正在导入，请稍候"); return }
        importing = true
        toast("正在导入语音包，请稍候…")
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    var cfg: String? = null
                    var eng: String? = null
                    var copied = 0
                    val base = File(context.filesDir, "microsoft")
                    base.mkdirs()
                    val basePath = base.canonicalPath + File.separator
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        ZipInputStream(input).use { zip ->
                            var entry = zip.nextEntry
                            while (entry != null) {
                                val name = entry.name.replace('\\', '/').trimStart('/')
                                if (!entry.isDirectory) {
                                    val fn = name.substringAfterLast('/')
                                    when {
                                        fn == "config.yaml" && name.count { it == '/' } <= 1 -> cfg = zip.readBytes().toString(Charsets.UTF_8)
                                        fn == "engines.yaml" && name.count { it == '/' } <= 1 -> eng = zip.readBytes().toString(Charsets.UTF_8)
                                        name.startsWith("microsoft/") && !name.contains("..") -> {
                                            val target = File(base, name.removePrefix("microsoft/"))
                                            if (target.canonicalPath.startsWith(basePath)) {
                                                target.parentFile?.mkdirs()
                                                target.outputStream().use { out -> zip.copyTo(out, 128 * 1024) }
                                                copied++
                                            }
                                        }
                                    }
                                }
                                zip.closeEntry()
                                entry = zip.nextEntry
                            }
                        }
                    } ?: throw IllegalStateException("无法读取压缩包")
                    if (cfg == null && copied == 0) throw IllegalStateException("压缩包内未找到 config.yaml")
                    cfg?.let { MultiTtsStore.importConfigYaml(it) }
                    eng?.let { MultiTtsStore.importConfigYaml(it) }
                    copied
                }
            }
            importing = false
            result.onSuccess { n ->
                val ms = MultiTtsStore.speakers.count { it.engine == "microsoft" && MultiTtsStore.hasMicrosoftModel(context, it) }
                MultiTtsStore.log("导入语音包：${uri.lastPathSegment ?: "zip"}，模型文件 $n 个，可用离线发音人 $ms 个")
                toast(if (n > 0) "语音包导入成功：已解压 $n 个模型文件，识别到 $ms 个微软离线发音人" else "配置导入成功")
            }.onFailure { e ->
                MultiTtsStore.log("导入语音包失败：${e.message}")
                toast("导入失败：${e.message}")
            }
        }
    }
    fun exportConfig(uri: Uri) {
        runCatching {
            context.contentResolver.openOutputStream(uri)?.use { it.write(MultiTtsStore.exportConfigYaml().toByteArray(Charsets.UTF_8)) }
            MultiTtsStore.log("导出配置：${uri.lastPathSegment ?: "config.yaml"}")
            toast("配置导出成功")
        }.onFailure { toast("导出失败：${it.message}") }
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) importZip(uri) }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/x-yaml")) { uri -> if (uri != null) exportConfig(uri) }
    val bgmLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            scope.launch {
                val tracks = withContext(Dispatchers.IO) {
                    val dir = File(context.filesDir, "bgm").apply { mkdirs() }
                    uris.mapNotNull { uri ->
                        runCatching {
                            val originalName = MultiTtsStore.displayNameFor(context, uri.toString())
                            val safe = originalName.replace('/', '_').replace("..", "_").take(60).ifBlank { "bgm" }
                            val target = File(dir, "bgm_${System.currentTimeMillis()}_${kotlin.math.abs(uri.hashCode())}_$safe")
                            context.contentResolver.openInputStream(uri)?.use { input ->
                                target.outputStream().use { out -> input.copyTo(out, 128 * 1024) }
                            } ?: error("无法读取背景音乐")
                            MttsBgmTrack(Uri.fromFile(target).toString(), originalName)
                        }.getOrNull()
                    }
                }
                var added = 0
                tracks.forEach { track ->
                    if (MultiTtsStore.bgmFiles.none { it.uri == track.uri }) {
                        MultiTtsStore.bgmFiles.add(track); added++
                    }
                }
                MultiTtsStore.bgmFile = MultiTtsStore.bgmFiles.firstOrNull()?.uri ?: ""
                MultiTtsStore.save()
                MultiTtsStore.log("添加背景音乐 $added 首")
                toast(if (added > 0) "已添加 $added 首背景音乐" else "未能添加背景音乐")
            }
        }
    }

    fun goHome() { if (page == MttsPage.Home) onBack() else { forward = false; page = MttsPage.Home } }
    fun openPage(target: MttsPage) { forward = true; page = target }
    BackHandler(enabled = page != MttsPage.Home) { forward = false; page = MttsPage.Home }
    val colors = CouiPageDefaults.themeColors()
    val transition: ContentTransform = if (forward) {
        (slideInHorizontally(tween(260, easing = FastOutSlowInEasing)) { it / 3 } + fadeIn(tween(260)))
            .togetherWith(slideOutHorizontally(tween(220, easing = FastOutSlowInEasing)) { -it / 5 } + fadeOut(tween(220)))
    } else {
        (slideInHorizontally(tween(260, easing = FastOutSlowInEasing)) { -it / 4 } + fadeIn(tween(260)))
            .togetherWith(slideOutHorizontally(tween(220, easing = FastOutSlowInEasing)) { it } + fadeOut(tween(220)))
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(text = page.title, kind = CouiTextKind.TopBar, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    TopAppBarButton(onClick = { goHome() }) {
                        Icon(imageVector = CouiIcons.Outlined.Back, contentDescription = "返回", modifier = Modifier.size(22.dp))
                    }
                },
                useCouiBlur = true,
                actions = {
                    if (page == MttsPage.Home) {
                        TopAppBarButton(modifier = Modifier.couiMenuAnchor(moreAnchor), onClick = { moreAnchor.open { moreExpanded = true } }) {
                            Icon(imageVector = CouiIcons.Outlined.More, contentDescription = "更多", modifier = Modifier.size(22.dp))
                        }
                    }
                },
            )
        },
    ) { padding ->
        // 顶栏高度放在滚动内容内部，页面内容才能滚到顶栏后方，供原生渐进模糊采样。
        val contentTopPadding = padding.calculateTopPadding()
        AnimatedContent(
            targetState = page,
            transitionSpec = { transition },
            label = "mtts-page",
            modifier = Modifier.fillMaxSize(),
        ) { current ->
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberPageScrollState("mtts:${current.name}"))
                    .padding(top = contentTopPadding)
                    .padding(bottom = 28.dp),
            ) {
                when (current) {
                    MttsPage.Home -> MttsHomePage(
                        onOpen = ::openPage, speechTextState = remember { mutableStateOf("欢迎使用 MultiTTS。点击试听，听听当前发音人的效果。") },
                        speaking = speaking, ttsReady = ttsReady, onSpeak = ::speakText, onStop = ::stopSpeak,
                        onImport = { importLauncher.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) },
                        onExport = { exportLauncher.launch("MultiTTS_config.yaml") },
                    )
                    MttsPage.Speakers -> SpeakersPage(onSpeak = ::speakText)
                    MttsPage.Replace -> ReplacePage()
                    MttsPage.Roles -> RolesPage()
                    MttsPage.VoicePool -> VoicePoolPage()
                    MttsPage.Engines -> EnginesPage()
                    MttsPage.Settings -> SettingsPage(
                        onPickBgm = { bgmLauncher.launch(arrayOf("audio/*")) }, bgmName = ::bgmName,
                        onOpenTtsSettings = { runCatching { context.startActivity(android.content.Intent("com.android.settings.TTS_SETTINGS")) }.onFailure { toast("无法打开系统语音设置") } },
                    )
                    MttsPage.Logs -> LogsPage()
                    MttsPage.Help -> HelpPage()
                }
            }
        }
    }
    AppMenu(
        expanded = moreExpanded,
        onDismissRequest = { moreExpanded = false },
        items = listOf(
            CouiMenuItem("import", "导入语音包"),
            CouiMenuItem("export", "导出配置"),
        ),
        onItemClick = { item ->
            moreExpanded = false
            if (item.value == "import") importLauncher.launch(arrayOf("application/zip", "application/octet-stream", "*/*"))
            else exportLauncher.launch("MultiTTS_config.yaml")
        },
        anchor = moreAnchor,
    )
}

@Composable
private fun MttsHomePage(
    onOpen: (MttsPage) -> Unit,
    speechTextState: androidx.compose.runtime.MutableState<String>,
    speaking: Boolean,
    ttsReady: Boolean,
    onSpeak: (String) -> Unit,
    onStop: () -> Unit,
    onImport: () -> Unit,
    onExport: () -> Unit,
) {
    val colors = CouiPageDefaults.themeColors()
    val ctx = LocalContext.current
    val sp = MultiTtsStore.currentSpeaker()
    val msReady = MultiTtsStore.hasMicrosoftModel(ctx, sp)
    val canSpeak = msReady || ttsReady
    VSpace(6)
    Group(title = "语音试听", footer = when {
        sp.engine.equals("microsoft", true) && msReady -> "当前发音人：${sp.name} · 使用微软离线引擎合成（${sp.code}）"
        sp.engine.equals("microsoft", true) -> "当前发音人：${sp.name} · 尚未找到离线模型，请重新导入语音包"
        ttsReady -> "当前发音人：${sp.name} · 使用系统 TTS 引擎合成"
        else -> "正在初始化系统 TTS…"
    }, colors = colors) {
        Box(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            UnderlinedTextField(
                value = speechTextState.value,
                onValueChange = { speechTextState.value = it },
                title = "朗读文本",
                placeholder = "输入要试听的文字，支持多行角色脚本",
                minLines = 3, maxLines = 7,
            )
        }
        Divider()
        Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
            ParamSlider("语速", MultiTtsStore.speed, 0.5f..2.5f) { MultiTtsStore.speed = it; MultiTtsStore.save() }
            ParamSlider("音量", MultiTtsStore.volume, 0f..1.5f) { MultiTtsStore.volume = it; MultiTtsStore.save() }
            ParamSlider("音调", MultiTtsStore.pitch, 0.5f..2.0f) { MultiTtsStore.pitch = it; MultiTtsStore.save() }
        }
        Divider()
        Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(Modifier.weight(1f), style = CouiButtonStyle.Primary,
                enabled = canSpeak, onClick = { onSpeak(speechTextState.value) }) {
                Text(text = if (speaking) "重新试听" else "试听", kind = CouiTextKind.Button)
            }
            Button(Modifier.weight(1f), style = CouiButtonStyle.Secondary, enabled = speaking, onClick = onStop) {
                Text(text = "停止", kind = CouiTextKind.Button)
            }
        }
    }
    VSpace(4)
    Group(title = "核心功能", colors = colors) {
        MttsNavRow("发音人管理", "共 ${MultiTtsStore.speakers.size} 个发音人 · 当前：${sp.name}") { onOpen(MttsPage.Speakers) }
        Divider()
        MttsNavRow("编辑替换", "纠正多音字与特殊读法 · ${MultiTtsStore.replaces.count { it.activate }}/${MultiTtsStore.replaces.size} 条启用") { onOpen(MttsPage.Replace) }
        Divider()
        MttsNavRow("角色管理", "识别角色文本并指定发音人 · ${MultiTtsStore.roles.size} 条规则") { onOpen(MttsPage.Roles) }
        Divider()
        MttsNavRow("声音池", "备选音色与角色配对 · ${MultiTtsStore.voiceItems.size} 个音色") { onOpen(MttsPage.VoicePool) }
        Divider()
        MttsNavRow("引擎管理", "本地与 HTTP 引擎 · ${MultiTtsStore.engines.size} 个引擎") { onOpen(MttsPage.Engines) }
    }
    VSpace(4)
    Group(title = "数据与设置", colors = colors) {
        MttsNavRow("设置", "参数、后台保活、本地配置、背景音乐") { onOpen(MttsPage.Settings) }
        Divider()
        MttsNavRow("运行日志", "${MultiTtsStore.logs.size} 条记录") { onOpen(MttsPage.Logs) }
        Divider()
        MttsNavRow("使用帮助", "导入语音包、替换规则与角色脚本格式说明") { onOpen(MttsPage.Help) }
    }
    VSpace(4)
    Group(title = "语音包", footer = "导入包含 config.yaml 的 zip 压缩包，自动合并引擎/发音人/替换/角色", colors = colors) {
        Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(Modifier.weight(1f), style = CouiButtonStyle.Primary, onClick = onImport) {
                Text(text = "导入语音包", kind = CouiTextKind.Button)
            }
            Button(Modifier.weight(1f), style = CouiButtonStyle.Secondary, onClick = onExport) {
                Text(text = "导出配置", kind = CouiTextKind.Button)
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(Modifier.weight(1f), style = CouiButtonStyle.Secondary, onClick = {
                MultiTtsStore.load(); MultiTtsStore.log("重新加载本地数据")
            }) {
                Text(text = "重载数据", kind = CouiTextKind.Button)
            }
            Button(Modifier.weight(1f), style = CouiButtonStyle.Secondary, onClick = {
                val keep = MultiTtsStore.speakers.first()
                MultiTtsStore.speakers.clear(); MultiTtsStore.speakers.add(keep)
                MultiTtsStore.currentSpeakerId = keep.id; MultiTtsStore.save(); MultiTtsStore.log("清理发音人完成")
            }) {
                Text(text = "清理发音人", kind = CouiTextKind.Button)
            }
        }
    }
}

@Composable
private fun ParamSlider(title: String, value: Float, range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            RowTitle(title)
            Spacer(Modifier.weight(1f))
            GText("%.2f".format(value), size = 13.sp, color = CouiTheme.colorScheme.onSurfaceVariant, fontFamily = FontFamily.Monospace)
        }
        Slider(modifier = Modifier.fillMaxWidth(), value = value.coerceIn(range.start, range.endInclusive), onValueChange = onChange, valueRange = range)
    }
}

@Composable
private fun MttsNavRow(title: String, summary: String, onClick: () -> Unit) {
    Item(
        onClick = onClick,
        title = { RowTitle(title) },
        summary = { RowSummary(summary) },
        trailing = {
            Icon(
                imageVector = CouiIcons.Outlined.Next,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = CouiTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
            )
        },
    )
}

@Composable
private fun SpeakersPage(onSpeak: (String) -> Unit) {
    val colors = CouiPageDefaults.themeColors()
    var editing by remember { mutableStateOf<MttsSpeaker?>(null) }
    var showAdd by remember { mutableStateOf(false) }
    var dialogVisible by remember { mutableStateOf(false) }
    SectionHint("点击发音人设为当前发音人；参数会与全局语速/音量/音调相乘")
    Group(title = "发音人（${MultiTtsStore.speakers.size}）", colors = colors) {
        MultiTtsStore.speakers.forEachIndexed { i, sp ->
            if (i > 0) Divider()
            val current = sp.id == MultiTtsStore.currentSpeakerId
            Item(
                onClick = { MultiTtsStore.currentSpeakerId = sp.id; MultiTtsStore.save() },
                title = { RowTitle(sp.name) },
                summary = { RowSummary(
                    if (sp.engine.equals("microsoft", true))
                        "${if (sp.gender == 0) "女声" else "男声"} · 微软离线${if (sp.code.isNotBlank()) " · ${sp.code}" else ""} · ${if (MultiTtsStore.hasMicrosoftModel(androidx.compose.ui.platform.LocalContext.current, sp)) "模型已就绪" else "未找到模型"}"
                    else "${if (sp.gender == 0) "女声" else "男声"} · ${sp.engine} · ${sp.locale} · 语速 ${sp.speed} 音调 ${sp.pitch}${if (sp.desc.isNotBlank()) " · ${sp.desc}" else ""}"
                ) },
                trailing = { RadioButton(selected = current) },
            )
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton("试听", {
                    MultiTtsStore.currentSpeakerId = sp.id; MultiTtsStore.save()
                    onSpeak("你好，我是${sp.name}。")
                }, Modifier.weight(1f))
                PillButton("编辑", { editing = sp; showAdd = false; dialogVisible = true }, Modifier.weight(1f))
                PillButton("删除", { MultiTtsStore.deleteSpeaker(sp.id) }, Modifier.weight(1f), enabled = MultiTtsStore.speakers.size > 1, textColor = androidx.compose.ui.graphics.Color(0xFFE53935))
            }
        }
    }
    VSpace(8)
    Box(Modifier.padding(horizontal = 16.dp)) { PillButton("新增发音人", { editing = null; showAdd = true; dialogVisible = true }, Modifier.fillMaxWidth(), primary = true) }
    VSpace(8)
    Group(title = "参数说明", colors = colors) {
        Info("微软离线语音包", "导入 MultiTTS 格式 zip 后，microsoft/ 目录下的模型会解压到应用私有目录，试听时由内置微软嵌入式 SDK 合成")
        Divider(); Info("其他发音人", "未绑定离线模型的发音人由系统 TTS 引擎合成；角色规则可为不同角色指定不同发音人分段朗读")
    }
    SpeakerEditDialog(sp = if (showAdd) null else editing, visible = dialogVisible, onDismiss = { dialogVisible = false }, onSave = { nu ->
        val old = if (showAdd) null else editing
        if (old == null) MultiTtsStore.speakers.add(nu) else {
            val idx = MultiTtsStore.speakers.indexOfFirst { it.id == old.id }
            if (idx >= 0) MultiTtsStore.speakers[idx] = nu
        }
        MultiTtsStore.save(); MultiTtsStore.log("保存发音人：${nu.name}")
        dialogVisible = false
    })
}

@Composable
private fun SpeakerEditDialog(sp: MttsSpeaker?, visible: Boolean, onDismiss: () -> Unit, onSave: (MttsSpeaker) -> Unit) {
    var name by remember(sp) { mutableStateOf(sp?.name ?: "") }
    var desc by remember(sp) { mutableStateOf(sp?.desc ?: "") }
    var engine by remember(sp) { mutableStateOf(sp?.engine ?: "system") }
    var locale by remember(sp) { mutableStateOf(sp?.locale ?: "zh-CN") }
    var param by remember(sp) { mutableStateOf(sp?.param ?: "") }
    var code by remember(sp) { mutableStateOf(sp?.code ?: "") }
    var male by remember(sp) { mutableStateOf((sp?.gender ?: 0) == 1) }
    var online by remember(sp) { mutableStateOf((sp?.type ?: 0) == 1) }
    var speed by remember(sp) { mutableStateOf(sp?.speed ?: 1f) }
    var pitch by remember(sp) { mutableStateOf(sp?.pitch ?: 1f) }
    var volume by remember(sp) { mutableStateOf(sp?.volume ?: 1f) }
    LaunchedEffect(visible) {
        if (visible) {
            name = sp?.name ?: ""; desc = sp?.desc ?: ""; engine = sp?.engine ?: "system"
            locale = sp?.locale ?: "zh-CN"; param = sp?.param ?: ""; code = sp?.code ?: ""
            male = (sp?.gender ?: 0) == 1; online = (sp?.type ?: 0) == 1
            speed = sp?.speed ?: 1f; pitch = sp?.pitch ?: 1f; volume = sp?.volume ?: 1f
        }
    }
    Dialog(
        visible = visible, onDismissRequest = onDismiss, title = if (sp == null) "新增发音人" else "编辑发音人",
        confirmAction = CouiDialogAction("保存", {
            if (name.isNotBlank()) onSave(MttsSpeaker(
                id = sp?.id ?: java.util.UUID.randomUUID().toString(), name = name.trim(), engine = engine.trim().ifBlank { "system" },
                locale = locale.trim().ifBlank { "zh-CN" }, gender = if (male) 1 else 0, speed = speed, volume = volume, pitch = pitch,
                type = if (online) 1 else 0, code = code.trim(), param = param.trim(), desc = desc.trim()))
        }, style = CouiDialogActionStyle.Primary),
        dismissAction = CouiDialogAction("取消", onDismiss),
    ) {
        UnderlinedTextField(value = name, onValueChange = { name = it }, title = "名称", placeholder = "如 晓晓", minLines = 1, maxLines = 1)
        VSpace(6)
        UnderlinedTextField(value = desc, onValueChange = { desc = it }, title = "描述", placeholder = "音色特点", minLines = 1, maxLines = 2)
        VSpace(6)
        UnderlinedTextField(value = engine, onValueChange = { engine = it }, title = "所属引擎 code", placeholder = "system", minLines = 1, maxLines = 1)
        VSpace(6)
        UnderlinedTextField(value = locale, onValueChange = { locale = it }, title = "语言 locale", placeholder = "zh-CN", minLines = 1, maxLines = 1)
        VSpace(6)
        UnderlinedTextField(value = code, onValueChange = { code = it }, title = "离线模型代码 code", placeholder = "微软离线如 zh-CN-XiaoxiaoNeural", minLines = 1, maxLines = 1)
        VSpace(6)
        UnderlinedTextField(value = param, onValueChange = { param = it }, title = "合成参数 param", placeholder = "可选", minLines = 1, maxLines = 2)
        VSpace(4)
        SwitchRow("男声", male) { male = it }
        SwitchRow("在线发音人", online) { online = it }
        Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            Column(Modifier.fillMaxWidth()) {
                ParamSlider("发音人语速", speed, 0.5f..2.5f) { speed = it }
                ParamSlider("发音人音调", pitch, 0.5f..2.0f) { pitch = it }
                ParamSlider("发音人音量", volume, 0f..1.5f) { volume = it }
            }
        }
    }
}

@Composable
private fun ReplacePage() {
    val colors = CouiPageDefaults.themeColors()
    var editing by remember { mutableStateOf<MttsReplace?>(null) }
    var showAdd by remember { mutableStateOf(false) }
    var dialogVisible by remember { mutableStateOf(false) }
    var test by remember { mutableStateOf("") }
    var result by remember { mutableStateOf("") }
    SectionHint("替换规则在朗读前按顺序应用；支持普通文本与正则表达式")
    Group(title = "替换测试", colors = colors) {
        Box(Modifier.padding(16.dp)) {
            UnderlinedTextField(value = test, onValueChange = { test = it }, title = "原文", placeholder = "输入一段文字测试替换结果", minLines = 1, maxLines = 3)
        }
        Divider()
        Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(Modifier.weight(1f), style = CouiButtonStyle.Primary, onClick = { result = MultiTtsStore.applyReplaces(test) }) {
                Text(text = "执行替换", kind = CouiTextKind.Button)
            }
            Button(Modifier.weight(1f), style = CouiButtonStyle.Secondary, onClick = { test = ""; result = "" }) {
                Text(text = "清空", kind = CouiTextKind.Button)
            }
        }
        if (result.isNotBlank()) { Divider(); Info("替换结果", result) }
    }
    VSpace(4)
    Group(title = "替换规则（${MultiTtsStore.replaces.size}）", colors = colors) {
        if (MultiTtsStore.replaces.isEmpty()) Info("暂无规则", "点击下方按钮添加朗读替换")
        MultiTtsStore.replaces.forEachIndexed { i, r ->
            if (i > 0) Divider()
            Item(
                title = { RowTitle(r.name.ifBlank { r.source }) },
                summary = { RowSummary("${if (r.regex) "正则" else "文本"} · ${r.source} → ${r.target} · 分组 ${r.group}") },
                trailing = {
                    Box(Modifier.height(28.dp), contentAlignment = Alignment.Center) {
                        Switch(checked = r.activate, onCheckedChange = { r.activate = it; MultiTtsStore.save() })
                    }
                },
            )
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton("编辑", { editing = r; showAdd = false; dialogVisible = true }, Modifier.weight(1f))
                PillButton("删除", { MultiTtsStore.replaces.remove(r); MultiTtsStore.save(); MultiTtsStore.log("删除替换规则：${r.name}") }, Modifier.weight(1f))
            }
        }
    }
    VSpace(8)
    Box(Modifier.padding(horizontal = 16.dp)) { PillButton("新增替换规则", { editing = null; showAdd = true; dialogVisible = true }, Modifier.fillMaxWidth(), primary = true) }
    ReplaceEditDialog(if (showAdd) null else editing, dialogVisible, { dialogVisible = false }) {
        val old = if (showAdd) null else editing
        if (old == null) MultiTtsStore.replaces.add(it) else {
            val idx = MultiTtsStore.replaces.indexOfFirst { x -> x.id == old.id }; if (idx >= 0) MultiTtsStore.replaces[idx] = it
        }
        MultiTtsStore.save(); MultiTtsStore.log("保存替换规则：${it.name}")
        dialogVisible = false
    }
}

@Composable
private fun ReplaceEditDialog(r0: MttsReplace?, visible: Boolean, onDismiss: () -> Unit, onSave: (MttsReplace) -> Unit) {
    var name by remember(r0) { mutableStateOf(r0?.name ?: "") }
    var source by remember(r0) { mutableStateOf(r0?.source ?: "") }
    var target by remember(r0) { mutableStateOf(r0?.target ?: "") }
    var group by remember(r0) { mutableStateOf(r0?.group ?: "默认") }
    var regex by remember(r0) { mutableStateOf(r0?.regex ?: false) }
    LaunchedEffect(visible) {
        if (visible) {
            name = r0?.name ?: ""; source = r0?.source ?: ""; target = r0?.target ?: ""
            group = r0?.group ?: "默认"; regex = r0?.regex ?: false
        }
    }
    Dialog(visible = visible, onDismissRequest = onDismiss, title = if (r0 == null) "新增替换规则" else "编辑替换规则",
        confirmAction = CouiDialogAction("保存", {
            if (source.isNotBlank()) onSave(MttsReplace(id = r0?.id ?: java.util.UUID.randomUUID().toString(), name = name.trim().ifBlank { source },
                source = source, target = target, group = group.trim().ifBlank { "默认" }, regex = regex, activate = r0?.activate ?: true))
        }, style = CouiDialogActionStyle.Primary),
        dismissAction = CouiDialogAction("取消", onDismiss)) {
        UnderlinedTextField(value = name, onValueChange = { name = it }, title = "规则名称", placeholder = "如 重庆读音", minLines = 1, maxLines = 1)
        VSpace(6)
        UnderlinedTextField(value = source, onValueChange = { source = it }, title = "原文 / 正则", placeholder = "要被替换的内容", minLines = 1, maxLines = 3)
        VSpace(6)
        UnderlinedTextField(value = target, onValueChange = { target = it }, title = "替换为", placeholder = "希望朗读的内容", minLines = 1, maxLines = 3)
        VSpace(6)
        UnderlinedTextField(value = group, onValueChange = { group = it }, title = "分组", placeholder = "默认", minLines = 1, maxLines = 1)
        VSpace(4)
        SwitchRow("使用正则表达式", regex) { regex = it }
    }
}

@Composable
private fun RolesPage() {
    val colors = CouiPageDefaults.themeColors()
    var editing by remember { mutableStateOf<MttsRole?>(null) }
    var showAdd by remember { mutableStateOf(false) }
    var dialogVisible by remember { mutableStateOf(false) }
    var script by remember { mutableStateOf("旁白：今天的天气真不错。\n小明：那我们出去走走吧！") }
    var parsed by remember { mutableStateOf<List<Triple<String, String, String>>>(emptyList()) }
    SectionHint("每行形如「角色名：台词」；角色规则的正则匹配行时套用指定发音人")
    Group(title = "角色分析测试", colors = colors) {
        Box(Modifier.padding(16.dp)) {
            UnderlinedTextField(value = script, onValueChange = { script = it }, title = "角色脚本", placeholder = "每行以 角色名：台词 格式输入", minLines = 3, maxLines = 6)
        }
        Divider()
        Box(Modifier.padding(16.dp)) { PillButton("分析角色", { parsed = MultiTtsStore.buildRoleScript(MultiTtsStore.applyReplaces(script)) }, Modifier.fillMaxWidth(), primary = true) }
        parsed.forEach { (role, content, voice) -> Divider(); Info("$role → $voice", content) }
    }
    VSpace(4)
    Group(title = "角色规则（${MultiTtsStore.roles.size}）", colors = colors) {
        if (MultiTtsStore.roles.isEmpty()) Info("暂无角色规则", "添加规则可把指定角色绑定到发音人")
        MultiTtsStore.roles.forEachIndexed { i, r ->
            if (i > 0) Divider()
            Item(title = { RowTitle(r.name.ifBlank { "未命名角色" }) },
                summary = { RowSummary("匹配：${r.regex.ifBlank { "—" }} · 发音人：${r.speakerName.ifBlank { "未指定" }} · ${if (r.activate) "已启用" else "已停用"}") },
                trailing = { Box(Modifier.height(28.dp), contentAlignment = Alignment.Center) { Switch(checked = r.activate, onCheckedChange = { r.activate = it; MultiTtsStore.save() }) } })
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton("编辑", { editing = r; showAdd = false; dialogVisible = true }, Modifier.weight(1f))
                PillButton("删除", { MultiTtsStore.roles.remove(r); MultiTtsStore.save(); MultiTtsStore.log("删除角色规则：${r.name}") }, Modifier.weight(1f))
            }
        }
    }
    VSpace(8)
    Box(Modifier.padding(horizontal = 16.dp)) { PillButton("新增角色规则", { editing = null; showAdd = true; dialogVisible = true }, Modifier.fillMaxWidth(), primary = true) }
    RoleEditDialog(if (showAdd) null else editing, dialogVisible, { dialogVisible = false }) {
        val old = if (showAdd) null else editing
        if (old == null) MultiTtsStore.roles.add(it) else {
            val idx = MultiTtsStore.roles.indexOfFirst { x -> x.id == old.id }; if (idx >= 0) MultiTtsStore.roles[idx] = it
        }
        MultiTtsStore.save(); MultiTtsStore.log("保存角色规则：${it.name}")
        dialogVisible = false
    }
}

@Composable
private fun RoleEditDialog(r0: MttsRole?, visible: Boolean, onDismiss: () -> Unit, onSave: (MttsRole) -> Unit) {
    var name by remember(r0) { mutableStateOf(r0?.name ?: "") }
    var regex by remember(r0) { mutableStateOf(r0?.regex ?: "") }
    var speaker by remember(r0) { mutableStateOf(r0?.speakerName ?: "") }
    var group by remember(r0) { mutableStateOf(r0?.group ?: "默认") }
    var before by remember(r0) { mutableStateOf(r0?.matchBefore ?: true) }
    var after by remember(r0) { mutableStateOf(r0?.matchAfter ?: true) }
    var spMenu by remember { mutableStateOf(false) }
    val spAnchor = rememberCouiMenuAnchor()
    LaunchedEffect(visible) {
        if (visible) {
            name = r0?.name ?: ""; regex = r0?.regex ?: ""; speaker = r0?.speakerName ?: ""
            group = r0?.group ?: "默认"; before = r0?.matchBefore ?: true; after = r0?.matchAfter ?: true
            spMenu = false
        }
    }
    Dialog(visible = visible, onDismissRequest = onDismiss, title = if (r0 == null) "新增角色规则" else "编辑角色规则",
        confirmAction = CouiDialogAction("保存", {
            if (name.isNotBlank()) {
                val sp = MultiTtsStore.speakers.firstOrNull { it.name == speaker.trim() || it.id == speaker.trim() }
                onSave(MttsRole(id = r0?.id ?: java.util.UUID.randomUUID().toString(), name = name.trim(), regex = regex.trim(),
                    speakerId = sp?.id ?: "", speakerName = sp?.name ?: speaker.trim(), group = group.trim().ifBlank { "默认" },
                    mode = 2, activate = r0?.activate ?: true, matchBefore = before, matchAfter = after))
            }
        }, style = CouiDialogActionStyle.Primary), dismissAction = CouiDialogAction("取消", onDismiss)) {
        UnderlinedTextField(value = name, onValueChange = { name = it }, title = "角色名称", placeholder = "如 小明", minLines = 1, maxLines = 1)
        VSpace(6)
        UnderlinedTextField(value = regex, onValueChange = { regex = it }, title = "匹配正则", placeholder = "如 ^小明[：:]", minLines = 1, maxLines = 2)
        VSpace(6)
        Box {
            Item(modifier = Modifier.couiMenuAnchor(spAnchor), title = { RowTitle("指定发音人") },
                trailing = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        GText(speaker.ifBlank { "未指定" }, size = 14.sp, color = CouiTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.size(2.dp))
                        Icon(imageVector = CouiIcons.Outlined.Popup, contentDescription = null, modifier = Modifier.size(18.dp),
                            tint = CouiTheme.colorScheme.onSurfaceVariant)
                    }
                },
                onClick = { spAnchor.open { spMenu = true } })
            AppMenu(expanded = spMenu, onDismissRequest = { spMenu = false },
                items = MultiTtsStore.speakers.map { CouiMenuItem(it.id, it.name, selected = it.name == speaker || it.id == speaker) },
                onItemClick = { item ->
                    spMenu = false
                    speaker = MultiTtsStore.speakers.firstOrNull { it.id == item.value }?.name ?: item.value
                }, anchor = spAnchor)
        }
        VSpace(6)
        UnderlinedTextField(value = group, onValueChange = { group = it }, title = "分组", placeholder = "默认", minLines = 1, maxLines = 1)
        VSpace(4)
        SwitchRow("向前匹配上下文", before) { before = it }
        SwitchRow("向后匹配上下文", after) { after = it }
    }
}

@Composable
private fun VoicePoolPage() {
    val colors = CouiPageDefaults.themeColors()
    var itemEdit by remember { mutableStateOf<MttsVoiceItem?>(null) }
    var showItemAdd by remember { mutableStateOf(false) }
    var itemVisible by remember { mutableStateOf(false) }
    var pairEdit by remember { mutableStateOf<MttsVoicePair?>(null) }
    var showPairAdd by remember { mutableStateOf(false) }
    var pairVisible by remember { mutableStateOf(false) }
    SectionHint("声音池保存备选音色；角色配对把人物名称映射到指定音色")
    Group(title = "音色条目（${MultiTtsStore.voiceItems.size}）", colors = colors) {
        MultiTtsStore.voiceItems.forEachIndexed { i, v ->
            androidx.compose.runtime.key(v.id) {
                if (i > 0) Divider()
                Item(title = { RowTitle(v.name.ifBlank { v.value }) }, summary = { RowSummary("值：${v.value} · 分组：${v.group}") },
                    trailing = {
                        Box(Modifier.height(28.dp), contentAlignment = Alignment.Center) {
                            Checkbox(checked = v.activate)
                        }
                    },
                    onClick = { v.activate = !v.activate; MultiTtsStore.save() })
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillButton("启停", { v.activate = !v.activate; MultiTtsStore.save() }, Modifier.weight(1f))
                    PillButton("编辑", { itemEdit = v; showItemAdd = false; itemVisible = true }, Modifier.weight(1f))
                    PillButton("删除", { MultiTtsStore.voiceItems.remove(v); MultiTtsStore.save() }, Modifier.weight(1f))
                }
            }
        }
    }
    VSpace(8)
    Box(Modifier.padding(horizontal = 16.dp)) { PillButton("新增音色", { itemEdit = null; showItemAdd = true; itemVisible = true }, Modifier.fillMaxWidth(), primary = true) }
    VSpace(8)
    Group(title = "角色配对（${MultiTtsStore.voicePairs.size}）", colors = colors) {
        if (MultiTtsStore.voicePairs.isEmpty()) Info("暂无配对", "可把角色人物绑定到声音池中的音色")
        MultiTtsStore.voicePairs.forEachIndexed { i, p ->
            if (i > 0) Divider()
            Item(title = { RowTitle("${p.person} → ${p.voice}") }, summary = { RowSummary("角色配对") })
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton("编辑", { pairEdit = p; showPairAdd = false; pairVisible = true }, Modifier.weight(1f))
                PillButton("删除", { MultiTtsStore.voicePairs.remove(p); MultiTtsStore.save() }, Modifier.weight(1f))
            }
        }
    }
    VSpace(8)
    Box(Modifier.padding(horizontal = 16.dp)) { PillButton("新增角色配对", { pairEdit = null; showPairAdd = true; pairVisible = true }, Modifier.fillMaxWidth(), primary = true) }
    val oldItem = if (showItemAdd) null else itemEdit
    TwoFieldDialog(
        title = if (oldItem == null) "新增音色" else "编辑音色",
        labels = listOf("音色名称" to (oldItem?.name ?: ""), "音色值 / 标识" to (oldItem?.value ?: ""), "分组" to (oldItem?.group ?: "默认声音池")),
        visible = itemVisible,
        onSave = { vals ->
            val nv = MttsVoiceItem(id = oldItem?.id ?: java.util.UUID.randomUUID().toString(), name = vals[0].trim(), value = vals[1].trim(), group = vals[2].trim().ifBlank { "默认声音池" }, activate = oldItem?.activate ?: true)
            if (oldItem == null) MultiTtsStore.voiceItems.add(nv) else { val idx = MultiTtsStore.voiceItems.indexOfFirst { it.id == oldItem.id }; if (idx >= 0) MultiTtsStore.voiceItems[idx] = nv }
            MultiTtsStore.save(); itemVisible = false
        },
        onDismiss = { itemVisible = false },
    )
    val oldPair = if (showPairAdd) null else pairEdit
    TwoFieldDialog(
        title = if (oldPair == null) "新增角色配对" else "编辑角色配对",
        labels = listOf("角色人物" to (oldPair?.person ?: ""), "绑定音色" to (oldPair?.voice ?: "")),
        visible = pairVisible,
        onSave = { vals ->
            val nv = MttsVoicePair(id = oldPair?.id ?: java.util.UUID.randomUUID().toString(), person = vals[0].trim(), voice = vals[1].trim())
            if (oldPair == null) MultiTtsStore.voicePairs.add(nv) else { val idx = MultiTtsStore.voicePairs.indexOfFirst { it.id == oldPair.id }; if (idx >= 0) MultiTtsStore.voicePairs[idx] = nv }
            MultiTtsStore.save(); pairVisible = false
        },
        onDismiss = { pairVisible = false },
    )
}

@Composable
private fun TwoFieldDialog(title: String, labels: List<Pair<String, String>>, visible: Boolean, onSave: (List<String>) -> Unit, onDismiss: () -> Unit) {
    val values = remember { mutableStateListOf<String>() }
    LaunchedEffect(visible) {
        if (visible) { values.clear(); labels.forEach { values.add(it.second) } }
    }
    Dialog(visible = visible, onDismissRequest = onDismiss, title = title,
        confirmAction = CouiDialogAction("保存", { if (values.firstOrNull()?.isNotBlank() == true) onSave(values.toList()) }, style = CouiDialogActionStyle.Primary),
        dismissAction = CouiDialogAction("取消", onDismiss)) {
        labels.forEachIndexed { i, p ->
            if (i > 0) VSpace(6)
            UnderlinedTextField(value = values[i], onValueChange = { values[i] = it }, title = p.first, minLines = 1, maxLines = 2)
        }
    }
}

@Composable
private fun EnginesPage() {
    val colors = CouiPageDefaults.themeColors()
    var editing by remember { mutableStateOf<MttsEngine?>(null) }
    var showAdd by remember { mutableStateOf(false) }
    var dialogVisible by remember { mutableStateOf(false) }
    SectionHint("本地引擎使用系统 TTS；HTTP 引擎保存地址、请求参数和请求头，供语音包扩展使用")
    Group(title = "引擎（${MultiTtsStore.engines.size}）", colors = colors) {
        MultiTtsStore.engines.forEachIndexed { i, e ->
            if (i > 0) Divider()
            Item(title = { RowTitle(e.name.ifBlank { e.code }) },
                summary = { RowSummary("code: ${e.code} · ${e.type}${if (e.url.isNotBlank()) " · ${e.url}" else ""}${if (e.note.isNotBlank()) "\n${e.note}" else ""}") })
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton("设为默认", { MultiTtsStore.defaultEngine = e.code; MultiTtsStore.save() }, Modifier.weight(1f))
                PillButton("编辑", { editing = e; showAdd = false; dialogVisible = true }, Modifier.weight(1f))
                PillButton("删除", { if (MultiTtsStore.engines.size > 1) { MultiTtsStore.engines.remove(e); MultiTtsStore.save() } }, Modifier.weight(1f), enabled = MultiTtsStore.engines.size > 1)
            }
        }
    }
    VSpace(8)
    Box(Modifier.padding(horizontal = 16.dp)) { PillButton("新增引擎", { editing = null; showAdd = true; dialogVisible = true }, Modifier.fillMaxWidth(), primary = true) }
    EngineEditDialog(if (showAdd) null else editing, dialogVisible, { dialogVisible = false }) { nu ->
        val old = if (showAdd) null else editing
        if (old == null) MultiTtsStore.engines.add(nu) else { val idx = MultiTtsStore.engines.indexOfFirst { it.id == old.id }; if (idx >= 0) MultiTtsStore.engines[idx] = nu }
        MultiTtsStore.save(); MultiTtsStore.log("保存引擎：${nu.name}"); dialogVisible = false
    }
}

@Composable
private fun EngineEditDialog(e0: MttsEngine?, visible: Boolean, onDismiss: () -> Unit, onSave: (MttsEngine) -> Unit) {
    var code by remember(e0) { mutableStateOf(e0?.code ?: "") }
    var name by remember(e0) { mutableStateOf(e0?.name ?: "") }
    var type by remember(e0) { mutableStateOf(e0?.type ?: "http") }
    var url by remember(e0) { mutableStateOf(e0?.url ?: "") }
    var param by remember(e0) { mutableStateOf(e0?.param ?: "") }
    var header by remember(e0) { mutableStateOf(e0?.header ?: "") }
    var note by remember(e0) { mutableStateOf(e0?.note ?: "") }
    LaunchedEffect(visible) {
        if (visible) {
            code = e0?.code ?: ""; name = e0?.name ?: ""; type = e0?.type ?: "http"
            url = e0?.url ?: ""; param = e0?.param ?: ""; header = e0?.header ?: ""; note = e0?.note ?: ""
        }
    }
    Dialog(visible = visible, onDismissRequest = onDismiss, title = if (e0 == null) "新增引擎" else "编辑引擎",
        confirmAction = CouiDialogAction("保存", {
            if (code.isNotBlank() && name.isNotBlank()) onSave(MttsEngine(id = e0?.id ?: java.util.UUID.randomUUID().toString(),
                code = code.trim(), name = name.trim(), type = type.trim().ifBlank { "http" }, url = url.trim(), param = param.trim(), header = header.trim(), note = note.trim()))
        }, style = CouiDialogActionStyle.Primary), dismissAction = CouiDialogAction("取消", onDismiss)) {
        UnderlinedTextField(value = code, onValueChange = { code = it }, title = "引擎 code", placeholder = "唯一标识", minLines = 1, maxLines = 1); VSpace(6)
        UnderlinedTextField(value = name, onValueChange = { name = it }, title = "引擎名称", minLines = 1, maxLines = 1); VSpace(6)
        UnderlinedTextField(value = type, onValueChange = { type = it }, title = "类型", placeholder = "local / http / edge / azure", minLines = 1, maxLines = 1); VSpace(6)
        UnderlinedTextField(value = url, onValueChange = { url = it }, title = "请求 URL", placeholder = "HTTP 引擎地址", minLines = 1, maxLines = 2); VSpace(6)
        UnderlinedTextField(value = header, onValueChange = { header = it }, title = "请求头", placeholder = "JSON 或 key: value", minLines = 1, maxLines = 3); VSpace(6)
        UnderlinedTextField(value = param, onValueChange = { param = it }, title = "参数 param", placeholder = "JSON 配置", minLines = 1, maxLines = 3); VSpace(6)
        UnderlinedTextField(value = note, onValueChange = { note = it }, title = "备注", minLines = 1, maxLines = 2)
    }
}

@Composable
private fun SettingsPage(onPickBgm: () -> Unit, bgmName: (String) -> String, onOpenTtsSettings: () -> Unit) {
    val colors = CouiPageDefaults.themeColors()
    Group(title = "播放设置", colors = colors) {
        SwitchRow("启用通知保活", MultiTtsStore.keepAlive) { MultiTtsStore.keepAlive = it; MultiTtsStore.save() }
        Divider(); SwitchRow("使用本地配置", MultiTtsStore.localConfig) { MultiTtsStore.localConfig = it; MultiTtsStore.save() }
        Divider(); SwitchRow("应用发音人自带参数", MultiTtsStore.useSpeakerParams) { MultiTtsStore.useSpeakerParams = it; MultiTtsStore.save() }
        Divider(); SwitchRow("转发服务", MultiTtsStore.forwardService) { MultiTtsStore.forwardService = it; MultiTtsStore.save() }
    }
    VSpace(4)
    Group(title = "背景音乐（随机播放）", footer = "添加多首背景音乐后，试听时会随机选择并依次播放", colors = colors) {
        SwitchRow("试听时播放背景音乐", MultiTtsStore.backgroundMusic) { MultiTtsStore.backgroundMusic = it; MultiTtsStore.save() }
        Divider()
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            ParamSlider("背景音乐音量", MultiTtsStore.bgmVolume, 0f..1f) { MultiTtsStore.bgmVolume = it; MultiTtsStore.save() }
        }
        Divider()
        if (MultiTtsStore.bgmFiles.isEmpty()) {
            Info("背景音乐列表", "还没有添加背景音乐")
        } else {
            MultiTtsStore.bgmFiles.forEachIndexed { i, bgm ->
                if (i > 0) Divider()
                Item(
                    title = { RowTitle(bgm.name) },
                    summary = { RowSummary("背景音乐 ${i + 1}") },
                    trailing = {
                        Box(Modifier.height(32.dp), contentAlignment = Alignment.Center) {
                            PillButton("删除", {
                                MultiTtsStore.bgmFiles.remove(bgm)
                                MultiTtsStore.bgmFile = MultiTtsStore.bgmFiles.firstOrNull()?.uri ?: ""
                                if (MultiTtsStore.bgmFiles.isEmpty()) MultiTtsStore.backgroundMusic = false
                                MultiTtsStore.save(); MttsBgm.stop(); MultiTtsStore.log("删除背景音乐：${bgm.name}")
                            }, textColor = androidx.compose.ui.graphics.Color(0xFFE53935))
                        }
                    },
                )
            }
        }
        Divider()
        Box(Modifier.padding(16.dp)) { PillButton("添加背景音乐（可多选）", onPickBgm, Modifier.fillMaxWidth(), primary = true) }
    }
    VSpace(4)
    Group(title = "第三方应用调用", footer = "开启后可在系统「文字转语音输出」中把本应用的 MultiTTS 设为默认引擎，其他应用即可调用朗读", colors = colors) {
        Box(Modifier.padding(16.dp)) {
            PillButton("打开系统语音引擎设置", onOpenTtsSettings, Modifier.fillMaxWidth(), primary = true)
        }
        Divider()
        Info("当前引擎名称", "青柴工具箱 · MultiTTS")
    }
    VSpace(4)
    Group(title = "全局参数", colors = colors) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            ParamSlider("全局语速", MultiTtsStore.speed, 0.5f..2.5f) { MultiTtsStore.speed = it; MultiTtsStore.save() }
            ParamSlider("全局音量", MultiTtsStore.volume, 0f..1.5f) { MultiTtsStore.volume = it; MultiTtsStore.save() }
            ParamSlider("全局音调", MultiTtsStore.pitch, 0.5f..2.0f) { MultiTtsStore.pitch = it; MultiTtsStore.save() }
        }
        Divider()
        Info("默认引擎", MultiTtsStore.defaultEngine)
        Divider()
        Info("当前发音人", MultiTtsStore.currentSpeaker().name)
    }
}

@Composable
private fun LogsPage() {
    val colors = CouiPageDefaults.themeColors()
    Group(title = "运行日志（${MultiTtsStore.logs.size}）", colors = colors) {
        if (MultiTtsStore.logs.isEmpty()) Info("暂无日志", "试听、导入导出与规则修改会记录在这里")
        MultiTtsStore.logs.take(80).forEachIndexed { i, line ->
            if (i > 0) Divider()
            Box(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                GText(line, size = 12.sp, lineHeight = 17.sp, color = CouiTheme.colorScheme.onSurfaceVariant, fontFamily = FontFamily.Monospace, maxLines = Int.MAX_VALUE)
            }
        }
    }
    VSpace(8)
    Box(Modifier.padding(horizontal = 16.dp)) { PillButton("清空日志", { MultiTtsStore.logs.clear(); MultiTtsStore.save() }, Modifier.fillMaxWidth()) }
}

@Composable
private fun HelpPage() {
    val colors = CouiPageDefaults.themeColors()
    Group(title = "语音包导入", colors = colors) {
        Info("压缩包要求", "zip 第一层需包含 config.yaml，可包含 engines / speakers / replaces / roles 四个列表。导入后自动合并到本地数据。")
        Divider(); Info("config.yaml 示例", "engines:\n  - code: my-http\n    name: 我的在线引擎\n    type: http\n    url: https://example.com/tts\nspeakers:\n  - id: demo\n    name: 示例发音人\n    engine: system\n    speed: 1.0\nreplaces:\n  - name: 多音字\n    source: 重庆\n    target: 虫庆\nroles:\n  - name: 小明\n    regex: \"^小明[：:]\"\n    speakerName: 示例发音人", mono = true)
    }
    VSpace(4)
    Group(title = "使用说明", colors = colors) {
        Info("发音人", "点击选中当前发音人；在列表下方可试听、编辑（名称、语言、男女声、语速、音调、音量）或删除。")
        Divider(); Info("编辑替换", "朗读前按顺序应用，支持普通文本与正则表达式；可先在页面顶部测试替换结果。")
        Divider(); Info("角色管理", "脚本每行按「角色名：台词」编写，规则正则会匹配整行并切换到绑定发音人；角色分析可预览分段。")
        Divider(); Info("声音池", "维护备选音色条目以及角色人物到音色的配对关系。")
        Divider(); Info("引擎管理", "管理本地/HTTP 引擎描述信息，支持新增、编辑、删除、设为默认及随 config.yaml 导出。")
        Divider(); Info("设置", "调整全局语速/音量/音调、发音人参数开关、本地配置、后台保活、转发服务与背景音乐。")
        Divider(); Info("说明", "试听使用手机系统 TTS 引擎合成，并将当前发音人参数与替换规则应用到朗读文本；第三方在线合成需要手机已安装对应语音服务。")
    }
}

@Composable
private fun Info(title: String, value: String, mono: Boolean = false) {
    Item(title = { RowTitle(title) }, summary = {
        GText(value, size = 13.sp, lineHeight = 19.sp, color = CouiTheme.colorScheme.onSurfaceVariant,
            fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default, maxLines = Int.MAX_VALUE)
    })
}


private data class Quadruple<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)
