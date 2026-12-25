package com.guangmu.duo.multitts

import android.content.Context
import android.media.MediaPlayer
import android.net.Uri
import android.os.Handler
import android.os.Looper

/** MultiTTS 背景音乐统一控制器：APP 内试听和系统 TTS 服务共用，支持多首随机播放。 */
object MttsBgm {
    private var player: MediaPlayer? = null
    private var lastIndex = -1
    private var stopToken = 0
    private val handler = Handler(Looper.getMainLooper())

    private fun release() {
        runCatching { player?.stop() }
        runCatching { player?.release() }
        player = null
    }

    private fun ensurePlaying(ctx: Context) {
        if (!MultiTtsStore.backgroundMusic || MultiTtsStore.bgmFiles.isEmpty()) {
            release(); return
        }
        if (player?.isPlaying == true) return
        val files = MultiTtsStore.bgmFiles
        val idx = if (files.size <= 1) 0 else {
            var r = kotlin.random.Random.nextInt(files.size)
            if (r == lastIndex) r = (r + 1) % files.size
            r
        }
        try {
            val mp = MediaPlayer()
            mp.setDataSource(ctx.applicationContext, Uri.parse(files[idx].uri))
            mp.isLooping = files.size <= 1
            mp.setVolume(MultiTtsStore.bgmVolume.coerceIn(0f, 1f), MultiTtsStore.bgmVolume.coerceIn(0f, 1f))
            mp.setOnCompletionListener {
                runCatching { mp.release() }
                if (player === mp) player = null
                if (MultiTtsStore.backgroundMusic) ensurePlaying(ctx.applicationContext)
            }
            mp.prepare()
            mp.start()
            player = mp
            lastIndex = idx
            MultiTtsStore.log("随机播放背景音乐：${files[idx].name}")
        } catch (e: Throwable) {
            release()
            MultiTtsStore.log("背景音乐播放失败：${e.message}")
        }
    }

    /** 开始/保持背景音乐（随机选曲，播完自动换下一首）。 */
    fun start(ctx: Context) {
        handler.post {
            stopToken++
            ensurePlaying(ctx.applicationContext)
        }
    }

    /** 外部 TTS 调用时按音频时长播放背景音乐，结束后自动停止；连续调用会续期。 */
    fun playFor(ctx: Context, durationMs: Long) {
        handler.post {
            val token = ++stopToken
            ensurePlaying(ctx.applicationContext)
            handler.postDelayed({
                if (token == stopToken) release()
            }, durationMs.coerceIn(1500L, 30 * 60 * 1000L) + 900L)
        }
    }

    fun stop() {
        handler.post {
            stopToken++
            handler.removeCallbacksAndMessages(null)
            release()
        }
    }
}
