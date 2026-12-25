package com.guangmu.duo.led

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.Calendar

/** 霓虹滚动屏(FkShow)协议：FK 帧 + TCP 5858 + 局域网发现（移植自 FkShow 9.6 的 Q/R/S 包）。 */
data class FkDevice(
    val ip: String,
    val name: String = "",
    val mac: String = "",
    val source: String = "",
)

data class FkDeviceInfo(
    val a: Int = 0,
    val b: Int = 0,
    val c: Int = 0,
    val d: Int = 0,
    val e: Int = 0,
    val cardType: Int = 0,
    val g: Int = 0,
    val h: Int = 0,
    val l: Int = 0,
    val hwMajor: Int = 0,
    val hwMinor: Int = 0,
    val swMajor: Int = 0,
    val swMinor: Int = 0,
    val blob20: String = "",
    val mac: String = "",
    val tail20: String = "",
) {
    fun hwVersion() = "$hwMajor.$hwMinor"
    fun swVersion() = "$swMajor.$swMinor"
}

data class FkConfig(
    val ip: String = "",
    val mask: String = "",
    val gateway: String = "",
    val dns: String = "",
    val dhcp: Boolean = false,
    val port: Int = 5858,
    val wifiName: String = "",
    val hasServer: Boolean = false,
    val serverIp: String = "",
    val serverPort: Int = 0,
    val domain1: String = "",
    val domain2: String = "",
)

data class FkResponse(val payload: ByteArray) {
    val cmd: Int get() = payload.getOrElse(1) { -1 }.toInt() and 0xFF
}

/** FK 帧：'F''K' + len(LE16) + payload + 'K''F' */
object FkFrame {
    fun encode(payload: ByteArray): ByteArray {
        val out = ByteArray(payload.size + 6)
        out[0] = 'F'.code.toByte(); out[1] = 'K'.code.toByte()
        out[2] = (payload.size and 0xFF).toByte(); out[3] = ((payload.size shr 8) and 0xFF).toByte()
        System.arraycopy(payload, 0, out, 4, payload.size)
        out[4 + payload.size] = 'K'.code.toByte(); out[5 + payload.size] = 'F'.code.toByte()
        return out
    }

    /** 从字节流中解析出完整帧，返回 null 表示不完整 */
    fun tryParse(buf: ByteArray, len: Int): Pair<ByteArray, Int>? {
        if (len < 6) return null
        if (buf[0] != 'F'.code.toByte() || buf[1] != 'K'.code.toByte()) return null
        val plen = (buf[2].toInt() and 0xFF) or ((buf[3].toInt() and 0xFF) shl 8)
        val total = plen + 6
        if (len < total) return null
        val payload = buf.copyOfRange(4, 4 + plen)
        return payload to total
    }
}

object FkHex {
    fun hex(b: ByteArray): String {
        val sb = StringBuilder(b.size * 2)
        for (v in b) sb.append(String.format("%02X", v.toInt() and 0xFF))
        return sb.toString()
    }

    fun int(le: Boolean = true): (ByteArray, Int) -> Int = { b, off ->
        if (off + 4 > b.size) 0 else if (le) (b[off].toInt() and 0xFF) or ((b[off + 1].toInt() and 0xFF) shl 8) or
                ((b[off + 2].toInt() and 0xFF) shl 16) or ((b[off + 3].toInt() and 0xFF) shl 24)
        else ((b[off].toInt() and 0xFF) shl 24) or ((b[off + 1].toInt() and 0xFF) shl 16) or
                ((b[off + 2].toInt() and 0xFF) shl 8) or (b[off + 3].toInt() and 0xFF)
    }

    fun u16le(b: ByteArray, off: Int): Int = if (off + 2 > b.size) 0 else (b[off].toInt() and 0xFF) or ((b[off + 1].toInt() and 0xFF) shl 8)

    fun str(b: ByteArray, off: Int, len: Int): String {
        if (off >= b.size) return ""
        val end = minOf(b.size, off + len)
        val bytes = b.copyOfRange(off, end)
        if (bytes.isEmpty() || bytes[0] == 0xFF.toByte() || bytes[0] == 0.toByte()) return ""
        return String(bytes).trim { it <= ' ' || it == '\u0000' }
    }

