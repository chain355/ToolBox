package com.guangmu.duo.youtube

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.guangmu.duo.ui.GText
import com.itos.coui.icons.CouiIcons
import com.itos.coui.layout.CouiPageDefaults
import com.itos.coui.layout.Scaffold
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text
import com.itos.coui.topappbar.TopAppBar
import com.itos.coui.topappbar.TopAppBarButton

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun YouTubeLoginScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val colors = CouiPageDefaults.themeColors()

    Scaffold(
        containerColor = colors.background,
        topBar = {
            TopAppBar(
                title = { Text(text = "YouTube 登录", kind = CouiTextKind.TopBar, maxLines = 1) },
                navigationIcon = {
                    TopAppBarButton(onClick = onBack) {
                        com.itos.coui.icon.Icon(
                            imageVector = CouiIcons.Outlined.Back,
                            contentDescription = "返回",
                            modifier = Modifier.size(22.dp),
                        )
                    }
                },
                actions = {
                    TopAppBarButton(
                        onClick = {
                            val count = runCatching { YouTubeCookies.saveFromWebView(context) }.getOrElse {
                                Toast.makeText(context, "保存 Cookie 失败：${it.message}", Toast.LENGTH_LONG).show()
                                0
                            }
                            if (count <= 0) {
                                Toast.makeText(context, "未检测到登录 Cookie，请先在页面完成登录", Toast.LENGTH_LONG).show()
                            } else {
                                if (YouTubeFlow.pendingUrl.isNotBlank()) YouTubeFlow.pendingAutoParse = true
                                Toast.makeText(context, "已保存 $count 条登录 Cookie", Toast.LENGTH_SHORT).show()
                                onBack()
                            }
                        },
                        text = true,
                    ) {
                        Text(text = "保存", kind = CouiTextKind.ItemTitle)
                    }
                },
            )
        },
        bottomBar = {
            Box(
                Modifier.fillMaxWidth().background(colors.background).padding(horizontal = 20.dp, vertical = 10.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                GText(
                    text = "请完成 Google 登录；登录成功后点右上角“保存”，Cookie 仅保存在本机应用私有目录。",
                    size = 12.sp,
                    color = com.itos.coui.theme.CouiTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
    ) { padding ->
        AndroidView(
            modifier = Modifier.fillMaxSize().padding(top = padding.calculateTopPadding(), bottom = padding.calculateBottomPadding()),
            factory = { ctx ->
                WebView(ctx).apply {
                    setBackgroundColor(android.graphics.Color.TRANSPARENT)
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.databaseEnabled = true
                    settings.loadWithOverviewMode = true
                    settings.useWideViewPort = true
                    settings.builtInZoomControls = true
                    settings.displayZoomControls = false
                    // 去掉 WebView 的 "; wv" 标识，降低 Google 将内嵌 WebView 判定为不安全浏览器的概率。
                    settings.userAgentString = settings.userAgentString.replace("; wv", "").let { ua ->
                        if (ua.contains("Chrome/")) ua else "$ua Chrome/131.0.0.0 Mobile Safari/537.36"
                    }
                    CookieManager.getInstance().setAcceptCookie(true)
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                    webViewClient = WebViewClient()
                    loadUrl("https://accounts.google.com/ServiceLogin?service=youtube&continue=https%3A%2F%2Fwww.youtube.com%2F")
                }
            },
        )
    }
}
