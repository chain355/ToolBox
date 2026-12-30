package com.guangmu.duo.dedupe

import android.content.Context

/** 大文件白名单：与文件查重白名单使用独立 SharedPreferences 键，互不影响。 */
object LargeFileWhitelist : FileWhitelistStore {
    fun normalize(path: String): String = DedupeScanner.normalizePath(path)

    fun load(context: Context): Set<String> {
        val sp = context.getSharedPreferences(com.guangmu.duo.Prefs.NAME, Context.MODE_PRIVATE)
        return sp.getStringSet(com.guangmu.duo.Prefs.KEY_LARGE_WHITELIST, emptySet())
            .orEmpty().map { normalize(it) }.toSet()
    }

    fun contains(whitelist: Set<String>, path: String): Boolean = whitelist.contains(normalize(path))

    override fun listAll(context: Context): List<String> = load(context).sorted()

    override fun remove(context: Context, path: String): Boolean {
        val sp = context.getSharedPreferences(com.guangmu.duo.Prefs.NAME, Context.MODE_PRIVATE)
        val cur = load(context).toMutableSet()
        val removed = cur.remove(normalize(path))
        if (removed) sp.edit().putStringSet(com.guangmu.duo.Prefs.KEY_LARGE_WHITELIST, cur).apply()
        return removed
    }

    fun addPaths(context: Context, paths: Collection<String>): Int {
        val sp = context.getSharedPreferences(com.guangmu.duo.Prefs.NAME, Context.MODE_PRIVATE)
        val cur = load(context).toMutableSet()
        var added = 0
        for (p in paths) if (cur.add(normalize(p))) added++
        if (added > 0) sp.edit().putStringSet(com.guangmu.duo.Prefs.KEY_LARGE_WHITELIST, cur).apply()
        return added
    }
}

val LARGE_FILE_THRESHOLD_OPTIONS_MB = listOf(1, 5, 10, 20, 50, 100, 200, 500)

fun thresholdLabel(mb: Int): String = "$mb MB"

fun thresholdBytes(mb: Int): Long = mb.toLong() * 1024L * 1024L
