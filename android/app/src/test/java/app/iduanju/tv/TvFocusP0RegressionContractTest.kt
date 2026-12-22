package app.iduanju.tv

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P0 回归契约（第 4 批翻查出的四个必现缺陷）：
 *
 * 1. 焦点注册表必须按请求器引用计数——旧页面卸载不得删掉新页面刚登记的 key；
 * 2. `await` 必须校验「自己的请求器」真的拿到了焦点，而不是 key 在就返回 true；
 * 3. 播放器面板的 `wasOpen` 必须在 `await` 之前记账，否则等待期内关闭会永久跳过落点；
 * 4. `tvLongPressOkFavorite` 的 KeyUp 不得吞键（它在 KeyDown 时并未认领）。
 */
class TvFocusP0RegressionContractTest {

    private val landing = TvRepo.read("android/app/src/main/java/app/iduanju/ui/components/TvFocusLanding.kt")
    private val panels = TvRepo.read("android/app/src/main/java/app/iduanju/ui/player/PlayerPanels.kt")
    private val support = TvRepo.read("android/app/src/main/java/app/iduanju/ui/components/TvSupport.kt")

    @Test
    fun registry_isReferenceCountedByRequester() {
        assertTrue("注册表必须按 key 保存请求器集合",
            landing.contains("private val mounted = HashMap<String, MutableSet<androidx.compose.ui.focus.FocusRequester>>()"))
        assertTrue("mount 必须记录请求器身份", landing.contains("mounted.getOrPut(key) { HashSet() }.add(requester)"))
        assertTrue("只有集合空了才移除 key",
            landing.contains("set.remove(requester)") && landing.contains("if (set.isEmpty()) mounted.remove(key)"))
        assertTrue("不得回退成 Set<String> 的 add/remove",
            !landing.contains("synchronizedSet(HashSet<String>())"))
    }

    @Test
    fun await_verifiesOwnRequesterAcceptedFocus() {
        assertTrue("await 必须校验自己的请求器",
            landing.contains("isMounted(key, requester) && runCatching { requester.requestFocus() }.getOrDefault(false)"))
        assertTrue("requestFocus 返回 false 不得报成功（假成功会让兜底落点永不执行）",
            !landing.contains("requester.requestFocus() }.isSuccess"))
        assertTrue("超时必须用单调时钟，避免系统校时回拨导致无限轮询",
            landing.contains("System.nanoTime()") && !landing.contains("System.currentTimeMillis() + timeoutMs"))
    }

    @Test
    fun playerPanel_marksWasOpenBeforeAwait() {
        val body = TvRepo.methodBody(panels, "LaunchedEffect(open) {")
        assertTrue("必须先算 shouldLand（面板切换也要落点，频道面板除外）",
            body.contains("val shouldLand = opening && open != PlayerPanel.Channels"))
        assertTrue("必须在 await 之前记账", body.indexOf("wasOpen.value = open != null") < body.indexOf("landing.await("))
    }

    @Test
    fun longPressFavorite_doesNotSwallowKeyUpItNeverClaimed() {
        val body = TvRepo.methodBody(support, "fun Modifier.tvLongPressOkFavorite(")
        // KeyDown 未认领（return false），KeyUp 也必须放行，让父节点收到配对的释放。
        val upBranch = body.substringAfter("KeyEventType.KeyUp ->").substringBefore("else -> false")
        val code = upBranch.lines().filterNot { it.trimStart().startsWith("//") }.joinToString("\n")
        assertTrue("KeyUp 分支必须调用 onUp 清理记账", upBranch.contains("keyGuard.onUp(e.nativeKeyEvent)"))
        assertTrue("KeyUp 必须显式放行（去掉注释后紧跟 false）",
            Regex("""keyGuard\.onUp\(e\.nativeKeyEvent\)\s+false""").containsMatchIn(code))
    }
}
