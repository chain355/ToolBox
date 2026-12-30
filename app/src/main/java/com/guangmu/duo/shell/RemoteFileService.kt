package com.guangmu.duo.shell

import java.io.BufferedWriter
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.OutputStreamWriter
import java.security.MessageDigest
import java.util.Base64

/**
 * 运行在 Shizuku（ADB shell，UID 2000）进程中的文件服务。
 * 不依赖 Android Framework，只做普通 java.io 文件操作；用它读写普通应用被 FUSE 拦截的
 * /sdcard/Android/data 与 /sdcard/Android/obb。
 */
class RemoteFileService : IRemoteFileService.Stub() {

    override fun scanFiles(root: String?, maxDepth: Int, includeHidden: Boolean, outPath: String?): String {
        if (root.isNullOrBlank() || outPath.isNullOrBlank()) return "ERR:参数为空"
        return try {
            val output = File(outPath)
            output.parentFile?.mkdirs()
            var count = 0
            BufferedWriter(OutputStreamWriter(FileOutputStream(output), Charsets.UTF_8)).use { writer ->
                fun walk(dir: File, depth: Int) {
                    if (depth > maxDepth) return
                    val children = try { dir.listFiles() } catch (_: Throwable) { null } ?: return
                    for (child in children) {
                        val name = child.name
                        if (!includeHidden && name.startsWith(".")) continue
                        if (child.isDirectory) {
                            walk(child, depth + 1)
                        } else if (child.isFile) {
                            val len = runCatching { child.length() }.getOrDefault(0L)
                            if (len > 0) {
                                val encoded = Base64.getEncoder().encodeToString(child.absolutePath.toByteArray(Charsets.UTF_8))
                                writer.write(len.toString())
                                writer.write('\t'.code)
                                writer.write(encoded)
                                writer.newLine()
                                count++
                            }
                        }
                    }
                }
                walk(File(root), 0)
            }
            "OK:$count"
        } catch (e: Throwable) {
            "ERR:${e.message ?: e.javaClass.simpleName}"
        }
    }

    override fun sha256(path: String?): String {
        if (path.isNullOrBlank()) return ""
        return try {
            val md = MessageDigest.getInstance("SHA-256")
            FileInputStream(File(path)).use { input ->
                val buf = ByteArray(256 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    md.update(buf, 0, n)
                }
            }
            md.digest().joinToString("") { "%02x".format(it) }
        } catch (_: Throwable) {
            ""
        }
    }

    override fun exists(path: String?): Boolean {
        if (path.isNullOrBlank()) return false
        return try { File(path).exists() } catch (_: Throwable) { false }
    }

    override fun delete(path: String?): Boolean {
        if (path.isNullOrBlank()) return false
        return try {
            val f = File(path)
            if (f.exists()) f.deleteRecursively() else false
        } catch (_: Throwable) { false }
    }

    override fun rename(path: String?, newName: String?): String {
        if (path.isNullOrBlank() || newName.isNullOrBlank()) return ""
        if (newName.contains('/') || newName.contains('\u0000')) return ""
        return try {
            val src = File(path)
            val dst = File(src.parentFile, newName)
            if (dst.exists()) return ""
            if (!src.renameTo(dst)) ""
            else dst.absolutePath
        } catch (_: Throwable) { "" }
    }

    override fun mkdirs(path: String?): Boolean {
        if (path.isNullOrBlank()) return false
        return try {
            val f = File(path)
            f.isDirectory || f.mkdirs()
        } catch (_: Throwable) { false }
    }

    override fun copyFile(src: String?, dst: String?, move: Boolean): Boolean {
        if (src.isNullOrBlank() || dst.isNullOrBlank()) return false
        return try {
            val source = File(src)
            if (!source.isFile) return false
            val target = File(dst)
            target.parentFile?.mkdirs()
            FileInputStream(source).use { input ->
                FileOutputStream(target).use { output ->
                    val buf = ByteArray(256 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        output.write(buf, 0, n)
                    }
                    output.flush()
                }
            }
            if (move) runCatching { source.delete() }
            true
        } catch (_: Throwable) { false }
    }
}
