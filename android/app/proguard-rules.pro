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

# TVBox 外部 jar 直接依赖宿主的 OkHttp / Okio / Jsoup / Kotlin 标准库与协程：
# JarRuntime 注释承诺「gson, okhttp and jsoup come from the app」，但此前只 keep 了 catvod+gson，
# R8 把 okhttp3 改名（OkHttpClient->u5.y）、org.jsoup 整个删除、kotlin 改名，
# jar 站点一调用就 NoClassDefFoundError。以下依赖必须原名保留、不得裁剪。
-keep class okhttp3.** { *; }
-keep interface okhttp3.** { *; }
-dontwarn okhttp3.**
-keep class okio.** { *; }
-keep interface okio.** { *; }
-dontwarn okio.**
-keep class org.jsoup.** { *; }
-keep interface org.jsoup.** { *; }
-dontwarn org.jsoup.**
-keep class kotlin.** { *; }
-keep interface kotlin.** { *; }
-dontwarn kotlin.**
-keep class kotlinx.coroutines.** { *; }
-keep interface kotlinx.coroutines.** { *; }
-dontwarn kotlinx.coroutines.**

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
# _idj_host.py 按类名 jclass('app.iduanju.tvbox.runtime.PyHost') 反射宿主，
# R8 改名后 Python 站点 import base.spider 即失败（真机已撞）。宿主桥必须原名保留。
-keep class app.iduanju.tvbox.runtime.PyHost { *; }
-keep class app.iduanju.tvbox.runtime.PyRuntime { *; }
# TVBox JAR / Python 桥按原名用 org.json，改名会让 Json/Mix 解析器恒无结果
-keep class org.json.** { *; }
-dontwarn org.json.**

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
