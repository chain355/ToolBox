package com.guangmu.duo.shell

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.guangmu.duo.dedupe.DedupeScanner
import com.guangmu.duo.dedupe.DupFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku
import java.io.File
import java.security.MessageDigest
import java.util.Base64

/**
 * 非 Root 方式访问 /sdcard/Android/data：
 * 通过 Shizuku（以无线调试/ADB 启动，授权后本应用获得 ADB shell 权限）绑定运行在 shell UID 下的
 * [RemoteFileService]，在其进程内扫描、读取、重命名、删除与复制文件。
 */
object ShizukuAccess {
    const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
    const val DOWNLOAD_URL = "https://shizuku.rikka.app/download/"
    private const val REQ_CODE = 4021
    private const val SERVICE_TAG = "guangmu-remote-file"

    var binderAlive by mutableStateOf(false)
        private set
    var permissionGranted by mutableStateOf(false)
        private set
    var serviceReady by mutableStateOf(false)
        private set
    var lastError by mutableStateOf<String?>(null)
        private set

    private val mainHandler = Handler(Looper.getMainLooper())
    private var appContext: Context? = null
    private var service: IRemoteFileService? = null
    private var binding = false
    private var initialized = false
    private var connection: ServiceConnection? = null
    private var serviceArgs: Shizuku.UserServiceArgs? = null

    fun init(context: Context) {
        appContext = context.applicationContext
        if (initialized) {
            refresh()
            return
        }
        initialized = true
        runCatching {
            Shizuku.addBinderReceivedListenerSticky {
                runOnMain {
                    refreshInternal()
                    if (permissionGranted) bindServiceInternal()
                }
            }
            Shizuku.addBinderDeadListener {
                runOnMain {
                    binderAlive = false
                    permissionGranted = false
                    serviceReady = false
                    service = null
                    binding = false
                }
            }
            Shizuku.addRequestPermissionResultListener { code, result ->
                if (code == REQ_CODE) {
                    runOnMain {
                        refreshInternal()
                        if (result == PackageManager.PERMISSION_GRANTED) bindServiceInternal()
                    }
                }
            }
        }
        refresh()
    }

