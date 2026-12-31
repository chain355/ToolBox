package com.guangmu.duo

import android.content.Intent
import android.graphics.Bitmap
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.os.Bundle
import android.os.VibrationEffect
import android.os.VibratorManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import com.guangmu.duo.ui.AppNavCapsule
import com.itos.coui.layout.CouiPageDefaults
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import com.guangmu.duo.frame.FrameDrawScreen
import com.guangmu.duo.frame.FrameEditorScreen
import com.guangmu.duo.frame.FrameHubScreen
import com.guangmu.duo.frame.FrameTextScreen
import com.guangmu.duo.frame.FrameToolsScreen
import com.guangmu.duo.led.LedDeviceScreen
import com.guangmu.duo.led.LedHomeScreen
import com.guangmu.duo.ui.GuangTheme
import com.guangmu.duo.shell.ShizukuAccess
import com.guangmu.duo.youtube.YouTubeLoginScreen
import com.guangmu.duo.youtube.YouTubeScreen
import com.itos.coui.menu.ProvideCouiMenuBackdrop
import com.itos.coui.theme.CouiTheme
import com.itos.coui.topappbar.ProvideCouiTopAppBarBlur
import kotlinx.coroutines.flow.collectLatest

class MainActivity : ComponentActivity(), NfcAdapter.ReaderCallback {

