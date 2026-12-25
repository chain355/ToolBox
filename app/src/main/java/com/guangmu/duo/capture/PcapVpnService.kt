package com.guangmu.duo.capture

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.IpPrefix
import android.net.NetworkCapabilities
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import com.guangmu.duo.LogBus
import com.guangmu.duo.MainActivity
import com.guangmu.duo.R
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.nio.channels.DatagramChannel
import java.nio.channels.SelectionKey
import java.nio.channels.Selector
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.ArrayDeque
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.Semaphore
import java.util.concurrent.ThreadFactory
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.min

data class PcapPacketBrief(
    val time: Long,
    val protocol: String,
    val src: String,
    val dst: String,
    val length: Int,
)

data class PcapAppSummary(
    val key: String,
    val uid: Int,
    val label: String,
    val packageName: String,
    val packets: Long,
    val lastAt: Long,
    val filePath: String?,
    val recent: List<PcapPacketBrief>,
)

/** 每个应用的侧车 PCAP 统计与最近数据包摘要，供按应用查看与单独导出。 */
internal class AppCaptureStat(
    val key: String,
    val uid: Int,
    val label: String,
    val packageName: String,
) {
    @Volatile var packets: Long = 0
    @Volatile var lastAt: Long = 0
    @Volatile var filePath: String? = null
    private val recent = ArrayDeque<PcapPacketBrief>(MAX_RECENT)

    @Synchronized fun add(brief: PcapPacketBrief) {
        packets++
        lastAt = brief.time
        if (recent.size >= MAX_RECENT) recent.removeFirst()
        recent.addLast(brief)
    }

    @Synchronized fun recentSnapshot(): List<PcapPacketBrief> = recent.toList()

    fun snapshot(): PcapAppSummary = PcapAppSummary(
        key = key, uid = uid, label = label, packageName = packageName,
        packets = packets, lastAt = lastAt, filePath = filePath,
        recent = recentSnapshot(),
    )

    companion object { const val MAX_RECENT = 200 }
}

internal object PcapApps {
    val map = ConcurrentHashMap<String, AppCaptureStat>()

    fun reset() { map.clear() }

    fun get(owner: AppOwner): AppCaptureStat =
        map.getOrPut(owner.key) { AppCaptureStat(owner.key, owner.uid, owner.label, owner.packageName) }
}

internal data class AppOwner(val key: String, val uid: Int, val label: String, val packageName: String)

/** 抓包状态供首页与按应用页面使用；文件在停止后可通过系统分享面板导出。 */
object PcapBus {
    fun start(context: android.content.Context) {
        runCatching {
            val intent = android.content.Intent(context, PcapVpnService::class.java).setAction(PcapVpnService.ACTION_START)
            context.startForegroundService(intent)
        }.onFailure {
            status = "启动失败：${it.message}"
            LogBus.e("PCAP", "启动前台抓包服务失败", it)
        }
    }
    fun stop(context: android.content.Context) {
        runCatching {
            context.startService(android.content.Intent(context, PcapVpnService::class.java).setAction(PcapVpnService.ACTION_STOP))
        }.onFailure { LogBus.e("PCAP", "停止抓包服务失败", it) }
    }

    @Volatile var running: Boolean = false
    @Volatile var status: String = "未开始"
    @Volatile var lastFile: File? = null
    @Volatile var packets: Long = 0

    fun appsSnapshot(): List<PcapAppSummary> =
        PcapApps.map.values.map { it.snapshot() }.sortedWith(
            compareByDescending<PcapAppSummary> { it.packets }.thenBy { it.label.lowercase(Locale.ROOT) },
        )

    fun appSummary(key: String): PcapAppSummary? = PcapApps.map[key]?.snapshot()

    fun captureDir(context: Context): File {
        val sharedDir = File("/sdcard/000/Cache")
        return if ((sharedDir.exists() || sharedDir.mkdirs()) && sharedDir.canWrite()) sharedDir
        else File(context.getExternalFilesDir(null), "captures").apply { mkdirs() }
    }

    /** 抓包会话的临时工作目录（应用私有缓存）：抓包期间只写这里，不自动导出到 /sdcard/000/Cache/。 */
    fun workDir(context: Context): File = File(context.cacheDir, "capture_work").apply { mkdirs() }

    /** 用户手动导出：把当前会话主 pcap 复制到 /sdcard/000/Cache/。 */
    fun exportMain(context: Context): File? {
        val src = lastFile ?: return null
        if (!src.exists() || src.length() <= 24) return null
        return runCatching {
            val dir = captureDir(context)
            if (src.absolutePath.startsWith(dir.absolutePath)) return@runCatching src
            var target = File(dir, src.name)
            var seq = 1
            val base = src.name.removeSuffix(".pcap")
            while (target.exists()) target = File(dir, "${base}_${seq++}.pcap")
            src.inputStream().use { ins -> target.outputStream().use { out -> ins.copyTo(out) } }
            target
        }.onFailure { LogBus.e("PCAP", "导出抓包文件失败", it) }.getOrNull()
    }

