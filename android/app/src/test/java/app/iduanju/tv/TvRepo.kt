package app.iduanju.tv

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

/**
 * 电视适配契约测试的公共底座（方法论参考 WebHTV / FongMi 的 testLeanback 源集）：
 * 纯 JUnit 读源码文本做断言，不需要设备也不需要 Robolectric——把 TV 交互的关键决策
 * 固化成契约，防止后续改动把遥控体验悄悄改坏。
 */
object TvRepo {
/** 从 Gradle 测试工作目录向上找到仓库根（含 iDuanJu/settings.gradle.kts 或 android/settings.gradle.kts）。 */
    val root: Path by lazy {
        var d: Path? = Paths.get(System.getProperty("user.dir")).toAbsolutePath()
        repeat(6) {
            val cur = d ?: return@lazy Paths.get(".").toAbsolutePath()
            val s = cur.resolve("settings.gradle.kts")
            if (Files.exists(s)) {
                // 命中 android/（Gradle 模块根）：源码路径要以 iDuanJu/ 为基准再退一级。
                return@lazy if (Files.exists(s.resolveSibling("gradlew.bat"))) cur.parent ?: cur else cur
            }
            d = cur.parent
        }
        error("找不到仓库根（从 ${System.getProperty("user.dir")} 向上）")
    }

    fun read(relativePath: String): String = String(Files.readAllBytes(root.resolve(relativePath).normalize()), Charsets.UTF_8)

    fun exists(relativePath: String): Boolean = Files.exists(root.resolve(relativePath).normalize())

    /** 取一个顶级函数/表达式的文本体：从签名开始到第一个位于行首的 `}`（内部花括号都有缩进）。 */
    fun methodBody(src: String, signature: String): String {
        val start = src.indexOf(signature)
        check(start >= 0) { "找不到 $signature" }
        val end = src.indexOf("\n}", start)
        check(end > start) { "找不到 $signature 的结束位置" }
        return src.substring(start, end)
    }
}
