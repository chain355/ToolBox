package com.guangmu.duo.multitts

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.microsoft.cognitiveservices.speech.AudioDataStream
import com.microsoft.cognitiveservices.speech.EmbeddedSpeechConfig
import com.microsoft.cognitiveservices.speech.ResultReason
import com.microsoft.cognitiveservices.speech.SpeechSynthesisCancellationDetails
import com.microsoft.cognitiveservices.speech.SpeechSynthesisOutputFormat
import com.microsoft.cognitiveservices.speech.SpeechSynthesizer
import com.microsoft.cognitiveservices.speech.audio.AudioConfig
import org.nobody.multitts.tts.jni.SpeexBridge

/** 微软嵌入式离线 TTS：使用导入的语音模型目录直接合成 24kHz 16bit 单声道 PCM。 */
object MicrosoftTts {
    init {
        // 提前加载微软嵌入式语音所需原生库，避免核心库按需加载扩展库时找不到
        for (lib in listOf(
            "Microsoft.CognitiveServices.Speech.core",
            "Microsoft.CognitiveServices.Speech.java.bindings",
            "omp",
            "onnxruntime",
            "Microsoft.CognitiveServices.Speech.extension.audio.sys",
            "Microsoft.CognitiveServices.Speech.extension.telemetry",
            "Microsoft.CognitiveServices.Speech.extension.onnxruntime",
            "Microsoft.CognitiveServices.Speech.extension.embedded.tts.runtime",
            "Microsoft.CognitiveServices.Speech.extension.embedded.tts"
        )) runCatching { System.loadLibrary(lib) }
    }
    @Volatile private var activeSynth: SpeechSynthesizer? = null
    @Volatile private var activeTrack: AudioTrack? = null
    @Volatile private var cancelled = false

    fun resetCancel() { cancelled = false }

    fun cancel() {
        cancelled = true
        // 不并发关闭正在合成的 SpeechSynthesizer，避免原生层竞态；合成循环会自行发现 cancelled 并丢弃结果
        runCatching { activeTrack?.stop() }
    }

    private fun esc(s: String): String = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    fun synthesize(context: Context, sp: MttsSpeaker, text: String, speed: Float, pitch: Float, volume: Float): ByteArray {
        if (!MultiTtsStore.hasMicrosoftModel(context, sp)) {
            throw IllegalStateException("未找到「${sp.name}」的离线模型，请重新导入语音包")
        }
        val dir = MultiTtsStore.modelDir(context, sp.code)
        val lines = sp.param.split("\n").map { it.trim() }.filter { it.isNotEmpty() }
        val voiceName = lines.firstOrNull() ?: sp.code
        val license = if (lines.size >= 2) {
            lines[1].let { if (it.startsWith("Key:") || it.length > 300) it else "Key:$it" }
        } else runCatching { "Key:" + SpeexBridge.getLicense(0) }.getOrElse { "Key:" + SpeexBridge.getLicense(1) }
        val cfg = EmbeddedSpeechConfig.fromPath(dir.absolutePath)
        cfg.setSpeechSynthesisVoice(voiceName, license)
        cfg.setSpeechSynthesisOutputFormat(SpeechSynthesisOutputFormat.Raw24Khz16BitMonoPcm)
        val synth = SpeechSynthesizer(cfg, null as AudioConfig?)
        activeSynth = synth
        try {
            val ratePct = (((speed - 1f) * 50f).toInt()).coerceIn(-50, 150)
            val pitchPct = (((pitch - 1f) * 50f).toInt()).coerceIn(-50, 50)
            val volPct = (volume * 100f).toInt().coerceIn(0, 200)
            val lang = sp.locale.ifBlank { "zh-CN" }
            val voice = sp.code.ifBlank { voiceName }
            val body = esc(text)
            val inner = if (ratePct == 0 && pitchPct == 0 && volPct == 100) body else
                "<prosody pitch=\"${if (pitchPct >= 0) "+" else ""}$pitchPct%\" rate=\"${if (ratePct >= 0) "+" else ""}$ratePct%\" volume=\"$volPct%\">$body</prosody>"
            val ssml = "<speak version=\"1.0\" xmlns=\"http://www.w3.org/2001/10/synthesis\" xml:lang=\"$lang\">" +
                    "<voice name=\"$voice\">$inner</voice></speak>"
            val result = synth.SpeakSsml(ssml)
            if (result.reason != ResultReason.SynthesizingAudioCompleted) {
                val detail = if (result.reason == ResultReason.Canceled) {
                    val d = SpeechSynthesisCancellationDetails.fromResult(result)
                    "${d.reason}: ${d.errorDetails}"
                } else result.reason.toString()
                throw IllegalStateException("微软离线合成失败：$detail")
            }
            val stream = AudioDataStream.fromResult(result)
            val out = java.io.ByteArrayOutputStream()
            try {
                stream.position = 0
                val buf = ByteArray(4800)
                while (!cancelled) {
                    val n = stream.readData(buf)
                    if (n <= 0) break
                    out.write(buf, 0, n.toInt())
                }
            } finally { runCatching { stream.close() } }
            return polishPcm(out.toByteArray())
        } finally {
            if (activeSynth === synth) activeSynth = null
            runCatching { synth.close() }
            runCatching { cfg.close() }
        }
    }

