package com.guangmu.duo.backup

import android.content.Context
import android.net.Uri
import android.util.Xml
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * 应用全套数据备份：
 * - shared_prefs（所有设置、MultiTTS 规则、YouTube 记录、白名单等）
 * - files（离线语音模型、内部背景音乐、Cookie、日志等）
 * - databases（如后续新增数据库）
 * - no_backup（yt-dlp 等持久化辅助文件）
 * - bgm（历史版本通过 SAF 选择的外部背景音乐，导出时一起打包，导入时改为应用内部文件）
 * - cache 属于临时目录，不进入备份
 */
object DataBackup {
    const val EXPORT_PATH = "/sdcard/000/AppData/Backup/青柴工具箱"
    private const val MANIFEST_VERSION = 2

    data class Result(val files: Int, val prefs: Int, val bytes: Long, val output: File? = null)

    private data class ExportDirs(
        val sharedPrefs: File,
        val files: File,
        val databases: File,
        val noBackup: File,
    )

    private fun dirs(context: Context) = ExportDirs(
        sharedPrefs = File(context.applicationInfo.dataDir, "shared_prefs"),
        files = context.filesDir,
        databases = File(context.applicationInfo.dataDir, "databases"),
        noBackup = context.noBackupFilesDir,
    )

    fun exportToPublicDir(context: Context): Result {
        val dir = File(EXPORT_PATH)
        if (!dir.exists() && !dir.mkdirs()) error("无法创建备份目录：$EXPORT_PATH")
        if (!dir.isDirectory) error("备份路径不是目录：$EXPORT_PATH")
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        var target = File(dir, "青柴工具箱_$stamp.zip")
        var seq = 1
        while (target.exists()) target = File(dir, "青柴工具箱_${stamp}_${seq++}.zip")
        return exportToFile(context, target).copy(output = target)
    }

