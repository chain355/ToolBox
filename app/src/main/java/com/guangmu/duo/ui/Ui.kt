package com.guangmu.duo.ui

import com.guangmu.duo.AppSettings

import android.content.Context
import android.os.Build
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.pager.PagerState
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.itos.coui.backdrop.CouiBackdrop
import com.itos.coui.backdrop.couiBackdrop
import com.itos.coui.backdrop.rememberCouiBackdrop
import com.itos.coui.effect.couiButtonFeedback
import com.itos.coui.icon.Icon
import com.itos.coui.icons.CouiIcons
import com.itos.coui.layout.CouiPageDefaults
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text
import com.itos.coui.theme.CouiColorScheme
import com.itos.coui.theme.CouiTheme
import com.itos.coui.topappbar.TopAppBarButton
import com.itos.coui.menu.CouiMenuAnchor
import com.itos.coui.menu.CouiMenuItem
import com.itos.coui.menu.ProvideCouiMenuBackdrop
import com.itos.coui.menu.couiMenuAnchor
import com.itos.coui.menu.rememberCouiWindowBackdrop

// 取不到系统动态色时的回退强调色
private val FallbackAccent = Color(0xFFF2572B)

fun systemAccent(context: Context): Color? = try {
    if (Build.VERSION.SDK_INT >= 31) Color(context.getColor(android.R.color.system_accent1_500)) else null
} catch (_: Throwable) { null }

private fun accentOnColor(accent: Color): Color =
    if (accent.luminance() > 0.55f) Color(0xFF101010) else Color.White

/** 跟随系统取色（Android 12+ Monet）。暗色高对比度开启时纯黑背景+灰色卡片；关闭后用 material 中性色。 */
fun buildScheme(context: Context, dark: Boolean, highContrast: Boolean = true): CouiColorScheme {
    val accent = systemAccent(context) ?: FallbackAccent
    val neutral = try {
        if (Build.VERSION.SDK_INT >= 31) Color(context.getColor(android.R.color.system_neutral2_500)) else Color(0xFF808080)
    } catch (_: Throwable) { Color(0xFF808080) }
    fun sys(res: Int, fallback: Color): Color = try {
        if (Build.VERSION.SDK_INT >= 31) Color(context.getColor(res)) else fallback
    } catch (_: Throwable) { fallback }
    if (dark) {
        return if (highContrast) {
            CouiColorScheme(
                accent = accent, onAccent = accentOnColor(accent),
                surface = Color(0xFF191919), container = Color(0xFF333333),
                onSurface = Color(0xE6FFFFFF), onSurfaceVariant = Color(0x8AFFFFFF), outlineVariant = Color(0x33FFFFFF),
                accentOnSurface = lerp(accent, Color.White, 0.30f),
                background = Color.Black, card = Color(0xFF333333),
            )
        } else {
            val bg = sys(android.R.color.system_neutral1_900, lerp(Color(0xFF121212), neutral, 0.18f))
            val card = sys(android.R.color.system_neutral2_800, lerp(Color(0xFF23252A), neutral, 0.22f))
            val container = sys(android.R.color.system_neutral2_700, lerp(Color(0xFF303237), neutral, 0.26f))
            CouiColorScheme(
                accent = accent, onAccent = accentOnColor(accent),
                surface = card, container = container,
                onSurface = Color(0xE6FFFFFF), onSurfaceVariant = Color(0x99FFFFFF), outlineVariant = Color(0x2EFFFFFF),
                accentOnSurface = lerp(accent, Color.White, 0.30f),
                background = lerp(bg, neutral, 0.06f), card = card,
            )
        }
    } else {
        return CouiColorScheme(
            accent = accent, onAccent = accentOnColor(accent),
            surface = Color.White, container = Color.White,
            onSurface = Color(0xE6000000), onSurfaceVariant = Color(0x8A000000), outlineVariant = Color(0x1F000000),
            background = lerp(Color(0xFFF0F1F2), neutral, 0.10f), card = Color.White,
        )
    }
}

