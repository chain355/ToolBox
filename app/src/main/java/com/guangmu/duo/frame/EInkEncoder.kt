package com.guangmu.duo.frame

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import com.fmsh.einkesl.utils.SE0398N
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * 墨水屏图像编码：Floyd–Steinberg 抖动 + 分色 + 扫描打包，逐行移植自原「光影画框」的
 * BMPConverterUtil / ImageUtils / IsoDepUtils 算法，保证与卡片固件约定一致。
 */
object EInkEncoder {

    class Encoded(
        /** 扫描后的各分包数据（分包数 = size） */
        val layers: List<ByteArray>,
        /** 每包按 250 字节切分的块数 */
        val chunks: Int,
    )

    /** 与 ThumbnailUtils.extractThumbnail 一致的居中裁剪缩放 */
    fun centerCrop(src: Bitmap, w: Int, h: Int): Bitmap {
        if (src.width == w && src.height == h) return src.copy(Bitmap.Config.ARGB_8888, true)
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val sw = src.width; val sh = src.height
        val scale = max(w.toFloat() / sw, h.toFloat() / sh)
        val cropW = (w / scale).toInt().coerceAtMost(sw).coerceAtLeast(1)
        val cropH = (h / scale).toInt().coerceAtMost(sh).coerceAtLeast(1)
        val left = (sw - cropW) / 2
        val top = (sh - cropH) / 2
        Canvas(out).drawBitmap(src, Rect(left, top, left + cropW, top + cropH), Rect(0, 0, w, h), Paint(Paint.FILTER_BITMAP_FLAG))
        return out
    }

    fun chunkCount(w: Int, h: Int): Int = ceil((w * h / 250) / 8.0).toInt()

    private fun palette(type: Int): Array<IntArray> = when (type) {
        1 -> arrayOf(intArrayOf(0, 0, 0), intArrayOf(255, 255, 255), intArrayOf(255, 0, 0))
        2 -> arrayOf(intArrayOf(0, 0, 0), intArrayOf(255, 255, 255), intArrayOf(255, 255, 0))
        3 -> arrayOf(intArrayOf(0, 0, 0), intArrayOf(255, 255, 255), intArrayOf(255, 0, 0), intArrayOf(255, 255, 0))
        6 -> arrayOf(
            intArrayOf(0, 0, 0), intArrayOf(255, 255, 255), intArrayOf(255, 0, 0),
            intArrayOf(255, 255, 0), intArrayOf(0, 255, 0), intArrayOf(0, 0, 255)
        )
        else -> arrayOf(intArrayOf(0, 0, 0), intArrayOf(255, 255, 255))
    }

