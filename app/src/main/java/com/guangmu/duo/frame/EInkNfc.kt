package com.guangmu.duo.frame

import android.nfc.Tag
import android.nfc.tech.IsoDep
import org.anarres.lzo.LzoAlgorithm
import org.anarres.lzo.LzoCompressor
import org.anarres.lzo.LzoLibrary
import org.anarres.lzo.lzo_uintp
import java.io.IOException

class PinRequiredException : Exception("卡片已开启 PIN 校验")
class PinWrongException(val code: String) : Exception("PIN 校验失败 ($code)")
class EInkWriteException(message: String) : Exception(message)

/**
 * 墨水屏卡片 NFC 协议（ISO-DEP / APDU），移植自原「光影画框」IsoDepUtils + CompressUtils。
 */
object EInkNfc {

    private const val CMD_INIT = "F0D801FE050000000000"
    private const val CMD_INFO1 = "00D1000000"
    private const val CMD_INFO2 = "F0D8000005000000000E"

    private val lzo: LzoCompressor by lazy {
        LzoLibrary.getInstance().newCompressor(LzoAlgorithm.LZO1X, null)
    }

    class Progress(val current: Int, val total: Int, val label: String)

    // ---------- hex ----------

    fun hexToBytes(s: String): ByteArray {
        val clean = s.replace(" ", "").replace(":", "").replace("\n", "").replace("\r", "")
        require(clean.length % 2 == 0) { "HEX 长度必须为偶数" }
        val out = ByteArray(clean.length / 2)
        for (i in out.indices) {
            out[i] = ((Character.digit(clean[i * 2], 16) shl 4) or Character.digit(clean[i * 2 + 1], 16)).toByte()
        }
        return out
    }

    fun bytesToHex(b: ByteArray): String {
        val sb = StringBuilder(b.size * 2)
        for (v in b) sb.append(String.format("%02X", v.toInt() and 0xFF))
        return sb.toString()
    }

    private fun tx(iso: IsoDep, vararg bytes: Int): String = bytesToHex(iso.transceive(ByteArray(bytes.size) { bytes[it].toByte() }))

    fun openIsoDep(tag: Tag): IsoDep? {
        val iso = IsoDep.get(tag) ?: return null
        try {
            iso.connect()
            iso.timeout = 50000
            com.guangmu.duo.LogBus.i("NFC", "ISO-DEP 已连接，最长 APDU ${iso.maxTransceiveLength} 字节，超时 ${iso.timeout}ms")
            return iso
        } catch (_: IOException) {
            return null
        }
    }

    fun verifyPin(iso: IsoDep, pinHex: String): Boolean {
        if (pinHex.isEmpty() || pinHex.length % 2 != 0 || !pinHex.matches(Regex("^[A-Fa-f0-9]+$"))) return false
        val cmd = "00200001" + String.format("%02x", pinHex.length / 2) + pinHex
        return bytesToHex(iso.transceive(hexToBytes(cmd))) == "9000"
    }

    private fun readInfoConnected(iso: IsoDep, pinHex: String?): EInkInfo {
        iso.transceive(hexToBytes(CMD_INIT))
        val d1 = iso.transceive(hexToBytes(CMD_INFO1))
        var d2 = iso.transceive(hexToBytes(CMD_INFO2))
        var h2 = bytesToHex(d2)
        if (h2 == "6985") {
            if (pinHex.isNullOrEmpty()) throw PinRequiredException()
            if (!verifyPin(iso, pinHex)) throw PinWrongException("6985")
            d2 = iso.transceive(hexToBytes(CMD_INFO2))
            h2 = bytesToHex(d2)
        }
        val raw = bytesToHex(d1) + "|" + bytesToHex(d2)
        com.guangmu.duo.LogBus.d("NFC", "原始信息 $raw")
        val info = EInkInfoParser.parse(d1 + d2)
        if (!info.valid) throw EInkWriteException("未能解析卡片信息（$h2）")
        com.guangmu.duo.LogBus.i("NFC", "读卡 ${info.width}x${info.height}，deviceType=${info.deviceType}，size=${info.size}，scan=${info.refreshScan}，compress=${info.compress}，color=${info.colorLabel}/${info.colorDesc}，palette=${info.colorType}")
        return info.copy(pinRequired = false)
    }