@Composable
fun GuangTheme(content: @Composable () -> Unit) {
    val systemDark = isSystemInDarkTheme()
    val context = LocalContext.current
    val mode = AppSettings.themeMode
    val high = AppSettings.highContrast
    val dark = when (mode) { "light" -> false; "dark" -> true; else -> systemDark }
    val scheme = remember(dark, high) { buildScheme(context, dark, high) }
    // 系统栏图标跟随应用内主题（而非系统深色开关）：亮色用深色图标，深色用浅色图标。
    val view = LocalView.current
    androidx.compose.runtime.SideEffect {
        val window = (view.context as? android.app.Activity)?.window ?: return@SideEffect
        runCatching {
            val c = androidx.core.view.WindowCompat.getInsetsController(window, view)
            c.isAppearanceLightStatusBars = !dark
            c.isAppearanceLightNavigationBars = !dark
        }
    }
    CouiTheme(darkTheme = dark, colorScheme = scheme) { content() }
}

/** 页面离开组合后仍保留滚动位置；返回二级/三级页面时从原位置恢复。 */
private object PageScrollPositions {
    val values = java.util.concurrent.ConcurrentHashMap<String, Int>()
}

@Composable
fun rememberPageScrollState(key: String): ScrollState {
    val state = androidx.compose.runtime.remember(key) {
        ScrollState(PageScrollPositions.values[key] ?: 0)
    }
    androidx.compose.runtime.DisposableEffect(key, state) {
        onDispose { PageScrollPositions.values[key] = state.value }
    }
    return state
}