    fun ip2str(v: Int): String = "${(v ushr 24) and 0xFF}.${(v ushr 16) and 0xFF}.${(v ushr 8) and 0xFF}.${v and 0xFF}"

    fun leBytes(v: Int): ByteArray = byteArrayOf((v and 0xFF).toByte(), ((v shr 8) and 0xFF).toByte(), ((v shr 16) and 0xFF).toByte(), ((v shr 24) and 0xFF).toByte())

    fun framePayload(cmd: Int, data: ByteArray = ByteArray(0)): ByteArray {
        val p = ByteArray(2 + data.size)
        p[0] = 0; p[1] = cmd.toByte()
        System.arraycopy(data, 0, p, 2, data.size)
        return p
    }
}

/** TCP 5858 客户端：FK 帧收发 + 已验证的命令 */
class FkClient(val ip: String, val port: Int = 5858, private val network: android.net.Network? = null) {

    private var socket: Socket? = null
    private var input: InputStream? = null
    private val lock = Object()
    private val responses = ArrayDeque<FkResponse>()
    @Volatile private var running = false
    private var reader: Thread? = null
    /** 设备主动断开时回调（在主线程以外触发，UI 需自行切回主线程）。 */
    @Volatile var onDisconnected: (() -> Unit)? = null

    val log = ArrayDeque<String>()
    private val logLock = Object()
    fun addLog(s: String) = synchronized(logLock) {
        com.guangmu.duo.LogBus.d("LED", "$ip: $s")
        log.addLast(s)
        while (log.size > 80) log.removeFirst()
    }
    fun logText(): String = synchronized(logLock) { log.joinToString("\n") }

    fun isConnected(): Boolean = socket?.isConnected == true && running

    suspend fun connect(timeoutMs: Int = 3000): Boolean = withContext(Dispatchers.IO) {
        close()
        try {
            val s = Socket()
            // 在 connect 前把 TCP 套接字绑定到真实 WiFi（非 VPN）网络；失败时退回系统路由。
            network?.let { net ->
                runCatching { net.bindSocket(s) }
                    .onFailure { addLog("绑定 WiFi 失败：${it.message.orEmpty()}（使用系统路由）") }
            }
            s.connect(InetSocketAddress(ip, port), timeoutMs)
            s.soTimeout = 0
            socket = s
            input = s.getInputStream()
            running = true
            synchronized(lock) { responses.clear() }
            reader = Thread { readLoop(s) }.also { it.isDaemon = true; it.start() }
            addLog("TCP 已连接 $ip:$port")
            true
        } catch (e: Exception) {
            addLog("连接失败：${e.javaClass.simpleName} ${e.message.orEmpty()}")
            false
        }
    }

    fun close() {
        running = false
        try { reader?.interrupt() } catch (_: Exception) {}
        try { socket?.close() } catch (_: Exception) {}
        socket = null
        input = null
        synchronized(lock) { responses.clear(); lock.notifyAll() }
    }

    private fun readLoop(s: Socket) {
        val buf = ByteArray(65536)
        var acc = ByteArray(8192)
        var accLen = 0
        try {
            while (running) {
                val n = s.getInputStream().read(buf)
                if (n < 0) break
                if (accLen + n > acc.size) acc = acc.copyOf((accLen + n) * 2)
                System.arraycopy(buf, 0, acc, accLen, n)
                accLen += n
                while (true) {
                    val r = FkFrame.tryParse(acc.copyOf(accLen), accLen) ?: break
                    val payload = r.first
                    val used = r.second
                    System.arraycopy(acc, used, acc, 0, accLen - used)
                    accLen -= used
                    val resp = FkResponse(payload)
                    addLog("<< ${FkHex.hex(payload.copyOf(minOf(payload.size, 16)))}${if (payload.size > 16) "…(${payload.size}B)" else ""}")
                    synchronized(lock) {
                        responses.addLast(resp)
                        if (responses.size > 32) responses.removeFirst()
                        lock.notifyAll()
                    }
                }
            }
        } catch (_: Exception) {
        } finally {
            val unexpected = running
            running = false
            addLog("连接已断开")
            if (unexpected) runCatching { onDisconnected?.invoke() }
        }
    }