    /** 用户手动导出：把指定应用的侧车 pcap 复制到 /sdcard/000/Cache/ 下的正式导出文件。 */
    fun exportApp(context: Context, key: String): File? {
        PcapVpnService.current?.flushAppWriters()
        val stat = PcapApps.map[key] ?: return null
        val src = stat.filePath?.let { File(it) } ?: return null
        if (!src.exists() || src.length() <= 24) return null
        return runCatching {
            val dir = captureDir(context)
            if (src.absolutePath.startsWith(dir.absolutePath)) return@runCatching src
            var target = File(dir, src.name)
            var seq = 1
            val base = src.name.removeSuffix(".pcap")
            while (target.exists()) target = File(dir, "${base}_${seq++}.pcap")
            src.inputStream().use { ins -> target.outputStream().use { out -> ins.copyTo(out) } }
            target
        }.onFailure { LogBus.e("PCAP", "导出应用抓包失败", it) }.getOrNull()
    }
}

/**
 * 轻量 VpnService 抓包。与 PCAPdroid 相同，使用系统 VPN 接口，无需 Root。
 * TUN 中的 IPv4 UDP/TCP 通过受 protect() 保护的真实套接字转发，同时以 LINKTYPE_RAW 写 pcap。
 *
 * 线程模型（避免每个连接新建线程导致 pthread_create OOM）：
 * - 1 个 TUN 读取线程
 * - 1 个 UDP Selector 线程处理所有 UDP 流（NIO 非阻塞，不再每流一线程）
 * - 固定 12 线程的 TCP 池，最多同时 12 条转发流；其余连接直接回复 RST（仍会完整记入 pcap）
 */
class PcapVpnService : VpnService() {
    companion object {
        const val ACTION_START = "com.guangmu.duo.capture.START"
        const val ACTION_STOP = "com.guangmu.duo.capture.STOP"
        private const val MAX_TCP_FLOWS = 12
        private const val MAX_UDP_FLOWS = 128
        @Volatile var current: PcapVpnService? = null
    }

    private data class PktInfo(
        val proto: Int, val src: ByteArray, val dst: ByteArray,
        val sport: Int, val dport: Int, val length: Int,
    )

