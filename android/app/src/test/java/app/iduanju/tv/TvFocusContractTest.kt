package app.iduanju.tv

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 焦点环契约（移植 WebHTV TvFocusRingContractTest 的教训，R1~R4）：
 * - R1 聚焦时必须出现边框环（不能只靠填充变化）；
 * - R2 全工程只允许一套机制、一个宽度来源（tvFocusHighlight）；
 * - R3 环色受主题色板控制，不写死；
 * - R4 聚焦填充必须与默认填充可分辨（填充翻转 + 环两条独立线索）。
 * 另外钉住链序：tvFocusHighlight 必须排在 clickable 之前，onFocusChanged 才能挂到 focus target。
 */
class TvFocusContractTest {

    private val support = TvRepo.read("android/app/src/main/java/app/iduanju/ui/components/TvSupport.kt")
    private val designKit = TvRepo.read("android/app/src/main/java/app/iduanju/ui/components/DesignKit.kt")
    private val glassControls = TvRepo.read("android/app/src/main/java/app/iduanju/ui/components/GlassControls.kt")
    private val root = TvRepo.read("android/app/src/main/java/app/iduanju/ui/RootScreen.kt")
    private val glass = TvRepo.read("android/app/src/main/java/app/iduanju/ui/components/Glass.kt")
    private val field = TvRepo.read("android/app/src/main/java/app/iduanju/ui/components/GlassField.kt")
    private val main = TvRepo.read("android/app/src/main/java/app/iduanju/MainActivity.kt")

    @Test
    fun r1_ringDrawnOnFocus() {
        val body = TvRepo.methodBody(support, "fun Modifier.tvFocusHighlight")
        assertTrue("必须有描边环", body.contains("drawTvFocusRing("))
        val ring = TvRepo.methodBody(support, "private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawTvFocusRing")
        assertTrue("环必须用 Stroke 描边", ring.contains("style = Stroke("))
        assertTrue("环必须画在内容之上（drawContent 之后）", body.indexOf("drawContent()") < body.lastIndexOf("drawTvFocusRing("))
    }

    @Test
    fun r3_ringColorFromTheme() {
        val body = TvRepo.methodBody(support, "fun Modifier.tvFocusHighlight")
        assertTrue("环色必须来自主题色板，不允许写死", body.contains("c.accent"))
    }

    @Test
    fun r4_focusedFillFlips() {
        val body = TvRepo.methodBody(support, "fun Modifier.tvFocusHighlight")
        assertTrue("聚焦填充翻转（R4）必须存在", body.contains("focusedFill"))
        assertTrue("填充必须画在内容之下", body.indexOf("drawRoundRect(focusedFill") >= 0 && body.indexOf("drawRoundRect(focusedFill") < body.indexOf("drawContent()"))
    }

    @Test
    fun singleMechanism_toggledByTvMode() {
        assertTrue("非 TV 必须零成本直通", support.contains("if (!enabled || !LocalTvMode.current) return@composed this"))
        assertTrue("全工程只此一处焦点环实现（R2）", Regex("fun Modifier\\.tvFocusHighlight").findAll(support).count() == 1)
    }

    @Test
    fun pressClick_appliesRingBeforeClickable() {
        val body = TvRepo.methodBody(designKit, "fun Modifier.pressClick")
        val ring = body.indexOf("tvFocusHighlight")
        val click = body.indexOf(".tvRemoteClick")
        assertTrue("tvFocusHighlight 必须观察 clickable 焦点目标", ring in 0 until click)
        assertTrue("clickable 前不得插入第二个 focusable", !body.substring(0, click).contains("Modifier.focusable()"))
    }

    @Test
    fun highlightDoesNotCreateSecondFocusTarget() {
        val body = TvRepo.methodBody(support, "fun Modifier.tvFocusHighlight")
        assertTrue("焦点高亮只能观察焦点，不能再创建第二个焦点节点", !body.contains("focusTarget()"))
    }