    suspend fun request(cmd: Int, data: ByteArray = ByteArray(0), timeoutMs: Long = 2500, responseCmd: Int = cmd): FkResponse? = withContext(Dispatchers.IO) {
        val s = socket
        if (s == null || !s.isConnected || !running) return@withContext null
        val frame = FkFrame.encode(FkHex.framePayload(cmd, data))
        try {
            synchronized(s) { s.getOutputStream().write(frame); s.getOutputStream().flush() }
            addLog(">> cmd=$cmd len=${frame.size}")
        } catch (e: Exception) {
            addLog("发送失败：${e.message.orEmpty()}")
            return@withContext null
        }
        val deadline = System.currentTimeMillis() + timeoutMs
        synchronized(lock) {
            while (true) {
                val it = responses.iterator()
                var hit: FkResponse? = null
                while (it.hasNext()) {
                    val r = it.next()
                    if (r.cmd == responseCmd) { hit = r; it.remove(); break }
                }
                if (hit != null) return@withContext hit
                val remain = deadline - System.currentTimeMillis()
                if (remain <= 0) return@withContext null
                try { lock.wait(remain) } catch (_: InterruptedException) { return@withContext null }
            }
        }
        @Suppress("UNREACHABLE_CODE")
        null
    }

    suspend fun ping(): Boolean = request(14)?.cmd == 14

    /** cmd 8：设备信息（72/…字节） */
    suspend fun deviceInfo(): FkDeviceInfo? {
        val r = request(8) ?: return null
        val b = r.payload
        if (b.size < 72 || (b[1].toInt() and 0xFF) != 8) return null
        val le = FkHex.int(true)
        return FkDeviceInfo(
            a = FkHex.u16le(b, 4), b = FkHex.u16le(b, 6),
            c = le(b, 8), d = le(b, 12), e = le(b, 16),
            cardType = b[20].toInt() and 0xFF, g = b[21].toInt() and 0xFF,
            h = FkHex.u16le(b, 22), l = le(b, 24),
            hwMajor = b[28].toInt() and 0xFF, hwMinor = b[29].toInt() and 0xFF,
            swMajor = b[30].toInt() and 0xFF, swMinor = b[31].toInt() and 0xFF,
            blob20 = FkHex.hex(b.copyOfRange(32, minOf(52, b.size))),
            mac = if (b.size == 72) FkHex.hex(b.copyOfRange(52, 72))
            else FkHex.hex(b.copyOfRange(64, minOf(72, b.size))).chunked(2).joinToString("-"),
            tail20 = if (b.size == 72) "" else FkHex.hex(b.copyOfRange(72, minOf(92, b.size))),
        )
    }

    /** cmd 30 → 31：读取网络/服务器配置（字段布局已按原版 FkShow 抓包回包校准） */
    suspend fun readConfig(): FkConfig? {
        // 原版 FkShow 抓包请求体（cmd 0x1E 后 14 字节）：00 00 + 8 字节密钥 + FF FF + 4 字节 0
        val data = byteArrayOf(
            0x00, 0x00,
            0xA0.toByte(), 0x76, 0x4E, 0x86.toByte(), 0xB6.toByte(), 0x8C.toByte(),
            0xFF.toByte(), 0xFF.toByte(),
            0x00, 0x00, 0x00, 0x00,
        )
        var r: FkResponse? = null
        for (i in 0 until 4) {
            r = request(30, data, responseCmd = 31)
            if (r != null) break
            Thread.sleep(200)
        }
        val b = r?.payload ?: return null
        if (b.size < 28 || (b[1].toInt() and 0xFF) != 31) return null
        fun rawIp(off: Int): String = if (off + 4 > b.size) "" else
            "${b[off].toInt() and 0xFF}.${b[off + 1].toInt() and 0xFF}.${b[off + 2].toInt() and 0xFF}.${b[off + 3].toInt() and 0xFF}"
        val plen = b.size - 4
        var cfg = FkConfig(
            ip = rawIp(16),
            mask = rawIp(20),
            gateway = rawIp(24),
            dns = rawIp(24),
            dhcp = (b[28].toInt() and 0xFF) != 0,
            port = FkHex.u16le(b, 30).takeIf { it != 0 && it != 65535 } ?: 5858,
            wifiName = "",
        )
        // 扩展区：offset 36 起（mode 1B + 1B + serverPort 2B + serverIp 4B + 4B + wifiName 64B）
        if (plen == 108 || plen == 152) {
            val off = 36
            if (off + 76 <= b.size) {
                val mode = b[off].toInt() and 0xFF
                val sp = FkHex.u16le(b, off + 2).let { if (it == 0 || it == 65535) 6868 else it }
                cfg = cfg.copy(
                    hasServer = (mode and 0x0F) == 1,
                    serverPort = sp,
                    serverIp = rawIp(off + 4),
                    wifiName = FkHex.str(b, off + 12, 64),
                )
            }
            if (plen == 152 && 116 + 20 <= b.size) {
                cfg = cfg.copy(
                    domain1 = FkHex.str(b, 116, 20),
                    domain2 = FkHex.str(b, 136, 20),
                )
            }
        }
        return cfg
    }