    /** 打开会话并读取设备信息；卡片需要 PIN 时抛出 [PinRequiredException] / [PinWrongException] */
    fun readInfo(tag: Tag, pinHex: String? = null): EInkInfo {
        val iso = openIsoDep(tag) ?: throw EInkWriteException("无法建立 ISO-DEP 连接")
        try {
            return readInfoConnected(iso, pinHex)
        } finally {
            try { iso.close() } catch (_: Exception) {}
        }
    }

    /** 在同一个 ISO-DEP 会话中读卡、编码并写入，避免重开标签导致 tag was lost。 */
    fun writeImage(
        tag: Tag,
        pinHex: String?,
        onProgress: (Progress) -> Unit,
        encoder: (EInkInfo) -> EInkEncoder.Encoded,
    ): EInkInfo {
        val iso = openIsoDep(tag) ?: throw EInkWriteException("无法建立 ISO-DEP 连接")
        try {
            onProgress(Progress(0, 100, "正在读取卡片参数…"))
            val info = readInfoConnected(iso, pinHex)
            val encoded = try {
                encoder(info)
            } catch (t: Throwable) {
                com.guangmu.duo.LogBus.e("NFC", "图像编码失败：${info.width}x${info.height}，type=${info.deviceType}，size=${info.size}", t)
                throw t
            }
            return writeEncodedConnected(iso, info, encoded, onProgress)
        } catch (t: Throwable) {
            com.guangmu.duo.LogBus.e("NFC", "写入会话异常", t)
            throw t
        } finally {
            try { iso.close() } catch (_: Exception) {}
        }
    }

    /**
     * 完整写入流程：初始化 → 读卡 → 分包发送 → 刷屏。
     * @param encoded EInkEncoder.encode 的输出
     * @param pinHex  卡片 PIN（HEX），未设置则 null
     */
    fun writeImage(
        tag: Tag,
        pinHex: String?,
        encoded: EInkEncoder.Encoded,
        expectedInfo: EInkInfo? = null,
        onProgress: (Progress) -> Unit,
    ): EInkInfo = writeImage(tag, pinHex, onProgress) { info ->
        if (expectedInfo != null && (expectedInfo.width != info.width || expectedInfo.height != info.height ||
                expectedInfo.deviceType != info.deviceType || expectedInfo.size != info.size)) {
            throw EInkWriteException("卡片参数发生变化，请返回后重新读取并调整图片")
        }
        encoded
    }

    private fun writeEncodedConnected(
        iso: IsoDep,
        info: EInkInfo,
        encoded: EInkEncoder.Encoded,
        onProgress: (Progress) -> Unit,
    ): EInkInfo {
        require(encoded.layers.isNotEmpty() && encoded.layers.all { it.isNotEmpty() }) { "编码结果为空，已中止写入" }
        com.guangmu.duo.LogBus.i("NFC", "写入参数 ${info.width}x${info.height}，类型 ${info.deviceType}，分包 ${info.size}，压缩 ${info.compress}，编码 ${encoded.layers.size} 层/${encoded.chunks} 块")
        val total = encoded.layers.size + 1
        encoded.layers.forEachIndexed { slot, layer ->
            onProgress(Progress(slot, total, "正在写入第 ${slot + 1}/${encoded.layers.size} 包…"))
            writeBmpData(iso, info, layer, encoded.chunks, slot) { p, l ->
                onProgress(Progress(slot.toFloat().plus(p).toInt(), total, l))
            }
        }
        onProgress(Progress(total - 1, total, "正在刷新屏幕…"))
        if (!refreshScreen(iso, 0)) throw EInkWriteException("刷屏失败")
        onProgress(Progress(total, total, "写入完成"))
        return info
    }

