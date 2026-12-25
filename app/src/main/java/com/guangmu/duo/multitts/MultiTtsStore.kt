package com.guangmu.duo.multitts

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.regex.Pattern

data class MttsSpeaker(
    val id: String = UUID.randomUUID().toString(),
    var name: String = "系统默认",
    var engine: String = "system",
    var locale: String = "zh-CN",
    var gender: Int = 0,
    var speed: Float = 1f,
    var volume: Float = 1f,
    var pitch: Float = 1f,
    var type: Int = 0,
    var code: String = "",
    var param: String = "",
    var desc: String = "",
)

data class MttsEngine(
    val id: String = UUID.randomUUID().toString(),
    var code: String = "custom",
    var name: String = "自定义引擎",
    var type: String = "http",
    var url: String = "",
    var param: String = "",
    var header: String = "",
    var note: String = "",
)

data class MttsReplace(
    val id: String = UUID.randomUUID().toString(),
    var name: String = "",
    var source: String = "",
    var target: String = "",
    var group: String = "默认",
    var regex: Boolean = false,
    var activate: Boolean = true,
)

data class MttsRole(
    val id: String = UUID.randomUUID().toString(),
    var name: String = "",
    var regex: String = "",
    var speakerId: String = "",
    var speakerName: String = "",
    var group: String = "默认",
    var mode: Int = 2,
    var activate: Boolean = true,
    var matchBefore: Boolean = true,
    var matchAfter: Boolean = true,
)

data class MttsVoiceItem(
    val id: String = UUID.randomUUID().toString(),
    var name: String = "",
    var value: String = "",
    var group: String = "默认声音池",
    var activate: Boolean = true,
)

data class MttsBgmTrack(
    val uri: String,
    var name: String,
)

data class MttsVoicePair(
    val id: String = UUID.randomUUID().toString(),
    var person: String = "",
    var voice: String = "",
)

/** MultiTTS 本地数据：发音人、引擎、替换规则、角色规则、声音池与设置全部落盘到 SharedPreferences。 */
object MultiTtsStore {
    private const val NAME = "guangmu_multitts"
    private const val KEY_DATA = "data"
    private const val KEY_LOGS = "logs"
    private var ctx: Context? = null

    val speakers = mutableStateListOf<MttsSpeaker>()
    val engines = mutableStateListOf<MttsEngine>()
    val replaces = mutableStateListOf<MttsReplace>()
    val roles = mutableStateListOf<MttsRole>()
    val voiceItems = mutableStateListOf<MttsVoiceItem>()
    val voicePairs = mutableStateListOf<MttsVoicePair>()
    val logs = mutableStateListOf<String>()
    val bgmFiles = mutableStateListOf<MttsBgmTrack>()

    var currentSpeakerId by mutableStateOf("")
    var speed by mutableStateOf(1f)
    var volume by mutableStateOf(1f)
    var pitch by mutableStateOf(1f)
    var keepAlive by mutableStateOf(true)
    var localConfig by mutableStateOf(false)
    var useSpeakerParams by mutableStateOf(true)
    var backgroundMusic by mutableStateOf(false)
    var bgmVolume by mutableStateOf(0.35f)
    var bgmFile by mutableStateOf("")
    var defaultEngine by mutableStateOf("system")
    var forwardService by mutableStateOf(false)

    fun init(context: Context) {
        if (ctx != null) return
        ctx = context.applicationContext
        load()
    }

