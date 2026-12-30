package com.guangmu.duo.dedupe

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.security.MessageDigest
import java.text.DecimalFormat
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import com.guangmu.duo.shell.ShizukuAccess

data class DupFile(
    val key: String,
    val name: String,
    val path: String,
    val size: Long,
    val model: Any,
    val uri: Uri? = null,
    val file: File? = null,
    val viaShell: Boolean = false,
)

data class DupGroup(val id: String, val files: List<DupFile>) {
    val totalSize: Long get() = files.sumOf { it.size }
    fun keepBy(mode: String): DupFile = when (mode) {
        "longest_path" -> files.maxByOrNull { it.path.length }!!
        "shortest_path" -> files.minByOrNull { it.path.length }!!
        "longest_name" -> files.maxByOrNull { it.name.length }!!
        else -> files.minByOrNull { it.name.length }!!
    }
}

interface FileWhitelistStore {
    fun listAll(context: Context): List<String>
    fun remove(context: Context, path: String): Boolean
}

/** 扫描白名单：持久化保存规范化后的文件路径，命中后不参与重复文件判定。 */
object ScanWhitelist : FileWhitelistStore {
    fun normalize(path: String): String = DedupeScanner.normalizePath(path)

    fun load(context: Context): Set<String> {
        val sp = context.getSharedPreferences(com.guangmu.duo.Prefs.NAME, Context.MODE_PRIVATE)
        return sp.getStringSet(com.guangmu.duo.Prefs.KEY_SCAN_WHITELIST, emptySet())
            .orEmpty().map { normalize(it) }.toSet()
    }

    fun contains(whitelist: Set<String>, path: String): Boolean = whitelist.contains(normalize(path))

    /** 白名单条目按路径排序后返回，供设置页展示与管理。 */
    override fun listAll(context: Context): List<String> = load(context).sorted()

    override fun remove(context: Context, path: String): Boolean {
        val sp = context.getSharedPreferences(com.guangmu.duo.Prefs.NAME, Context.MODE_PRIVATE)
        val cur = load(context).toMutableSet()
        val removed = cur.remove(normalize(path))
        if (removed) sp.edit().putStringSet(com.guangmu.duo.Prefs.KEY_SCAN_WHITELIST, cur).apply()
        return removed
    }

    fun add(context: Context, files: List<DupFile>): Int {
        val sp = context.getSharedPreferences(com.guangmu.duo.Prefs.NAME, Context.MODE_PRIVATE)
        val cur = load(context).toMutableSet()
        var added = 0
        for (f in files) if (cur.add(normalize(f.path))) added++
        sp.edit().putStringSet(com.guangmu.duo.Prefs.KEY_SCAN_WHITELIST, cur).apply()
        return added
    }
}

object DedupeScanner {
    private const val QUICK = 64 * 1024
    private val fmt = DecimalFormat("#.#")

    fun formatSize(bytes: Long): String = when {
        bytes >= 1L shl 30 -> "${fmt.format(bytes / (1L shl 30).toDouble())} GB"
        bytes >= 1L shl 20 -> "${fmt.format(bytes / (1L shl 20).toDouble())} MB"
        bytes >= 1L shl 10 -> "${fmt.format(bytes / 1024.0)} KB"
        else -> "$bytes B"
    }

    /** 把 SAF 的 documentId（如 primary:000/PaV/Furry/a.jpg）转换为用户熟悉的 /sdcard/ 路径。 */
    fun normalizePath(path: String): String {
        var p = path.trim()
        if (p.length > 1) p = p.trimEnd('/')
        p = p.replace(Regex("^/(storage/emulated/\\d+|mnt/sdcard|sdcard)(/|$)"), "/sdcard/").trimEnd('/')
        return p
    }

    fun docIdToPath(docId: String): String {
        val raw = if (docId.startsWith("raw:")) docId.removePrefix("raw:") else docId
        if (raw.startsWith("/")) return normalizePath(raw)
        val idx = raw.indexOf(':')
        if (idx <= 0) return normalizePath(raw)
        val volume = raw.substring(0, idx)
        val rel = raw.substring(idx + 1).trimStart('/')
        return normalizePath(if (volume.equals("primary", ignoreCase = true)) "/sdcard/$rel" else "/storage/$volume/$rel")
    }

    /** 将用户选择的文件夹 tree uri 展示为 /sdcard/... 路径。 */
    fun treeDisplayPath(uri: Uri?): String? {
        if (uri == null) return null
        val docId = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull()
            ?: runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull()
            ?: Uri.decode(uri.toString())
        return docIdToPath(docId)
    }

