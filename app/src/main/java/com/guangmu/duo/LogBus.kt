package com.guangmu.duo

import android.content.Context
import android.nfc.NfcAdapter
import android.os.Build
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 全局日志总线：记录 NFC / LED 连接与写入的细致过程，供「长按首页标题栏导出日志」使用。 */
object LogBus {
    private const val MAX = 6000
    private val lines = ArrayDeque<String>(MAX)
    private val lock = Any()
    private val fmt = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)
    private var persistent: File? = null
    @Volatile private var initialized = false

    /** 实时落盘，进程被系统杀死或闪退后仍保留下一次导出所需的堆栈。 */
    @Synchronized
    fun init(context: Context) {
        if (initialized) return
        initialized = true
        val file = File(context.filesDir, "guangmu_events.log")
        try {
            if (file.length() > 2_000_000) {
                val old = File(context.filesDir, "guangmu_events.previous.log")
                file.renameTo(old)
            }
            persistent = file
            val previous = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
                e("Crash", "未捕获异常，线程=${thread.name}", throwable)
                previous?.uncaughtException(thread, throwable)
            }
        } catch (_: Throwable) {}
    }

    private fun append(line: String) {
        synchronized(lock) {
            if (lines.size >= MAX) lines.removeFirst()
            lines.addLast(line)
            try { persistent?.appendText(line + "\n") } catch (_: Throwable) {}
        }
    }

    fun i(tag: String, msg: String) = d(tag, msg)

    fun w(tag: String, msg: String, t: Throwable? = null) {
        d(tag, "WARN: $msg" + (t?.let { " (${it.javaClass.simpleName}: ${it.message})" } ?: ""))
    }

    fun d(tag: String, msg: String) {
        val line = "${fmt.format(Date())} D/$tag: $msg"
        append(line)
        android.util.Log.d(tag, msg)
    }

    fun e(tag: String, msg: String, t: Throwable? = null) {
        val stack = t?.let {
            val sw = StringWriter()
            it.printStackTrace(PrintWriter(sw))
            sw.toString().trimEnd()
        }
        val line = "${fmt.format(Date())} E/$tag: $msg" + if (stack != null) "\n$stack" else ""
        append(line)
        android.util.Log.e(tag, msg, t)
    }

    fun snapshot(): String = synchronized(lock) { lines.joinToString("\n") }

    fun clear() = synchronized(lock) { lines.clear() }

    /** 导出完整诊断日志到 /sdcard/000/Cache/，返回生成文件 */
    fun export(context: Context, extra: String = ""): File {
        val dir = File("/sdcard/000/Cache")
        dir.mkdirs()
        val name = "QingChai_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())}.log"
        val f = File(dir, name)
        val sb = StringBuilder()
        sb.appendLine("==== 青柴工具箱诊断日志 ====")
        sb.appendLine("导出时间: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())}")
        sb.appendLine("设备: ${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE}, SDK ${Build.VERSION.SDK_INT})")
        sb.appendLine("应用: ${context.packageName} v${runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrDefault("?")}")
        val adapter = NfcAdapter.getDefaultAdapter(context)
        sb.appendLine("NFC: " + when {
            adapter == null -> "设备不支持"
            adapter.isEnabled -> "已开启"
            else -> "已关闭"
        })
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
        val active = cm?.activeNetwork
        val caps = active?.let { cm.getNetworkCapabilities(it) }
        sb.appendLine("网络: " + when {
            active == null -> "无活动网络"
            caps?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) == true -> "WiFi"
            caps?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR) == true -> "蜂窝"
            else -> "其他"
        })
        if (extra.isNotBlank()) sb.appendLine("附加: $extra")
        sb.appendLine("==== 持久化事件流（含闪退前记录） ====")
        val persisted = runCatching { persistent?.readText() }.getOrNull()
        if (!persisted.isNullOrBlank()) sb.append(persisted) else sb.append(snapshot())
        f.writeText(sb.toString())
        return f
    }
}
