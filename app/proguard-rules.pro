# R8 配置：优先保证离线 TTS、JNI 与 COUI 反射稳定。
# 关闭重命名，只启用裁剪与优化，避免预混淆 SDK 的 JNI 符号被破坏。
-dontobfuscate

-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod,Exceptions,SourceFile,LineNumberTable

# JNI：保留所有声明 native 方法的类与 native 方法名
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}

# 微软嵌入式 TTS SDK（mtts-sdk-nodesugar.jar）及其 JNI 绑定入口
-keep class J { *; }
-keep class com.microsoft.cognitiveservices.speech.** { *; }
-keep class es.codefactory.vocalizertts.** { *; }
-keep class org.nobody.multitts.tts.jni.** { *; }

# COUI 搜索栏按压动画反射访问的内部成员
-keep class com.itos.coui.topappbar.CouiTopAppBarSearchState { *; }
-keep class com.itos.coui.motion.CouiSearchMotion { *; }

# Shizuku 免 Root 文件服务：AIDL 接口、远程服务实现与 Provider 均按类名反射/进程绑定
-keep class rikka.shizuku.** { *; }
-keep class moe.shizuku.** { *; }
-keep class com.guangmu.duo.shell.IRemoteFileService { *; }
-keep class com.guangmu.duo.shell.IRemoteFileService$Stub { *; }
-keep class com.guangmu.duo.shell.RemoteFileService { *; }

# 清单组件与 vendored 代码
-keep class com.guangmu.duo.MainActivity { *; }
-keep class com.guangmu.duo.multitts.MultiTtsEngineService { *; }
-keep class com.guangmu.duo.capture.PcapVpnService { *; }
-keep class com.fmsh.** { *; }
-keep class com.azure.** { *; }
-keep class reactor.** { *; }

# desugar_runtime.dex 在打包阶段注入，R8 阶段仅豁免缺类告警
-dontwarn j$.**
-dontwarn java.lang.invoke.**

# 体积庞大的 mtts-sdk-nodesugar.jar 内含 MultiTTS 多引擎适配代码，
# 仅微软嵌入式 TTS 路径会被使用；其余厂商引擎/可选依赖在打包后本就不存在。
# 对这些可选引用只豁免“缺失类”告警，不使用全局 -ignorewarnings。
-dontwarn com.acapelagroup.**
-dontwarn com.autonavi.jni.tts.**
-dontwarn com.baidu.**
-dontwarn com.bytedance.**
-dontwarn com.cereproc.**
-dontwarn com.google.**
-dontwarn com.hankcs.**
-dontwarn com.iflytek.**
-dontwarn com.k2fsa.**
-dontwarn com.qq.**
-dontwarn com.reecedunn.**
-dontwarn com.samsung.**
-dontwarn com.script.**
-dontwarn com.sogou.**
-dontwarn com.ss.ugc.**
-dontwarn com.tencent.**
-dontwarn com.ttnet.**
-dontwarn com.vivo.**
-dontwarn com.xiaomi.**
-dontwarn java.beans.**
-dontwarn kotlin.jvm.internal.**
-dontwarn net.sourceforge.pinyin4j.**
-dontwarn okio.**
-dontwarn org.chromium.**
-dontwarn org.mozilla.**
-dontwarn org.nobody.multitts.**
-dontwarn org.yaml.snakeyaml.**

# 许可读取桥接（JNI 符号名对外可见）
-keep class org.nobody.multitts.tts.jni.SpeexBridge { *; }
