# P2-A R8 keep 规则（只在 release 生效）。
# 原则：只保留「运行时按名字找类 / JNI / 外部 jar 依赖」的边界，其余一律交给 R8 裁剪。

# 崩溃日志可读性（IDJ-Crash / crash-log.txt 需要文件名与行号）
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# ---------------------------------------------------------------------------
# TVBox Jar（csp_*）宿主 API
# 外部 .jar 通过 DexClassLoader 加载，并按类名反射 com.github.catvod.spider.*，
# 还直接依赖宿主的 OkHttp / Json / Util 等类。任何重命名都会让 Jar 站点整体失效。
# ---------------------------------------------------------------------------
-keep class com.github.catvod.** { *; }
-keep interface com.github.catvod.** { *; }
-dontwarn com.github.catvod.**

# TVBox 外部 jar 用宿主 Gson 做反射序列化
-keep class com.google.gson.** { *; }
-keepattributes Signature,InnerClasses,EnclosingMethod,*Annotation*
-dontwarn com.google.gson.**

# ---------------------------------------------------------------------------
# QuickJS（插件运行时）
# wrapper AAR 自带 proguard.txt；这里双保险：JNI native 方法与 JS 反射入口。
# ---------------------------------------------------------------------------
-keep class com.whl.quickjs.** { *; }
-keepclasseswithmembernames class * { native <methods>; }

# ---------------------------------------------------------------------------
# Chaquopy（release 使用 -Pidj.python=true，Python 站点依赖）
# ---------------------------------------------------------------------------
-keep class com.chaquo.python.** { *; }
-dontwarn com.chaquo.python.**

# ---------------------------------------------------------------------------
# Media3 FFmpeg 扩展渲染器（DefaultRenderersFactory 按类名反射加载，软解兜底依赖它）
# ---------------------------------------------------------------------------
-keep class androidx.media3.decoder.ffmpeg.** { *; }
-keep class org.jellyfin.media3.** { *; }
-dontwarn org.jellyfin.media3.**

# OkHttp / Coil 自带 consumer 规则；这里只压掉可选平台的警告
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
