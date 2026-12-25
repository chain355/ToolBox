package com.guangmu.duo.multitts

import android.content.Intent
import android.media.AudioFormat
import android.os.Bundle
import android.provider.Settings
import android.speech.tts.SynthesisCallback
import android.speech.tts.SynthesisRequest
import android.speech.tts.TextToSpeech
import android.speech.tts.TextToSpeechService
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * 把 MultiTTS 注册为系统 TTS 引擎。第三方应用在系统「文字转语音输出」中选择本应用后，
 * 可通过标准 TextToSpeech API 调用；底层由设备上已安装的其它系统 TTS 引擎合成音频。
 */
class MultiTtsEngineService : TextToSpeechService() {
    @Volatile private var activeTts: TextToSpeech? = null
    private val voiceName = "zh-CN-mtts"

    override fun onCreate() {
        super.onCreate()
        MultiTtsStore.init(applicationContext)
    }

    override fun onGetLanguage(): Array<String> = arrayOf("zho", "CHN", "")

    override fun onIsLanguageAvailable(lang: String?, country: String?, variant: String?): Int {
        val l = lang?.lowercase(Locale.ROOT).orEmpty()
        return if (l.isEmpty() || l == "zh" || l == "zho" || l == "chi" || l == "cmn") TextToSpeech.LANG_AVAILABLE else TextToSpeech.LANG_NOT_SUPPORTED
    }

    override fun onLoadLanguage(lang: String?, country: String?, variant: String?): Int = onIsLanguageAvailable(lang, country, variant)

    override fun onGetVoices(): MutableList<Voice> = mutableListOf(
        Voice(voiceName, Locale.SIMPLIFIED_CHINESE, Voice.QUALITY_HIGH, Voice.LATENCY_NORMAL, false, emptySet())
    )

    override fun onGetDefaultVoiceNameFor(lang: String?, country: String?, variant: String?): String = voiceName

    override fun onGetFeaturesForLanguage(lang: String?, country: String?, variant: String?): MutableSet<String> = mutableSetOf()

    override fun onIsValidVoiceName(name: String?): Int =
        if (name == voiceName || name.isNullOrBlank()) TextToSpeech.SUCCESS else TextToSpeech.ERROR

    override fun onLoadVoice(name: String?): Int = onIsValidVoiceName(name)

    override fun onStop() {
        stopRequested = true
        MicrosoftTts.cancel()
        MttsBgm.stop()
        runCatching { activeTts?.stop() }
    }

    override fun onDestroy() {
        MttsBgm.stop()
        runCatching { activeTts?.shutdown() }
        activeTts = null
        super.onDestroy()
    }

    private fun pickSystemEngine(): String? {
        val current = runCatching { Settings.Secure.getString(contentResolver, "tts_default_synth") }.getOrNull()
        if (!current.isNullOrBlank() && current != packageName) return current
        val services = runCatching {
            packageManager.queryIntentServices(Intent("android.intent.action.TTS_SERVICE"), 0)
                .mapNotNull { it.serviceInfo?.packageName }
                .filter { it != packageName }.distinct()
        }.getOrDefault(emptyList())
        return services.firstOrNull { it.contains("google", true) || it.contains("speech", true) } ?: services.firstOrNull()
    }

    @Volatile private var stopRequested = false

    private fun parseWav(wav: ByteArray): IntArray? {
        var pos = 12
        var channels = 1; var sampleRate = 16000; var bits = 16; var dataOff = -1; var dataLen = 0
        while (pos + 8 <= wav.size) {
            val id = String(wav, pos, 4, Charsets.US_ASCII)
            val len = (wav[pos + 4].toInt() and 0xFF) or ((wav[pos + 5].toInt() and 0xFF) shl 8) or
                    ((wav[pos + 6].toInt() and 0xFF) shl 16) or ((wav[pos + 7].toInt() and 0xFF) shl 24)
            if (id == "fmt " && pos + 8 + 16 <= wav.size) {
                channels = ((wav[pos + 10].toInt() and 0xFF) or ((wav[pos + 11].toInt() and 0xFF) shl 8)).coerceAtLeast(1)
                sampleRate = (wav[pos + 12].toInt() and 0xFF) or ((wav[pos + 13].toInt() and 0xFF) shl 8) or
                        ((wav[pos + 14].toInt() and 0xFF) shl 16) or ((wav[pos + 15].toInt() and 0xFF) shl 24)
                bits = ((wav[pos + 22].toInt() and 0xFF) or ((wav[pos + 23].toInt() and 0xFF) shl 8))
            } else if (id == "data") {
                dataOff = pos + 8
                dataLen = minOf(len, wav.size - dataOff)
                break
            }
            pos += 8 + len + (len and 1)
        }
        if (dataOff < 0 || dataLen <= 0) return null
        return intArrayOf(dataOff, dataLen, sampleRate, channels, bits)
    }

