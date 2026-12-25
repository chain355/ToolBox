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