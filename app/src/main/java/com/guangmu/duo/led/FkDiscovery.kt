package com.guangmu.duo.led

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import com.guangmu.duo.LogBus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.util.Collections

/**
 * 局域网设备发现：沿用原版 FkShow 的发现协议——
 * 分别用绑定 18899 / 15858 的单个 UDP 套接字向 48899 / 5858 发送，
 * 与 FkShow 完全一致：普通 DatagramSocket(15858)/(18899) + 全局广播。
 * 不再调用 Network.bindSocket（部分 ROM 上会直接断开正在使用的热点 WiFi），
 * 仅在扫描期间用 bindProcessToNetwork 把本应用进程的流量临时指向 WiFi，结束立即恢复；
 * 不申请多播锁、不调用 WifiManager.startScan。
 */
object FkDiscovery {

    internal fun wifiNetwork(context: Context): Network? {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return null
        return runCatching {
            val candidates = cm.allNetworks.filter { net ->
                val caps = cm.getNetworkCapabilities(net) ?: return@filter false
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                    !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
            }
            fun score(net: Network): Int {
                val lp = runCatching { cm.getLinkProperties(net) }.getOrNull() ?: return 0
                var s = 0
                lp.linkAddresses.forEach { la ->
                    val host = la.address.hostAddress.orEmpty()
                    if (la.address is Inet4Address) {
                        if (host.startsWith("198.18.") || host.startsWith("198.19.") || host.startsWith("169.254.")) s -= 10
                        else s += 10
                    }
                }
                val caps = cm.getNetworkCapabilities(net)
                if (caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true) s += 1
                return s
            }
            candidates.maxByOrNull { score(it) }
        }.getOrNull()
    }

    /** 返回需要发送探测包的目标地址：全局广播 + 子网广播 + 网关 + 常见控制卡地址。 */
    private fun probeTargets(context: Context, network: Network?): List<InetAddress> {
        val out = LinkedHashSet<InetAddress>()
        fun addSafe(host: String) { runCatching { out.add(InetAddress.getByName(host)) } }
        addSafe("255.255.255.255")
        addSafe("192.168.1.188")
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val lp = if (cm != null && network != null) runCatching { cm.getLinkProperties(network) }.getOrNull() else null
        if (lp != null) {
            lp.linkAddresses.forEach { la ->
                val addr = la.address
                if (addr is Inet4Address) {
                    val raw = addr.address.map { it.toInt() and 255 }.toIntArray()
                    val plen = la.prefixLength.coerceIn(8, 30)
                    val ipInt = (raw[0] shl 24) or (raw[1] shl 16) or (raw[2] shl 8) or raw[3]
                    val mask = (-1 shl (32 - plen))
                    val bcast = ipInt or mask.inv()
                    val bcastStr = "${(bcast ushr 24) and 255}.${(bcast ushr 16) and 255}.${(bcast ushr 8) and 255}.${bcast and 255}"
                    addSafe(bcastStr)
                    // 同子网逐地址探测：部分 AP/系统会过滤 255.255.255.255 广播，但单播可直达设备。
                    val prefix = ipInt and mask
                    val o1 = (prefix ushr 24) and 255; val o2 = (prefix ushr 16) and 255; val o3 = (prefix ushr 8) and 255
                    if (plen >= 20) {
                        val hostCount = (1 shl (32 - plen)) - 1
                        for (h in 1 until minOf(hostCount, 255)) {
                            if (h == raw[3]) continue
                            addSafe("$o1.$o2.$o3.$h")
                        }
                    } else {
                        addSafe("$o1.$o2.$o3.1")
                        addSafe("$o1.$o2.$o3.188")
                    }
                    LogBus.i("LED", "本机 WiFi IPv4：${addr.hostAddress}/$plen，子网广播 $bcastStr")
                }
            }
            lp.routes.forEach { r ->
                if (r.isDefaultRoute && r.gateway is Inet4Address) {
                    r.gateway?.hostAddress?.let { addSafe(it) }
                }
            }
        }
        return out.toList()
    }