    private fun sp() = ctx?.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    fun log(msg: String) {
        val line = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date()) + "  " + msg
        logs.add(0, line)
        while (logs.size > 200) logs.removeAt(logs.size - 1)
        sp()?.edit()?.putString(KEY_LOGS, JSONArray(logs.toList()).toString())?.apply()
    }

    fun currentSpeaker(): MttsSpeaker = speakers.firstOrNull { it.id == currentSpeakerId } ?: speakers.first()

    fun load() {
        val prefs = sp() ?: return
        runCatching {
            val ja = JSONArray(prefs.getString(KEY_LOGS, "[]") ?: "[]")
            logs.clear(); for (i in 0 until ja.length()) logs.add(ja.getString(i))
        }
        val root = runCatching { JSONObject(prefs.getString(KEY_DATA, "{}") ?: "{}") }.getOrDefault(JSONObject())
        speakers.clear(); engines.clear(); replaces.clear(); roles.clear(); voiceItems.clear(); voicePairs.clear()
        val sj = root.optJSONArray("speakers") ?: JSONArray()
        for (i in 0 until sj.length()) { val o = sj.getJSONObject(i); speakers.add(MttsSpeaker(
            o.optString("id"), o.optString("name"), o.optString("engine", "system"), o.optString("locale", "zh-CN"),
            o.optInt("gender"), o.optDouble("speed", 1.0).toFloat(), o.optDouble("volume", 1.0).toFloat(),
            o.optDouble("pitch", 1.0).toFloat(), o.optInt("type"), o.optString("code", o.optString("id")), o.optString("param"), o.optString("desc"))) }
        if (speakers.isEmpty()) seed()
        // 若已导入微软离线音色，移除界面上同名的旧系统预设，避免误把系统音色当作离线语音包
        val imported = speakers.filter { it.engine != "system" && it.code.isNotBlank() }
        if (imported.isNotEmpty()) speakers.removeAll { s -> s.engine == "system" && imported.any { it.name == s.name } }
        val ej = root.optJSONArray("engines") ?: JSONArray()
        for (i in 0 until ej.length()) { val o = ej.getJSONObject(i); engines.add(MttsEngine(
            o.optString("id"), o.optString("code"), o.optString("name"), o.optString("type"), o.optString("url"),
            o.optString("param"), o.optString("header"), o.optString("note"))) }
        if (engines.isEmpty()) engines.add(MttsEngine(code = "system", name = "系统 TTS 引擎", type = "local", note = "调用系统已安装的语音合成服务"))
        val rj = root.optJSONArray("replaces") ?: JSONArray()
        for (i in 0 until rj.length()) { val o = rj.getJSONObject(i); replaces.add(MttsReplace(
            o.optString("id"), o.optString("name"), o.optString("source"), o.optString("target"),
            o.optString("group", "默认"), o.optBoolean("regex"), o.optBoolean("activate", true))) }
        val roj = root.optJSONArray("roles") ?: JSONArray()
        for (i in 0 until roj.length()) { val o = roj.getJSONObject(i); roles.add(MttsRole(
            o.optString("id"), o.optString("name"), o.optString("regex"), o.optString("speakerId"),
            o.optString("speakerName"), o.optString("group", "默认"), o.optInt("mode", 2),
            o.optBoolean("activate", true), o.optBoolean("matchBefore", true), o.optBoolean("matchAfter", true))) }
        val vij = root.optJSONArray("voiceItems") ?: JSONArray()
        for (i in 0 until vij.length()) { val o = vij.getJSONObject(i); voiceItems.add(MttsVoiceItem(
            o.optString("id"), o.optString("name"), o.optString("value"), o.optString("group", "默认声音池"), o.optBoolean("activate", true))) }
        if (voiceItems.isEmpty()) voiceItems.add(MttsVoiceItem(name = "默认音色", value = "system", group = "系统"))
        val vpj = root.optJSONArray("voicePairs") ?: JSONArray()
        for (i in 0 until vpj.length()) { val o = vpj.getJSONObject(i); voicePairs.add(MttsVoicePair(o.optString("id"), o.optString("person"), o.optString("voice"))) }
        val st = root.optJSONObject("settings") ?: JSONObject()
        currentSpeakerId = st.optString("currentSpeakerId", speakers.first().id)
        if (speakers.none { it.id == currentSpeakerId }) currentSpeakerId = speakers.first().id
        speed = st.optDouble("speed", 1.0).toFloat(); volume = st.optDouble("volume", 1.0).toFloat(); pitch = st.optDouble("pitch", 1.0).toFloat()
        keepAlive = st.optBoolean("keepAlive", true); localConfig = st.optBoolean("localConfig", false)
        useSpeakerParams = st.optBoolean("useSpeakerParams", true); backgroundMusic = st.optBoolean("backgroundMusic", false)
        bgmVolume = st.optDouble("bgmVolume", 0.35).toFloat(); bgmFile = st.optString("bgmFile", "")
        bgmFiles.clear()
        val bj = root.optJSONArray("bgmFiles") ?: JSONArray()
        for (i in 0 until bj.length()) {
            val o = bj.optJSONObject(i)
            val u = o?.optString("uri") ?: bj.optString(i)
            val n = o?.optString("name")?.takeIf { it.isNotBlank() } ?: displayNameFor(ctx, u)
            if (u.isNotBlank() && bgmFiles.none { it.uri == u }) bgmFiles.add(MttsBgmTrack(u, n))
        }
        if (bgmFiles.isEmpty() && bgmFile.isNotBlank()) bgmFiles.add(MttsBgmTrack(bgmFile, displayNameFor(ctx, bgmFile)))
        bgmFile = bgmFiles.firstOrNull()?.uri ?: ""
        defaultEngine = st.optString("defaultEngine", "system"); forwardService = st.optBoolean("forwardService", false)
    }

    private fun seed() {
        speakers.add(MttsSpeaker(name = "系统默认", engine = "system", desc = "跟随系统 TTS 音色"))
        speakers.add(MttsSpeaker(name = "小艺", engine = "system", gender = 0, speed = 1.05f, pitch = 1.08f, desc = "清亮女声"))
        speakers.add(MttsSpeaker(name = "小燕", engine = "system", gender = 0, speed = 1.0f, pitch = 1.12f, desc = "活泼女声"))
        speakers.add(MttsSpeaker(name = "云扬", engine = "system", gender = 1, speed = 0.95f, pitch = 0.9f, desc = "新闻男声"))
    }

    fun displayNameFor(context: Context?, uriStr: String): String {
        if (uriStr.isBlank()) return ""
        val uri = android.net.Uri.parse(uriStr)
        if (context != null) runCatching {
            context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val n = c.getString(0)
                    if (!n.isNullOrBlank()) return n
                }
            }
        }
        return runCatching { android.net.Uri.decode(uriStr.substringAfterLast('/')) }.getOrDefault(uriStr)
    }

    fun save() {
        val root = JSONObject()
        root.put("speakers", JSONArray().also { arr -> speakers.forEach { arr.put(JSONObject().apply {
            put("id", it.id); put("name", it.name); put("engine", it.engine); put("locale", it.locale)
            put("gender", it.gender); put("speed", it.speed.toDouble()); put("volume", it.volume.toDouble())
            put("pitch", it.pitch.toDouble()); put("type", it.type); put("code", it.code); put("param", it.param); put("desc", it.desc)
        }) } })
        root.put("engines", JSONArray().also { arr -> engines.forEach { arr.put(JSONObject().apply {
            put("id", it.id); put("code", it.code); put("name", it.name); put("type", it.type)
            put("url", it.url); put("param", it.param); put("header", it.header); put("note", it.note)
        }) } })
        root.put("replaces", JSONArray().also { arr -> replaces.forEach { arr.put(JSONObject().apply {
            put("id", it.id); put("name", it.name); put("source", it.source); put("target", it.target)
            put("group", it.group); put("regex", it.regex); put("activate", it.activate)
        }) } })
        root.put("roles", JSONArray().also { arr -> roles.forEach { arr.put(JSONObject().apply {
            put("id", it.id); put("name", it.name); put("regex", it.regex); put("speakerId", it.speakerId)
            put("speakerName", it.speakerName); put("group", it.group); put("mode", it.mode)
            put("activate", it.activate); put("matchBefore", it.matchBefore); put("matchAfter", it.matchAfter)
        }) } })
        root.put("voiceItems", JSONArray().also { arr -> voiceItems.forEach { arr.put(JSONObject().apply {
            put("id", it.id); put("name", it.name); put("value", it.value); put("group", it.group); put("activate", it.activate)
        }) } })
        root.put("voicePairs", JSONArray().also { arr -> voicePairs.forEach { arr.put(JSONObject().apply {
            put("id", it.id); put("person", it.person); put("voice", it.voice)
        }) } })
        root.put("bgmFiles", JSONArray().also { arr -> bgmFiles.forEach { arr.put(JSONObject().apply {
            put("uri", it.uri); put("name", it.name)
        }) } })
        root.put("settings", JSONObject().apply {
            put("currentSpeakerId", currentSpeakerId); put("speed", speed.toDouble()); put("volume", volume.toDouble())
            put("pitch", pitch.toDouble()); put("keepAlive", keepAlive); put("localConfig", localConfig)
            put("useSpeakerParams", useSpeakerParams); put("backgroundMusic", backgroundMusic)
            put("bgmVolume", bgmVolume.toDouble()); put("bgmFile", bgmFile); put("defaultEngine", defaultEngine)
            put("forwardService", forwardService)
        })
        sp()?.edit()?.putString(KEY_DATA, root.toString())?.apply()
    }

    /** 应用替换规则（按列表顺序），返回处理后的朗读文本。 */
    fun applyReplaces(text: String): String {
        var out = text
        replaces.filter { it.activate && it.source.isNotEmpty() }.forEach { r ->
            out = if (r.regex) runCatching {
                val p = Pattern.compile(r.source)
                var m = p.matcher(out)
                val sb = StringBuffer()
                while (m.find()) m.appendReplacement(sb, r.target.replace("$", "\\$"))
                m.appendTail(sb); sb.toString()
            }.getOrDefault(out) else out.replace(r.source, r.target)
        }
        return out
    }

    /** 把一行拆成“引号内对话”和“引号外叙述”片段，便于小说同段混排时区分旁白与对话。 */
    private fun splitRolePieces(line: String): List<String> {
        if (line.indexOfAny(charArrayOf('“', '”', '「', '」', '『', '』', '"')) < 0) return listOf(line)
        val out = ArrayList<String>()
        val re = Regex("[“「『\"][^”」』\"]*[”」』\"]?|[^“「『\"”」』]+")
        for (m in re.findAll(line)) {
            val p = m.value
            if (p.isNotBlank()) out.add(p)
        }
        return out.ifEmpty { listOf(line) }
    }

    /** 生成角色朗读脚本：按行（多段引号对话会拆开）匹配角色名/正则，返回 (角色名, 文本, 音色名)。 */
    fun buildRoleScript(text: String): List<Triple<String, String, String>> {
        val lines = text.lines().filter { it.isNotBlank() }
        val out = ArrayList<Triple<String, String, String>>()
        val active = roles.filter { it.activate && it.regex.isNotEmpty() }
        for (line in lines) {
            for (piece in splitRolePieces(line)) {
                var matched: MttsRole? = null
                for (r in active) {
                    val ok = runCatching { Pattern.compile(r.regex).matcher(piece).find() }.getOrDefault(false)
                    if (ok) { matched = r; break }
                }
                val cleaned = piece.replace(Regex("^\\s*\\[[^\\]]+\\]\\s*|^[\\u4e00-\\u9fa5A-Za-z0-9_]{1,8}\\s*[：:]\\s*"), "").trim()
                if (cleaned.isEmpty()) continue
                if (matched != null) {
                    val sp = speakers.firstOrNull { it.id == matched!!.speakerId } ?: speakers.firstOrNull { it.name == matched!!.speakerName }
                    out.add(Triple(matched.name, cleaned, sp?.name ?: matched.speakerName.ifBlank { "未指定" }))
                } else {
                    // 未配置角色规则时，支持直接以「发音人名：台词」切换发音人（如 云希：你好）
                    val prefix = piece.substringBefore('：', "").takeIf { it.isNotEmpty() } ?: piece.substringBefore(':', "").takeIf { it.isNotEmpty() }
                    val named = speakers.firstOrNull { it.name.isNotBlank() && it.name == prefix?.trim() }
                    out.add(Triple(prefix?.trim().takeIf { named != null } ?: "旁白", cleaned, named?.name ?: currentSpeaker().name))
                }
            }
        }
        return out
    }

    /** 按角色规则拆分朗读段，并解析每段对应的发音人对象。 */
    fun buildRoleSegments(text: String): List<Pair<MttsSpeaker, String>> {
        val lines = text.lines().filter { it.isNotBlank() }
        val out = ArrayList<Pair<MttsSpeaker, String>>()
        val active = roles.filter { it.activate && it.regex.isNotEmpty() }
        for (line in lines) {
            for (piece in splitRolePieces(line)) {
                var matched: MttsRole? = null
                for (r in active) {
                    val ok = runCatching { Pattern.compile(r.regex).matcher(piece).find() }.getOrDefault(false)
                    if (ok) { matched = r; break }
                }
                val cleaned = piece.replace(Regex("^\\s*\\[[^\\]]+\\]\\s*|^[\\u4e00-\\u9fa5A-Za-z0-9_]{1,8}\\s*[：:]\\s*"), "").trim()
                if (cleaned.isEmpty()) continue
                val prefix = piece.substringBefore('：', "").takeIf { it.isNotEmpty() } ?: piece.substringBefore(':', "").takeIf { it.isNotEmpty() }
                val named = speakers.firstOrNull { it.name.isNotBlank() && it.name == prefix?.trim() }
                val sp = if (matched != null) {
                    speakers.firstOrNull { it.id == matched!!.speakerId }
                        ?: speakers.firstOrNull { it.name == matched!!.speakerName }
                        ?: currentSpeaker()
                } else named ?: currentSpeaker()
                out.add(sp to cleaned)
            }
        }
        if (out.isEmpty()) out.add(currentSpeaker() to text)
        return out
    }

    fun modelDir(context: Context, code: String): java.io.File =
        java.io.File(context.filesDir, "microsoft/${code.trim().replace("..", "").replace("/", "_")}")

    fun hasMicrosoftModel(context: Context, sp: MttsSpeaker): Boolean {
        if (sp.engine != "microsoft" || sp.code.isBlank()) return false
        val dir = modelDir(context, sp.code)
        return dir.isDirectory && dir.listFiles()?.any { it.isFile && it.length() > 1024 } == true
    }

    fun deleteSpeaker(id: String) {
        if (speakers.size <= 1) return
        speakers.removeAll { it.id == id }
        if (currentSpeakerId == id) currentSpeakerId = speakers.first().id
        save(); log("删除发音人：$id")
    }

    /** 解析 MultiTTS 语音包内 config.yaml 的常用字段（engines/replaces/roles/speakers）。 */
    fun importConfigYaml(yaml: String) {
        val lines = yaml.lines()
        var section = ""
        var item: MutableMap<String, String> = LinkedHashMap()
        fun flush() {
            if (item.isEmpty()) return
            when (section) {
                "engines" -> {
                    val code = item["code"] ?: return
                    engines.removeAll { it.code == code }
                    engines.add(MttsEngine(code = code, name = item["name"] ?: code, type = item["type"] ?: "http",
                        url = item["url"] ?: "", param = item["param"] ?: "", header = item["header"] ?: "", note = item["note"] ?: ""))
                }
                "speakers" -> {
                    val sid = item["id"] ?: item["name"]?.let { "imp-$it" } ?: return
                    speakers.removeAll { it.id == sid }
                    speakers.add(MttsSpeaker(id = sid, name = item["name"] ?: sid, engine = item["engine"] ?: "system",
                        locale = item["locale"] ?: "zh-CN", gender = item["gender"]?.toIntOrNull() ?: 0,
                        speed = item["speed"]?.toFloatOrNull() ?: 1f, volume = item["volume"]?.toFloatOrNull() ?: 1f,
                        pitch = item["pitch"]?.toFloatOrNull() ?: 1f, type = item["type"]?.toIntOrNull() ?: 1,
                        code = item["code"] ?: "", param = item["param"] ?: "", desc = item["desc"] ?: ""))
                }
                "replaces" -> {
                    val src = item["source"] ?: return
                    replaces.removeAll { it.source == src && it.group == (item["group"] ?: "默认") }
                    replaces.add(MttsReplace(name = item["name"] ?: src, source = src, target = item["target"] ?: "",
                        group = strip(item["group"] ?: "默认"), regex = item["regex"] == "true", activate = item["activate"] != "false"))
                }
                "roles" -> {
                    val name = item["name"] ?: return
                    roles.removeAll { it.name == name && it.group == (item["group"] ?: "默认") }
                    roles.add(MttsRole(name = name, regex = item["regex"] ?: "", speakerId = item["speakerId"] ?: "",
                        speakerName = item["speakerName"] ?: "", group = strip(item["group"] ?: "默认"),
                        mode = item["mode"]?.toIntOrNull() ?: 2, activate = item["activate"] != "false",
                        matchBefore = item["matchBefore"] != "false", matchAfter = item["matchAfter"] != "false"))
                }
                else -> {
                    // MultiTTS 语音包的 config.yaml 以引擎名作为顶层 section（如 microsoft:），下面直接列出 Speaker
                    val code = item["code"] ?: return
                    val nm = item["name"] ?: code
                    val sid = "imp-$section-$code"
                    speakers.removeAll { it.id == sid || (it.engine == "system" && it.name == nm) }
                    speakers.add(MttsSpeaker(id = sid, name = nm, engine = item["engine"] ?: section,
                        locale = item["locale"] ?: "zh-CN", gender = item["gender"]?.toIntOrNull() ?: 0,
                        speed = item["speed"]?.toFloatOrNull() ?: 1f, volume = item["volume"]?.toFloatOrNull() ?: 1f,
                        pitch = item["pitch"]?.toFloatOrNull() ?: 1f, type = item["type"]?.toIntOrNull() ?: 0,
                        code = code, param = item["param"] ?: "", desc = item["desc"] ?: item["note"] ?: ""))
                }
            }
            item = LinkedHashMap()
        }
        for (raw in lines) {
            val line = raw.trimEnd()
            if (line.isBlank() || line.trimStart().startsWith("#")) continue
            val indent = line.indexOfFirst { !it.isWhitespace() }
            val t = line.trim()
            if (indent == 0 && t.endsWith(":")) { flush(); section = t.dropLast(1).trim(); continue }
            if (section.isEmpty()) continue
            if (t.startsWith("- ")) { flush(); val kv = t.drop(2); if (kv.contains(":")) putKv(item, kv) }
            else if (indent == 0 && !t.contains(":") ) { flush(); section = t }
            else putKv(item, t)
        }
        flush()
        // 导入的发音人自动设为当前发音人，用户点试听即可直接听到离线音色
        val newest = speakers.lastOrNull { it.engine != "system" }
        if (newest != null) currentSpeakerId = newest.id
        currentSpeakerId = speakers.firstOrNull { it.id == currentSpeakerId }?.id ?: speakers.first().id
        save(); log("导入 config.yaml：引擎 ${engines.size}，发音人 ${speakers.size}，替换 ${replaces.size}，角色 ${roles.size}")
    }

    private fun strip(s: String) = s.trim().trim('"', '\'')
    private fun putKv(map: MutableMap<String, String>, text: String) {
        val i = text.indexOf(':'); if (i <= 0) return
        val k = text.substring(0, i).trim().trim('"', '\'')
        val v = strip(text.substring(i + 1).trim())
        if (k.isNotEmpty()) map[k] = v
    }

    fun exportConfigYaml(): String {
        val sb = StringBuilder()
        fun q(s: String) = "\"${s.replace("\"", "\\\"")}\""
        sb.append("engines:\n")
        engines.forEach { e ->
            sb.append("  - code: ${e.code}\n    name: ${q(e.name)}\n    type: ${q(e.type)}\n    url: ${q(e.url)}\n    param: ${q(e.param)}\n    header: ${q(e.header)}\n    note: ${q(e.note)}\n")
        }
        sb.append("speakers:\n")
        speakers.forEach { s ->
            sb.append("  - id: ${q(s.id)}\n    name: ${q(s.name)}\n    engine: ${q(s.engine)}\n    locale: ${q(s.locale)}\n    gender: ${s.gender}\n    speed: ${s.speed}\n    volume: ${s.volume}\n    pitch: ${s.pitch}\n    type: ${s.type}\n    code: ${q(s.code)}\n    param: ${q(s.param)}\n    desc: ${q(s.desc)}\n")
        }
        sb.append("replaces:\n")
        replaces.forEach { r ->
            sb.append("  - name: ${q(r.name)}\n    source: ${q(r.source)}\n    target: ${q(r.target)}\n    group: ${q(r.group)}\n    regex: ${r.regex}\n    activate: ${r.activate}\n")
        }
        sb.append("roles:\n")
        roles.forEach { r ->
            sb.append("  - name: ${q(r.name)}\n    regex: ${q(r.regex)}\n    speakerId: ${q(r.speakerId)}\n    speakerName: ${q(r.speakerName)}\n    group: ${q(r.group)}\n    mode: ${r.mode}\n    activate: ${r.activate}\n    matchBefore: ${r.matchBefore}\n    matchAfter: ${r.matchAfter}\n")
        }
        return sb.toString()
    }
}
