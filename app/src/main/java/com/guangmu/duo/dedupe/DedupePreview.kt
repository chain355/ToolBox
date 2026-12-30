package com.guangmu.duo.dedupe

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfRenderer
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.LruCache
import android.util.Xml
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.guangmu.duo.ui.GText
import com.guangmu.duo.shell.ShizukuAccess
import com.itos.coui.effect.couiButtonFeedback
import com.itos.coui.icon.Icon
import com.itos.coui.text.CouiTextKind
import com.itos.coui.theme.CouiTheme
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.util.Locale
import java.util.zip.ZipInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private const val PREVIEW_MAX = 340

private enum class FileKind(
    val label: String?, val color: Long, val iconName: String,
) {
    IMAGE(null, 0xFF3B82F6, "image"),
    VIDEO(null, 0xFF8B5CF6, "video"),
    AUDIO(null, 0xFFEC4899, "audio"),
    PDF("PDF", 0xFFE5484D, "doc"),
    WORD("DOC", 0xFF2B6BE4, "doc"),
    EXCEL("XLS", 0xFF1E9E63, "doc"),
    PPT("PPT", 0xFFE87817, "doc"),
    ARCHIVE("ZIP", 0xFFB7791F, "archive"),
    APK("APK", 0xFF16A36A, "doc"),
    TEXT("TXT", 0xFF64748B, "doc"),
    CODE("{}", 0xFF0EA5A4, "code"),
    UNKNOWN(null, 0xFF8A8A8A, "doc"),
}

private fun fileExt(name: String): String = name.substringAfterLast('.', "").lowercase(Locale.ROOT)

private fun kindOf(name: String): FileKind {
    return when (fileExt(name)) {
        "jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "heif", "avif", "svg", "ico", "raw", "dng" -> FileKind.IMAGE
        "mp4", "mkv", "mov", "avi", "3gp", "webm", "flv", "wmv", "m4v", "mpg", "mpeg", "ts", "rmvb", "vob" -> FileKind.VIDEO
        "mp3", "flac", "wav", "ogg", "oga", "m4a", "aac", "amr", "opus", "wma", "mid", "midi", "ape", "aiff", "dsf" -> FileKind.AUDIO
        "pdf", "ofd" -> FileKind.PDF
        "doc", "docx", "rtf", "odt" -> FileKind.WORD
        "xls", "xlsx", "csv", "ods" -> FileKind.EXCEL
        "ppt", "pptx", "odp" -> FileKind.PPT
        "zip", "rar", "7z", "tar", "gz", "bz2", "xz", "zst", "iso", "cab" -> FileKind.ARCHIVE
        "apk", "xapk", "apks", "apkm" -> FileKind.APK
        "txt", "md", "markdown", "log", "json", "xml", "yaml", "yml", "ini", "conf", "cfg", "properties", "html", "htm", "rtf" -> FileKind.TEXT
        "kt", "java", "py", "js", "ts", "tsx", "jsx", "c", "cpp", "h", "hpp", "go", "rs", "sh", "bat", "gradle", "css", "scss", "sql", "lua", "php", "swift", "dart" -> FileKind.CODE
        else -> FileKind.UNKNOWN
    }
}

private fun iconVector(path: String): ImageVector =
    ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
        .addPath(addPathNodes(path), fill = SolidColor(Color.Black)).build()