@Composable
private fun CouiPageTopBar(
    title: String,
    onBack: (() -> Unit)?,
    onTitleLongClick: (() -> Unit)?,
    actions: @Composable RowScope.() -> Unit,
) {
    com.itos.coui.topappbar.TopAppBar(
        title = {
            if (onTitleLongClick != null) {
                Box(
                    Modifier.combinedClickableCompat(onClick = {}, onLongClick = onTitleLongClick),
                ) {
                    Text(text = title, kind = CouiTextKind.TopBar, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            } else {
                Text(text = title, kind = CouiTextKind.TopBar, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        },
        navigationIcon = {
            if (onBack != null) {
                TopAppBarButton(onClick = onBack) {
                    Icon(
                        imageVector = CouiIcons.Outlined.Back,
                        contentDescription = "返回",
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        },
        actions = actions,
        useCouiBlur = true,
    )
}

/** 标准页面骨架：COUI 顶栏（凝光返回按钮）+ 可滚动正文（记忆滚动位置） */
@Composable
fun PageScaffold(
    title: String,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    onTitleLongClick: (() -> Unit)? = null,
    bottomBar: @Composable () -> Unit = {},
    floatingBottomBar: (@Composable (CouiBackdrop?) -> Unit)? = null,
    floatingActionButton: (@Composable BoxScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (floatingBottomBar != null) {
        val backdrop = rememberCouiBackdrop()
        val activeBackdrop = if (Build.VERSION.SDK_INT >= 34) backdrop else null
        Box(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize().couiBackdrop(backdrop)) {
                com.itos.coui.layout.Scaffold(
                    floatingActionButton = floatingActionButton,
                    topBar = { CouiPageTopBar(title, onBack, onTitleLongClick, actions) },
                ) { padding ->
                    Column(
                        Modifier.fillMaxSize().verticalScroll(rememberPageScrollState(title))
                            .padding(top = padding.calculateTopPadding())
                            .padding(bottom = padding.calculateBottomPadding() + 104.dp),
                        content = content,
                    )
                }
            }
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding()) {
                floatingBottomBar(activeBackdrop)
            }
        }
    } else {
        Box(Modifier.fillMaxSize()) {
            com.itos.coui.layout.Scaffold(
                floatingActionButton = floatingActionButton,
                topBar = { CouiPageTopBar(title, onBack, onTitleLongClick, actions) },
                bottomBar = bottomBar,
            ) { padding ->
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberPageScrollState(title))
                        .padding(top = padding.calculateTopPadding())
                        .padding(bottom = padding.calculateBottomPadding() + 28.dp),
                    content = content,
                )
            }
        }
    }
}

/** 标准页面骨架的懒加载版本：列表项按需组合，避免长列表同时持有大量预览图。 */
@Composable
fun PageScaffoldLazy(
    title: String,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    bottomBar: @Composable () -> Unit = {},
    bottomOverlay: (@Composable (CouiBackdrop?) -> Unit)? = null,
    content: LazyListScope.() -> Unit,
) {
    if (bottomOverlay != null) {
        val backdrop = rememberCouiBackdrop()
        val activeBackdrop = if (Build.VERSION.SDK_INT >= 34) backdrop else null
        Box(Modifier.fillMaxSize()) {
            com.itos.coui.layout.Scaffold(
                topBar = { CouiPageTopBar(title, onBack, null, actions) },
            ) { padding ->
                LazyColumn(
                    modifier = Modifier.fillMaxSize().couiBackdrop(backdrop)
                        .background(CouiTheme.colorScheme.background),
                    // 顶栏高度作为 contentPadding 而不是裁剪视口，列表才能滚到顶栏后方供原生模糊采样。
                    contentPadding = PaddingValues(
                        top = padding.calculateTopPadding(),
                        bottom = padding.calculateBottomPadding() + 116.dp,
                    ),
                    content = content,
                )
            }
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
                bottomOverlay(activeBackdrop)
            }
        }
    } else {
        com.itos.coui.layout.Scaffold(
            topBar = { CouiPageTopBar(title, onBack, null, actions) },
            bottomBar = bottomBar,
        ) { padding ->
            // 底栏高度从列表视口中扣除，列表条目不会被底栏压住而丢失点击。
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(bottom = padding.calculateBottomPadding()),
                contentPadding = PaddingValues(
                    top = padding.calculateTopPadding(),
                    bottom = 28.dp,
                ),
                content = content,
            )
        }
    }
}

/** 固定顶部的预览区 + 下方滚动内容（用于图像调整页） */
@Composable
fun PageScaffoldWithFixedHeader(
    title: String,
    onBack: (() -> Unit)? = null,
    header: @Composable () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    com.itos.coui.layout.Scaffold(
        topBar = {
            com.itos.coui.topappbar.TopAppBar(
                title = { Text(text = title, kind = CouiTextKind.TopBar, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    if (onBack != null) {
                        TopAppBarButton(onClick = onBack) {
                            Icon(
                                imageVector = CouiIcons.Outlined.Back, contentDescription = "返回", modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                },
                useCouiBlur = true,
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding())) {
            header()
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberPageScrollState("$title#body"))
                    .padding(bottom = 28.dp),
                content = content,
            )
        }
    }
}

/** 自由字号文字（COUI 的 Text 只接受语义预设，这里用 BasicText 承载自定义字号/字重） */
@Composable
fun GText(
    text: String,
    modifier: Modifier = Modifier,
    size: TextUnit = 14.sp,
    color: Color = CouiTheme.colorScheme.onSurface,
    weight: FontWeight? = null,
    lineHeight: TextUnit = TextUnit.Unspecified,
    fontFamily: FontFamily? = null,
    textAlign: TextAlign = TextAlign.Start,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
) {
    androidx.compose.foundation.text.BasicText(
        text = text, modifier = modifier,
        style = androidx.compose.ui.text.TextStyle(
            color = color, fontSize = size, fontWeight = weight, lineHeight = lineHeight,
            fontFamily = fontFamily, textAlign = textAlign,
        ),
        maxLines = maxLines, overflow = overflow,
    )
}

/** 根页面骨架：COUI Large TopAppBar（大标题样式）+ 可滚动正文 */
@Composable
fun LargeTitlePage(
    title: String,
    scrollKey: String = "large:$title",
    onTitleLongClick: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = CouiPageDefaults.themeColors()
    val behavior = com.itos.coui.topappbar.CouiTopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    Box(Modifier.fillMaxSize()) {
        com.itos.coui.layout.Scaffold(
            modifier = Modifier.fillMaxSize().nestedScroll(behavior.nestedScrollConnection),
            containerColor = colors.background,
            topBar = {
                com.itos.coui.topappbar.LargeTopAppBar(
                    title = {
                        val titleContent: @Composable () -> Unit = {
                            Text(text = title, kind = CouiTextKind.HomeTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (onTitleLongClick != null) {
                            Box(Modifier.combinedClickableCompat(onClick = {}, onLongClick = onTitleLongClick)) { titleContent() }
                        } else titleContent()
                    },
                    actions = actions,
                    scrollBehavior = behavior,
                    colors = com.itos.coui.topappbar.CouiTopAppBarDefaults.colors(
                        titleColor = colors.title, dark = CouiTheme.isDark,
                    ),
                    useCouiBlur = true,
                )
            },
        ) { padding ->
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberPageScrollState(scrollKey))
                    .padding(top = padding.calculateTopPadding())
                    .padding(bottom = 128.dp),
                content = content,
            )
        }
    }
}

/** 页面顶部大标题区（首页风的 hero） */
@Composable
fun Hero(title: String, subtitle: String, modifier: Modifier = Modifier) {
    Column(modifier.padding(horizontal = 24.dp, vertical = 16.dp)) {
        GText(text = title, size = 32.sp, weight = FontWeight.Bold, color = CouiTheme.colorScheme.onSurface)
        Spacer(Modifier.height(4.dp))
        Text(text = subtitle, kind = CouiTextKind.ItemSummary, color = CouiTheme.colorScheme.onSurfaceVariant)
    }
}

/** 列表行的标准标题文字 */
@Composable
fun RowTitle(text: String, color: Color = CouiTheme.colorScheme.onSurface, enabled: Boolean = true) {
    Text(text = text, kind = CouiTextKind.ItemTitle, color = if (enabled) color else CouiTheme.colorScheme.onSurface.copy(alpha = 0.38f), maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
fun RowSummary(text: String, color: Color = CouiTheme.colorScheme.onSurfaceVariant, maxLines: Int = 2) {
    Text(
        text = text, kind = CouiTextKind.ItemSummary, color = color,
        maxLines = maxLines,
        overflow = if (maxLines == Int.MAX_VALUE) TextOverflow.Clip else TextOverflow.Ellipsis,
    )
}

@Composable
fun RowValue(text: String, color: Color = CouiTheme.colorScheme.onSurfaceVariant, mono: Boolean = false) {
    GText(
        text = text, size = 14.sp, color = color,
        fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default,
        maxLines = Int.MAX_VALUE, overflow = TextOverflow.Clip, textAlign = TextAlign.End,
    )
}

/** 可点击的列表行（带右侧箭头） */
@Composable
fun NavRow(
    title: String,
    summary: String? = null,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    trailingText: String? = null,
    onClick: () -> Unit,
) {
    com.itos.coui.layout.Item(
        enabled = enabled,
        onClick = onClick,
        icon = if (icon != null) {
            { Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(24.dp)) }
        } else null,
        title = { RowTitle(title, enabled = enabled) },
        summary = if (summary != null) { { RowSummary(summary) } } else null,
        trailing = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (trailingText != null) RowValue(trailingText)
                Spacer(Modifier.width(4.dp))
                Icon(
                    imageVector = CouiIcons.Outlined.Next,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = CouiTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                )
            }
        },
    )
}

/** 信息展示行（不可点击）：详情文案放在标题下方并允许无限换行，避免长文本被截断或挤压标题 */
@Composable
fun InfoRow(title: String, value: String, mono: Boolean = false) {
    com.itos.coui.layout.Item(
        title = { RowTitle(title) },
        summary = {
            GText(
                text = value, size = 14.sp, color = CouiTheme.colorScheme.onSurfaceVariant,
                fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default,
                maxLines = Int.MAX_VALUE, overflow = TextOverflow.Clip,
                modifier = Modifier.padding(top = 2.dp),
            )
        },
    )
}

/** COUI 胶囊按钮封装（主/次） */

/** 纯图标操作：不显示按钮底色/胶囊样式，只保留图标与 COUI 点击反馈。 */
@Composable
fun IconAction(
    icon: ImageVector,
    contentDescription: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = Color.Unspecified,
) {
    val source = remember { MutableInteractionSource() }
    Box(
        modifier
            .size(40.dp)
            .clip(CircleShape)
            .couiButtonFeedback(CouiTheme.isDark, source, enabled = enabled, list = false)
            .clickable(
                interactionSource = source,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            modifier = Modifier.size(22.dp),
            tint = tint,
        )
    }
}

@Composable
fun PillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    enabled: Boolean = true,
    textColor: Color? = null,
    backdrop: CouiBackdrop? = null,
) {
    val style = if (primary) com.itos.coui.button.CouiButtonStyle.Primary else com.itos.coui.button.CouiButtonStyle.Secondary
    val base = if (primary) com.itos.coui.button.CouiButtonDefaults.primaryColors(CouiTheme.isDark)
    else com.itos.coui.button.CouiButtonDefaults.secondaryColors(CouiTheme.isDark)
    val colors = if (textColor != null) base.copy(content = textColor, disabledContent = textColor.copy(alpha = 0.38f)) else base
    com.itos.coui.button.Button(
        modifier = modifier,
        onClick = onClick,
        enabled = enabled,
        backdrop = backdrop,
        style = style,
        colors = colors,
    ) {
        Text(text = text, kind = CouiTextKind.Button)
    }
}

/** 小标签 */
@Composable
fun Tag(text: String, color: Color = CouiTheme.colorScheme.accent) {
    Box(
        Modifier.clip(RoundedCornerShape(50)).background(color.copy(alpha = 0.14f))
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) {
        GText(text = text, size = 12.sp, weight = FontWeight.Medium, color = color)
    }
}

/** 段落内边距容器（与 Group 的 16dp 边距对齐） */
@Composable
fun PaddedBox(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(modifier.padding(horizontal = 16.dp)) { content() }
}

@Composable
fun VSpace(dp: Int) { Spacer(Modifier.height(dp.dp)) }

@Composable
fun SectionHint(text: String) {
    Text(
        text = text,
        kind = CouiTextKind.ItemSummary,
        color = CouiTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 32.dp, vertical = 8.dp),
    )
}

/** COUI 原生模糊加载弹窗（统一入口） */
@Composable
fun LoadingOverlay(visible: Boolean, message: String, onDismiss: (() -> Unit)? = null) {
    val dark = CouiTheme.isDark
    val material = androidx.compose.runtime.remember(dark) {
        if (com.itos.coui.dialog.CouiDialogDefaults.isMaterialSupported())
            com.itos.coui.dialog.CouiDialogDefaults.material(dark) else null
    }
    val backdrop = com.itos.coui.menu.rememberCouiWindowBackdrop()
    com.itos.coui.dialog.LoadingDialog(
        visible = visible,
        message = message.ifBlank { "加载中…" },
        onDismissRequest = onDismiss,
        material = material,
        backdrop = backdrop,
    )
}

/** COUI 原生菜单统一入口：显式补齐当前窗口材质源，17.0.2 在 API 33+ 启用毛玻璃。 */
@Composable
fun <T> AppMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    items: List<CouiMenuItem<T>>,
    onItemClick: (CouiMenuItem<T>) -> Unit,
    anchor: CouiMenuAnchor? = null,
) {
    val windowBackdrop = rememberCouiWindowBackdrop()
    ProvideCouiMenuBackdrop(backdrop = windowBackdrop) {
        com.itos.coui.menu.Menu(
            expanded = expanded,
            onDismissRequest = onDismissRequest,
            items = items,
            onItemClick = onItemClick,
            anchor = anchor,
            showSelectionCheckmark = false,
        )
    }
}