    /**
     * 抖动并输出 24 位像素（自底向上行序，BGR，带 width%4 行填充），与 floydSteinberg 一致。
     */
    fun floydSteinberg(bitmap: Bitmap, deviceType: Int, isLvl: Boolean): ByteArray {
        val w = bitmap.width; val h = bitmap.height
        val pal = palette(deviceType)
        val r = IntArray(w * h); val g = IntArray(w * h); val bl = IntArray(w * h)
        val px = IntArray(w * h)
        bitmap.getPixels(px, 0, w, 0, 0, w, h)
        // 原版 RGBTriple[width][height] 按列优先存储：arr[x][y] = pixel(x, y)，
        // 后续误差扩散也按 p = x * h + y 访问，因此这里必须按列优先展开，
        // 否则像素会被错位重排，写进卡片后呈现花屏。
        for (y in 0 until h) {
            for (x in 0 until w) {
                val i = px[y * w + x]
                val p = x * h + y
                r[p] = (i shr 16) and 0xFF
                g[p] = (i shr 8) and 0xFF
                bl[p] = i and 0xFF
            }
        }
        val idx = IntArray(w * h)
        val chans = if (pal.size > 2) 3 else pal.size
        for (x in 0 until w) {
            for (y in 0 until h) {
                val p = x * h + y
                var best = 0
                var bestD = 195076
                for (c in pal.indices) {
                    val d0 = r[p] - pal[c][0]; val d1 = g[p] - pal[c][1]; val d2 = bl[p] - pal[c][2]
                    val d = d0 * d0 + d1 * d1 + d2 * d2
                    if (d < bestD) { bestD = d; best = c }
                }
                idx[p] = best
                if (!isLvl) {
                    for (c in 0 until chans) {
                        val cur = when (c) { 0 -> r[p]; 1 -> g[p]; else -> bl[p] }
                        val err = ((cur - pal[best][c]) * 2) shr 4
                        // 原版分布：(x,y+1)、(x+1,y-1)、(x+1,y)、(x+1,y+1)，各 2/16
                        if (y + 1 < h) addChan(r, g, bl, x * h + (y + 1), c, err)
                        if (x + 1 < w) {
                            if (y - 1 > 0) addChan(r, g, bl, (x + 1) * h + (y - 1), c, err)
                            addChan(r, g, bl, (x + 1) * h + y, c, err)
                            if (y + 1 < h) addChan(r, g, bl, (x + 1) * h + (y + 1), c, err)
                        }
                    }
                }
            }
        }
        val stride = w * 3 + (w % 4)
        val out = ByteArray(stride * h)
        for (y in 0 until h) {
            val row = h - 1 - y
            for (x in 0 until w) {
                val i = idx[x * h + y]
                val o = row * stride + x * 3
                when {
                    i == 0 -> { out[o] = 0; out[o + 1] = 0; out[o + 2] = 0 }
                    i == 1 -> { out[o] = -1; out[o + 1] = -1; out[o + 2] = -1 }
                    deviceType == 1 && i == 2 -> { out[o] = 0; out[o + 1] = 0; out[o + 2] = -1 }
                    deviceType == 2 && i == 2 -> { out[o] = 0; out[o + 1] = -1; out[o + 2] = -1 }
                    deviceType == 3 && i == 2 -> { out[o] = 0; out[o + 1] = 0; out[o + 2] = -1 }
                    deviceType == 3 && i == 3 -> { out[o] = 0; out[o + 1] = -1; out[o + 2] = -1 }
                    deviceType == 6 && i == 2 -> { out[o] = 0; out[o + 1] = 0; out[o + 2] = -1 }
                    deviceType == 6 && i == 3 -> { out[o] = 0; out[o + 1] = -1; out[o + 2] = -1 }
                    deviceType == 6 && i == 4 -> { out[o] = 0; out[o + 1] = -1; out[o + 2] = 0 }
                    deviceType == 6 && i == 5 -> { out[o] = -1; out[o + 1] = 0; out[o + 2] = 0 }
                }
            }
        }
        return out
    }

    private fun addChan(r: IntArray, g: IntArray, b: IntArray, q: Int, c: Int, err: Int) {
        when (c) {
            0 -> r[q] = (r[q] + err).coerceIn(0, 255)
            1 -> g[q] = (g[q] + err).coerceIn(0, 255)
            else -> b[q] = (b[q] + err).coerceIn(0, 255)
        }
    }

    /** 抖动结果 -> 自顶向下 24 位 BMP（54 字节头，BGR 行无填充） */
    private fun topDown24(dither: ByteArray, w: Int, h: Int): ByteArray {
        val stride = w * 3 + (w % 4)
        val out = ByteArray(54 + w * h * 3)
        for (i in 0 until h) {
            val srcRow = h - 1 - i
            System.arraycopy(dither, srcRow * stride, out, 54 + i * w * 3, w * 3)
        }
        return out
    }