private val DocIcon: ImageVector by lazy {
    iconVector("M14,2H6C4.9,2 4,2.9 4,4v16c0,1.1 0.9,2 2,2h12c1.1,0 2,-0.9 2,-2V8l-6,-6zM6,20V4h7v5h5v11H6zM8,13h8v1.5H8V13zM8,16h6v1.5H8V16zM8,10h4v1.5H8V10z")
}
private val ImageFileIcon: ImageVector by lazy {
    iconVector("M21,19V5c0,-1.1 -0.9,-2 -2,-2H5C3.9,3 3,3.9 3,5v14c0,1.1 0.9,2 2,2h14c1.1,0 2,-0.9 2,-2zM5,5h14v14H5V5zM8.5,13.5l2.5,3.01L14.5,12l4.5,6H5l3.5,-4.5z")
}
private val VideoFileIcon: ImageVector by lazy {
    iconVector("M17,10.5V7c0,-0.55 -0.45,-1 -1,-1H4c-0.55,0 -1,0.45 -1,1v10c0,0.55 0.45,1 1,1h12c0.55,0 1,-0.45 1,-1v-3.5l4,4v-11l-4,4zM15,16H5V8h10v8z")
}
private val AudioFileIcon: ImageVector by lazy {
    iconVector("M12,3v10.55c-0.59,-0.34 -1.27,-0.55 -2,-0.55 -2.21,0 -4,1.79 -4,4s1.79,4 4,4 4,-1.79 4,-4V7h4V3h-6z")
}
private val ArchiveFileIcon: ImageVector by lazy {
    iconVector("M20.54,5.23l-1.39,-1.68C18.88,3.21 18.47,3 18,3H6c-0.47,0 -0.88,0.21 -1.16,0.55L3.46,5.23C3.17,5.57 3,6.02 3,6.5V19c0,1.1 0.9,2 2,2h14c1.1,0 2,-0.9 2,-2V6.5c0,-0.48 -0.17,-0.93 -0.46,-1.27zM12,17.5L6.5,12H10v-2h4v2h3.5L12,17.5zM5.12,5l0.81,-1h12l0.94,1H5.12z")
}
private val CodeFileIcon: ImageVector by lazy {
    iconVector("M9.4,16.6L4.8,12l4.6,-4.6L8,6l-6,6 6,6 1.4,-1.4zM14.6,16.6l4.6,-4.6 -4.6,-4.6L16,6l6,6 -6,6 -1.4,-1.4z")
}

private fun kindIcon(kind: FileKind): ImageVector = when (kind.iconName) {
    "image" -> ImageFileIcon
    "video" -> VideoFileIcon
    "audio" -> AudioFileIcon
    "archive" -> ArchiveFileIcon
    "code" -> CodeFileIcon
    else -> DocIcon
}

private data class PreviewResult(val bitmap: Bitmap, val fit: Boolean)