    private var adapter: NfcAdapter? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        LogBus.init(applicationContext)
        AppSettings.init(applicationContext)
        ShizukuAccess.init(applicationContext)
        adapter = NfcAdapter.getDefaultAdapter(this)
        NfcBus.adapterAvailable = adapter != null
        LogBus.d("App", "onCreate；NFC ${if (adapter != null) "可用" else "不可用"}")
        handleShareIntent(intent)
        setContent {
            GuangTheme {
                // 所有页面顶栏统一使用 COUI 渐进模糊（Android 13+），避免各页混用 Compose 模糊。
                ProvideCouiTopAppBarBlur(useComposeBlur = false) {
                    ProvideCouiMenuBackdrop { modifier ->
                        // 窗口源必须覆盖整屏且有不透明底色，菜单毛玻璃才能稳定采样。
                        Box(modifier.fillMaxSize().background(CouiTheme.colorScheme.background)) { AppNav() }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShareIntent(intent)
    }

    private fun handleShareIntent(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND) return
        val text = intent.getStringExtra(Intent.EXTRA_TEXT)
            ?: intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
            ?: return
        val shareText = intent.getStringExtra(Intent.EXTRA_SUBJECT).orEmpty() + " " + text
        val urlMatch = Regex("https?://[^\\s\"<>]+", RegexOption.IGNORE_CASE).find(shareText)?.value
        if (urlMatch != null && (urlMatch.contains("youtube.com", true) || urlMatch.contains("youtu.be", true))) {
            ShareBus.pendingUrl = urlMatch.trimEnd('.', ',', '，', '。', ')', '）')
            LogBus.d("App", "收到分享的 YouTube 链接：${ShareBus.pendingUrl}")
        }
        // 消费掉分享动作，避免重建时重复解析
        intent.action = Intent.ACTION_MAIN
    }

    override fun onResume() {
        super.onResume()
        val flags = NfcAdapter.FLAG_READER_NFC_A or NfcAdapter.FLAG_READER_NFC_B or
                NfcAdapter.FLAG_READER_NFC_F or NfcAdapter.FLAG_READER_NFC_V or
                NfcAdapter.FLAG_READER_SKIP_NDEF_CHECK or NfcAdapter.FLAG_READER_NO_PLATFORM_SOUNDS
        val opts = Bundle().apply { putInt(NfcAdapter.EXTRA_READER_PRESENCE_CHECK_DELAY, 5000) }
        try {
            adapter?.enableReaderMode(this, this, flags, opts)
            LogBus.d("NFC", "reader mode 已启用")
        } catch (e: Exception) {
            LogBus.e("NFC", "reader mode 启用失败", e)
        }
    }

    override fun onPause() {
        super.onPause()
        try { adapter?.disableReaderMode(this) } catch (_: Exception) {}
    }

    override fun onTagDiscovered(tag: Tag?) {
        if (tag == null) return
        LogBus.d("NFC", "发现卡片：tech=${tag.techList.joinToString()} id=${tag.id?.joinToString("") { "%02X".format(it) }}")
        try {
            val vm = getSystemService(VibratorManager::class.java)
            vm?.defaultVibrator?.vibrate(VibrationEffect.createOneShot(28, VibrationEffect.DEFAULT_AMPLITUDE))
        } catch (_: Exception) {}
        NfcBus.publish(tag)
    }
}

/** 编辑页传递的源图（无法走 rememberSaveable 的 Bitmap，用内存缓存） */
object BitmapHolder {
    var bitmap: Bitmap? = null
}

private enum class NavDir { Forward, Back }

@Composable
fun AppNav() {
    val stack = remember { mutableStateListOf<Screen>(Screen.Home) }
    var direction by remember { mutableStateOf(NavDir.Forward) }
    var backProgress by remember { mutableFloatStateOf(0f) }
    val push: (Screen) -> Unit = {
        direction = NavDir.Forward
        stack.add(it)
    }
    val pop: () -> Unit = {
        if (stack.size > 1) {
            direction = NavDir.Back
            stack.removeAt(stack.size - 1)
        }
    }
    if (stack.size > 1) {
        PredictiveBackHandler(enabled = true) { progress ->
            try {
                progress.collectLatest { back ->
                    backProgress = back.progress
                }
                pop()
            } finally {
                backProgress = 0f
            }
        }
    } else {
        BackHandler(enabled = false) {}
    }

    // 首页/设置共用一个根 Pager：底部胶囊点击平滑切页，页面内可左右横划切换。
    val pagerState = rememberPagerState(initialPage = 0) { 2 }
    val current = stack.last()
    val sharedUrl = ShareBus.pendingUrl
    LaunchedEffect(sharedUrl) {
        if (!sharedUrl.isNullOrBlank()) {
            ShareBus.pendingUrl = null
            direction = NavDir.Forward
            stack.add(Screen.YouTube(sharedUrl))
        }
    }
    val enterDuration = 260
    val exitDuration = 220
    val transition: ContentTransform = if (direction == NavDir.Forward) {
        (slideInHorizontally(tween(enterDuration, easing = FastOutSlowInEasing)) { it / 3 } + fadeIn(tween(enterDuration)))
            .togetherWith(slideOutHorizontally(tween(exitDuration, easing = FastOutSlowInEasing)) { -it / 5 } + fadeOut(tween(exitDuration)))
    } else {
        (slideInHorizontally(tween(enterDuration, easing = FastOutSlowInEasing)) { -it / 4 } + fadeIn(tween(enterDuration)))
            .togetherWith(slideOutHorizontally(tween(exitDuration, easing = FastOutSlowInEasing)) { it } + fadeOut(tween(exitDuration)))
    }

    AnimatedContent(
        targetState = current,
        transitionSpec = { transition },
        label = "page",
    ) { screen ->
        // 仅在侧滑返回手势进行中才套 graphicsLayer；平时不给整页增加额外图层，
        // 避免与 COUI 悬浮材质/模糊图层叠加时在部分机型触发原生渲染异常。
        val predictiveBacking = direction == NavDir.Back && backProgress > 0f
        Box(
            if (predictiveBacking) Modifier.graphicsLayer {
                translationX = size.width * 0.25f * backProgress
                alpha = 1f - 0.3f * backProgress
            } else Modifier,
        ) {
            when (screen) {
                is Screen.Home, is Screen.Settings -> RootPager(
                    pagerState = pagerState,
                    onFrame = { push(Screen.FrameHub) }, onLed = { push(Screen.LedHome) },
                    onCapture = { push(Screen.Capture) }, onDedupe = { push(Screen.Dedupe) },
                    onYouTube = { push(Screen.YouTube()) },
                    onMultiTts = { push(Screen.MultiTts) },
                    onLargeFiles = { push(Screen.LargeFiles) },
                )
                is Screen.Capture -> CaptureScreen(onBack = pop, onOpenApp = { key -> push(Screen.CaptureApp(key)) })
                is Screen.CaptureApp -> CaptureAppScreen(key = screen.key, onBack = pop)
                is Screen.Dedupe -> com.guangmu.duo.dedupe.DedupeScreen(onBack = pop, onWhitelist = { push(Screen.Whitelist) })
                is Screen.LargeFiles -> com.guangmu.duo.dedupe.LargeFilesScreen(onBack = pop, onWhitelist = { push(Screen.LargeWhitelist) })
                is Screen.LargeWhitelist -> WhitelistScreen(onBack = pop, kind = WhitelistKind.LargeFiles)
                is Screen.YouTube -> YouTubeScreen(onBack = pop, onLogin = { push(Screen.YouTubeLogin) }, sharedUrl = screen.sharedUrl)
                is Screen.YouTubeLogin -> YouTubeLoginScreen(onBack = pop)
                is Screen.Whitelist -> WhitelistScreen(onBack = pop)
                is Screen.FrameHub -> FrameHubScreen(
                    onBack = pop,
                    onPickImage = { uri -> push(Screen.FrameEditor(uri, "图片卡片")) },
                    onText = { push(Screen.FrameText) },
                    onDraw = { push(Screen.FrameDraw) },
                    onTools = { push(Screen.FrameTools(0)) },
                )
                is Screen.FrameEditor -> FrameEditorScreen(screen = screen, onBack = pop)
                is Screen.FrameText -> FrameTextScreen(onBack = pop, onDone = { path ->
                    push(Screen.FrameEditor(path, "文字卡片", isText = true))
                })
                is Screen.FrameDraw -> FrameDrawScreen(onBack = pop, onDone = { path ->
                    push(Screen.FrameEditor(path, "涂鸦卡片", isText = true))
                })
                is Screen.FrameTools -> FrameToolsScreen(onBack = pop)
                is Screen.LedHome -> LedHomeScreen(onBack = pop)
                is Screen.LedDevice -> LedDeviceScreen(ip = screen.ip, name = screen.name, onBack = pop)
                is Screen.MultiTts -> com.guangmu.duo.multitts.MultiTtsScreen(onBack = pop)
            }
        }
    }
}

/** 根页面容器：首页 / 设置横向可滑动切换，共用 COUI 导航胶囊。 */
@Composable
private fun RootPager(
    pagerState: PagerState,
    onFrame: () -> Unit,
    onLed: () -> Unit,
    onCapture: () -> Unit,
    onDedupe: () -> Unit,
    onYouTube: () -> Unit,
    onMultiTts: () -> Unit = {},
    onLargeFiles: () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    LaunchedEffect(pagerState.currentPage) {
        focusManager.clearFocus(force = true)
        delay(120)
        focusManager.clearFocus(force = true)
    }
    val colors = CouiPageDefaults.themeColors()
    com.itos.coui.layout.Scaffold(
        containerColor = colors.background,
        bottomBar = {
            AppNavCapsule(
                selected = pagerState.targetPage,
                pagerState = pagerState,
                onSelect = { idx -> scope.launch { pagerState.animateScrollToPage(idx) } },
            )
        },
    ) { padding ->
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxSize(),
            key = { it },
        ) { page ->
            if (page == 0) HomeScreen(
                onFrame = onFrame, onLed = onLed, onCapture = onCapture, onDedupe = onDedupe, onYouTube = onYouTube, onMultiTts = onMultiTts,
                onLargeFiles = onLargeFiles,
            )
            else SettingsScreen()
        }
    }
}