    fun exportToFile(context: Context, target: File): Result {
        target.parentFile?.mkdirs()
        val d = dirs(context)
        var files = 0
        var prefs = 0
        var bytes = 0L
        val bgmMap = JSONArray()

        ZipOutputStream(BufferedOutputStream(target.outputStream())).use { zos ->
            // 1) 共享偏好
            d.sharedPrefs.listFiles { f -> f.isFile && f.name.endsWith(".xml") }
                ?.sortedBy { it.name }
                ?.forEach { f ->
                    bytes += addFile(zos, f, "shared_prefs/${f.name}")
                    prefs++
                }

            // 2) 持久化目录
            files += addDirectory(zos, d.files, "files") { bytes += it }
            files += addDirectory(zos, d.databases, "databases") { bytes += it }
            files += addDirectory(zos, d.noBackup, "no_backup") { bytes += it }

            // 3) 外部 SAF 背景音乐：直接读取 MultiTTS 偏好，避免导出前未进入过 MultiTTS 时内存状态为空
            bgmTracksFromPrefs(context).forEachIndexed { index, (uriStr, displayName) ->
                if (uriStr.isBlank() || uriStr.startsWith("file://")) return@forEachIndexed
                val safeName = safeName(displayName.ifBlank { "bgm_${index + 1}" })
                val entryName = "bgm/${index + 1}_$safeName"
                runCatching {
                    context.contentResolver.openInputStream(Uri.parse(uriStr))?.use { input ->
                        zos.putNextEntry(ZipEntry(entryName))
                        var n = 0L
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val r = input.read(buf)
                            if (r <= 0) break
                            zos.write(buf, 0, r)
                            n += r
                        }
                        zos.closeEntry()
                        bytes += n
                        files++
                        bgmMap.put(JSONObject().apply {
                            put("uri", uriStr)
                            put("entry", entryName)
                        })
                    }
                }
            }

            // 4) 清单放在末尾，便于记录实际打包的背景音乐映射
            val manifest = JSONObject().apply {
                put("app", context.packageName)
                put("createdAt", System.currentTimeMillis())
                put("version", MANIFEST_VERSION)
                put("prefs", prefs)
                put("files", files)
                put("bgm", bgmMap)
            }
            val manifestBytes = manifest.toString().toByteArray(Charsets.UTF_8)
            zos.putNextEntry(ZipEntry("backup_manifest.json"))
            zos.write(manifestBytes)
            zos.closeEntry()
            bytes += manifestBytes.size
        }
        return Result(files, prefs, bytes, target)
    }

    private fun addDirectory(zos: ZipOutputStream, root: File, prefix: String, onBytes: (Long) -> Unit): Int {
        if (!root.isDirectory) return 0
        var count = 0
        root.walkTopDown()
            .filter { it.isFile && !it.name.endsWith(".lock") }
            .sortedBy { it.relativeTo(root).path }
            .forEach { f ->
                val rel = f.relativeTo(root).path.replace(File.separatorChar, '/')
                if (rel.isNotBlank() && !rel.contains("..")) {
                    onBytes(addFile(zos, f, "$prefix/$rel"))
                    count++
                }
            }
        return count
    }

    private fun addFile(zos: ZipOutputStream, file: File, entryName: String): Long {
        zos.putNextEntry(ZipEntry(entryName))
        var n = 0L
        BufferedInputStream(file.inputStream()).use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val r = input.read(buf)
                if (r <= 0) break
                zos.write(buf, 0, r)
                n += r
            }
        }
        zos.closeEntry()
        return n
    }

    fun import(context: Context, uri: Uri): Result {
        val resolver = context.contentResolver
        val input = resolver.openInputStream(uri) ?: error("无法读取备份文件")
        val tmpRoot = File(context.cacheDir, "backup_restore_${System.currentTimeMillis()}").apply { mkdirs() }
        val tmpPrefs = File(tmpRoot, "shared_prefs").apply { mkdirs() }
        val tmpFiles = File(tmpRoot, "files").apply { mkdirs() }
        val tmpDatabases = File(tmpRoot, "databases").apply { mkdirs() }
        val tmpNoBackup = File(tmpRoot, "no_backup").apply { mkdirs() }
        val tmpBgm = File(tmpRoot, "bgm").apply { mkdirs() }
        var count = 0
        var totalBytes = 0L
        var manifest: JSONObject? = null
        try {
            ZipInputStream(BufferedInputStream(input)).use { zis ->
                var entry: ZipEntry? = zis.nextEntry
                var sawAny = false
                while (entry != null) {
                    val name = entry.name.replace('\\', '/')
                    if (!entry.isDirectory) {
                        when {
                            name == "backup_manifest.json" -> {
                                val text = zis.readBytes().toString(Charsets.UTF_8)
                                manifest = runCatching { JSONObject(text) }.getOrNull()
                            }
                            name.startsWith("shared_prefs/") && name.endsWith(".xml") && name.indexOf('/', 13) < 0 -> {
                                val target = File(tmpPrefs, name.removePrefix("shared_prefs/"))
                                copyEntry(zis, target)
                                count++; totalBytes += target.length()
                            }
                            name.startsWith("files/") -> {
                                val target = safeTarget(tmpFiles, name.removePrefix("files/"), name)
                                copyEntry(zis, target)
                                count++; totalBytes += target.length()
                            }
                            name.startsWith("databases/") -> {
                                val target = safeTarget(tmpDatabases, name.removePrefix("databases/"), name)
                                copyEntry(zis, target)
                                count++; totalBytes += target.length()
                            }
                            name.startsWith("no_backup/") -> {
                                val target = safeTarget(tmpNoBackup, name.removePrefix("no_backup/"), name)
                                copyEntry(zis, target)
                                count++; totalBytes += target.length()
                            }
                            name.startsWith("bgm/") -> {
                                val target = safeTarget(tmpBgm, name.removePrefix("bgm/"), name)
                                copyEntry(zis, target)
                                count++; totalBytes += target.length()
                            }
                            else -> error("不支持的备份条目：$name")
                        }
                        sawAny = true
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
                if (!sawAny) error("备份文件为空或格式不正确")
            }

            // 1) 恢复共享偏好（通过 SharedPreferences 写回，避免进程内缓存不一致）
            var prefCount = 0
            tmpPrefs.listFiles { f -> f.isFile && f.name.endsWith(".xml") }?.forEach { file ->
                applyPrefsFile(context, file)
                prefCount++
            }

            // 2) 恢复持久化目录
            val d = dirs(context)
            replaceDir(tmpFiles, d.files)
            replaceDir(tmpDatabases, d.databases)
            replaceDir(tmpNoBackup, d.noBackup)

            // 3) 恢复历史外部背景音乐并改写共享偏好中的 URI
            val bgmRewrite = mutableMapOf<String, String>()
            val bgmEntries = manifest?.optJSONArray("bgm")
            val bgmDir = File(d.files, "bgm").apply { mkdirs() }
            if (bgmEntries != null) {
                for (i in 0 until bgmEntries.length()) {
                    val o = bgmEntries.optJSONObject(i) ?: continue
                    val oldUri = o.optString("uri")
                    val entryName = o.optString("entry")
                    if (oldUri.isBlank() || !entryName.startsWith("bgm/")) continue
                    val rel = entryName.removePrefix("bgm/")
                    val src = File(tmpBgm, rel)
                    if (src.isFile) {
                        val dest = File(bgmDir, rel)
                        dest.parentFile?.mkdirs()
                        src.copyTo(dest, overwrite = true)
                        bgmRewrite[oldUri] = Uri.fromFile(dest).toString()
                    }
                }
            }
            if (bgmRewrite.isNotEmpty()) rewriteBgmUris(context, bgmRewrite)

            return Result(count, prefCount, totalBytes, null)
        } finally {
            tmpRoot.deleteRecursively()
        }
    }

    private fun safeTarget(root: File, relative: String, originalName: String): File {
        require(relative.isNotBlank() && !relative.startsWith("/") && !relative.split('/').contains("..")) {
            "备份文件路径非法：$originalName"
        }
        val rootPath = root.canonicalPath + File.separator
        val target = File(root, relative)
        require(target.canonicalPath.startsWith(rootPath)) { "备份文件路径非法：$originalName" }
        return target
    }

    private fun replaceDir(staged: File, dest: File) {
        if (!staged.isDirectory) return
        dest.mkdirs()
        dest.listFiles()?.forEach { it.deleteRecursively() }
        if (!staged.copyRecursively(dest, overwrite = true)) error("恢复目录失败：${dest.name}")
    }

    private fun copyEntry(zis: ZipInputStream, target: File) {
        target.parentFile?.mkdirs()
        BufferedOutputStream(target.outputStream()).use { out ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val r = zis.read(buf)
                if (r <= 0) break
                out.write(buf, 0, r)
            }
        }
    }

    private fun bgmTracksFromPrefs(context: Context): List<Pair<String, String>> {
        val raw = context.getSharedPreferences("guangmu_multitts", Context.MODE_PRIVATE).getString("data", null)
            ?: return emptyList()
        val root = runCatching { JSONObject(raw) }.getOrNull() ?: return emptyList()
        val settings = root.optJSONObject("settings") ?: return emptyList()
        val out = mutableListOf<Pair<String, String>>()
        val arr = settings.optJSONArray("bgmFiles")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                when (val item = arr.opt(i)) {
                    is JSONObject -> {
                        val uri = item.optString("uri")
                        if (uri.isNotBlank()) out.add(uri to item.optString("name"))
                    }
                    is String -> if (item.isNotBlank()) out.add(item to "")
                }
            }
        }
        if (out.isEmpty()) {
            val current = settings.optString("bgmFile")
            if (current.isNotBlank()) out.add(current to "")
        }
        return out
    }

    private fun rewriteBgmUris(context: Context, mapping: Map<String, String>) {
        val prefs = context.getSharedPreferences("guangmu_multitts", Context.MODE_PRIVATE)
        val raw = prefs.getString("data", null) ?: return
        val root = runCatching { JSONObject(raw) }.getOrNull() ?: return
        val settings = root.optJSONObject("settings") ?: return
        val arr = settings.optJSONArray("bgmFiles")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                when (val item = arr.opt(i)) {
                    is JSONObject -> {
                        val old = item.optString("uri")
                        if (old.isNotBlank() && mapping.containsKey(old)) item.put("uri", mapping[old])
                    }
                    is String -> {
                        if (mapping.containsKey(item)) arr.put(i, mapping[item])
                    }
                }
            }
        }
        val current = settings.optString("bgmFile")
        if (current.isNotBlank() && mapping.containsKey(current)) settings.put("bgmFile", mapping[current])
        prefs.edit().putString("data", root.toString()).commit()
    }

    private fun safeName(name: String): String =
        name.replace('/', '_').replace('\\', '_').replace("..", "_").take(80).ifBlank { "bgm" }

    /** 解析 Android SharedPreferences XML，支持 string/int/long/float/boolean/string-set。 */
    private fun applyPrefsFile(context: Context, file: File) {
        val name = file.name.removeSuffix(".xml")
        val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)
        val editor = prefs.edit().clear()
        val parser = Xml.newPullParser()
        parser.setInput(file.inputStream(), "utf-8")
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG) {
                val tag = parser.name
                val key = parser.getAttributeValue(null, "name")
                if (key != null) {
                    when (tag) {
                        "string" -> editor.putString(key, parser.nextText())
                        "int" -> editor.putInt(key, parser.nextText().toIntOrNull() ?: 0)
                        "long" -> editor.putLong(key, parser.nextText().toLongOrNull() ?: 0L)
                        "float" -> editor.putFloat(key, parser.nextText().toFloatOrNull() ?: 0f)
                        "boolean" -> editor.putBoolean(key, parser.nextText().equals("true", ignoreCase = true))
                        "set" -> {
                            val set = mutableSetOf<String>()
                            var inner = parser.next()
                            while (!(inner == XmlPullParser.END_TAG && parser.name == "set")) {
                                if (inner == XmlPullParser.START_TAG && parser.name == "string") {
                                    val value = parser.nextText()
                                    if (value != null) set.add(value)
                                    inner = parser.eventType
                                } else {
                                    inner = parser.next()
                                }
                            }
                            editor.putStringSet(key, set)
                            event = XmlPullParser.END_TAG
                        }
                    }
                }
            }
            event = parser.next()
        }
        editor.commit()
    }
}