private object PreviewLoader {
    private val cache = object : LruCache<String, Bitmap>(28 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    fun load(context: Context, f: DupFile): PreviewResult? {
        val cacheKey = "${f.key}|${f.name}|${f.size}"
        cache.get(cacheKey)?.let { return PreviewResult(it, fileExt(f.name) in DOC_FIT_EXTS) }
        val kind = kindOf(f.name)
        val bitmap = runCatching {
            when (kind) {
                FileKind.IMAGE -> decodeImage(context, f)
                FileKind.VIDEO -> decodeVideo(context, f)
                FileKind.AUDIO -> decodeAudioCover(context, f)
                FileKind.PDF -> decodePdf(context, f)
                FileKind.WORD -> decodeWord(context, f)
                FileKind.PPT -> decodePpt(context, f)
                FileKind.EXCEL -> decodeExcel(context, f)
                FileKind.TEXT, FileKind.CODE -> decodeTextFile(context, f)
                FileKind.APK -> decodeApkIcon(context, f)
                else -> null
            }
        }.getOrNull()
        if (bitmap == null) return null
        cache.put(cacheKey, bitmap)
        return PreviewResult(bitmap, kind in setOf(FileKind.PDF, FileKind.WORD, FileKind.PPT, FileKind.EXCEL, FileKind.TEXT, FileKind.CODE))
    }

    private val DOC_FIT_EXTS = setOf("pdf", "doc", "docx", "rtf", "odt", "ppt", "pptx", "odp", "xls", "xlsx", "csv", "ods", "txt", "md", "log", "json", "xml", "html", "htm")

    private fun openStream(context: Context, f: DupFile): InputStream? =
        if (f.file != null) FileInputStream(f.file) else f.uri?.let { runCatching { context.contentResolver.openInputStream(it) }.getOrNull() }

    private fun openFd(context: Context, f: DupFile): ParcelFileDescriptor? =
        if (f.file != null) ParcelFileDescriptor.open(f.file, ParcelFileDescriptor.MODE_READ_ONLY)
        else f.uri?.let { runCatching { context.contentResolver.openFileDescriptor(it, "r") }.getOrNull() }

    private fun decodeImage(context: Context, f: DupFile): Bitmap? {
        if (Build.VERSION.SDK_INT >= 28) {
            val decoded = runCatching {
                val src = if (f.file != null) ImageDecoder.createSource(f.file)
                else ImageDecoder.createSource(context.contentResolver, f.uri!!)
                ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    val w = info.size.width.coerceAtLeast(1)
                    val h = info.size.height.coerceAtLeast(1)
                    val scale = PREVIEW_MAX.toFloat() / max(w, h)
                    if (scale < 1f) {
                        decoder.setTargetSize((w * scale).roundToInt().coerceAtLeast(1), (h * scale).roundToInt().coerceAtLeast(1))
                    }
                }
            }.getOrNull()
            if (decoded != null) return decoded
        }
        return runCatching {
            val raw = openStream(context, f) ?: return null
            BufferedInputStream(raw).use { input ->
                input.mark(Int.MAX_VALUE)
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeStream(input, null, bounds)
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
                input.reset()
                var sample = 1
                while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= PREVIEW_MAX) sample *= 2
                val opts = BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                BitmapFactory.decodeStream(input, null, opts)?.let { scaleDown(it, PREVIEW_MAX) }
            }
        }.getOrNull()
    }

    private fun scaleDown(src: Bitmap, maxDim: Int): Bitmap {
        val w = src.width; val h = src.height
        val m = max(w, h)
        if (m <= maxDim) return src
        val scale = maxDim.toFloat() / m
        val out = Bitmap.createScaledBitmap(src, (w * scale).roundToInt().coerceAtLeast(1), (h * scale).roundToInt().coerceAtLeast(1), true)
        if (out !== src) src.recycle()
        return out
    }

    private fun withRetriever(context: Context, f: DupFile, block: (MediaMetadataRetriever) -> Bitmap?): Bitmap? {
        val r = MediaMetadataRetriever()
        return try {
            if (f.file != null) {
                r.setDataSource(f.file.absolutePath)
            } else {
                val uri = f.uri ?: return null
                val afd = runCatching { context.contentResolver.openAssetFileDescriptor(uri, "r") }.getOrNull()
                if (afd != null) {
                    afd.use { r.setDataSource(it.fileDescriptor, it.startOffset, it.length) }
                } else {
                    r.setDataSource(context, uri)
                }
            }
            block(r)
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { r.release() }
        }
    }

    private fun decodeVideo(context: Context, f: DupFile): Bitmap? = withRetriever(context, f) { r ->
        val frame = runCatching { r.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) }.getOrNull()
            ?: runCatching { r.getFrameAtTime(1_000_000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) }.getOrNull()
        frame?.let { scaleDown(it, PREVIEW_MAX) }
    }

    private fun decodeAudioCover(context: Context, f: DupFile): Bitmap? = withRetriever(context, f) { r ->
        val bytes = runCatching { r.embeddedPicture }.getOrNull() ?: return@withRetriever null
        decodeBytesScaled(bytes, PREVIEW_MAX)
    }

    private fun decodeBytesScaled(bytes: ByteArray, maxDim: Int): Bitmap? {
        if (bytes.isEmpty()) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxDim) sample *= 2
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)?.let { scaleDown(it, maxDim) }
    }

    private fun decodePdf(context: Context, f: DupFile): Bitmap? {
        val fd = openFd(context, f) ?: return null
        var renderer: PdfRenderer? = null
        var page: PdfRenderer.Page? = null
        return try {
            renderer = PdfRenderer(fd)
            if (renderer.pageCount <= 0) return null
            page = renderer.openPage(0)
            val pw = page.width.coerceAtLeast(1)
            val ph = page.height.coerceAtLeast(1)
            val maxDim = 420
            val scale = min(maxDim.toFloat() / pw, maxDim.toFloat() / ph)
            val w = (pw * scale).roundToInt().coerceAtLeast(1)
            val h = (ph * scale).roundToInt().coerceAtLeast(1)
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            bmp.eraseColor(AndroidColor.WHITE)
            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            bmp
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { page?.close() }
            runCatching { renderer?.close() }
            runCatching { fd.close() }
        }
    }

    private fun readZipEntry(context: Context, f: DupFile, entryName: String, maxBytes: Int = 512 * 1024): ByteArray? {
        val raw = openStream(context, f) ?: return null
        return runCatching {
            ZipInputStream(BufferedInputStream(raw)).use { zip ->
                var e = zip.nextEntry
                while (e != null) {
                    if (e.name == entryName) {
                        val out = ByteArrayOutputStream()
                        val buf = ByteArray(16 * 1024)
                        var total = 0
                        while (total < maxBytes) {
                            val n = zip.read(buf, 0, min(buf.size, maxBytes - total))
                            if (n <= 0) break
                            out.write(buf, 0, n); total += n
                        }
                        return out.toByteArray()
                    }
                    e = zip.nextEntry
                }
                null
            }
        }.getOrNull()
    }

    private fun extractXmlText(bytes: ByteArray, textTags: Set<String>, breakTags: Set<String>, maxChars: Int = 2200): String {
        val sb = StringBuilder()
        var insideTextTag = false
        return runCatching {
            val parser = Xml.newPullParser()
            parser.setInput(ByteArrayInputStream(bytes), "UTF-8")
            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT && sb.length < maxChars) {
                when (event) {
                    XmlPullParser.START_TAG -> {
                        val name = parser.name
                        if (name in textTags) insideTextTag = true
                        if (name in setOf("tab")) sb.append(' ')
                        if (name in setOf("br")) sb.append('\n')
                    }
                    XmlPullParser.TEXT -> if (insideTextTag) sb.append(parser.text.orEmpty())
                    XmlPullParser.END_TAG -> {
                        val name = parser.name
                        if (name in textTags) insideTextTag = false
                        if (name in breakTags) sb.append('\n')
                    }
                }
                event = parser.next()
            }
            sb.toString()
        }.getOrDefault(sb.toString())
    }

    private fun decodeWord(context: Context, f: DupFile): Bitmap? {
        val ext = fileExt(f.name)
        if (ext == "docx" || ext == "odt") {
            if (ext == "docx") {
                val xml = readZipEntry(context, f, "word/document.xml") ?: return null
                val text = extractXmlText(xml, setOf("t"), setOf("p"))
                if (text.isNotBlank()) return renderTextPage(text, 360, 480)
            } else {
                val xml = readZipEntry(context, f, "content.xml") ?: return null
                val text = extractXmlText(xml, setOf("p", "span", "h"), setOf("p", "h"))
                if (text.isNotBlank()) return renderTextPage(text, 360, 480)
            }
            return null
        }
        if (ext == "rtf") {
            val raw = readPlainText(context, f) ?: return null
            val text = stripRtf(raw)
            if (text.isNotBlank()) return renderTextPage(text, 360, 480)
        }
        return null
    }

    private fun readPlainText(context: Context, f: DupFile, limit: Int = 8 * 1024): String? {
        val raw = openStream(context, f) ?: return null
        return runCatching {
            raw.use { ins ->
                val buf = ByteArray(limit)
                var total = 0
                while (total < limit) {
                    val n = ins.read(buf, total, limit - total)
                    if (n <= 0) break
                    total += n
                }
                String(buf, 0, total, Charsets.UTF_8)
            }
        }.getOrNull()
    }

    private fun stripRtf(raw: String): String {
        val sb = StringBuilder()
        var i = 0
        while (i < raw.length && sb.length < 1800) {
            val c = raw[i]
            if (c == '\\') {
                if (i + 1 < raw.length) {
                    val n = raw[i + 1]
                    if (n == '\'' && i + 3 < raw.length) { i += 4; continue }
                    if (n == '\\' || n == '{' || n == '}') { sb.append(n); i += 2; continue }
                    val m = Regex("^\\\\[a-zA-Z]+-?\\d* ?").find(raw.substring(i, min(raw.length, i + 24)))
                    if (m != null) {
                        val token = m.value.trim()
                        if (token == "\\par" || token == "\\line") sb.append('\n')
                        i += m.value.length
                        continue
                    }
                }
                i++
            } else if (c != '{' && c != '}') {
                sb.append(c); i++
            } else i++
        }
        return sb.toString()
    }

    private fun decodeTextFile(context: Context, f: DupFile): Bitmap? {
        val raw = readPlainText(context, f) ?: return null
        val text = raw.replace("\r\n", "\n").replace('\r', '\n')
        if (text.isBlank()) return null
        return renderTextPage(text, 360, 460)
    }

    private fun decodePpt(context: Context, f: DupFile): Bitmap? {
        if (fileExt(f.name) != "pptx") return null
        val xml = readZipEntry(context, f, "ppt/slides/slide1.xml", 384 * 1024) ?: return null
        val raw = extractXmlText(xml, setOf("t"), setOf("p"))
        val lines = raw.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isEmpty()) return null
        val w = 400; val h = 225
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(AndroidColor.WHITE)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
            color = AndroidColor.rgb(30, 30, 30)
            textSize = 12f
        }
        // 顶部色带，让幻灯片缩略图更接近真实页面
        val band = Paint().apply { color = AndroidColor.rgb(232, 120, 23) }
        canvas.drawRect(0f, 0f, w.toFloat(), 10f, band)
        var y = 38f
        lines.take(10).forEachIndexed { idx, line ->
            if (idx == 0) {
                paint.textSize = 21f
                paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            } else {
                paint.textSize = 12f
                paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
            }
            val maxW = w - 36f
            var cur = line
            while (cur.isNotEmpty() && y < h - 14f) {
                val count = paint.breakText(cur, true, maxW, null).coerceAtLeast(1)
                canvas.drawText(cur.substring(0, count), 18f, y, paint)
                cur = cur.substring(count)
                y += if (idx == 0) 26f else 17f
            }
        }
        return bmp
    }

    private fun decodeExcel(context: Context, f: DupFile): Bitmap? {
        val ext = fileExt(f.name)
        if (ext == "csv") {
            val raw = readPlainText(context, f, 4 * 1024) ?: return null
            val rows = raw.lines().take(16).map { it.split(',') }
            return renderTable(rows)
        }
        if (ext != "xlsx") return null
        val sharedBytes = readZipEntry(context, f, "xl/sharedStrings.xml", 256 * 1024)
        val shared = ArrayList<String>()
        if (sharedBytes != null) {
            runCatching {
                val parser = Xml.newPullParser()
                parser.setInput(ByteArrayInputStream(sharedBytes), "UTF-8")
                var event = parser.eventType
                val cur = StringBuilder()
                var inSi = false
                while (event != XmlPullParser.END_DOCUMENT) {
                    when (event) {
                        XmlPullParser.START_TAG -> {
                            if (parser.name == "si") { cur.setLength(0); inSi = true }
                        }
                        XmlPullParser.TEXT -> if (inSi) cur.append(parser.text.orEmpty())
                        XmlPullParser.END_TAG -> if (parser.name == "si") { shared.add(cur.toString()); inSi = false }
                    }
                    event = parser.next()
                }
            }
        }
        val sheet = readZipEntry(context, f, "xl/worksheets/sheet1.xml", 384 * 1024) ?: return null
        val rows = ArrayList<List<String>>()
        runCatching {
            val parser = Xml.newPullParser()
            parser.setInput(ByteArrayInputStream(sheet), "UTF-8")
            var event = parser.eventType
            var cellType: String? = null
            var cellValue: String? = null
            var inValue = false
            var row = ArrayList<String>()
            while (event != XmlPullParser.END_DOCUMENT && rows.size < 16) {
                when (event) {
                    XmlPullParser.START_TAG -> when (parser.name) {
                        "row" -> row = ArrayList()
                        "c" -> { cellType = parser.getAttributeValue(null, "t"); cellValue = null }
                        "v" -> inValue = true
                    }
                    XmlPullParser.TEXT -> if (inValue) cellValue = (cellValue ?: "") + parser.text.orEmpty()
                    XmlPullParser.END_TAG -> when (parser.name) {
                        "v" -> inValue = false
                        "c" -> {
                            val v = cellValue.orEmpty()
                            val display = if (cellType == "s") shared.getOrNull(v.toIntOrNull() ?: -1) ?: "" else v
                            row.add(display.take(28))
                        }
                        "row" -> if (row.isNotEmpty()) rows.add(row)
                    }
                }
                event = parser.next()
            }
        }
        if (rows.isEmpty()) return null
        return renderTable(rows)
    }

    private fun renderTable(rows: List<List<String>>): Bitmap? {
        if (rows.isEmpty()) return null
        val cols = rows.maxOfOrNull { it.size }?.coerceAtMost(7) ?: return null
        if (cols <= 0) return null
        val shownRows = rows.take(15)
        val w = 380
        val rowH = 24
        val h = max(60, 30 + rowH * shownRows.size)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(AndroidColor.WHITE)
        val grid = Paint().apply { color = AndroidColor.rgb(205, 210, 215); strokeWidth = 1f }
        val cellW = (w - 20f) / cols
        for (r in 0..shownRows.size) {
            val y = 12f + r * rowH
            canvas.drawLine(10f, y, w - 10f, y, grid)
        }
        for (c in 0..cols) {
            val x = 10f + c * cellW
            canvas.drawLine(x, 12f, x, 12f + shownRows.size * rowH, grid)
        }
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = AndroidColor.rgb(40, 44, 52); textSize = 12f; typeface = Typeface.SANS_SERIF
        }
        val header = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = AndroidColor.rgb(30, 110, 70); textSize = 12f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        shownRows.forEachIndexed { r, row ->
            row.take(cols).forEachIndexed { c, cell ->
                val p = if (r == 0) header else text
                val s = p.ellipsize(cell, cellW - 8f)
                canvas.drawText(s.toString(), 10f + c * cellW + 4f, 12f + r * rowH + 16f, p)
            }
        }
        return bmp
    }

    private fun Paint.ellipsize(text: String, maxWidth: Float): String {
        if (text.isEmpty() || measureText(text) <= maxWidth) return text
        var end = text.length
        while (end > 1 && measureText(text.substring(0, end) + "…") > maxWidth) end--
        return text.substring(0, end) + "…"
    }

    private fun renderTextPage(text: String, width: Int, height: Int): Bitmap {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(AndroidColor.WHITE)
        val border = Paint().apply { color = AndroidColor.rgb(220, 223, 228); style = Paint.Style.STROKE; strokeWidth = 1.5f }
        canvas.drawRect(RectF(0.75f, 0.75f, width - 0.75f, height - 0.75f), border)
        val margin = 22f
        val maxWidth = width - margin * 2
        var y = margin + 6f
        var paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = AndroidColor.rgb(36, 38, 42)
            textSize = 15f
            typeface = Typeface.SANS_SERIF
        }
        val lines = text.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        var drawn = 0
        outer@ for ((lineIdx, rawLine) in lines.withIndex()) {
            if (drawn == 0 && rawLine.isNotBlank()) {
                paint = Paint(paint).apply {
                    color = AndroidColor.rgb(18, 20, 24)
                    textSize = 18f
                    typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                }
            } else if (drawn == 1) {
                paint = Paint(paint).apply {
                    color = AndroidColor.rgb(42, 45, 50)
                    textSize = 13.5f
                    typeface = Typeface.SANS_SERIF
                }
            }
            if (rawLine.isEmpty()) { y += 8f; continue }
            var rest = rawLine.trimEnd()
            while (rest.isNotEmpty()) {
                val count = paint.breakText(rest, true, maxWidth, null).coerceAtLeast(1)
                if (y > height - margin) break@outer
                canvas.drawText(rest.substring(0, count), margin, y, paint)
                rest = rest.substring(count)
                y += paint.textSize * 1.42f
                drawn++
                if (drawn == 1) {
                    paint = Paint(paint).apply {
                        color = AndroidColor.rgb(42, 45, 50)
                        textSize = 13.5f
                        typeface = Typeface.SANS_SERIF
                    }
                }
            }
            y += 3f
        }
        if (drawn == 0) return bmp
        // 文本底部淡出效果，提示还有后续页面内容
        val fade = Paint().apply {
            shader = android.graphics.LinearGradient(0f, height - 48f, 0f, height - 12f,
                intArrayOf(AndroidColor.TRANSPARENT, AndroidColor.WHITE), null, android.graphics.Shader.TileMode.CLAMP)
        }
        canvas.drawRect(margin - 2f, height - 48f, width - margin + 2f, height - 12f, fade)
        return bmp
    }

    private fun decodeApkIcon(context: Context, f: DupFile): Bitmap? {
        val pm = context.packageManager
        var tmp: File? = null
        val path = if (f.file != null) {
            f.file.absolutePath
        } else {
            val t = File(context.cacheDir, "preview_${f.key.hashCode()}_${f.size}.apk")
            tmp = t
            if (!t.exists() || t.length() != f.size) {
                val input = openStream(context, f) ?: return null
                input.use { ins -> t.outputStream().use { ins.copyTo(it) } }
            }
            t.absolutePath
        }
        return try {
            val info = pm.getPackageArchiveInfo(path, 0) ?: return null
            val app = info.applicationInfo ?: return null
            app.sourceDir = path
            app.publicSourceDir = path
            val drawable = runCatching { app.loadIcon(pm) }.getOrNull() ?: return null
            val size = 256
            val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            drawable.setBounds(0, 0, size, size)
            drawable.draw(canvas)
            bmp
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { tmp?.delete() }
        }
    }
}