    /** 把任意采样率/声道的 16bit PCM 转成统一的 24kHz 单声道 16bit，便于多发音人片段拼接输出。 */
    private fun resampleTo24kMono16(pcm: ByteArray, off: Int, len: Int, sampleRate: Int, channels: Int, bits: Int): ByteArray {
        val bytesPerSample = (bits / 8).coerceAtLeast(1)
        val frameBytes = bytesPerSample * channels
        val frames = if (frameBytes > 0) len / frameBytes else 0
        if (frames <= 0) return ByteArray(0)
        val mono = ShortArray(frames)
        for (i in 0 until frames) {
            var sum = 0
            for (c in 0 until channels) {
                val p = off + i * frameBytes + c * bytesPerSample
                val v = if (bits == 8) ((pcm[p].toInt() and 0xFF) - 128) shl 8
                else ((pcm[p].toInt() and 0xFF) or (pcm[p + 1].toInt() shl 8))
                sum += v
            }
            mono[i] = (sum / channels).coerceIn(-32768, 32767).toShort()
        }
        val outFrames = if (sampleRate == 24000) frames else ((frames.toLong() * 24000L) / sampleRate.coerceAtLeast(1)).toInt().coerceAtLeast(1)
        val out = ByteArray(outFrames * 2)
        val ratio = sampleRate.toDouble() / 24000.0
        for (i in 0 until outFrames) {
            val v: Int = if (sampleRate == 24000) {
                mono.getOrElse(i) { 0 }.toInt()
            } else {
                val srcPos = i * ratio
                val i0 = srcPos.toInt().coerceIn(0, frames - 1)
                val i1 = (i0 + 1).coerceAtMost(frames - 1)
                val frac = srcPos - i0
                (mono[i0] * (1.0 - frac) + mono[i1] * frac).toInt().coerceIn(-32768, 32767)
            }
            out[i * 2] = (v and 0xFF).toByte()
            out[i * 2 + 1] = ((v shr 8) and 0xFF).toByte()
        }
        return out
    }

