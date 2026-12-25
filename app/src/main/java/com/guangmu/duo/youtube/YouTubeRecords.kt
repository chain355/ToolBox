package com.guangmu.duo.youtube

import android.content.Context
import com.guangmu.duo.Prefs
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class YtRecord(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val filePath: String,
    val formatLabel: String = "",
    val cover: String = "",
    val url: String = "",
    val size: Long = 0L,
    val savedAt: Long = System.currentTimeMillis(),
) {
    val name: String get() = filePath.substringAfterLast('/')
    val file: File get() = File(filePath)
}

object YouTubeStore {
    fun load(context: Context): List<YtRecord> {
        val raw = context.getSharedPreferences(Prefs.NAME, Context.MODE_PRIVATE)
            .getString(Prefs.KEY_YT_RECORDS, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.getJSONObject(i)
                val path = o.optString("filePath")
                if (path.isBlank()) null else YtRecord(
                    id = o.optString("id", UUID.randomUUID().toString()),
                    title = o.optString("title", path.substringAfterLast('/')),
                    filePath = path,
                    formatLabel = o.optString("formatLabel", ""),
                    cover = o.optString("cover", ""),
                    url = o.optString("url", ""),
                    size = o.optLong("size", 0L),
                    savedAt = o.optLong("savedAt", 0L),
                )
            }
        }.getOrDefault(emptyList())
    }

    fun save(context: Context, records: List<YtRecord>) {
        val arr = JSONArray()
        records.forEach { r ->
            arr.put(JSONObject().apply {
                put("id", r.id); put("title", r.title); put("filePath", r.filePath)
                put("formatLabel", r.formatLabel); put("cover", r.cover); put("url", r.url); put("size", r.size); put("savedAt", r.savedAt)
            })
        }
        context.getSharedPreferences(Prefs.NAME, Context.MODE_PRIVATE)
            .edit().putString(Prefs.KEY_YT_RECORDS, arr.toString()).apply()
    }
}