@Composable
fun FilePreviewBox(
    f: DupFile,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val context = LocalContext.current
    val kind = remember(f.name) { kindOf(f.name) }
    var bitmap by remember(f.key, f.name) { mutableStateOf<Bitmap?>(null) }
    var fit by remember(f.key, f.name) { mutableStateOf(false) }
    LaunchedEffect(f.key, f.name, f.size) {
        val result = withContext(Dispatchers.IO) {
            val ctx = context.applicationContext
            if (f.viaShell) {
                val staged = ShizukuAccess.stageToLocalBlocking(ctx, f.path, f.size)
                if (staged != null) PreviewLoader.load(ctx, f.copy(file = staged, uri = null, viaShell = false)) else null
            } else {
                PreviewLoader.load(ctx, f)
            }
        }
        if (result != null) {
            bitmap = result.bitmap
            fit = result.fit
        }
    }
    val dark = CouiTheme.isDark
    val accent = Color(kind.color.toInt())
    val bg = if (dark) accent.copy(alpha = 0.18f).compositeOver(CouiTheme.colorScheme.surface)
    else accent.copy(alpha = 0.11f).compositeOver(CouiTheme.colorScheme.surface)
    val source = remember { MutableInteractionSource() }
    Box(
        modifier.size(92.dp).clip(RoundedCornerShape(12.dp)).background(bg)
            .couiButtonFeedback(CouiTheme.isDark, source, enabled = true, list = false)
            .clickable(
                interactionSource = source,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        val bmp = bitmap
        if (bmp != null) {
            Icon(
                bitmap = bmp.asImageBitmap(),
                contentDescription = "打开 ${f.name}",
                modifier = Modifier.fillMaxSize(),
                tint = Color.Unspecified,
            )
        } else {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    imageVector = kindIcon(kind),
                    contentDescription = null,
                    modifier = Modifier.size(if (kind.label != null) 42.dp else 48.dp),
                    tint = accent,
                )
                if (kind.label != null) {
                    GText(
                        text = kind.label, size = 11.sp, weight = FontWeight.SemiBold,
                        color = accent, maxLines = 1,
                    )
                }
            }
        }
    }
}

private fun Color.compositeOver(background: Color): Color {
    val a = alpha
    return Color(
        red = red * a + background.red * (1 - a),
        green = green * a + background.green * (1 - a),
        blue = blue * a + background.blue * (1 - a),
        alpha = 1f,
    )
}