    fun refresh() {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            refreshInternal()
        } else {
            runOnMain { refreshInternal() }
        }
    }

    private fun refreshInternal() {
        val alive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        binderAlive = alive
        val granted = if (alive) runCatching {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false) else false
        permissionGranted = granted
        if (!alive) {
            service = null
            serviceReady = false
            binding = false
            return
        }
        if (granted && !serviceReady && !binding) bindServiceInternal()
    }

    fun isShizukuInstalled(context: Context): Boolean = runCatching {
        context.packageManager.getPackageInfo(SHIZUKU_PACKAGE, 0)
        true
    }.getOrDefault(false)

    fun requestPermission(): Boolean {
        refresh()
        if (!binderAlive) {
            lastError = "Shizuku 尚未启动"
            return false
        }
        if (permissionGranted) {
            bindService()
            return true
        }
        val ok = runCatching { Shizuku.requestPermission(REQ_CODE) }.onFailure {
            lastError = it.message ?: "请求 Shizuku 授权失败"
        }.isSuccess
        if (!ok) refresh()
        return ok
    }

    fun bindService() {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            bindServiceInternal()
        } else {
            runOnMain { bindServiceInternal() }
        }
    }

    private fun bindServiceInternal() {
        val context = appContext ?: return
        if (!binderAlive || !permissionGranted || serviceReady || binding) return
        binding = true
        lastError = null
        val version = runCatching {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            info.longVersionCode.toInt()
        }.getOrNull() ?: 1
        val args = Shizuku.UserServiceArgs(ComponentName(context.packageName, RemoteFileService::class.java.name))
            .daemon(false)
            .tag(SERVICE_TAG)
            .processNameSuffix("remote_file")
            .debuggable(false)
            .version(version)
        serviceArgs = args
        val conn = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                runOnMain {
                    service = runCatching { IRemoteFileService.Stub.asInterface(binder) }.getOrNull()
                    binding = false
                    serviceReady = service != null
                    if (service == null) lastError = "Shizuku 文件服务连接为空"
                }
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                runOnMain {
                    service = null
                    serviceReady = false
                    binding = false
                }
            }
        }
        connection = conn
        runCatching { Shizuku.bindUserService(args, conn) }.onFailure {
            binding = false
            lastError = "绑定 Shizuku 文件服务失败：${it.message ?: it.javaClass.simpleName}"
        }
    }

    /** 等待用户授权并启动文件服务；返回是否可用。 */
    suspend fun awaitService(context: Context): Boolean {
        refresh()
        if (serviceReady) return true
        if (!binderAlive) return false
        if (!permissionGranted) {
            requestPermission()
            return false
        }
        bindService()
        val ok = withTimeoutOrNull(5000) {
            while (!serviceReady) delay(80)
            true
        }?.let { true } ?: serviceReady
        return ok
    }

    suspend fun listAndroidDataFiles(context: Context, onProgress: (String) -> Unit = {}): List<DupFile> = withContext(Dispatchers.IO) {
        val svc = service
        if (!serviceReady || svc == null) return@withContext emptyList()
        val out = File(context.getExternalFilesDir(null) ?: context.cacheDir, "shizuku_scan.tsv")
        val res = runCatching {
            svc.scanFiles("/sdcard/Android/data", 20, false, out.absolutePath)
        }.getOrElse { "ERR:${it.message ?: "扫描失败"}" }
        if (!res.startsWith("OK:")) {
            lastError = res.removePrefix("ERR:")
            runCatching { out.delete() }
            return@withContext emptyList()
        }
        val result = ArrayList<DupFile>(1024)
        runCatching {
            out.forEachLine { line ->
                val tab = line.indexOf('\t')
                if (tab <= 0) return@forEachLine
                val size = line.substring(0, tab).toLongOrNull() ?: return@forEachLine
                val path = runCatching {
                    String(Base64.getDecoder().decode(line.substring(tab + 1)), Charsets.UTF_8)
                }.getOrNull() ?: return@forEachLine
                val norm = DedupeScanner.normalizePath(path)
                val name = norm.substringAfterLast('/')
                result.add(DupFile("shell:$norm", name, norm, size, norm, viaShell = true))
            }
        }
        runCatching { out.delete() }
        onProgress("Android/data 已发现 ${result.size} 个文件")
        result
    }

    fun existsBlocking(path: String): Boolean = runCatching {
        service?.exists(path) ?: false
    }.getOrDefault(false)

    fun deleteBlocking(path: String): Boolean = runCatching {
        service?.delete(path) ?: false
    }.getOrDefault(false)

    fun renameBlocking(path: String, newName: String): String? = runCatching {
        service?.rename(path, newName)?.takeIf { it.isNotBlank() }
    }.getOrNull()

    fun sha256Blocking(path: String): String? = runCatching {
        service?.sha256(path)?.takeIf { it.length == 64 }
    }.getOrNull()

    fun copyBlocking(src: String, dst: String, move: Boolean = false): Boolean = runCatching {
        service?.copyFile(src, dst, move) ?: false
    }.getOrDefault(false)

    /** 把受保护目录中的文件复制到应用可访问的暂存目录，供预览/分享/复制到 SAF。 */
    fun stageToLocalBlocking(context: Context, remotePath: String, expectedSize: Long = -1L): File? {
        if (!serviceReady || service == null) return null
        val base = File(context.getExternalFilesDir(null) ?: context.cacheDir, "shizuku_stage").apply { mkdirs() }
        val safeName = remotePath.substringAfterLast('/').take(60).replace(Regex("[^A-Za-z0-9._\\-\\u4e00-\\u9fa5]"), "_")
        val digest = MessageDigest.getInstance("SHA-1").digest(remotePath.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }.take(16)
        val stage = File(base, "${digest}_$safeName")
        if (stage.isFile && (expectedSize < 0 || stage.length() == expectedSize)) return stage
        if (!copyBlocking(remotePath, stage.absolutePath, false)) return null
        return stage.takeIf { it.isFile }
    }

    /** 写入受保护目录（从本地暂存/可读文件复制到目标路径，目标父目录自动创建）。 */
    fun writeBlocking(localPath: String, remoteTarget: String): Boolean = copyBlocking(localPath, remoteTarget, false)

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else mainHandler.post(block)
    }
}
