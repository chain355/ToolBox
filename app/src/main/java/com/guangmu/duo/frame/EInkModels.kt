package com.guangmu.duo.frame

/** 墨水屏卡片信息（由卡片返回的两段信息报文解析，移植自原「光影画框」loadDeviceInfo）。 */
data class EInkInfo(
    val manufacturer: String = "未知",
    val colorLabel: String = "黑白",
    val colorEN: String = "BW",
    val screen: String = "",
    val width: Int = 0,
    val height: Int = 0,
    val flipHorizontal: Boolean = false,
    val flipVertical: Boolean = false,
    /** 0 = 竖向扫描，1 = 横向扫描 */
    val refreshScan: Int = 0,
    /** 分包数量（1 或 2 等） */
    val size: Int = 1,
    val colorCount: Int = 2,
    val deviceType: Int = 0,
    val black: Int = 0,
    val white: Int = 1,
    val red: Int = 0,
    val yellow: Int = 0,
    val orange: Int = 0,
    val green: Int = 0,
    val cyan: Int = 0,
    val blue: Int = 0,
    val violet: Int = 0,
    val colorType: String = "",
    val pictureCapacity: Int = 0,
    val userData: Int = 0,
    val battery: Boolean = false,
    val appId: String = "",
    val uid: String = "",
    val compress: Boolean = false,
    val cosVersion: Int = 0,
    val specialScreen: String = "",
    val colorDesc: String? = null,
    val pinRequired: Boolean = false,
) {
    val valid: Boolean get() = width > 0 && height > 0

    /** 四色特殊屏（SE0398N 系列）走 Color4 打包 */
    val isFourColorSpecial: Boolean get() = colorDesc != null && colorLabel == "黑白红黄四色"

    fun scanLabel(): String = if (refreshScan == 0) "竖向扫描" else "横向扫描"

    fun modeLabel(): String = when {
        isFourColorSpecial -> "四色 special"
        deviceType == 6 -> "多色通用(${colorCount}色)"
        else -> colorLabel
    }
}

object EInkInfoParser {

