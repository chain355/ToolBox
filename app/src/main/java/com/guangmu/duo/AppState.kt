package com.guangmu.duo

import android.content.Context
import android.nfc.NfcAdapter
import android.nfc.Tag
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow

object NfcBus {
    private val _tags = MutableSharedFlow<Tag>(extraBufferCapacity = 8)
    val tags = _tags.asSharedFlow()
    @Volatile var adapterAvailable: Boolean = false
    fun publish(tag: Tag) { _tags.tryEmit(tag) }
}

object ShareBus {
    var pendingUrl by mutableStateOf<String?>(null)
}

object Prefs {
    const val NAME = "guangmu"
    const val KEY_PIN = "frame_pin"
    const val KEY_LED_DEVICES = "led_devices"
    const val KEY_LAST_CARD = "last_card"
    const val KEY_THEME_MODE = "theme_mode"          // system / light / dark
    const val KEY_HIGH_CONTRAST = "high_contrast"    // true = 纯黑背景 + 灰色卡片
    const val KEY_SCAN_TREE = "dedupe_tree_uri"
    const val KEY_SCAN_FOLDER_ONLY = "dedupe_folder_only"
    const val KEY_SCAN_INCLUDE_ANDROID_DATA = "dedupe_include_android_data"
    const val KEY_SCAN_WHITELIST = "dedupe_whitelist"
    const val KEY_LARGE_WHITELIST = "large_file_whitelist"
    const val KEY_LARGE_FOLDER_ONLY = "large_file_folder_only"
    const val KEY_LARGE_INCLUDE_ANDROID_DATA = "large_file_include_android_data"
    const val KEY_LARGE_THRESHOLD_MB = "large_file_threshold_mb"
    const val KEY_LARGE_SCAN_TREE = "large_file_tree_uri"
    const val KEY_YT_RECORDS = "yt_download_records"
    const val KEY_YT_COOKIE_AT = "yt_cookie_at"
}

/** 全局外观设置：深色模式与高对比度。由 MainActivity 在 setContent 前初始化。 */
object AppSettings {
    var themeMode by mutableStateOf("system")
    var highContrast by mutableStateOf(true)
    private var ctx: Context? = null

    fun init(context: Context) {
        ctx = context.applicationContext
        val sp = context.getSharedPreferences(Prefs.NAME, Context.MODE_PRIVATE)
        themeMode = sp.getString(Prefs.KEY_THEME_MODE, "system") ?: "system"
        highContrast = sp.getBoolean(Prefs.KEY_HIGH_CONTRAST, true)
    }
    fun applyThemeMode(mode: String) {
        themeMode = mode
        ctx?.getSharedPreferences(Prefs.NAME, Context.MODE_PRIVATE)?.edit()?.putString(Prefs.KEY_THEME_MODE, mode)?.apply()
    }
    fun applyHighContrast(on: Boolean) {
        highContrast = on
        ctx?.getSharedPreferences(Prefs.NAME, Context.MODE_PRIVATE)?.edit()?.putBoolean(Prefs.KEY_HIGH_CONTRAST, on)?.apply()
    }
    fun themeLabel(mode: String = themeMode): String = when (mode) {
        "light" -> "亮色"
        "dark" -> "深色"
        else -> "跟随系统"
    }
}

sealed interface Screen {
    data object Home : Screen
    data object Settings : Screen
    data object Capture : Screen
    data object Dedupe : Screen
    data object LargeFiles : Screen
    data object LargeWhitelist : Screen
    data class YouTube(val sharedUrl: String? = null) : Screen
    data object YouTubeLogin : Screen
    data object Whitelist : Screen
    data class CaptureApp(val key: String) : Screen
    data object FrameHub : Screen
    data class FrameEditor(val source: String, val title: String, val isText: Boolean = false) : Screen
    data object FrameText : Screen
    data object FrameDraw : Screen
    data class FrameTools(val tab: Int = 0) : Screen
    data object LedHome : Screen
    data class LedDevice(val ip: String, val name: String = "") : Screen
    data object MultiTts : Screen
}