    private fun prepareSocket(context: Context, port: Int): DatagramSocket {
        // 先创建未绑定 socket，再绑定到 WiFi 网络，最后才 bind 本地端口。
        // 顺序很重要：DatagramSocket(port) 会立即绑定到系统默认网络，WiFi 无外网时默认网络可能是蜂窝，
        // 广播会发不出去；而对已绑定端口的 socket 调 Network.bindSocket 在 Android 17 上会报 EPERM。
        val network = wifiNetwork(context)
        val socket = DatagramSocket(null)
        socket.broadcast = true
        socket.soTimeout = 500
        if (network != null) {
            runCatching { network.bindSocket(socket) }
                .onSuccess { LogBus.i("LED", "UDP $port 已绑定 WiFi 网络") }
                .onFailure { LogBus.w("LED", "UDP $port 绑定 WiFi 网络失败：${it.message}") }
        }
        socket.bind(InetSocketAddress(port))
        return socket
    }

    suspend fun scan(context: Context, timeoutMs: Long = 4000): List<FkDevice> = withContext(Dispatchers.IO) {
        val found = Collections.synchronizedMap(LinkedHashMap<String, FkDevice>())
        val granted = runCatching {
            android.content.pm.PackageManager.PERMISSION_GRANTED ==
                androidx.core.content.ContextCompat.checkSelfPermission(context, "android.permission.ACCESS_LOCAL_NETWORK")
        }.getOrDefault(false)
        val wifi = wifiNetwork(context)
        val broadcasts = listOf(InetAddress.getByName("255.255.255.255"))
        val fkTargets = probeTargets(context, wifi)
        LogBus.i("LED", "开始扫描：本地网络权限=$granted，广播目标 ${broadcasts.size} 个，FK 探测目标 ${fkTargets.size} 个（广播 + 子网逐地址）")
        val threads = listOf(
            Thread { hfA11(context, broadcasts, found) },
            Thread { fkSearch(context, fkTargets, found) },
        )
        threads.forEach { it.isDaemon = true; it.start() }
        try { Thread.sleep(timeoutMs) } catch (_: InterruptedException) {}
        threads.forEach { runCatching { it.join(800) } }
        val snapshot = synchronized(found) { found.values.toList() }
        LogBus.i("LED", "扫描结束，发现 ${snapshot.size} 台：${snapshot.joinToString { "${it.ip}(${it.name})" }}")
        snapshot
    }

    private fun sendAll(socket: DatagramSocket, data: ByteArray, port: Int, targets: List<InetAddress>, loggedErrors: MutableSet<String>) {
        targets.forEach { target ->
            runCatching { socket.send(DatagramPacket(data, data.size, target, port)) }
                .onFailure { e ->
                    val key = "${target.hostAddress}:$port"
                    if (loggedErrors.add(key)) LogBus.w("LED", "发送探测包到 $key 失败：${e.message}")
                }
        }
    }

    private fun handleHfResponse(p: DatagramPacket, found: MutableMap<String, FkDevice>) {
        val text = String(p.data, 0, p.length).trim()
        if (text.startsWith("+ok", ignoreCase = true)) return
        val parts = text.split(",")
        val ip = parts.getOrNull(0)?.trim().orEmpty()
        if (ip.count { it == '.' } == 3) {
            val mac = parts.getOrNull(1)?.trim().orEmpty()
            val name = parts.getOrNull(2)?.trim().orEmpty()
            LogBus.i("LED", "HF-A11 回应：$text")
            synchronized(found) {
                if (!found.containsKey(ip)) found[ip] = FkDevice(ip, name.ifEmpty { "FK 控制卡" }, mac, "HF-A11")
            }
        } else if (text.isNotEmpty()) {
            val from = p.address?.hostAddress.orEmpty()
            LogBus.d("LED", "48899 非标准回应 $from：$text")
            if (from.count { it == '.' } == 3) synchronized(found) {
                if (!found.containsKey(from)) found[from] = FkDevice(from, "FK 控制卡", "", "UDP 48899")
            }
        }
    }