    fun displayPathOf(uri: Uri): String {
        val docId = runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull()
            ?: runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull()
            ?: Uri.decode(uri.toString())
        return docIdToPath(docId)
    }

    /** 收集扫描范围里的全部文件；供文件查重与大文件扫描共用。 */
    suspend fun collectFiles(
        context: Context,
        treeUri: Uri?,
        includeAndroidData: Boolean = false,
        onProgress: (String) -> Unit,
    ): List<DupFile> = withContext(Dispatchers.IO) {
        collectFilesInternal(context, treeUri, includeAndroidData, onProgress)
    }

    private suspend fun collectFilesInternal(
        context: Context,
        treeUri: Uri?,
        includeAndroidData: Boolean,
        onProgress: (String) -> Unit,
    ): MutableList<DupFile> {
        val all = ArrayList<DupFile>(2048)
        onProgress("正在收集文件…")
        if (treeUri != null) collectTree(context, treeUri, all, onProgress)
        else collectStorage(all, onProgress)
        if (includeAndroidData && ShizukuAccess.serviceReady) {
            onProgress("正在扫描 Android/data…")
            all.addAll(ShizukuAccess.listAndroidDataFiles(context, onProgress))
        }
        return all
    }

    /** 扫描入口：treeUri 为空时全盘扫描。 */
    suspend fun scan(
        context: Context,
        treeUri: Uri?,
        onProgress: (String) -> Unit,
        includeAndroidData: Boolean = false,
    ): List<DupGroup> = withContext(Dispatchers.IO) {
        val all = collectFilesInternal(context, treeUri, includeAndroidData, onProgress)
        // 扫描白名单中的路径不参与重复判断
        val whitelist = ScanWhitelist.load(context)
        if (whitelist.isNotEmpty()) all.removeAll { ScanWhitelist.contains(whitelist, it.path) }
        if (all.isEmpty()) return@withContext emptyList()

        // 第一层：大小分组。大小唯一的文件不可能重复，直接淘汰（GitHub 查重工具的通用做法）。
        onProgress("已收集 ${all.size} 个文件，按大小初筛…")
        val bySize = all.groupBy { it.size }.filter { it.key > 0 && it.value.size > 1 }
        val sizeCandidates = bySize.values.flatten()
        if (sizeCandidates.isEmpty()) return@withContext emptyList()

        // 第二层：首尾 64KB 快哈希，过滤掉同大小但内容不同的文件。
        shellHashCache.clear()
        onProgress("计算快速指纹 ${sizeCandidates.size} 个候选…")
        val quickParallel = Dispatchers.IO.limitedParallelism(4)
        val quick = coroutineScope {
            sizeCandidates.map { f -> async(quickParallel) { f to runCatching { quickHash(f) }.getOrNull() } }.awaitAll()
        }
        val quickGroups = quick.filter { it.second != null }
            .groupBy { "${it.first.size}:${it.second}" }.filter { it.value.size > 1 }
            .values.flatten().map { it.first }
        if (quickGroups.isEmpty()) return@withContext emptyList()

        // 第三层：完整 SHA-256 精确分组，只有完全一致才归为一组。
        var done = 0
        val total = quickGroups.size
        val full = coroutineScope {
            quickGroups.map { f ->
                async(quickParallel) {
                    val h = runCatching { fullHash(f) }.getOrNull()
                    synchronized(this@DedupeScanner) {
                        done++
                        if (done % 4 == 0 || done == total) onProgress("精确校验 $done/$total…")
                    }
                    f to h
                }
            }.awaitAll()
        }
        val groups = full.filter { it.second != null }
            .groupBy { "${it.first.size}:${it.second}" }
            .values.filter { it.size > 1 }
            .sortedByDescending { g -> g.sumOf { it.first.size } }
            .mapIndexed { idx, g -> DupGroup("g$idx", g.map { it.first }.sortedBy { it.name.lowercase(Locale.ROOT) }) }
        onProgress("扫描完成：发现 ${groups.size} 组重复文件")
        groups
    }

