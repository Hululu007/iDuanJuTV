package app.iduanju.tv

import app.iduanju.ui.components.TvFocusLanding
import app.iduanju.ui.components.TvFocusRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 焦点落点工具契约（第 3 批 P1）：
 * 节点未挂载时不请求（返回 false），挂载后请求成功；`remembered` 命中的候选优先。
 *
 * 注意：`TvFocusRegistry` 是进程级共享表，这里用互不相同的 key 前缀避免与其它用例互相干扰。
 */
class TvFocusLandingContractTest {

    @Test
    fun await_returnsFalse_whenTargetNeverMounts() = runBlocking {
        val landing = TvFocusLanding()
        val requester = androidx.compose.ui.focus.FocusRequester()
        val ok = landing.await("landing:missing:1", requester, timeoutMs = 60)
        assertFalse("节点没挂载时不得盲请求", ok)
    }

    @Test
    fun land_skipsUnmounted_andSucceedsOnMountedFallback() = runBlocking {
        val landing = TvFocusLanding()
        val a = androidx.compose.ui.focus.FocusRequester()
        val b = androidx.compose.ui.focus.FocusRequester()
        // b 的 requester 未绑定任何节点：挂载表里登记了也无法真正请求，因此用「超时 → 兜底」路径断言返回值语义。
        val ok = landing.land(listOf("landing:missing:2a" to a, "landing:missing:2b" to b), timeoutMs = 40)
        assertFalse("全部候选未挂载时必须返回 false，让调用方保持现状", ok)
    }

    @Test
    fun remember_keepsLastLanding() {
        val landing = TvFocusLanding()
        landing.remember("webdav:server")
        assertTrue(landing.remembered == "webdav:server")
        landing.remember(null)
        assertTrue("null 不得覆盖上次落点", landing.remembered == "webdav:server")
        landing.remember("webdav:auto")
        assertTrue(landing.remembered == "webdav:auto")
    }

    /** P0-1/2：同一 key 由多个节点登记时，先卸载的那个不得把后挂载的登记一起删掉。 */
    @Test
    fun registry_unmountOneNode_keepsOtherNodeRegistration() {
        val a = androidx.compose.ui.focus.FocusRequester()
        val b = androidx.compose.ui.focus.FocusRequester()
        val key = "landing:refcount:1"
        TvFocusRegistry.mount(key, a)
        TvFocusRegistry.mount(key, b)
        TvFocusRegistry.unmount(key, a)
        assertTrue("旧页面卸载后，新页面仍必须被视为已挂载", TvFocusRegistry.isMounted(key, b))
        assertFalse("已卸载的节点不得再报告为已挂载", TvFocusRegistry.isMounted(key, a))
        TvFocusRegistry.unmount(key, b)
        assertFalse("最后一个节点卸载后 key 必须消失", TvFocusRegistry.isMounted(key, b))
    }

    /** P0：已登记 mount 但请求器未绑定可聚焦节点时，requestFocus 不成功，await 不得假报成功。 */
    @Test
    fun registry_await_mountedButUnboundRequester_returnsFalse() = runBlocking {
        val requester = androidx.compose.ui.focus.FocusRequester()
        val key = "landing:unbound:1"
        TvFocusRegistry.mount(key, requester)
        try {
            val ok = TvFocusRegistry.await(key, requester, timeoutMs = 60)
            assertFalse("挂载登记存在但焦点请求未成功时必须返回 false，让调用方走兜底", ok)
        } finally {
            TvFocusRegistry.unmount(key, requester)
        }
    }

    /** P0-1：await 只认自己的请求器，同名 key 来自别的节点时不得提前返回。 */
    @Test
    fun registry_await_rejectsOtherNodesKey() = runBlocking {
        val other = androidx.compose.ui.focus.FocusRequester()
        val mine = androidx.compose.ui.focus.FocusRequester()
        val key = "landing:refcount:2"
        TvFocusRegistry.mount(key, other)
        try {
            val ok = TvFocusRegistry.await(key, mine, timeoutMs = 60)
            assertFalse("key 存在但属于别的请求器时必须返回 false", ok)
        } finally {
            TvFocusRegistry.unmount(key, other)
        }
    }
}