    private fun systemSynthTo24k(tts: TextToSpeech, text: String, idx: Int, rate: Float, pitch: Float, vol: Float): ByteArray? {
        val tmp = File(cacheDir, "mtts_call_${System.nanoTime()}_$idx.wav")
        try {
            val doneLatch = CountDownLatch(1)
            var synthOk = false
            tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}
                override fun onDone(utteranceId: String?) { synthOk = true; doneLatch.countDown() }
                @Deprecated("deprecated") override fun onError(utteranceId: String?) { doneLatch.countDown() }
                override fun onError(utteranceId: String?, errorCode: Int) { doneLatch.countDown() }
            })
            tts.setSpeechRate(rate.coerceIn(0.3f, 3f))
            tts.setPitch(pitch.coerceIn(0.3f, 3f))
            val params = Bundle().apply { putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, vol.coerceIn(0f, 1f)) }
            val res = tts.synthesizeToFile(text, params, tmp, "mtts-call-${System.nanoTime()}-$idx")
            if (res != TextToSpeech.SUCCESS) return null
            if (!doneLatch.await(30, TimeUnit.SECONDS) || !synthOk || !tmp.exists() || tmp.length() < 44) return null
            val wav = tmp.readBytes()
            val h = parseWav(wav) ?: return null
            return resampleTo24kMono16(wav, h[0], h[1], h[2], h[3], h[4])
        } catch (_: Throwable) {
            return null
        } finally {
            runCatching { tmp.delete() }
        }
    }

    override fun onSynthesizeText(request: SynthesisRequest, callback: SynthesisCallback) {
        val rawText = request.text?.trim().orEmpty()
        if (rawText.isEmpty()) { callback.error(TextToSpeech.ERROR_INVALID_REQUEST); return }
        val processed = MultiTtsStore.applyReplaces(rawText)
        // 与 APP 内试听共用同一套角色规则：每行/每段按规则解析发音人，逐段合成后拼接成统一 24k PCM 输出
        val segments = MultiTtsStore.buildRoleSegments(processed)
        com.guangmu.duo.LogBus.d("MultiTTS", "系统 TTS 请求：" + rawText.replace('\n', ' ').take(80) + " → 分段 " + segments.joinToString(" | ") { it.first.name + ":" + it.second.take(24) })
        stopRequested = false
        MicrosoftTts.resetCancel()
        val reqRate = (request.speechRate.takeIf { it in 20..400 } ?: 100) / 100f
        val reqPitch = (request.pitch.takeIf { it in 20..400 } ?: 100) / 100f
        val out = ByteArrayOutputStream()
        var sysTts: TextToSpeech? = null
        var sysPkg: String? = null
        var sysPkgResolved = false
        try {
            fun ensureSystemTts(): TextToSpeech? {
                val existing = sysTts
                if (existing != null) return existing
                if (!sysPkgResolved) {
                    sysPkgResolved = true
                    sysPkg = pickSystemEngine()
                }
                val pkg = sysPkg ?: return null
                val initLatch = CountDownLatch(1)
                var initOk = false
                val t = TextToSpeech(applicationContext, { status ->
                    initOk = status == TextToSpeech.SUCCESS
                    initLatch.countDown()
                }, pkg)
                if (!initLatch.await(8, TimeUnit.SECONDS) || !initOk) {
                    runCatching { t.shutdown() }
                    return null
                }
                activeTts = t
                sysTts = t
                val loc = when {
                    request.language.isNullOrBlank() -> Locale.SIMPLIFIED_CHINESE
                    request.country.isNullOrBlank() -> Locale.forLanguageTag(request.language)
                    else -> Locale(request.language, request.country)
                }
                val langResult = runCatching { t.setLanguage(loc) }.getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)
                if (langResult == TextToSpeech.LANG_MISSING_DATA || langResult == TextToSpeech.LANG_NOT_SUPPORTED) {
                    runCatching { t.setLanguage(Locale.SIMPLIFIED_CHINESE) }
                }
                return t
            }

            segments.forEachIndexed { idx, pair ->
                if (stopRequested || callback.hasFinished()) return
                val (sp, segText) = pair
                if (segText.isBlank()) return@forEachIndexed
                val rate = (MultiTtsStore.speed * (if (MultiTtsStore.useSpeakerParams) sp.speed else 1f) * reqRate).coerceIn(0.3f, 3f)
                val pitch = (MultiTtsStore.pitch * (if (MultiTtsStore.useSpeakerParams) sp.pitch else 1f) * reqPitch).coerceIn(0.3f, 3f)
                val vol = (MultiTtsStore.volume * (if (MultiTtsStore.useSpeakerParams) sp.volume else 1f)).coerceIn(0f, 2f)
                var pcm: ByteArray? = null
                if (sp.engine.equals("microsoft", true) && MultiTtsStore.hasMicrosoftModel(applicationContext, sp)) {
                    pcm = runCatching {
                        MicrosoftTts.synthesize(applicationContext, sp, segText, rate, pitch, vol)
                    }.onFailure {
                        com.guangmu.duo.LogBus.e("MultiTTS", "系统 TTS 调用微软离线合成失败（${sp.name}）：${it.javaClass.name}: ${it.message}", it)
                    }.getOrNull()
                }
                if (pcm == null || pcm.isEmpty()) {
                    val t = ensureSystemTts()
                    if (t == null) {
                        if (out.size() == 0) {
                            callback.error(TextToSpeech.ERROR)
                            return
                        }
                    } else {
                        pcm = systemSynthTo24k(t, segText, idx, rate, pitch, vol)
                    }
                }
                if (pcm == null || pcm.isEmpty()) {
                    if (out.size() == 0) { callback.error(TextToSpeech.ERROR); return }
                } else {
                    if (out.size() > 0) {
                        // 片段之间插入 120ms 静音，角色切换更自然
                        out.write(ByteArray(24000 / 1000 * 120 * 2))
                    }
                    out.write(pcm)
                }
            }
            val all = out.toByteArray()
            if (all.isEmpty()) { callback.error(TextToSpeech.ERROR); return }
            if (callback.start(24000, AudioFormat.ENCODING_PCM_16BIT, 1) != TextToSpeech.SUCCESS) return
            val durationMs = (all.size.toLong() * 1000L) / (24000L * 2L)
            MttsBgm.playFor(applicationContext, durationMs)
            val maxChunk = callback.maxBufferSize.coerceAtLeast(2048)
            var off = 0
            while (off < all.size && !callback.hasFinished() && !stopRequested) {
                val n = minOf(maxChunk, all.size - off)
                if (callback.audioAvailable(all, off, n) != TextToSpeech.SUCCESS) return
                off += n
            }
            if (!stopRequested && !callback.hasFinished()) callback.done()
            // 播放器若在播完前被第三方停止会回调 onStop() 停音乐；否则按音频时长在 playFor 中自动收尾
        } catch (e: Throwable) {
            com.guangmu.duo.LogBus.e("MultiTTS", "系统 TTS 合成失败：${e.javaClass.name}: ${e.message}", e)
            runCatching { callback.error(TextToSpeech.ERROR) }
        } finally {
            runCatching { sysTts?.shutdown() }
            if (activeTts === sysTts) activeTts = null
        }
    }
}