    /** 轻度静音降噪：检测低电平底噪并在停顿/静音帧平滑压低，不影响正常语音电平。 */
    private fun polishPcm(pcm: ByteArray): ByteArray {
        val n = pcm.size / 2
        if (n < 4800) return pcm
        val frame = 240 // 10ms @ 24kHz
        val frames = n / frame
        if (frames < 10) return pcm
        val rms = FloatArray(frames)
        for (f in 0 until frames) {
            var sum = 0.0
            val base = f * frame
            for (i in 0 until frame) {
                val lo = pcm[(base + i) * 2].toInt() and 0xFF
                val hi = pcm[(base + i) * 2 + 1].toInt()
                val v = (lo or (hi shl 8)).toShort().toInt()
                sum += v.toDouble() * v
            }
            rms[f] = kotlin.math.sqrt(sum / frame).toFloat()
        }
        val sorted = rms.sortedArray()
        val noise = sorted[(frames * 0.08f).toInt().coerceIn(0, frames - 1)]
        val quietRatio = rms.count { it < 800f }.toFloat() / frames
        if (noise < 18f || quietRatio < 0.08f) return pcm
        val threshold = (noise * 1.9f).coerceIn(60f, 700f)
        val out = pcm.copyOf()
        var gain = 1f
        for (f in 0 until frames) {
            val target = if (rms[f] < threshold) 0f else 1f
            gain = if (target < gain) gain * 0.55f + target * 0.45f else gain * 0.72f + target * 0.28f
            if (gain < 0.995f) {
                val base = f * frame
                for (i in 0 until frame) {
                    val idx = (base + i) * 2
                    val v = (((out[idx].toInt() and 0xFF) or (out[idx + 1].toInt() shl 8)).toShort().toInt() * gain).toInt()
                        .coerceIn(-32768, 32767)
                    out[idx] = (v and 0xFF).toByte()
                    out[idx + 1] = ((v shr 8) and 0xFF).toByte()
                }
            }
        }
        return out
    }

    /** 播放 16bit PCM；返回时音频已播完或被取消。 */
    fun playPcm(pcm: ByteArray, sampleRate: Int, channels: Int, bits: Int) {
        if (pcm.isEmpty() || cancelled) return
        val mask = if (channels >= 2) AudioFormat.CHANNEL_OUT_STEREO else AudioFormat.CHANNEL_OUT_MONO
        val enc = if (bits == 8) AudioFormat.ENCODING_PCM_8BIT else AudioFormat.ENCODING_PCM_16BIT
        val fmt = AudioFormat.Builder().setSampleRate(sampleRate).setEncoding(enc).setChannelMask(mask).build()
        val minBuf = runCatching { AudioTrack.getMinBufferSize(sampleRate, mask, enc) }.getOrDefault(4096).coerceAtLeast(4096)
        val track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(fmt).setBufferSizeInBytes(minBuf * 2).setTransferMode(AudioTrack.MODE_STREAM).build()
        activeTrack = track
        try {
            track.play()
            var off = 0
            val chunk = maxOf(2048, minBuf / 2)
            while (off < pcm.size && !cancelled) {
                val n = track.write(pcm, off, minOf(chunk, pcm.size - off))
                if (n <= 0) break
                off += n
            }
            if (!cancelled) {
                runCatching { track.stop() }
            }
        } finally {
            if (activeTrack === track) activeTrack = null
            runCatching { track.release() }
        }
    }
}