    /** 修改 PIN：80 D9 01 02 len oldHex FF newHex */
    fun updatePin(tag: Tag, oldPinHex: String, newPinHex: String): String {
        val iso = openIsoDep(tag) ?: throw EInkWriteException("无法建立 ISO-DEP 连接")
        try {
            val data = hexToBytes(oldPinHex + "FF" + newPinHex)
            val apdu = ByteArray(5 + data.size)
            apdu[0] = 0x80.toByte(); apdu[1] = 0xD9.toByte(); apdu[2] = 0x01; apdu[3] = 0x02; apdu[4] = data.size.toByte()
            System.arraycopy(data, 0, apdu, 5, data.size)
            return bytesToHex(iso.transceive(apdu))
        } finally {
            try { iso.close() } catch (_: Exception) {}
        }
    }

    /** 打开会话执行一条原始 APDU */
    fun rawApdu(tag: Tag, hex: String): String {
        val iso = openIsoDep(tag) ?: throw EInkWriteException("无法建立 ISO-DEP 连接")
        try {
            iso.transceive(hexToBytes(CMD_INIT))
            return bytesToHex(iso.transceive(hexToBytes(hex)))
        } finally {
            try { iso.close() } catch (_: Exception) {}
        }
    }

    // ---------- 数据写入 ----------

    private fun writeBmpData(
        iso: IsoDep,
        info: EInkInfo,
        layer: ByteArray,
        chunks: Int,
        slot: Int,
        onProgress: (Float, String) -> Unit,
    ) {
        if (info.compress) {
            var w = info.width; var h = info.height
            val group = if (info.colorDesc != null && info.colorLabel == "黑白红黄四色") 4 else 8
            if (info.refreshScan == 0) {
                val r = h % group; if (r != 0) h += group - r
            } else {
                val r = w % group; if (r != 0) w += group - r
            }
            val bytes = (w * h) / group
            if (layer.size < bytes) com.guangmu.duo.LogBus.w("NFC", "压缩编码 ${layer.size} 字节 < 预期 $bytes，按协议补零")
            val raw = ByteArray(bytes)
            System.arraycopy(layer, 0, raw, 0, minOf(bytes, layer.size))
            val totalBlocks = if (bytes > 2000) (bytes + 1999) / 2000 else 1
            var blockIdx = 0
            var done = 0
            if (bytes > 2000) {
                val full = bytes / 2000
                for (b in 0 until full) {
                    val comp = compress(raw.copyOfRange(b * 2000, b * 2000 + 2000))
                    val r = sendCompressed(iso, comp, slot, blockIdx)
                    if (r != "9000") throw EInkWriteException("压缩写入失败：$r")
                    blockIdx++
                    done++
                    onProgress(done.toFloat() / totalBlocks, "压缩发送中 $done/$totalBlocks")
                }
                val rem = bytes % 2000
                if (rem != 0) {
                    val comp = compress(raw.copyOfRange(full * 2000, full * 2000 + rem))
                    val r = sendCompressed(iso, comp, slot, blockIdx)
                    if (r != "9000") throw EInkWriteException("压缩写入失败：$r")
                    done++
                    onProgress(1f, "压缩发送完成")
                }
            } else {
                val comp = compress(raw)
                val r = sendCompressed(iso, comp, slot, 0)
                if (r != "9000") throw EInkWriteException("压缩写入失败：$r")
                onProgress(1f, "压缩发送完成")
            }
            return
        }
        // 非压缩：每包 250 字节。原 App 的 WriteBmpdataEx 在编码结果不足 chunks*250 时
        // 会在末尾补零，防止分包切片越界（length=121600; index=123105）。
        val safeChunks = chunks.coerceAtLeast(1)
        val len = safeChunks * 250
        val data = ByteArray(len)
        System.arraycopy(layer, 0, data, 0, minOf(len, layer.size))
        if (layer.size != len) {
            com.guangmu.duo.LogBus.w("NFC", "编码 ${layer.size} 字节，分包 $len 字节，已按原协议补齐")
        }
        val apdu = ByteArray(255)
        apdu[0] = 0xF0.toByte(); apdu[1] = 0xD2.toByte(); apdu[2] = slot.toByte(); apdu[4] = 0xFA.toByte()
        for (i in 0 until safeChunks) {
            apdu[3] = i.toByte()
            System.arraycopy(data, i * 250, apdu, 5, 250)
            val resp = bytesToHex(iso.transceive(apdu))
            if (!resp.endsWith("9000")) throw EInkWriteException("发送失败（块 $i）：$resp")
            if (i % 4 == 0 || i == safeChunks - 1) onProgress((i + 1).toFloat() / safeChunks, "发送中 ${i + 1}/$safeChunks")
        }
    }