    /** cmd 77：屏幕开关（1 开 / 0 关） */
    suspend fun setPower(on: Boolean): Boolean {
        val r = request(77, byteArrayOf((if (on) 1 else 0).toByte(), 0)) ?: return false
        return r.cmd == 77
    }

    /** cmd 10：校准屏幕时间 */
    suspend fun syncTime(): Boolean {
        val c = Calendar.getInstance()
        val data = ByteArray(2 + 24)
        val vals = intArrayOf(c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH),
            c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE), c.get(Calendar.SECOND))
        for (i in vals.indices) System.arraycopy(FkHex.leBytes(vals[i]), 0, data, 2 + i * 4, 4)
        val r = request(10, data) ?: return false
        return r.cmd == 10
    }

    /** cmd 55 → 56：查询当前节目文件长度（抓包样本为 18906 字节）。 */
    suspend fun programFileSize(): Int? {
        val r = request(55, responseCmd = 56) ?: return null
        if (r.payload.size < 8) return null
        return FkHex.int(true)(r.payload, 4).takeIf { it > 0 }
    }

    /** cmd 9：进入显示/文件传输模式（原版 FkShow 在读写前都会先发一次）。 */
    suspend fun enterProgramMode(): Boolean {
        val r = request(9, timeoutMs = 2500, responseCmd = 9) ?: return false
        return r.payload.size >= 2 && (r.payload[1].toInt() and 0xFF) == 9
    }

    /**
     * cmd 53 → 54：按原版 FkShow 抓包还原的节目文件读回。
     * 请求 data 为 18 字节：00 00（帧内前缀）+ 序号、总长度、偏移、本次长度（均为 LE32）。
     * 响应 20 字节头：01 36 01 00 + 序号、总长度、偏移、本次长度 + 数据。
     * 首块 128 字节，后续每块 998 字节。
     */
    suspend fun readProgramFile(onProgress: ((Int, Int) -> Unit)? = null): ByteArray {
        if (!running) throw java.io.IOException("连接已断开，请重新连接")
        runCatching { enterProgramMode() }
        val total = programFileSize() ?: throw java.io.IOException("未读取到节目文件长度")
        if (total > 16 * 1024 * 1024) throw java.io.IOException("节目文件长度异常：$total")
        val out = ByteArray(total)
        var offset = 0
        var index = 0
        while (offset < total) {
            val amount = minOf(if (index == 0) 128 else 998, total - offset)
            val data = ByteArray(18)
            // 原版请求体在序号前有两个 00 字节，缺失时设备会直接断开连接。
            System.arraycopy(FkHex.leBytes(index), 0, data, 2, 4)
            System.arraycopy(FkHex.leBytes(total), 0, data, 6, 4)
            System.arraycopy(FkHex.leBytes(offset), 0, data, 10, 4)
            System.arraycopy(FkHex.leBytes(amount), 0, data, 14, 4)
            val r = request(53, data, timeoutMs = 4000, responseCmd = 54)
                ?: throw java.io.IOException(if (running) "读取节目块 $index 超时" else "连接已被设备断开")
            val b = r.payload
            if (b.size < 20) throw java.io.IOException("节目块 $index 响应过短")
            val responseIndex = FkHex.int(true)(b, 4)
            val responseTotal = FkHex.int(true)(b, 8)
            val responseOffset = FkHex.int(true)(b, 12)
            val length = FkHex.int(true)(b, 16)
            if (responseIndex != index || responseOffset != offset || length != amount || b.size < 20 + length) {
                throw java.io.IOException("节目块 $index 校验失败（序号 $responseIndex / 偏移 $responseOffset / 长度 $length / 总长 $responseTotal）")
            }
            System.arraycopy(b, 20, out, offset, length)
            offset += length
            index++
            onProgress?.invoke(offset, total)
        }
        addLog("节目文件读取完成：$total 字节，$index 块")
        return out
    }

    private suspend fun sendOnly(cmd: Int, data: ByteArray = ByteArray(0)) {
        val s = socket ?: throw java.io.IOException("连接已断开")
        if (!running || !s.isConnected) throw java.io.IOException("连接已断开")
        val frame = FkFrame.encode(FkHex.framePayload(cmd, data))
        synchronized(s) { s.getOutputStream().write(frame); s.getOutputStream().flush() }
        addLog(">> cmd=$cmd len=${frame.size}")
    }

    /**
     * cmd 10（开始写节目）→ cmd 2（准备接收）→ cmd 3/33（分块写入）→ cmd 1（结束并显示）。
     * 全部按原版 FkShow 抓包还原：每块头 18 字节，数据区 998 字节。
     */
    suspend fun uploadProgramFile(data: ByteArray, onProgress: ((Int, Int) -> Unit)? = null) {
        if (data.isEmpty()) throw java.io.IOException("待发送内容为空")
        if (!running) throw java.io.IOException("连接已断开，请重新连接")
        runCatching { enterProgramMode() }
        val startData = byteArrayOf(
            0x00, 0x00, 0xEA.toByte(), 0x07, 0x00, 0x00,
            0x0C, 0x00, 0x00, 0x00,
            0x14, 0x00, 0x00, 0x00,
            0x12, 0x00, 0x00, 0x00,
            0x30, 0x00, 0x00, 0x00,
            0x10, 0x00, 0x00, 0x00,
        )
        val startResp = request(10, startData, timeoutMs = 3000, responseCmd = 10)
            ?: throw java.io.IOException(if (running) "设备未确认开始写入" else "连接已被设备断开")
        if (startResp.payload.size < 2) throw java.io.IOException("开始写入响应异常")
        val prepResp = request(2, timeoutMs = 3000, responseCmd = 33)
            ?: throw java.io.IOException(if (running) "设备未响应准备写入" else "连接已被设备断开")
        if (prepResp.payload.size < 4) throw java.io.IOException("准备写入响应异常")

        val total = data.size
        var offset = 0
        var seq = 0
        var chunkIndex = 0
        while (offset < total) {
            val len = minOf(998, total - offset)
            val body = ByteArray(18 + len)
            body[0] = 0x00; body[1] = 0x10 // short 0x1000 小端
            System.arraycopy(FkHex.leBytes(seq), 0, body, 2, 4)
            System.arraycopy(FkHex.leBytes(total), 0, body, 6, 4)
            System.arraycopy(FkHex.leBytes(offset), 0, body, 10, 4)
            System.arraycopy(FkHex.leBytes(len), 0, body, 14, 4)
            System.arraycopy(data, offset, body, 18, len)
            var ok = false
            var lastErr = "设备未响应"
            for (attempt in 0 until 3) {
                if (!running) { lastErr = "连接已断开"; break }
                val r = request(3, body, timeoutMs = 3000, responseCmd = 33)
                if (r != null && r.payload.size >= 8 && FkHex.int(true)(r.payload, 4) == offset) {
                    ok = true
                    break
                }
                lastErr = if (r == null) {
                    if (!running) "连接已断开" else "等待确认超时"
                } else "确认偏移不一致（cmd33 ${FkHex.hex(r.payload.copyOf(minOf(12, r.payload.size)))}）"
                addLog("发送块 $chunkIndex 重试 ${attempt + 1}/3：$lastErr")
                if (!running) break
                Thread.sleep(200)
            }
            if (!ok) throw java.io.IOException("发送块 $chunkIndex（偏移 $offset）失败：$lastErr")
            offset += len
            seq++
            chunkIndex++
            onProgress?.invoke(offset, total)
        }
        // 原版在所有块确认后发送 cmd 1 结束并让设备显示新节目；设备通常不再回包。
        runCatching { sendOnly(1) }
        addLog("节目内容发送完成：$total 字节，$chunkIndex 块")
    }
}