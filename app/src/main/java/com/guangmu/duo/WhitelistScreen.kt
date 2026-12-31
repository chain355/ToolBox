package com.guangmu.duo

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.guangmu.duo.dedupe.FileWhitelistStore
import com.guangmu.duo.dedupe.LargeFileWhitelist
import com.guangmu.duo.dedupe.ScanWhitelist
import com.guangmu.duo.ui.GText
import com.guangmu.duo.ui.IconAction
import com.guangmu.duo.ui.PageScaffold
import com.guangmu.duo.ui.RowSummary
import com.guangmu.duo.ui.RowTitle
import com.guangmu.duo.ui.VSpace
import com.itos.coui.button.Button
import com.itos.coui.button.CouiButtonStyle
import com.itos.coui.dialog.LoadingDialog
import com.itos.coui.icon.Icon
import com.itos.coui.icons.CouiIcons
import com.itos.coui.layout.CouiPageDefaults
import com.itos.coui.layout.Divider
import com.itos.coui.layout.Group
import com.itos.coui.layout.Item
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text
import com.itos.coui.topappbar.TopAppBar
import com.itos.coui.topappbar.TopAppBarButton
import com.itos.coui.topappbar.TopAppBarButtonGroup
import com.itos.coui.topappbar.TopAppBarSearch
import com.itos.coui.topappbar.TopAppBarSearchButton
import com.itos.coui.topappbar.rememberCouiTopAppBarSearchState
import com.itos.coui.textfield.TextField
import com.itos.coui.theme.CouiTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class WhitelistKind(
    val screenTitle: String,
    val searchPlaceholder: String,
    val emptySummary: String,
) {
    Dedupe("查重白名单", "搜索白名单文件", "在文件查重结果页选中文件后，点击底部 Hide 图标即可加入白名单"),
    LargeFiles("大文件白名单", "搜索大文件白名单", "在大文件结果页选中文件后，点击底部“加入白名单”即可加入白名单"),
}