    /** 预览：按实际抖动/调色板还原成 ARGB 位图（自顶向下） */
    fun previewBitmap(bitmap: Bitmap, deviceType: Int, isLvl: Boolean): Bitmap {
        val w = bitmap.width; val h = bitmap.height
        val dither = floydSteinberg(bitmap, deviceType, isLvl)
        val stride = w * 3 + (w % 4)
        val px = IntArray(w * h)
        for (y in 0 until h) {
            val row = h - 1 - y
            for (x in 0 until w) {
                val o = row * stride + x * 3
                val b = dither[o].toInt() and 0xFF
                val g = dither[o + 1].toInt() and 0xFF
                val r = dither[o + 2].toInt() and 0xFF
                px[y * w + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    // ---------- 位打包/扫描（逐行对应原 ImageUtils） ----------

    private fun packRow8(bits: ByteArray, start: Int): Byte {
        return ((bits[start].toInt() shl 7) or bits[start + 7].toInt() or (bits[start + 6].toInt() shl 1)
                or (bits[start + 5].toInt() shl 2) or (bits[start + 4].toInt() shl 3)
                or (bits[start + 3].toInt() shl 4) or (bits[start + 2].toInt() shl 5)
                or (bits[start + 1].toInt() shl 6)).toByte()
    }

    private fun packRowMulti(bits: ByteArray, start: Int): Byte {
        return ((bits[start].toInt() shl 4) or bits[start + 4].toInt() or (bits[start + 5].toInt() shl 1)
                or (bits[start + 6].toInt() shl 2) or (bits[start + 7].toInt() shl 3)
                or (bits[start + 1].toInt() shl 5) or (bits[start + 2].toInt() shl 6)
                or (bits[start + 3].toInt() shl 7)).toByte()
    }

    private fun color24VerticalScanning(src: ByteArray, w: Int, h: Int): ByteArray {
        val pad = if (h % 8 != 0) 8 - h % 8 else 0
        val colH = h + pad
        val packedCols = colH / 8
        val out = ByteArray(w * packedCols)
        val bits = ByteArray(8)
        for (x in 0 until w) {
            var bi = 0; var oc = 0
            for (y in 0 until colH) {
                bits[bi++] = if (y < h) src[y * w + x] else 0
                if (bi == 8) { out[x * packedCols + oc] = packRow8(bits, 0); oc++; bi = 0 }
            }
        }
        return out
    }

    private fun color24HorizontalScanning(src: ByteArray, w: Int, h: Int): ByteArray {
        val pad = if (w % 8 != 0) 8 - w % 8 else 0
        val rowW = w + pad
        val packedPerRow = rowW / 8
        val out = ByteArray(h * packedPerRow)
        val bits = ByteArray(8)
        for (y in 0 until h) {
            var bi = 0; var oc = 0
            for (x in w - 1 downTo 0) {
                bits[bi++] = src[y * w + x]
                if (x == w - 1) repeat(pad) { bits[bi++] = 0 }
                if (bi == 8) { out[y * packedPerRow + oc] = packRow8(bits, 0); oc++; bi = 0 }
            }
        }
        return out
    }

    /** 与原 multicolor24horizontalScanningMirror 一致：源数组包含 size 个交错平面。 */
    private fun multiHorizontalMirror(src: ByteArray, w: Int, h: Int, size: Int): ByteArray {
        val rowBytes = size * w
        require(rowBytes > 0) { "多色平面宽度异常" }
        val rows = src.size / rowBytes // 原 App 使用整数除法；余数字节不进入扫描，不能强制要求整除
        val pad = if (w % 8 != 0) (8 - w % 8) * size else 0
        val padded = ByteArray(src.size + pad * rows)
        var dst = 0
        for (y in 0 until rows) {
            for (idx in rowBytes - 1 downTo 0) {
                padded[dst++] = src[y * rowBytes + idx]
                if (idx == 0) repeat(pad) { padded[dst++] = 0 }
            }
        }
        val out = ByteArray(((rowBytes + pad) / 8) * rows)
        var bi = 0
        var oc = 0
        val bits = ByteArray(8)
        for (v in padded) {
            bits[bi++] = v
            if (bi == 8) {
                out[oc++] = packRowMulti(bits, 0)
                bi = 0
            }
        }
        return out
    }

    /** 与原 multicolor24VerticalScanningMirror 一致：行数由源数组长度推导，而非卡片高度。 */
    private fun multiVerticalMirror(src: ByteArray, w: Int, h: Int, size: Int): ByteArray {
        val rowBytes = size * w
        require(rowBytes > 0) { "多色平面宽度异常" }
        val rows = src.size / rowBytes // 原 App 使用整数除法；余数字节不进入扫描，不能强制要求整除
        val pad = if (rows % 8 != 0) 8 - rows % 8 else 0
        val packedRows = (rows + pad) / 8
        val result = ByteArray(rowBytes * packedRows)
        val bits = ByteArray(8)
        var group = 0
        for (x in w - 1 downTo 0) {
            for (c in 0 until size) {
                var bi = 0
                var oc = 0
                for (y in 0 until rows + pad) {
                    bits[bi++] = if (y < rows) src[y * rowBytes + x * size + c] else 0
                    if (bi == 8) {
                        result[group * packedRows + oc] = packRow8(bits, 0)
                        oc++
                        bi = 0
                    }
                }
                group++
            }
        }
        return result
    }

    private fun color4VerticalScanning(src: ByteArray, w: Int, h: Int): ByteArray {
        val pad = (4 - h % 4) % 4
        val groups = (h + pad) / 4
        val out = ByteArray(groups * w)
        val g4 = ByteArray(4)
        for (x in 0 until w) {
            var p = x * groups
            var i = 0
            while (i < h) {
                g4[i % 4] = src[i * w + x]
                i++
                if (i % 4 == 0) out[p++] = pack4(g4)
            }
            if (pad > 0) {
                for (k in h % 4 until 4) g4[k] = 0
                out[p] = pack4(g4)
            }
        }
        return out
    }

    private fun color4HorizontalScanning(src: ByteArray, w: Int, h: Int): ByteArray {
        val pad = (4 - w % 4) % 4
        val groups = (w + pad) / 4
        val out = ByteArray(groups * h)
        val g4 = ByteArray(4)
        for (y in 0 until h) {
            val row = y * w
            var p = y * groups
            var i = 0
            if (pad > 0) { g4[0] = 0; g4[1] = 0; i = pad }
            for (x in w - 1 downTo 0) {
                g4[i++] = src[row + x]
                if (i == 4) { out[p++] = pack4(g4); i = 0 }
            }
        }
        return out
    }

    private fun pack4(g: ByteArray): Byte = ((g[0].toInt() shl 6) or g[3].toInt() or (g[2].toInt() shl 2) or (g[1].toInt() shl 4)).toByte()

    // ---------- 主入口 ----------

    fun encode(info: EInkInfo, bmp: Bitmap, isLvl: Boolean): Encoded {
        val w = info.width; val h = info.height
        val cc = chunkCount(w, h)
        val dither = floydSteinberg(bmp, info.deviceType, isLvl)
        return when {
            info.colorCount == 2 -> Encoded(listOf(encodeBlackWhite(info, dither, w, h)), cc)
            info.colorCount == 3 -> {
                val bmp24 = topDown24(dither, w, h)
                val l0 = ByteArray(w * h); val l1 = ByteArray(w * h)
                getColorDataBmp24(bmp24, l0, l1, info)
                var a = if (info.refreshScan == 0) color24VerticalScanning(l0, w, h) else color24HorizontalScanning(l0, w, h)
                var b = if (info.refreshScan == 0) color24VerticalScanning(l1, w, h) else color24HorizontalScanning(l1, w, h)
                if (info.specialScreen == "SE0398N02" && w == 552 && h == 768) {
                    val t = ByteArray(a.size); SE0398N.swap_pic_n02(t, a); a = t
                    val t2 = ByteArray(b.size); SE0398N.swap_pic_n02(t2, b); b = t2
                }
                if (info.size == 1) Encoded(listOf(a), cc) else Encoded(listOf(a, b), cc)
            }
            info.colorCount == 4 && info.colorDesc != null -> {
                val bmp24 = topDown24(dither, w, h)
                val colorData = ByteArray(w * h)
                getColorDataBmp4(bmp24, colorData, w, h, info)
                var layer = if (info.refreshScan == 0) color4VerticalScanning(colorData, w, h) else color4HorizontalScanning(colorData, w, h)
                if (info.specialScreen == "SE0398N01_02" && w == 552 && h == 768) {
                    layer = SE0398N.swap_pic_n01(ByteArray(105984), layer)
                }
                Encoded(listOf(layer), cc * 2)
            }
            else -> {
                val bmp24 = topDown24(dither, w, h)
                val layers: Array<ByteArray> = if (info.deviceType == 6) {
                    getColorDataGeneral(bmp24, info, info.refreshScan == 0, info.flipHorizontal, info.flipVertical)
                } else {
                    val size = info.size
                    val flat = Array(size) { ByteArray(w * h) }
                    getColorDataBmp24Multi(bmp24, flat, info)
                    Array(size) { i ->
                        if (info.refreshScan == 0) multiVerticalMirror(flat[i], w, h, size)
                        else multiHorizontalMirror(flat[i], w, h, size)
                    }
                }
                val use = when (info.size) {
                    1 -> listOf(layers[0])
                    2 -> listOf(layers[0], layers.getOrElse(1) { layers[0] })
                    else -> layers.toList()
                }
                Encoded(use, cc)
            }
        }
    }

    /** 两色：24 位抖动结果按亮度阈值取黑白，再打 1-bit 点阵并扫描（对应 Convert24bmpToBlackWithebmp + ReadBmp8File） */
    private fun encodeBlackWhite(info: EInkInfo, dither: ByteArray, w: Int, h: Int): ByteArray {
        val stride = w * 3 + (w % 4)
        val ceilW = ceil(w / 8.0).toInt()
        val aligned = if (ceilW % 4 != 0) ((ceilW / 4) + 1) * 4 else ceilW
        // 原始行序（BMP 自底向上），每行 aligned 字节
        val raw = ByteArray(aligned * h)
        val bits = ByteArray(8)
        for (row in 0 until h) {
            var bi = 0; var oc = 0
            for (x in 0 until w) {
                val o = row * stride + x * 3
                val b = dither[o].toInt() and 0xFF
                val g = dither[o + 1].toInt() and 0xFF
                val r = dither[o + 2].toInt() and 0xFF
                val lum = (r * 0.3 + g * 0.59 + b * 0.11).toInt()
                bits[bi++] = if (lum < 180) info.black.toByte() else info.white.toByte()
                if (bi == 8) { raw[row * aligned + oc] = packRow8(bits, 0); oc++; bi = 0 }
            }
            if (bi > 0) {
                for (k in bi until 8) bits[k] = 0
                // 末列不足 8 像素时，前面的 0..bi-1 位仍保留真实像素。
                raw[row * aligned + oc] = packRow8(bits, 0)
                oc++
                bi = 0
            }
            // BMP 的 4 字节行对齐补齐，与 Convert24bmpToBlackWithebmp 一致。
            while (oc < aligned) { raw[row * aligned + oc] = 0; oc++ }
        }
        // ReadBmp8File：把行翻转成自顶向下
        val bmp8 = ByteArray(aligned * h)
        for (r in 0 until h) System.arraycopy(raw, (h - 1 - r) * aligned, bmp8, r * aligned, aligned)
        return if (info.refreshScan == 0) {
            verticalScanningBW(bmp8, ceilW, ceil(h / 8.0).toInt(), aligned, h)
        } else {
            val out = ByteArray(bmp8.size)
            for (r in 0 until h) System.arraycopy(bmp8, r * aligned, out, r * ceilW, ceilW)
            out
        }
    }

    /** VerticalScanning：bmp8 为自顶向下对齐行，把每列 8 像素竖排成字节；输出按 ceilW 列连续排布 */
    private fun verticalScanningBW(bmp8: ByteArray, ceilW: Int, ceilH: Int, stride: Int, h: Int): ByteArray {
        val out = ByteArray(ceilW * ceilH)
        for (x in 0 until ceilW) {
            for (r in 0 until ceilH) {
                var v = 0
                for (bit in 0 until 8) {
                    val srcRow = r * 8 + bit
                    val byteVal = if (srcRow < h) bmp8[srcRow * stride + x].toInt() and 0xFF else 0
                    // 原实现取该字节的位(7-i7)、(6-i7)…（MSB 为列顶像素）
                    val b = (byteVal shr (7 - bit)) and 1
                    v = v or (b shl (7 - bit))
                }
                out[x * ceilH + r] = v.toByte()
            }
        }
        return out
    }

    // ---------- 颜色数据提取 ----------

    private fun getColorDataBmp24(bmp24: ByteArray, l0: ByteArray, l1: ByteArray, info: EInkInfo) {
        val n = info.width * info.height
        for (i in 0 until n) {
            val idx = 54 + i * 3
            val b = bmp24[idx]; val g = bmp24[idx + 1]; val r = bmp24[idx + 2]
            if (b == 0.toByte() && g == 0.toByte() && r == 0.toByte()) {
                l0[i] = if (info.black > 1) 1 else 0
                l1[i] = if (info.black % 2 == 1) 1 else 0
            } else if (b == (-1).toByte() && g == (-1).toByte() && r == (-1).toByte()) {
                l0[i] = if (info.white > 1) 1 else 0
                l1[i] = if (info.white % 2 == 1) 1 else 0
            }
            if (info.deviceType == 1) {
                if (r == 0.toByte() && g == 0.toByte() && b == (-1).toByte()) {
                    l0[i] = if (info.red > 1) 1 else 0
                    l1[i] = if (info.red % 2 == 1) 1 else 0
                }
            } else if (info.deviceType == 2) {
                if (r == 0.toByte() && g == (-1).toByte() && b == (-1).toByte()) {
                    l0[i] = if (info.yellow > 1) 1 else 0
                    l1[i] = if (info.yellow % 2 == 1) 1 else 0
                }
            }
        }
    }

    private fun getColorDataBmp24Multi(bmp24: ByteArray, out: Array<ByteArray>, info: EInkInfo) {
        val n = info.width * info.height
        val size = info.size
        var plane = 0; var i2 = 0
        for (i4 in 0 until n * 3 step 3) {
            val idx = i4 + 54
            val b = bmp24[idx]; val g = bmp24[idx + 1]; val r = bmp24[idx + 2]
            fun put(v: Int) {
                if (plane >= size) return
                if ((v and 0x80) == 0x80) {
                    for (k in 0 until size) {
                        if (plane >= size) return
                        out[plane][i2] = (((v and 0x7F) shr (size - k - 1)) and 1).toByte(); i2++
                        if (i2 >= n) { plane++; i2 = 0 }
                    }
                } else {
                    if (i2 < n) {
                        for (k in 0 until size) out[k][i2] = (v shr (size - k - 1)).toByte()
                        i2++
                    }
                    if (i2 >= n) { plane++; i2 = 0 }
                }
            }
            when {
                b == 0.toByte() && g == 0.toByte() && r == 0.toByte() -> put(info.black)
                b == (-1).toByte() && g == (-1).toByte() && r == (-1).toByte() -> put(info.white)
                b == 0.toByte() && g == 0.toByte() && r == (-1).toByte() -> put(info.red)
                b == 0.toByte() && g == (-1).toByte() && r == (-1).toByte() -> put(info.yellow)
                b == 0.toByte() && g == (-128).toByte() && r == (-1).toByte() -> put(info.orange)
                b == 0.toByte() && g == (-1).toByte() && r == 0.toByte() -> put(info.green)
                b == (-1).toByte() && g == (-1).toByte() && r == (-128).toByte() -> put(info.cyan)
                b == (-1).toByte() && g == 0.toByte() && r == 0.toByte() -> put(info.blue)
                b == (-1).toByte() && g == 0.toByte() && r == (-128).toByte() -> put(info.violet)
            }
        }
    }

    private fun getColorDataBmp4(bmp24: ByteArray, out: ByteArray, w: Int, h: Int, info: EInkInfo) {
        val total = w * h * 3
        val half = total / 2
        var i3 = 0
        fun pick(idx: Int) {
            val b = bmp24[idx]; val g = bmp24[idx + 1]; val r = bmp24[idx + 2]
            if (b == 0.toByte() && g == 0.toByte() && r == 0.toByte()) out[i3] = info.black.toByte()
            else if (b == (-1).toByte() && g == (-1).toByte() && r == (-1).toByte()) out[i3] = info.white.toByte()
            if (b == 0.toByte() && g == 0.toByte() && r == (-1).toByte()) out[i3] = info.red.toByte()
            if (b == 0.toByte() && g == (-1).toByte() && r == (-1).toByte()) out[i3] = info.yellow.toByte()
            i3++
        }
        var i2 = 0
        while (i2 < half) {
            val idx = 54 + i2
            if (idx + 2 < bmp24.size) pick(idx)
            i2 += 3
        }
        val i5 = 54 + half
        var i6 = 0
        val lim = min(half, bmp24.size - i5)
        while (i6 < lim) {
            val idx = i5 + i6
            if (idx + 2 < bmp24.size && i3 < out.size) pick(idx)
            i6 += 3
        }
    }

    private fun getColorDataGeneral(bmp24: ByteArray, info: EInkInfo, vertical: Boolean, flipH: Boolean, flipV: Boolean): Array<ByteArray> {
        val w = info.width; val h = info.height; val size = info.size
        val n = w * h
        val cols = if (vertical) { if (h % 8 != 0) h / 8 + 1 else h / 8 } else { if (w % 8 != 0) w / 8 + 1 else w / 8 }
        val rows = if (vertical) w else h
        val i12 = cols * rows
        val total = size * i12
        val out = ByteArray(total)
        val perByte = 8 / size
        val lastInGroup = perByte - 1
        var cur = 0; var pos = 0; var counter = 0
        fun colorOf(x: Int, y: Int): Int {
            val o = 54 + ((y * w + x) * 3)
            val b = bmp24[o]; val g = bmp24[o + 1]; val r = bmp24[o + 2]
            return when {
                b == 0.toByte() && g == 0.toByte() && r == 0.toByte() -> info.black
                b == (-1).toByte() && g == (-1).toByte() && r == (-1).toByte() -> info.white
                r == (-1).toByte() && g == 0.toByte() && b == 0.toByte() -> info.red
                r == (-1).toByte() && g == (-1).toByte() && b == 0.toByte() -> info.yellow
                r == (-1).toByte() && g == (-128).toByte() && b == 0.toByte() -> info.orange
                r == 0.toByte() && g == (-1).toByte() && b == 0.toByte() -> info.green
                r == 0.toByte() && g == (-1).toByte() && b == (-1).toByte() -> info.cyan
                r == 0.toByte() && g == 0.toByte() && b == (-1).toByte() -> info.blue
                r == (-128).toByte() && g == 0.toByte() && b == (-128).toByte() -> info.violet
                else -> info.black
            }
        }
        while (pos < n) {
            val offInGroup: Int
            val v: Int
            if (vertical) {
                val col = pos / h
                val row = pos % h
                offInGroup = row % perByte
                val x = if (flipH) (w - 1) - col else col
                val y = if (flipV) (h - 1) - row else row
                v = colorOf(x, y)
            } else {
                val cc0 = pos % w
                val rr = pos / w
                offInGroup = cc0 % perByte
                val x = if (flipH) cc0 else (w - 1) - cc0
                val y = if (flipV) (h - 1) - rr else rr
                v = colorOf(x, y)
            }
            for (k in 1..size) {
                val bit = (v shr (size - k)) and 1
                val sh = (7 - size * offInGroup - k) + 1
                if (sh in 0..7) cur = cur or (bit shl sh)
            }
            if (offInGroup == lastInGroup) {
                if (counter < total) out[counter++] = cur.toByte()
                cur = 0
            }
            if (vertical) {
                if (pos % h == h - 1 && h % 8 != 0) {
                    if (counter < total) out[counter++] = cur.toByte()
                    cur = 0
                }
            } else {
                if (pos % w == w - 1 && w % 8 != 0) {
                    if (counter < total) out[counter++] = cur.toByte()
                    cur = 0
                }
            }
            pos++
        }
        val count = counter
        return Array(size) { i ->
            val start = i * i12
            val len = (min(start + i12, count) - start).coerceAtLeast(0)
            if (len > 0) out.copyOfRange(start, start + len) else ByteArray(0)
        }
    }
}