    @Test
    fun r5_threeLayerRing() {
        // 远距离可辨的三层环：外圈强调色光晕 + 中圈高对比实线 + 内圈分隔线。
        val ring = TvRepo.methodBody(support, "private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawTvFocusRing")
        assertTrue("外圈必须用主题强调色描边", ring.contains("accent.copy(alpha"))
        assertTrue("中圈必须用高对比实线", ring.contains("color = mid"))
        assertTrue("内圈必须有分隔线", ring.contains("color = inner"))
        val body = TvRepo.methodBody(support, "fun Modifier.tvFocusHighlight")
        assertTrue("焦点环必须由三层绘制函数统一画", body.contains("drawTvFocusRing("))
        assertTrue("三层环去纯白：外暖橙 / 中金橙 / 内深炭走 focus* token", body.contains("c.focusOuter") && body.contains("c.focusMid") && body.contains("c.focusInner") && !body.contains("Color.White"))
    }

    @Test
    fun r6_confirmKeyPressReleasePairing() {
        // 确认键按「按下 / 释放」配对记账：长按重复不再重复激活，释放只吞自己处理过的那一次。
        val guard = TvRepo.methodBody(support, "internal class TvKeyPressGuard")
        assertTrue("记账键必须包含 deviceId 与 keyCode", guard.contains("event.deviceId to event.keyCode"))
        assertTrue("长按重复不得覆盖原始按下", guard.contains("if (event.repeatCount == 0)"))
        assertTrue("释放必须与按下配对后才返回 true", guard.contains("val match = pressed ==") && guard.contains("return match"))
        val click = TvRepo.methodBody(designKit, "fun Modifier.tvRemoteClick")
        assertTrue("确认键激活必须走配对记账", click.contains("TvKeyPressGuard()") && click.contains("keyGuard.onDown(native)"))
        assertTrue("长按重复必须被吞掉", click.contains("if (native.repeatCount > 0) return@onKeyEvent true"))
        assertTrue("旧的时间窗去重必须移除（低端盒子掉帧会失效）", !click.contains("lastConfirmAt"))
        val favorite = TvRepo.methodBody(support, "fun Modifier.tvLongPressOkFavorite")
        assertTrue("直播长按收藏的 KeyUp 也必须按配对结果吞键", favorite.contains("keyGuard.onUp(e.nativeKeyEvent)"))
    }

    @Test
    fun textFieldRequesterPrecedesFocusable() {
        val body = TvRepo.methodBody(field, "fun GlassTextField")
        assertTrue("输入框 fieldModifier 必须排在 focusable 之前", body.indexOf("modifier = fieldModifier") in 0 until body.indexOf(".focusable()"))
    }

    @Test
    fun tvNavigationRailHasExplicitFocusChain() {
        val body = TvRepo.methodBody(glass, "fun GlassNavigationRail")
        assertTrue("主导航必须给每一项分配请求器", body.contains("List(items.size) { FocusRequester() }"))
        assertTrue("主导航必须显式连接上一项", body.contains("up = itemFocus[i - 1]"))
        assertTrue("主导航必须显式连接下一项", body.contains("down = itemFocus[i + 1]"))
        assertTrue("主导航确认键必须走 TV 遥控点击", body.contains(".tvRemoteClick(onClick = { onSelect(i) })"))
    }

    @Test
    fun pressLongClick_appliesRingAndMenuKey() {
        val body = TvRepo.methodBody(designKit, "fun Modifier.pressLongClick")
        val ring = body.indexOf("tvFocusHighlight")
        val click = body.indexOf(".combinedClickable")
        assertTrue("长按控件也要焦点环 + 菜单键替代", ring in 0 until click && body.contains("tvLongPressKey"))
    }

    @Test
    fun glassControlsAllFocused() {
        assertTrue("基础玻璃控件必须全部接焦点环（8 个控件）", Regex("tvFocusHighlight\\(").findAll(glassControls).count() >= 8)
    }

    @Test
    fun dockNeverHiddenOnTv() {
        val body = TvRepo.methodBody(root, "val dockScroll = remember")
        val tvGuard = body.indexOf("if (isTv) return")
        val scrollCheck = body.indexOf("consumed.y")
        assertTrue("TV 上 dock 不做滚动隐藏，且必须短路在滚动判断之前", tvGuard in 0 until scrollCheck)
    }

    @Test
    fun tvModeProvidedAtRoot_withFontScale() {
        assertTrue("MainActivity 必须在根部提供 LocalTvMode", main.contains("LocalTvMode provides tv"))
        assertTrue("TV 字号放大必须走 TV_FONT_SCALE（只动 sp）", main.contains("TV_FONT_SCALE"))
        assertTrue("TV 判据必须用 isTelevision（uiMode + LEANBACK 双判据）", main.contains("isTelevision(this)"))
    }
}