@Composable
fun WhitelistScreen(onBack: () -> Unit, kind: WhitelistKind = WhitelistKind.Dedupe) {
    val context = LocalContext.current
    val colors = CouiPageDefaults.themeColors()
    val store: FileWhitelistStore = if (kind == WhitelistKind.LargeFiles) LargeFileWhitelist else ScanWhitelist
    val scope = rememberCoroutineScope()
    val items = remember { mutableStateListOf<String>() }
    var loading by remember { mutableStateOf(true) }
    var query by rememberSaveable { mutableStateOf("") }
    var searchExpanded by rememberSaveable { mutableStateOf(false) }
    var focusPending by remember { mutableStateOf(false) }

    LaunchedEffect(kind) {
        // 先让加载动画完成首帧绘制，再把文件读取放到 IO 线程，避免进入页面瞬间掉帧。
        loading = true
        delay(120)
        val loaded = withContext(Dispatchers.IO) {
            runCatching { store.listAll(context) }.getOrDefault(emptyList())
        }
        items.clear()
        items.addAll(loaded)
        loading = false
    }

    val filtered = if (query.isBlank()) items.toList()
        else items.filter { it.contains(query.trim(), ignoreCase = true) }

    val content: @Composable () -> Unit = {
        VSpace(6)
        Group(
            title = "已加入白名单（${items.size}）",
            footer = if (query.isNotBlank() && filtered.isEmpty()) "没有匹配“${query.trim()}”的白名单文件" else null,
            colors = colors,
        ) {
            if (filtered.isEmpty()) {
                Item(
                    title = { RowTitle(if (items.isEmpty()) "暂无白名单文件" else "无匹配结果") },
                    summary = { RowSummary(if (items.isEmpty()) kind.emptySummary else "换个关键词试试") },
                )
            } else {
                filtered.forEachIndexed { i, path ->
                    if (i > 0) Divider()
                    Item(
                        title = {
                            GText(
                                text = path.substringAfterLast('/'),
                                size = 15.sp, color = CouiTheme.colorScheme.onSurface,
                                maxLines = Int.MAX_VALUE,
                            )
                        },
                        summary = {
                            GText(
                                text = path,
                                size = 12.sp, color = CouiTheme.colorScheme.onSurfaceVariant,
                                maxLines = Int.MAX_VALUE,
                            )
                        },
                        trailing = {
                            IconAction(
                                icon = CouiIcons.Outlined.Delete,
                                contentDescription = "移出白名单",
                                onClick = {
                                    scope.launch {
                                        withContext(Dispatchers.IO) {
                                            runCatching { store.remove(context, path) }
                                        }
                                        items.remove(path)
                                    }
                                },
                            )
                        },
                    )
                }
            }
        }
        VSpace(20)
    }

    if (Build.VERSION.SDK_INT >= 34) {
        val searchState = rememberCouiTopAppBarSearchState(expanded = searchExpanded)
        // COUI 17.0.1 的 TopAppBarSearch 在展开稳定后会启用按压缩放，缩放层反复重绘会让 BasicTextField
        // 光标在点击后短暂高频闪现。等展开动画结束后把内部动效状态标记为 running，关闭按压形变，
        // 保持原生搜索框样式与长按选词能力不变。
        LaunchedEffect(searchExpanded, searchState) {
            if (searchExpanded) {
                delay(650)
                runCatching {
                    val motion = searchState.javaClass.getMethod("getMotion\$coui").invoke(searchState)!!
                    val field = motion.javaClass.getDeclaredField("animationRunning\$delegate")
                    field.isAccessible = true
                    @Suppress("UNCHECKED_CAST")
                    val running = field.get(motion) as androidx.compose.runtime.MutableState<Boolean>
                    running.value = true
                }
            }
        }
        val keyboard = LocalSoftwareKeyboardController.current
        fun closeSearch() { searchExpanded = false; focusPending = false; query = ""; keyboard?.hide() }
        BackHandler(enabled = searchExpanded) { closeSearch() }
        Box(Modifier.fillMaxSize()) {
            com.itos.coui.layout.Scaffold(
                topBar = {
                    TopAppBar(
                        title = {
                            Box(Modifier.fillMaxWidth()) {
                                TopAppBarSearch(
                                    state = searchState,
                                    query = query,
                                    onQueryChange = { query = it },
                                    onSearch = { keyboard?.hide() },
                                    placeholder = kind.searchPlaceholder,
                                    focusPending = focusPending,
                                    onFocused = { focusPending = false },
                                    action = { Text(text = "取消", kind = CouiTextKind.Button) },
                                    onActionClick = { closeSearch() },
                                ) {
                                    Text(text = kind.screenTitle, kind = CouiTextKind.TopBar, maxLines = 1)
                                }
                            }
                        },
                        navigationIcon = {
                            TopAppBarButton(onClick = { if (searchExpanded) closeSearch() else onBack() }) {
                                Icon(
                                    imageVector = CouiIcons.Outlined.Back,
                                    contentDescription = "返回",
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                        },
                        useCouiBlur = true,
                        actions = {
                            TopAppBarButtonGroup {
                                TopAppBarSearchButton(
                                    state = searchState,
                                    onClick = {
                                        if (!searchExpanded) { searchExpanded = true; focusPending = true }
                                    },
                                    contentDescription = "搜索白名单",
                                )
                            }
                        },
                    )
                },
            ) { padding ->
                if (!loading) {
                    val rowShape = RoundedCornerShape(24.dp)
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        // 顶部留白放入 contentPadding，让列表滚到顶栏后方，顶栏渐进模糊才有采样内容。
                        contentPadding = PaddingValues(
                            top = padding.calculateTopPadding() + 4.dp,
                            bottom = padding.calculateBottomPadding() + 28.dp,
                        ),
                    ) {
                        item(key = "title") {
                            Text(
                                text = "已加入白名单（${items.size}）",
                                kind = CouiTextKind.GroupTitle,
                                color = colors.summary,
                                modifier = Modifier.fillMaxWidth()
                                    .padding(horizontal = 32.dp)
                                    .padding(top = 8.dp, bottom = 8.dp),
                            )
                        }
                        if (filtered.isEmpty()) {
                            item(key = "empty") {
                                Box(
                                    Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                                        .clip(rowShape).background(colors.card),
                                ) {
                                    Item(
                                        title = { RowTitle(if (items.isEmpty()) "暂无白名单文件" else "无匹配结果") },
                                        summary = { RowSummary(if (items.isEmpty()) kind.emptySummary else "换个关键词试试") },
                                    )
                                }
                            }
                            if (query.isNotBlank() && filtered.isEmpty()) {
                                item(key = "footer") {
                                    Text(
                                        text = "没有匹配“${query.trim()}”的白名单文件",
                                        kind = CouiTextKind.GroupFooter,
                                        color = colors.summary,
                                        modifier = Modifier.fillMaxWidth()
                                            .padding(horizontal = 32.dp, vertical = 8.dp),
                                    )
                                }
                            }
                        } else {
                            itemsIndexed(
                                items = filtered,
                                key = { index, path -> "$index:$path" },
                            ) { i, path ->
                                val shape = RoundedCornerShape(
                                    topStart = if (i == 0) 24.dp else 0.dp,
                                    topEnd = if (i == 0) 24.dp else 0.dp,
                                    bottomStart = if (i == filtered.lastIndex) 24.dp else 0.dp,
                                    bottomEnd = if (i == filtered.lastIndex) 24.dp else 0.dp,
                                )
                                Column(
                                    Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                                        .clip(shape).background(colors.card),
                                ) {
                                    if (i > 0) Divider()
                                    Item(
                                        title = {
                                            GText(
                                                text = path.substringAfterLast('/'),
                                                size = 15.sp, color = CouiTheme.colorScheme.onSurface,
                                                maxLines = Int.MAX_VALUE,
                                            )
                                        },
                                        summary = {
                                            GText(
                                                text = path,
                                                size = 12.sp, color = CouiTheme.colorScheme.onSurfaceVariant,
                                                maxLines = Int.MAX_VALUE,
                                            )
                                        },
                                        trailing = {
                                            IconAction(
                                                icon = CouiIcons.Outlined.Delete,
                                                contentDescription = "移出白名单",
                                                onClick = {
                                                    scope.launch {
                                                        withContext(Dispatchers.IO) {
                                                            runCatching { store.remove(context, path) }
                                                        }
                                                        items.remove(path)
                                                    }
                                                },
                                            )
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        LoadingDialog(visible = loading, message = "正在加载白名单…")
    } else {
        PageScaffold(title = kind.screenTitle, onBack = onBack) { if (!loading) content() }
        LoadingDialog(visible = loading, message = "正在加载白名单…")
    }
}