    private suspend fun collectTree(context: Context, treeUri: Uri, out: MutableList<DupFile>, progress: (String) -> Unit) {
        val resolver = context.contentResolver
        val root = DocumentsContract.getTreeDocumentId(treeUri)
        var dirs = 0
        fun walk(docId: String, depth: Int) {
            if (depth > 24) return
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
            val cursor = try { resolver.query(children, arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_SIZE,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
            ), null, null, null) } catch (_: Throwable) { null } ?: return
            cursor.use { c ->
                while (c.moveToNext()) {
                    val id = c.getString(0) ?: continue
                    val name = c.getString(1) ?: ""
                    val size = c.getLong(2)
                    val mime = c.getString(3) ?: ""
                    if (name.startsWith(".")) continue
                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                        dirs++
                        if (dirs % 8 == 0) progress("正在遍历文件夹… 已发现 ${out.size} 个文件")
                        walk(id, depth + 1)
                    } else if (size > 0) {
                        val uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, id)
                        out.add(DupFile("doc:$uri", name, docIdToPath(id), size, uri, uri = uri))
                        if (out.size % 200 == 0) progress("正在收集文件… 已发现 ${out.size} 个")
                    }
                }
            }
        }
        walk(root, 0)
    }

    private fun collectStorage(out: MutableList<DupFile>, progress: (String) -> Unit) {
        val root = Environment.getExternalStorageDirectory()
        val skipDirs = setOf("Android", "LOST.DIR", ".thumbnails")
        fun walk(dir: File, depth: Int) {
            if (depth > 20) return
            val list = try { dir.listFiles() } catch (_: Throwable) { null } ?: return
            for (f in list) {
                val name = f.name
                if (name.startsWith(".")) continue
                if (f.isDirectory) {
                    if (depth == 0 && name in skipDirs) continue
                    if (name == "Android") continue
                    walk(f, depth + 1)
                } else if (f.isFile && f.length() > 0) {
                    out.add(DupFile("file:${f.absolutePath}", name, normalizePath(f.absolutePath), f.length(), f, file = f))
                    if (out.size % 300 == 0) progress("正在收集文件… 已发现 ${out.size} 个")
                }
            }
        }
        walk(root, 0)
    }

    private val shellHashCache = ConcurrentHashMap<String, String>()

    private fun shellHash(f: DupFile): String? {
        shellHashCache[f.path]?.let { return it }
        val h = com.guangmu.duo.shell.ShizukuAccess.sha256Blocking(f.path) ?: return null
        shellHashCache[f.path] = h
        return h
    }

    private fun quickHash(f: DupFile): String? {
        if (f.viaShell) return shellHash(f)
        // 使用全局 resolver 缓存（扫描时设置），避免给每个任务传递 Context 的额外拷贝。
        val cr = resolver ?: throw IllegalStateException("扫描未初始化")
        val ins = if (f.file != null) FileInputStream(f.file) else cr.openInputStream(f.uri!!) ?: return null
        return ins.use { input ->
            val md = MessageDigest.getInstance("SHA-256")
            md.update(longBytes(f.size))
            val first = ByteArray(QUICK)
            val n1 = readFully(input, first, QUICK)
            md.update(first, 0, n1)
            if (f.size > QUICK * 2) {
                var remaining = f.size - QUICK - n1
                while (remaining > 0) {
                    val skipped = try { input.skip(remaining) } catch (_: Throwable) { 0L }
                    if (skipped <= 0) break
                    remaining -= skipped
                }
                val last = ByteArray(QUICK)
                val n2 = readFully(input, last, QUICK)
                md.update(last, 0, n2)
            } else if (n1 < f.size) {
                val rest = ByteArray(QUICK)
                var total = n1
                while (total < f.size) {
                    val n = readFully(input, rest, minOf(QUICK.toLong(), f.size - total).toInt())
                    if (n <= 0) break
                    md.update(rest, 0, n); total += n
                }
            }
            md.digest().joinToString("") { "%02x".format(it) }
        }
    }

    @Volatile private var resolver: android.content.ContentResolver? = null

    private fun fullHash(f: DupFile): String? {
        if (f.viaShell) return shellHash(f)
        val cr = resolver ?: throw IllegalStateException("扫描未初始化")
        val ins = if (f.file != null) FileInputStream(f.file) else cr.openInputStream(f.uri!!) ?: return null
        ins.use { input ->
            val md = MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(256 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
            return md.digest().joinToString("") { "%02x".format(it) }
        }
    }

    private fun readFully(input: InputStream, buf: ByteArray, max: Int): Int {
        var total = 0
        while (total < max) {
            val n = input.read(buf, total, max - total)
            if (n <= 0) break
            total += n
        }
        return total
    }

    private fun longBytes(v: Long): ByteArray = ByteArray(8) { ((v ushr (56 - it * 8)) and 0xFF).toByte() }

    suspend fun delete(context: Context, f: DupFile): Boolean = withContext(Dispatchers.IO) {
        try {
            if (f.viaShell) ShizukuAccess.deleteBlocking(f.path)
            else if (f.file != null) f.file.delete()
            else {
                val uri = f.uri ?: return@withContext false
                val ok = try { DocumentsContract.deleteDocument(context.contentResolver, uri) } catch (_: Throwable) { false }
                if (!ok) runCatching { context.contentResolver.delete(uri, null, null) > 0 }.getOrDefault(false) else true
            }
        } catch (_: Throwable) { false }
    }

    /** 复制选中文件到指定目标文件夹（SAF tree）。返回成功数量。 */
    suspend fun copyToTree(context: Context, files: List<DupFile>, destTree: Uri, move: Boolean = false): Pair<Int, Int> = withContext(Dispatchers.IO) {
        val cr = context.contentResolver
        val rootDoc = DocumentsContract.getTreeDocumentId(destTree)
        val parentUri = DocumentsContract.buildDocumentUriUsingTree(destTree, rootDoc)
        var ok = 0
        for (f in files) {
            var staged: File? = null
            val done = runCatching {
                val source = if (f.viaShell) {
                    val s = ShizukuAccess.stageToLocalBlocking(context, f.path, f.size)
                        ?: throw IllegalStateException("无法读取 ${f.name}")
                    staged = s
                    s
                } else f.file
                val mime = if (source != null) guessMime(f.name) else (cr.getType(f.uri!!) ?: guessMime(f.name))
                val destUri = DocumentsContract.createDocument(cr, parentUri, mime, f.name)
                    ?: throw IllegalStateException("无法创建 ${f.name}")
                val input = if (source != null) FileInputStream(source) else cr.openInputStream(f.uri!!)
                    ?: throw IllegalStateException("无法读取 ${f.name}")
                input.use { ins ->
                    cr.openOutputStream(destUri, "w")?.use { out ->
                        val buf = ByteArray(256 * 1024)
                        while (true) {
                            val n = ins.read(buf); if (n <= 0) break; out.write(buf, 0, n)
                        }
                        out.flush()
                    } ?: throw IllegalStateException("无法写入 ${f.name}")
                }
                if (move) delete(context, f)
                true
            }.getOrDefault(false)
            runCatching { staged?.delete() }
            if (done) ok++
        }
        ok to files.size
    }

    /** 原地重命名：返回更新后的 DupFile；失败返回 null。 */
    suspend fun rename(context: Context, f: DupFile, newName: String): DupFile? = withContext(Dispatchers.IO) {
        runCatching {
            if (f.viaShell) {
                val newPath = ShizukuAccess.renameBlocking(f.path, newName) ?: error("重命名失败")
                val norm = normalizePath(newPath)
                f.copy(key = "shell:$norm", name = newName, path = norm, model = norm)
            } else if (f.file != null) {
                val target = File(f.file.parentFile, newName)
                if (!f.file.renameTo(target)) error("重命名失败")
                f.copy(name = newName, path = target.absolutePath, model = target, file = target)
            } else {
                val uri = f.uri ?: error("缺少文件 URI")
                val newUri = DocumentsContract.renameDocument(context.contentResolver, uri, newName)
                    ?: error("重命名失败")
                f.copy(
                    name = newName, path = displayPathOf(newUri), model = newUri, uri = newUri,
                )
            }
        }.getOrNull()
    }

    fun guessMime(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
    }

    /** 检查文件当前是否仍存在：用于第三方应用删除/移动后实时更新查重结果。 */
    suspend fun exists(context: Context, f: DupFile): Boolean = withContext(Dispatchers.IO) {
        if (f.viaShell) return@withContext ShizukuAccess.existsBlocking(f.path)
        if (f.file != null) return@withContext f.file.exists()
        val uri = f.uri ?: return@withContext false
        val result = runCatching {
            context.contentResolver.query(
                uri, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID), null, null, null,
            )?.use { it.moveToFirst() } ?: false
        }
        result.getOrElse { e -> e is SecurityException }
    }

    suspend fun scanWithContext(
        context: Context,
        treeUri: Uri?,
        onProgress: (String) -> Unit,
        includeAndroidData: Boolean = false,
    ): List<DupGroup> {
        resolver = context.applicationContext.contentResolver
        return try { scan(context, treeUri, onProgress, includeAndroidData) } finally { resolver = null }
    }
}
