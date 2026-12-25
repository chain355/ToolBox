package org.nobody.multitts.tts.jni

/** 复用 MultiTTS 语音包中的微软嵌入式语音许可（由 libspeexdsp.so 提供）。 */
object SpeexBridge {
    init { System.loadLibrary("speexdsp") }
    @JvmStatic external fun getLicense(i: Int): String
}