    private fun compress(data: ByteArray): ByteArray {
        val cap = data.size + data.size / 16 + 64 + 3
        val out = ByteArray(cap)
        val outLen = lzo_uintp(cap)
        lzo.compress(data, 0, data.size, out, 0, outLen)
        return out.copyOf(outLen.value.coerceAtMost(cap))
    }

    private fun sendCompressed(iso: IsoDep, comp: ByteArray, slot: Int, blockIdx: Int): String {
        var chunkIdx = 0
        if (comp.size > 250) {
            val rem = comp.size % 250
            val full = comp.size / 250
            for (i in 0 until full) {
                val apdu = ByteArray(257)
                apdu[0] = 0xF0.toByte(); apdu[1] = 0xD3.toByte(); apdu[2] = slot.toByte(); apdu[3] = 0
                if (rem == 0 && i == full - 1) apdu[3] = 1
                apdu[4] = 0xFC.toByte(); apdu[5] = blockIdx.toByte(); apdu[6] = chunkIdx.toByte()
                System.arraycopy(comp, i * 250, apdu, 7, 250)
                val r = sendChecked(iso, apdu)
                if (r != "9000") return r
                chunkIdx++
            }
            if (rem == 0) return "9000"
            val apdu = ByteArray(rem + 7)
            apdu[0] = 0xF0.toByte(); apdu[1] = 0xD3.toByte(); apdu[2] = slot.toByte(); apdu[3] = 1
            apdu[4] = (rem + 2).toByte(); apdu[5] = blockIdx.toByte(); apdu[6] = chunkIdx.toByte()
            System.arraycopy(comp, full * 250, apdu, 7, rem)
            return sendChecked(iso, apdu)
        }
        val apdu = ByteArray(comp.size + 7)
        apdu[0] = 0xF0.toByte(); apdu[1] = 0xD3.toByte(); apdu[2] = slot.toByte(); apdu[3] = 1
        apdu[4] = (comp.size + 2).toByte(); apdu[5] = blockIdx.toByte(); apdu[6] = 0
        System.arraycopy(comp, 0, apdu, 7, comp.size)
        return sendChecked(iso, apdu)
    }

    private fun sendChecked(iso: IsoDep, apdu: ByteArray): String {
        val hex = bytesToHex(iso.transceive(apdu))
        return if (hex.length >= 4 && hex.endsWith("9000")) "9000" else hex
    }

    // ---------- 刷屏 ----------

    private fun refreshScreen(iso: IsoDep, slot: Int): Boolean {
        val r = tx(iso, 0xF0, 0xD4, 0x85, slot or 0x80, 0x00)
        com.guangmu.duo.LogBus.i("NFC", "刷屏响应：$r")
        when {
            r == "698A" -> return false
            r == "6986" || r == "68C6" -> {
                val r2 = tx(iso, 0xF0, 0xD4, 0x85, 0x00, 0x00)
                return r2 == "009000" || r2 == "9000" || r2 == "019000"
            }
            r == "019000" -> return true
            r == "009000" || r == "9000" -> return pollRefresh(iso)
            else -> {
                val r3 = tx(iso, 0xF0, 0xD4, 0x85, slot, 0x00)
                if (r3 != "9000") return false
                val r4 = tx(iso, 0xF0, 0xD4, 0x85, 0x00, 0x00)
                return r4 == "009000" || r4 == "9000" || r4 == "019000"
            }
        }
    }

    private fun pollRefresh(iso: IsoDep): Boolean {
        for (i in 0 until 1000) {
            val r = tx(iso, 0xF0, 0xDE, 0x00, 0x00, 0x01)
            when (r) {
                "009000" -> { com.guangmu.duo.LogBus.i("NFC", "刷屏完成（轮询 ${i + 1} 次）"); return true }
                "019000" -> Thread.sleep(100)
                else -> return false
            }
        }
        return false
    }
}