/** 下拉选择行（COUI 锚定 Overlay 菜单） */
@Composable
fun <T> DropdownRow(
    title: String,
    valueText: String,
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
) {
    var expanded = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    val anchor = com.itos.coui.menu.rememberCouiMenuAnchor()
    Box {
        com.itos.coui.layout.Item(
            modifier = Modifier.couiMenuAnchor(anchor),
            title = { RowTitle(title) },
            trailing = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RowValue(valueText)
                    Spacer(Modifier.width(2.dp))
                    Icon(
                        imageVector = CouiIcons.Outlined.Popup,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = CouiTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            onClick = { anchor.open { expanded.value = true } },
        )
        AppMenu(
            expanded = expanded.value,
            onDismissRequest = { expanded.value = false },
            items = options.map { (v, label) ->
                CouiMenuItem(v, label, selected = v == selected)
            },
            onItemClick = { item ->
                expanded.value = false
                onSelect(item.value)
            },
            anchor = anchor,
        )
    }
}

fun Modifier.combinedClickableCompat(onClick: () -> Unit, onLongClick: () -> Unit): Modifier =
    this@combinedClickableCompat.combinedClickable(onClick = onClick, onLongClick = onLongClick)

/** COUI 原生导航胶囊（纯图标）：首页 / 设置。Android 14 以下使用同布局的图标按钮回退。 */
@Composable
fun AppNavCapsule(selected: Int, pagerState: PagerState, onSelect: (Int) -> Unit) {
    if (Build.VERSION.SDK_INT >= 34) {
        NativeNavCapsule(selected, pagerState, onSelect)
    } else {
        val dark = CouiTheme.isDark
        val base = if (dark) Color.White else Color.Black
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            listOf(
                CouiIcons.Filled.Grid to "首页",
                CouiIcons.Outlined.Setting to "设置",
            ).forEachIndexed { i, (icon, label) ->
                com.itos.coui.button.Button(
                    modifier = Modifier.size(44.dp),
                    onClick = { onSelect(i) },
                    style = com.itos.coui.button.CouiButtonStyle.Secondary,
                    colors = com.itos.coui.button.CouiButtonDefaults.secondaryColors(dark).copy(
                        content = base.copy(alpha = if (i == selected) 0.92f else 0.45f),
                    ),
                    contentPadding = PaddingValues(0.dp),
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = label,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
        }
    }
}

@androidx.annotation.RequiresApi(34)
@Composable
private fun NativeNavCapsule(selected: Int, pagerState: PagerState, onSelect: (Int) -> Unit) {
    val dark = CouiTheme.isDark
    val base = if (dark) Color.White else Color.Black
    com.itos.coui.navigation.NavigationBar(
        items = listOf(
            com.itos.coui.navigation.CouiNavigationItem("首页", CouiIcons.Filled.Grid, CouiIcons.Filled.Grid),
            com.itos.coui.navigation.CouiNavigationItem("设置", CouiIcons.Outlined.Setting, CouiIcons.Filled.Setting),
        ),
        selectedIndex = selected,
        selectedColor = base.copy(alpha = 0.92f),
        unselectedColor = base.copy(alpha = 0.45f),
        showLabels = false,
        showSelectionIndicator = false,
        pagerState = pagerState,
        onSelection = onSelect,
    )
}