    private var tun: ParcelFileDescriptor? = null
    @Volatile private var input: FileInputStream? = null
    @Volatile private var output: FileOutputStream? = null
    private var pcap: DataOutputStream? = null
    private var captureFile: File? = null
    @Volatile private var active = false
    @Volatile private var tcpPool: ExecutorService? = null
    @Volatile private var udpSelector: Selector? = null
    private var udpThread: Thread? = null
    private val tcpPermits = Semaphore(MAX_TCP_FLOWS)
    private val udp = ConcurrentHashMap<String, UdpFlow>()
    private val tcp = ConcurrentHashMap<String, TcpFlow>()
    private val udpLock = Any()
    private val writeLock = Any()
    private val pcapLock = Any()
    private val appLock = Any()
    private val appWriters = ConcurrentHashMap<String, DataOutputStream>()
    private val ownerByUid = ConcurrentHashMap<Int, AppOwner>()
    private val uidByFlow = ConcurrentHashMap<String, Int>()
    private var connectivityManager: ConnectivityManager? = null
    private var prevProcessNetwork: android.net.Network? = null
    private var boundWifiForForward = false
    @Volatile private var captureStamp: String = ""
    private val packetId = AtomicLong(1)
    private val threadSeq = AtomicInteger(0)

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopCapture("已停止")
            stopSelf()
            return START_NOT_STICKY
        }
        if (!active) startCapture()
        return START_STICKY
    }

    private fun startCapture() {
        try {
            startForeground()
            current = this
            connectivityManager = getSystemService(ConnectivityManager::class.java)
            PcapApps.reset()
            ownerByUid.clear()
            uidByFlow.clear()
            closeAppWriters()
            // 抓包期间只写应用私有缓存工作目录，避免自动导出到 /sdcard/000/Cache/；用户手动导出时才复制。
            val dir = PcapBus.workDir(this)
            runCatching { dir.listFiles()?.forEach { it.delete() } }
            captureStamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val name = "QingChai_${captureStamp}.pcap"
            val file = File(dir, name)
            captureFile = file
            pcap = DataOutputStream(FileOutputStream(file).buffered()).apply {
                // pcap global header：小端、2.4、LINKTYPE_RAW(101)
                writeInt(0xD4C3B2A1.toInt()); write(byteArrayOf(2, 0, 4, 0))
                writeInt(0); writeInt(0); writeInt(Integer.reverseBytes(65535)); writeInt(Integer.reverseBytes(101))
                flush()
            }
            val builder = Builder().setSession("青柴工具箱抓包").setMtu(1500)
                .addAddress("10.111.222.1", 32).addRoute("0.0.0.0", 0)
                .addDnsServer("1.1.1.1")
            // 让本应用绕过 VPN：转发套接字直接走底层 WiFi/移动网络。ColorOS/Android 17 上
            // protect() 对部分 socket 会返回 false，此时必须依赖 disallowed 才能避免转发流量
            // 再次被 TUN 捕获（表现为 socket 绑定 10.111.222.1 并 ECONNREFUSED）。
            // 不再排除 10/8、172.16/12、192.168/16 与广播地址，这样 FkShow 等应用的局域网
            // 发现与控制流量也会进入抓包；转发仍经底层网络直达局域网设备，不影响其通信。
            runCatching { builder.addDisallowedApplication(packageName) }
                .onFailure { LogBus.w("PCAP", "设置本应用绕过 VPN 失败：${it.message}") }
            tun = builder.establish() ?: throw IllegalStateException("系统未允许 VPN 抓包")
            // 本应用已绕过 VPN；再把本应用进程的转发套接字临时指向 WiFi，
            // 否则系统默认网络为移动数据时，转发到 10.x/192.168.x 局域网设备的 TCP/UDP 会走蜂窝网络而失败
            // （表现为抓包期间 FkShow 无法连接滚动屏）。只绑进程不 bindSocket，不会断开热点 WiFi。
            runCatching {
                val cm = connectivityManager
                val wifi = cm?.allNetworks?.firstOrNull { n ->
                    cm.getNetworkCapabilities(n)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
                }
                if (cm != null && wifi != null) {
                    prevProcessNetwork = cm.boundNetworkForProcess
                    cm.bindProcessToNetwork(wifi)
                    boundWifiForForward = true
                    LogBus.i("PCAP", "转发套接字已临时绑定到 WiFi 网络")
                } else {
                    LogBus.i("PCAP", "未找到 WiFi 网络，转发套接字使用系统默认网络")
                }
            }.onFailure { LogBus.w("PCAP", "转发绑定 WiFi 网络失败：${it.message}") }
            input = FileInputStream(tun!!.fileDescriptor)
            output = FileOutputStream(tun!!.fileDescriptor)
            active = true
            PcapBus.running = true
            PcapBus.packets = 0
            PcapBus.status = "正在抓包"
            PcapBus.lastFile = null

            tcpPool = Executors.newFixedThreadPool(MAX_TCP_FLOWS, object : ThreadFactory {
                override fun newThread(r: Runnable): Thread =
                    Thread(r, "guangmu-tcp-${threadSeq.incrementAndGet()}").apply { isDaemon = true }
            })
            val sel = Selector.open()
            udpSelector = sel
            udpThread = Thread({ udpLoop(sel) }, "guangmu-udp").apply {
                isDaemon = true
                start()
            }
            Thread({ readLoop() }, "guangmu-tun").apply {
                isDaemon = true
                start()
            }
            LogBus.i("PCAP", "开始抓包：${file.absolutePath}")
        } catch (t: Throwable) {
            LogBus.e("PCAP", "启动抓包失败", t)
            PcapBus.status = "启动失败：${t.message}"
            stopCapture(PcapBus.status)
            stopSelf()
        }
    }

    private fun startForeground() {
        val channelId = "packet_capture"
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(channelId, "抓包服务", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, PcapVpnService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = Notification.Builder(this, channelId)
            .setSmallIcon(R.mipmap.ic_launcher).setContentTitle("青柴工具箱正在抓包")
            .setContentText("网络保持连接；返回青柴工具箱可停止并导出")
            .setContentIntent(open).setOngoing(true)
            .addAction(Notification.Action.Builder(null, "停止", stop).build()).build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(42, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(42, notification)
    }

    private fun readLoop() {
        val buf = ByteArray(65535)
        try {
            while (active) {
                val n = try { input?.read(buf) ?: -1 } catch (_: Throwable) { -1 }
                if (n < 0) {
                    if (!active) break
                    Thread.sleep(10)
                    continue
                }
                if (n == 0) continue
                val packet = buf.copyOf(n)
                val version = if (packet.isNotEmpty()) (packet[0].toInt() ushr 4) and 15 else 0
                if (version == 6) {
                    // IPv6 链路本地/组播（mDNS 等）没有单应用归属，单独归类而不是显示成“未知应用”。
                    record(packet, -2)
                    continue
                }
                val info = parsePkt(packet)
                val uid = if (info != null) resolveUid(info) else 0
                record(packet, uid)
                runCatching { handle(packet, uid) }
                    .onFailure { if (active) LogBus.w("PCAP", "解析数据包失败：${it.message}") }
            }
        } catch (t: Throwable) {
            if (active) LogBus.e("PCAP", "读取 TUN 异常", t)
        }
    }

    private fun parsePkt(p: ByteArray): PktInfo? {
        if (p.size < 20 || (p[0].toInt() ushr 4) != 4) return null
        val ihl = (p[0].toInt() and 15) * 4
        if (ihl < 20 || p.size < ihl) return null
        val total = ((p[2].toInt() and 255) shl 8) or (p[3].toInt() and 255)
        if (total < ihl || p.size < total) return null
        val proto = p[9].toInt() and 255
        val sport = if ((proto == 6 || proto == 17) && total >= ihl + 4) be16(p, ihl) else 0
        val dport = if ((proto == 6 || proto == 17) && total >= ihl + 4) be16(p, ihl + 2) else 0
        return PktInfo(proto, p.copyOfRange(12, 16), p.copyOfRange(16, 20), sport, dport, total)
    }

    private fun ipStr(b: ByteArray): String = b.joinToString(".") { (it.toInt() and 255).toString() }

    private fun protoName(proto: Int): String = when (proto) {
        6 -> "TCP"
        17 -> "UDP"
        1 -> "ICMP"
        else -> "IP$proto"
    }

    /** 通过系统连接归属表把五元组映射到发起应用的 UID；每个流只查询一次。 */
    private fun resolveUid(info: PktInfo): Int {
        if ((info.proto != 6 && info.proto != 17) || info.sport <= 0 || info.dport <= 0) return -1
        val key = "${info.proto}:${ipStr(info.src)}:${info.sport}->${ipStr(info.dst)}:${info.dport}"
        val reverseKey = "${info.proto}:${ipStr(info.dst)}:${info.dport}->${ipStr(info.src)}:${info.sport}"
        uidByFlow[key]?.let { if (it > 0) return it }
        uidByFlow[reverseKey]?.let { if (it > 0) return it }
        val cm = connectivityManager
        val uid = if (cm != null) {
            val local = InetSocketAddress(InetAddress.getByAddress(info.src), info.sport)
            val remote = InetSocketAddress(InetAddress.getByAddress(info.dst), info.dport)
            runCatching { cm.getConnectionOwnerUid(info.proto, local, remote) }.getOrDefault(-1)
                .let { if (it > 0) it else runCatching { cm.getConnectionOwnerUid(info.proto, remote, local) }.getOrDefault(-1) }
                .let { if (it > 0) it else -1 }
        } else -1
        // 只缓存成功结果；首包可能早于系统连接表建立，后续包继续重试，避免整条流被永久归到“未知应用”。
        if (uid > 0) {
            if (uidByFlow.size > 8192) uidByFlow.clear()
            uidByFlow[key] = uid
            uidByFlow[reverseKey] = uid
        }
        return uid
    }

    private fun ownerFor(uid: Int): AppOwner {
        if (uid == -2) return AppOwner("ipv6", -2, "系统 · IPv6 局域网发现", "")
        if (uid == 0) return AppOwner("system", 0, "Android 系统", "android")
        if (uid < 0) return AppOwner("unknown", 0, "系统 · 其他流量", "")
        return ownerByUid.getOrPut(uid) {
            var pkg = ""
            var label = ""
            runCatching {
                val pkgs = packageManager.getPackagesForUid(uid)
                pkg = pkgs?.firstOrNull().orEmpty()
                if (pkg.isBlank()) pkg = packageManager.getNameForUid(uid)?.substringBefore(':').orEmpty()
                if (pkg.isNotBlank()) {
                    label = packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
                }
            }
            if (label.isBlank()) label = if (pkg.isNotBlank()) pkg else "UID $uid"
            AppOwner(uid.toString(), uid, label, pkg)
        }
    }

    private fun handle(p: ByteArray, uid: Int) {
        if (p.size < 20 || (p[0].toInt() ushr 4) != 4) return
        val ihl = (p[0].toInt() and 15) * 4
        if (ihl < 20 || p.size < ihl) return
        val total = ((p[2].toInt() and 255) shl 8) or (p[3].toInt() and 255)
        if (total < ihl || p.size < total) return
        val proto = p[9].toInt() and 255
        val src = p.copyOfRange(12, 16); val dst = p.copyOfRange(16, 20)
        val key = "$proto:${ipStr(src)}→${ipStr(dst)}:${be16(p, ihl)}→${be16(p, ihl + 2)}"
        when (proto) {
            17 -> {
                if (ihl + 8 > total) return
                val payload = p.copyOfRange(ihl + 8, total)
                val existing = udp[key]
                if (existing != null) {
                    existing.send(payload)
                } else {
                    val flow = createUdpFlow(key, src, dst, be16(p, ihl), be16(p, ihl + 2), uid) ?: return
                    udp[key] = flow
                    flow.send(payload)
                }
            }
            6 -> {
                if (ihl + 14 > total) return
                val flags = p[ihl + 13].toInt() and 255
                val existing = tcp[key]
                if (existing != null) {
                    existing.offer(p.copyOf(total))
                } else if (flags and 2 != 0) {
                    if (!tcpPermits.tryAcquire()) {
                        // 并发中转连接已满：直接 RST，避免无界建线程/套接字；原始包已在 pcap 里。
                        refuseTcp(p, ihl, total, src, dst, uid)
                        return
                    }
                    val flow = TcpFlow(key, src, dst, be16(p, ihl), be16(p, ihl + 2), p.copyOf(total), uid)
                    tcp[key] = flow
                    flow.start()
                }
            }
        }
    }

    private fun createUdpFlow(key: String, src: ByteArray, dst: ByteArray, sport: Int, dport: Int, uid: Int): UdpFlow? {
        synchronized(udpLock) {
            if (udp.size >= MAX_UDP_FLOWS) return null
            val sel = udpSelector ?: return null
            var ch: DatagramChannel? = null
            try {
                ch = DatagramChannel.open()
                ch.configureBlocking(false)
                // 非连接通道必须先显式绑定本地临时端口，否则 send() 在部分 Android 版本会抛异常且 message 为空。
                ch.bind(InetSocketAddress(0))
                runCatching { ch.socket().broadcast = true }
                if (!protect(ch.socket())) LogBus.w("PCAP", "protect UDP socket 返回 false（已通过 disallowed 绕过 VPN，继续转发）")
                // 不 connect：广播（255.255.255.255 / 子网广播）用 send(dst) 发出，
                // 这样设备从单播 IP 回包时 unconnected 通道也能收到；unicast 同样兼容。
                val flow = UdpFlow(key, src, dst, sport, dport, ch, uid)
                udp[key] = flow
                sel.wakeup()
                ch.register(sel, SelectionKey.OP_READ, flow)
                return flow
            } catch (t: Throwable) {
                LogBus.w("PCAP", "创建 UDP 转发失败（${ipStr(dst)}:$dport）：${t.message}")
                runCatching { ch?.close() }
                return null
            }
        }
    }

    private fun refuseTcp(p: ByteArray, ihl: Int, total: Int, src: ByteArray, dst: ByteArray, uid: Int) {
        runCatching {
            val seq = be32(p, ihl + 4)
            val off = ((p[ihl + 12].toInt() ushr 4) and 15) * 4
            val payloadLen = (total - ihl - off).coerceAtLeast(0)
            val flags = p[ihl + 13].toInt() and 255
            val ack = seq + payloadLen + (if (flags and 2 != 0) 1 else 0) + (if (flags and 1 != 0) 1 else 0)
            tunWrite(ipTcp(dst, src, be16(p, ihl + 2), be16(p, ihl), 0, ack, 0x14, ByteArray(0)), uid)
        }
    }

    private fun writePcapHeader(out: DataOutputStream) {
        out.writeInt(0xD4C3B2A1.toInt()); out.write(byteArrayOf(2, 0, 4, 0))
        out.writeInt(0); out.writeInt(0); out.writeInt(Integer.reverseBytes(65535)); out.writeInt(Integer.reverseBytes(101))
        out.flush()
    }

    private fun ensureAppWriter(owner: AppOwner, stat: AppCaptureStat): DataOutputStream {
        appWriters[owner.key]?.let { return it }
        val safe = owner.label.replace(Regex("[^\\p{L}\\p{N}_-]"), "_").take(24).ifBlank { "app" }
        val f = File(PcapBus.workDir(this), "QingChai_${captureStamp}_${safe}_${owner.uid}.pcap")
        val out = DataOutputStream(FileOutputStream(f))
        writePcapHeader(out)
        stat.filePath = f.absolutePath
        appWriters[owner.key] = out
        return out
    }

    fun flushAppWriters() {
        synchronized(appLock) {
            appWriters.values.forEach { runCatching { it.flush() } }
        }
    }

    private fun closeAppWriters() {
        synchronized(appLock) {
            appWriters.values.forEach { runCatching { it.flush(); it.close() } }
            appWriters.clear()
        }
    }

    private fun record(p: ByteArray, uid: Int = -1) {
        val now = System.currentTimeMillis()
        val info = parsePkt(p)
        val brief = if (info != null) {
            val src = ipStr(info.src) + if (info.sport > 0) ":${info.sport}" else ""
            val dst = ipStr(info.dst) + if (info.dport > 0) ":${info.dport}" else ""
            PcapPacketBrief(now, protoName(info.proto), src, dst, p.size)
        } else PcapPacketBrief(now, "RAW", "", "", p.size)
        synchronized(pcapLock) {
            try {
                val out = pcap
                if (out != null) {
                    out.writeInt(Integer.reverseBytes((now / 1000).toInt()))
                    out.writeInt(Integer.reverseBytes(((now % 1000) * 1000).toInt()))
                    out.writeInt(Integer.reverseBytes(p.size)); out.writeInt(Integer.reverseBytes(p.size)); out.write(p)
                    PcapBus.packets++
                }
            } catch (t: Throwable) {
                if (active) LogBus.e("PCAP", "写入 pcap 失败", t)
            }
        }
        val owner = ownerFor(uid)
        synchronized(appLock) {
            try {
                val stat = PcapApps.get(owner)
                stat.add(brief)
                val out = ensureAppWriter(owner, stat)
                out.writeInt(Integer.reverseBytes((now / 1000).toInt()))
                out.writeInt(Integer.reverseBytes(((now % 1000) * 1000).toInt()))
                out.writeInt(Integer.reverseBytes(p.size)); out.writeInt(Integer.reverseBytes(p.size)); out.write(p)
                out.flush()
            } catch (t: Throwable) {
                if (active) LogBus.w("PCAP", "写入应用 pcap 失败：${t.message}")
            }
        }
    }

    private fun tunWrite(p: ByteArray, uid: Int = -1) {
        synchronized(writeLock) {
            record(p, uid)
            try {
                output?.write(p); output?.flush()
            } catch (_: Throwable) {}
        }
    }

    private fun udpLoop(sel: Selector) {
        val buf = ByteBuffer.allocate(65535)
        while (active) {
            try {
                sel.select(200)
                val it = sel.selectedKeys().iterator()
                while (it.hasNext()) {
                    val k = it.next(); it.remove()
                    if (!k.isValid) continue
                    val flow = k.attachment() as? UdpFlow ?: continue
                    val ch = k.channel() as DatagramChannel
                    var count = 0
                    while (count < 32) {
                        buf.clear()
                        val sender = try { ch.receive(buf) } catch (_: Throwable) { null } ?: break
                        val n = buf.position()
                        if (n <= 0) break
                        val data = buf.array().copyOf(n)
                        // 用真实回包来源伪造源地址：广播发现时设备以单播 IP 回应，
                        // 若仍写成 255.255.255.255，应用（如 FkShow）的 socket 会丢弃回包。
                        val fromIp = (sender as? InetSocketAddress)?.address?.address ?: flow.remoteIp
                        val fromPort = (sender as? InetSocketAddress)?.port ?: flow.remotePort
                        tunWrite(ipUdp(fromIp, flow.clientIp, fromPort, flow.clientPort, data), flow.uid)
                        count++
                    }
                }
            } catch (t: Throwable) {
                if (active) {
                    LogBus.w("PCAP", "UDP 转发异常：${t.message}")
                    runCatching { Thread.sleep(20) }
                }
            }
        }
    }

    private inner class UdpFlow(
        val key: String,
        val clientIp: ByteArray, val remoteIp: ByteArray, val clientPort: Int, val remotePort: Int,
        private val channel: DatagramChannel, val uid: Int,
    ) {
        private val target: InetSocketAddress = InetSocketAddress(InetAddress.getByAddress(remoteIp), remotePort)
        fun send(payload: ByteArray) {
            runCatching { channel.send(ByteBuffer.wrap(payload), target) }
                .onFailure { LogBus.d("PCAP", "UDP 转发发送失败（${target.address.hostAddress}:${target.port}）：${it.javaClass.simpleName}: ${it.message}") }
        }
        fun close() {
            udp.remove(key, this)
            runCatching { channel.keyFor(udpSelector)?.cancel() }
            runCatching { channel.close() }
        }
    }

    private inner class TcpFlow(
        val key: String,
        val clientIp: ByteArray, val remoteIp: ByteArray,
        val clientPort: Int, val remotePort: Int,
        syn: ByteArray, val uid: Int,
    ) {
        private val queue = LinkedBlockingQueue<ByteArray>()
        @Volatile private var closed = false
        private var socket: Socket? = null
        private var out: java.io.OutputStream? = null
        private var clientSeq = be32(syn, ((syn[0].toInt() and 15) * 4) + 4) + 1
        private var serverSeq = (System.nanoTime() and 0x7FFFFFFFL)
        private val pending = java.util.TreeMap<Long, ByteArray>()
        private val tcpLock = Any()
        private var permitReleased = false

        init { offer(syn) }
        fun offer(p: ByteArray) { if (!closed) queue.offer(p) }
        fun start() {
            val pool = tcpPool
            if (pool == null || pool.isShutdown) { close(); return }
            try {
                pool.execute { run() }
            } catch (_: RejectedExecutionException) {
                runCatching { sendTcp(0x14, ByteArray(0)) }
                close()
            }
        }

        private fun run() {
            try {
                val s = Socket()
                if (!protect(s)) LogBus.w("PCAP", "protect TCP socket 返回 false（已通过 disallowed 绕过 VPN，继续转发）")
                s.tcpNoDelay = true
                s.connect(InetSocketAddress(InetAddress.getByAddress(remoteIp), remotePort), 8000)
                s.soTimeout = 20
                socket = s; out = s.getOutputStream()
                sendTcp(0x12, ByteArray(0)) // SYN + ACK
                serverSeq++
                val inStream = s.getInputStream()
                val buf = ByteArray(16384)
                while (active && !closed) {
                    // 处理客户端发来的数据
                    var processed = 0
                    while (processed < 32) {
                        val p = queue.poll() ?: break
                        process(p)
                        processed++
                        if (closed) break
                    }
                    if (closed) break
                    try {
                        val n = inStream.read(buf)
                        if (n < 0) {
                            sendTcp(0x11, ByteArray(0))
                            break
                        }
                        if (n > 0) {
                            var off = 0
                            while (off < n) {
                                val len = min(1200, n - off)
                                sendTcp(0x18, buf.copyOfRange(off, off + len))
                                off += len
                            }
                        }
                    } catch (_: SocketTimeoutException) {
                    }
                }
            } catch (t: Throwable) {
                if (!closed) {
                    LogBus.d("PCAP", "TCP $key 转发结束：${t.message}")
                    runCatching { sendTcp(0x14, ByteArray(0)) } // RST + ACK
                }
            } finally { close() }
        }

        private fun process(p: ByteArray) {
            if (p.size < 20) return
            val ihl = (p[0].toInt() and 15) * 4
            if (ihl < 20 || p.size < ihl + 14) return
            val off = ((p[ihl + 12].toInt() ushr 4) and 15) * 4
            if (off < 20 || p.size < ihl + off) return
            val seq = be32(p, ihl + 4)
            val flags = p[ihl + 13].toInt() and 255
            val total = ((p[2].toInt() and 255) shl 8) or (p[3].toInt() and 255)
            if (total < ihl + off || p.size < total) return
            val payload = p.copyOfRange(ihl + off, total)
            if (flags and 4 != 0) { close(); return }
            if (flags and 2 != 0) { // 客户端重传 SYN：必须用最初的 SYN-ACK 序号重发，否则客户端会丢弃并反复超时
                synchronized(tcpLock) {
                    val ackSeq = serverSeq
                    if (ackSeq > 0) serverSeq = ackSeq - 1
                    sendTcp(0x12, ByteArray(0))
                    serverSeq = ackSeq
                }
                return
            }
            if (payload.isNotEmpty()) {
                if (seq + payload.size <= clientSeq) {
                    sendTcp(0x10, ByteArray(0))
                } else {
                    val usable = if (seq < clientSeq) payload.copyOfRange((clientSeq - seq).toInt(), payload.size) else payload
                    val usableSeq = maxOf(seq, clientSeq)
                    pending[usableSeq] = usable
                    while (pending.isNotEmpty() && pending.firstKey() == clientSeq) {
                        val data = pending.remove(clientSeq)!!
                        out?.write(data); out?.flush()
                        clientSeq += data.size
                    }
                    sendTcp(0x10, ByteArray(0))
                }
            }
            if (flags and 1 != 0) {
                clientSeq = maxOf(clientSeq, seq + payload.size + 1)
                sendTcp(0x11, ByteArray(0))
                runCatching { socket?.shutdownOutput() }
            }
        }

        private fun sendTcp(flags: Int, payload: ByteArray) {
            synchronized(tcpLock) {
                if (closed) return
                tunWrite(ipTcp(remoteIp, clientIp, remotePort, clientPort, serverSeq, clientSeq, flags, payload), uid)
                if (payload.isNotEmpty()) serverSeq += payload.size
                if (flags and 1 != 0) serverSeq++
            }
        }

        fun close() {
            if (closed) return
            closed = true
            runCatching { socket?.close() }
            tcp.remove(key, this)
            if (!permitReleased) {
                permitReleased = true
                tcpPermits.release()
            }
        }
    }

    private fun ipUdp(src: ByteArray, dst: ByteArray, sport: Int, dport: Int, payload: ByteArray): ByteArray {
        val udpPacket = ByteArray(8 + payload.size)
        put16(udpPacket, 0, sport); put16(udpPacket, 2, dport); put16(udpPacket, 4, udpPacket.size)
        payload.copyInto(udpPacket, 8)
        put16(udpPacket, 6, checksum(udpPacket, pseudoHeader(src, dst, 17, udpPacket.size)))
        return ip(src, dst, 17, udpPacket)
    }

    private fun ipTcp(
        src: ByteArray, dst: ByteArray, sport: Int, dport: Int,
        seq: Long, ack: Long, flags: Int, payload: ByteArray,
    ): ByteArray {
        val tcpPacket = ByteArray(20 + payload.size)
        put16(tcpPacket, 0, sport); put16(tcpPacket, 2, dport)
        put32(tcpPacket, 4, seq); put32(tcpPacket, 8, ack)
        tcpPacket[12] = 0x50; tcpPacket[13] = flags.toByte()
        put16(tcpPacket, 14, 64240)
        payload.copyInto(tcpPacket, 20)
        put16(tcpPacket, 16, checksum(tcpPacket, pseudoHeader(src, dst, 6, tcpPacket.size)))
        return ip(src, dst, 6, tcpPacket)
    }

    private fun ip(src: ByteArray, dst: ByteArray, proto: Int, payload: ByteArray): ByteArray {
        val p = ByteArray(20 + payload.size)
        p[0] = 0x45; put16(p, 2, p.size); put16(p, 4, (packetId.getAndIncrement() and 0xFFFF).toInt())
        p[6] = 0x40; p[8] = 64; p[9] = proto.toByte()
        src.copyInto(p, 12); dst.copyInto(p, 16)
        put16(p, 10, checksum(p.copyOf(20), ByteArray(0)))
        payload.copyInto(p, 20)
        return p
    }

    private fun pseudoHeader(src: ByteArray, dst: ByteArray, proto: Int, len: Int): ByteArray {
        val p = ByteArray(12)
        src.copyInto(p, 0); dst.copyInto(p, 4); p[9] = proto.toByte(); put16(p, 10, len)
        return p
    }

    private fun checksum(data: ByteArray, pseudo: ByteArray): Int {
        var sum = 0L
        fun add(b: ByteArray) {
            var i = 0
            while (i + 1 < b.size) { sum += ((b[i].toInt() and 255) shl 8) or (b[i + 1].toInt() and 255); i += 2 }
            if (i < b.size) sum += (b[i].toInt() and 255) shl 8
        }
        add(pseudo); add(data)
        while (sum ushr 16 != 0L) sum = (sum and 0xFFFF) + (sum ushr 16)
        return (sum.inv() and 0xFFFF).toInt()
    }

    private fun be16(b: ByteArray, o: Int) = ((b[o].toInt() and 255) shl 8) or (b[o + 1].toInt() and 255)
    private fun be32(b: ByteArray, o: Int) = ((b[o].toInt() and 255).toLong() shl 24) or
        ((b[o + 1].toInt() and 255).toLong() shl 16) or ((b[o + 2].toInt() and 255).toLong() shl 8) or
        (b[o + 3].toInt() and 255).toLong()
    private fun put16(b: ByteArray, o: Int, v: Int) { b[o] = (v ushr 8).toByte(); b[o + 1] = v.toByte() }
    private fun put32(b: ByteArray, o: Int, v: Long) {
        b[o] = (v ushr 24).toByte(); b[o + 1] = (v ushr 16).toByte(); b[o + 2] = (v ushr 8).toByte(); b[o + 3] = v.toByte()
    }

    private fun stopCapture(message: String) {
        if (!active && pcap == null) return
        active = false
        PcapBus.running = false
        if (boundWifiForForward) {
            runCatching { connectivityManager?.bindProcessToNetwork(prevProcessNetwork) }
            boundWifiForForward = false
            prevProcessNetwork = null
        }
        if (current === this) current = null
        closeAppWriters()
        udp.values.forEach { it.close() }; udp.clear()
        tcp.values.toList().forEach { it.close() }; tcp.clear()
        runCatching { tun?.close() }
        runCatching { udpSelector?.wakeup() }
        runCatching { udpSelector?.close() }
        udpSelector = null
        runCatching { tcpPool?.shutdownNow() }
        tcpPool = null
        synchronized(pcapLock) { runCatching { pcap?.flush(); pcap?.close() } }
        tun = null; pcap = null
        uidByFlow.clear()
        captureFile?.let {
            if (it.length() > 24) {
                PcapBus.lastFile = it
                LogBus.i("PCAP", "抓包完成（会话缓存，待手动导出）：${it.name}，${PcapBus.packets} 包")
            }
        }
        PcapBus.status = message
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
    }

    override fun onDestroy() { stopCapture("已停止"); super.onDestroy() }
    override fun onRevoke() { stopCapture("VPN 权限已收回"); super.onRevoke() }
}