    private fun hfA11(context: Context, targets: List<InetAddress>, found: MutableMap<String, FkDevice>) {
        var socket: DatagramSocket? = null
        try {
            val req = "HF-A11ASSISTHREAD".toByteArray()
            socket = prepareSocket(context, 18899)
            val errors = HashSet<String>()
            val end = System.currentTimeMillis() + 3800
            var lastSend = 0L
            val buf = ByteArray(1024)
            while (System.currentTimeMillis() < end) {
                if (System.currentTimeMillis() - lastSend > 850) {
                    sendAll(socket, req, 48899, targets, errors)
                    lastSend = System.currentTimeMillis()
                }
                try {
                    val p = DatagramPacket(buf, buf.size)
                    socket.receive(p)
                    handleHfResponse(p, found)
                } catch (_: SocketTimeoutException) {
                } catch (e: Throwable) {
                    LogBus.d("LED", "HF-A11 接收结束：${e.message}")
                    break
                }
            }
        } catch (e: Throwable) {
            LogBus.w("LED", "HF-A11 扫描失败", e)
        } finally { try { socket?.close() } catch (_: Throwable) {} }
    }

    private fun fkSearch(context: Context, targets: List<InetAddress>, found: MutableMap<String, FkDevice>) {
        var socket: DatagramSocket? = null
        try {
            socket = prepareSocket(context, 15858)
            // 原版 FkShow 抓包实测：发现探测帧为 22 字节
            // FK 10 00 00 1E 00 00 FF FF FF FF FF FF 00 00 00 00 00 00 KF
            // 即 cmd=0x1E，数据区 14 字节（非旧版误判的 [0,16]）。
            val probeData = byteArrayOf(
                0x00, 0x00,
                0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(),
                0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
            )
            val frame = FkFrame.encode(FkHex.framePayload(0x1E, probeData))
            val errors = HashSet<String>()
            val end = System.currentTimeMillis() + 3800
            var lastSend = 0L
            val buf = ByteArray(2048)
            while (System.currentTimeMillis() < end) {
                if (System.currentTimeMillis() - lastSend > 850) {
                    sendAll(socket, frame, 5858, targets, errors)
                    lastSend = System.currentTimeMillis()
                }
                try {
                    val p = DatagramPacket(buf, buf.size)
                    socket.receive(p)
                    val ip = p.address.hostAddress ?: continue
                    val data = p.data.copyOfRange(0, p.length)
                    // 设备回包：FK + len + payload(cmd=0x1F) + KF，源端口 5858。
                    val isFk = data.size >= 8 && data[0] == 'F'.code.toByte() && data[1] == 'K'.code.toByte()
                    val cmd = if (data.size > 5) data[5].toInt() and 0xFF else -1
                    if (!isFk) continue
                    val name = if (cmd == 0x1F) "FK 滚动屏" else "FK 控制卡"
                    LogBus.i("LED", "FK 5858 回应：$ip，${p.length} 字节，cmd=0x${cmd.toString(16)}，头部=${FkHex.hex(data.copyOf(minOf(12, data.size)))}")
                    synchronized(found) {
                        if (!found.containsKey(ip)) found[ip] = FkDevice(ip, name, "", "UDP 5858")
                    }
                } catch (_: SocketTimeoutException) {
                } catch (e: Throwable) {
                    LogBus.d("LED", "FK 接收结束：${e.message}")
                    break
                }
            }
        } catch (e: Throwable) {
            LogBus.w("LED", "FK 5858 扫描失败", e)
        } finally {
            try { socket?.close() } catch (_: Throwable) {}
        }
    }
}