    fun parse(raw: ByteArray): EInkInfo {
        var info = EInkInfo()
        try {
            val b = raw
            if (b.isEmpty()) return info
            if (u(b[0]) == 0xA0) {
                var manufacturer = "其他"
                when (b[2].toInt()) {
                    -128 -> manufacturer = "微芯诺"
                    -16 -> manufacturer = "其他"
                    0 -> manufacturer = "佳显"
                    16 -> manufacturer = "元太"
                    32 -> manufacturer = "奥翼"
                    48 -> manufacturer = "微风"
                    64 -> manufacturer = "PDI"
                    96 -> manufacturer = "JDF"
                    112 -> manufacturer = "DKE"
                }
                val colorLabel: String
                val colorEN: String
                when (b[4].toInt()) {
                    32 -> { colorLabel = "黑白红黄(2.0)"; colorEN = "2.0 Color" }
                    48 -> { colorLabel = "黑白红黄(3.0)"; colorEN = "3.0 Color" }
                    49 -> { colorLabel = "黑白红黄(3.1)"; colorEN = "3.1 Color" }
                    else -> {
                        colorLabel = "${(b[4].toInt() and 0xFF) shr 4} 色"
                        colorEN = "${(b[4].toInt() and 0xFF) shr 4} Color"
                    }
                }
                val height = ((u(b[5]) shl 8) or u(b[6]))
                val width = ((u(b[7]) shl 8) or u(b[8]))
                info = info.copy(
                    manufacturer = String.format("%s(%02X)", manufacturer, u(b[2])),
                    colorLabel = colorLabel, colorEN = colorEN,
                    width = width, height = height, screen = "${width}x${height}",
                    flipHorizontal = ((b[3].toInt() shr 7) and 1) == 1,
                    flipVertical = ((b[3].toInt() shr 6) and 1) == 1,
                )
            }
            // TLV 链：A1 段的字段偏移不能改动 i4，否则后续 B1/C0/D1/E0 全部错位。
            var i4 = u(b[1]) + 2
            if (i4 + 3 < b.size && u(b[i4]) == 0xA1) {
                val scan = b[i4 + 2].toInt()
                val cfg = u(b[i4 + 3])
                if (cfg != 224) {
                    val size = (cfg shr 4) and 0xF
                    val colorCount = cfg and 0xF
                    var black = info.black; var white = info.white
                    var red = info.red; var yellow = info.yellow
                    var orange = info.orange; var green = info.green
                    var cyan = info.cyan; var blue = info.blue; var violet = info.violet
                    var deviceType = info.deviceType
                    val sb = StringBuilder()
                    for (j in 0 until colorCount) {
                        val pos = i4 + 4 + j
                        if (pos >= b.size) break
                        val c = u(b[pos])
                        val kind = (c shr 5) and 0xFF
                        val shift = (3 - colorCount) + 3
                        val mask = if (colorCount == 2) 1 else 3
                        val value = if (shift in 0..30) (c shr shift) and mask else 0
                        when (kind) {
                            0 -> { black = value; sb.append("黑($value)") }
                            1 -> { white = value; sb.append("白($value)") }
                            2 -> { red = value; deviceType = 1; sb.append("红($value)") }
                            3 -> { yellow = value; deviceType = 2; sb.append("黄($value)") }
                            4 -> { orange = value; sb.append("橙($value)") }
                            5 -> { green = value; sb.append("绿($value)") }
                            6 -> { cyan = value; sb.append("青($value)") }
                            7 -> { blue = value; sb.append("蓝($value)") }
                            8 -> { violet = value; sb.append("紫($value)") }
                        }
                    }
                    info = info.copy(
                        refreshScan = scan, size = size, colorCount = colorCount,
                        black = black, white = white, red = red, yellow = yellow,
                        orange = orange, green = green, cyan = cyan, blue = blue, violet = violet,
                        deviceType = deviceType, colorType = sb.toString(),
                    )
                }
            }
            fun nextTlv(pos: Int): Int {
                if (pos < 0 || pos + 1 >= b.size) return b.size
                return pos + u(b[pos + 1]) + 2
            }
            val i14 = nextTlv(i4)
            if (i14 < b.size && u(b[i14]) == 0xB1) info = info.copy(pictureCapacity = u(b[i14 + 2]))
            val i15 = nextTlv(i14)
            if (i15 < b.size && u(b[i15]) == 0xB2) info = info.copy(userData = u(b[i15 + 2]))
            val i16 = nextTlv(i15)
            if (i16 < b.size && u(b[i16]) == 0xB3) info = info.copy(battery = b[i16 + 2].toInt() != 0)
            val i17 = nextTlv(i16)
            if (i17 < b.size && u(b[i17]) == 0xC0) info = info.copy(appId = hex(b, i17 + 2, 4))
            val i18 = nextTlv(i17)
            if (i18 < b.size && u(b[i18]) == 0xC1) info = info.copy(uid = hex(b, i18 + 2, 4))
            val i19 = nextTlv(i18)
            if (i19 < b.size && u(b[i19]) == 0xD1) {
                info = info.copy(
                    compress = b[i19 + 2].toInt() != 0,
                    cosVersion = if (b[i19 + 3].toInt() == 0x20) 2 else info.cosVersion,
                )
            }
            val i20 = nextTlv(i19)
            if (i20 < b.size && u(b[i20]) == 0xE0 && i20 + 3 < b.size) {
                val cfg = u(b[i20 + 2])
                val size = (cfg shr 4) and 0xF
                val colorCount = cfg and 0xF
                var black = info.black; var white = info.white; var red = info.red
                var yellow = info.yellow; var orange = info.orange; var green = info.green
                var cyan = info.cyan; var blue = info.blue; var violet = info.violet
                val sb = StringBuilder()
                for (j in 0 until colorCount) {
                    val kp = i20 + 4 + j * 2
                    if (kp + 1 >= b.size) break
                    val kind = u(b[kp])
                    val value = u(b[kp + 1])
                    when (kind) {
                        0 -> { black = value; sb.append("黑(${hex2(value)})") }
                        1 -> { white = value; sb.append("白(${hex2(value)})") }
                        2 -> { red = value; sb.append("红(${hex2(value)})") }
                        3 -> { yellow = value; sb.append("黄(${hex2(value)})") }
                        4 -> { orange = value; sb.append("橙(${hex2(value)})") }
                        5 -> { green = value; sb.append("绿(${hex2(value)})") }
                        6 -> { cyan = value; sb.append("青(${hex2(value)})") }
                        7 -> { blue = value; sb.append("蓝(${hex2(value)})") }
                        8 -> { violet = value; sb.append("紫(${hex2(value)})") }
                    }
                }
                info = info.copy(
                    deviceType = 6, size = size, colorCount = colorCount,
                    black = black, white = white, red = red, yellow = yellow,
                    orange = orange, green = green, cyan = cyan, blue = blue, violet = violet,
                    colorType = sb.toString(),
                )
            }
            // 尾部特殊屏标识
            if (b.size >= 16 && u(b[b.size - 2]) == 0x90 && b[b.size - 1].toInt() == 0) {
                val desc = String(b, b.size - 16, 14, Charsets.US_ASCII)
                val descHex = hex(b, b.size - 16, 14)
                if (desc == "4_color Screen") {
                    info = info.copy(colorDesc = "4_color Screen")
                }
                if (descHex == "5345303339384E30310200000000") {
                    info = info.copy(specialScreen = "SE0398N01_02", colorDesc = "4_color Screen")
                }
                if (descHex == "5345303339384E30320000000000") {
                    info = info.copy(specialScreen = "SE0398N02")
                }
                if (info.colorDesc == "4_color Screen") {
                    val h = info.height / 2
                    info = info.copy(
                        height = h, width = info.width, screen = "${info.width}x$h",
                        colorLabel = "黑白红黄四色", colorEN = "4-color",
                        deviceType = 3, colorCount = 4,
                        black = 0, white = 1, red = 3, yellow = 2,
                        colorType = "黑(0)白(1)红(3)黄(2)",
                    )
                }
            }
        } catch (_: Throwable) {
        }
        return info
    }

    private fun u(v: Byte): Int = v.toInt() and 0xFF
    private fun hex2(v: Int) = String.format("%02X", v and 0xFF)
    private fun hex(b: ByteArray, off: Int, len: Int): String {
        val sb = StringBuilder()
        for (i in 0 until len) if (off + i < b.size) sb.append(String.format("%02X", b[off + i].toInt() and 0xFF))
        return sb.toString()
    }
}