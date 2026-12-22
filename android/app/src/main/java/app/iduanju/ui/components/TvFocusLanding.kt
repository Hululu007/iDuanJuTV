package app.iduanju.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.ui.composed
import androidx.compose.runtime.remember
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.Modifier
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/**
 * TV 焦点落点工具（第 3 批 P1 试点）。
 *
 * 背景：现有页面普遍用「`delay(120)` 后盲请求一次焦点」来落初始焦点。目标节点尚未组合 / 尚未测量时
 * 请求会静默失败，页面就没有可见焦点——这正是「载入后不知道焦点落在哪」的直接原因。
 * 这里提供两件不改变既有焦点链的东西：
 *
 * 1. [TvFocusLanding]：记录「本页上次停在哪个焦点目标」。进入页面时优先回到它，其次用页面给的初始目标；
 *    离开时把当前落点写回。只做「记住 key → 请求 key」，不接管方向键、不重排节点。
 * 2. [TvFocusAnchor]：把一个 [FocusRequester] 与一个稳定的 key 绑定，并上报「已挂载」，
 *    让落点工具能等到节点真正挂载再请求，而不是靠固定延时猜。
 */

/** 语义 key：节点挂载后写入自己的 key，供 [TvFocusLanding.await] 观察。 */
private val TvFocusKeyProperty = SemanticsPropertyKey<String>("TvFocusKey")
private var SemanticsPropertyReceiver.tvFocusKey by TvFocusKeyProperty

/**
 * 已挂载的焦点 key 集合（进程内共享，节点离开组合时移除）。
 *
 * 两个契约，缺一不可：
 * 1. **按请求器去重的引用计数**：同一个 key 可以同时由多个节点登记（导航切换时旧页面还没卸载、
 *    新页面已经挂载）。用 `Set<key>` 的话，旧节点卸载会把新节点刚登记的 key 一起删掉，
 *    新页面的 `await` 就会一直等到超时——这正是「载入后没有焦点环」的成因之一。
 * 2. **`await` 只信自己的请求器**：key 存在不代表「我们的」节点已就绪，必须真的
 *    `requestFocus()` 成功才算数，否则会把刚组合、尚未测量的节点当成已就绪。
 */
internal object TvFocusRegistry {
    private val lock = Any()

    /** key → 仍挂载该 key 的焦点请求器集合；集合非空即视为该 key 可用。 */
    private val mounted = HashMap<String, MutableSet<androidx.compose.ui.focus.FocusRequester>>()

    fun mount(key: String, requester: androidx.compose.ui.focus.FocusRequester) = synchronized(lock) {
        mounted.getOrPut(key) { HashSet() }.add(requester)
    }

    fun unmount(key: String, requester: androidx.compose.ui.focus.FocusRequester) = synchronized(lock) {
        val set = mounted[key] ?: return@synchronized
        set.remove(requester)
        // 只有最后一个请求器离开才移除 key，避免旧页面卸载时误删新页面的登记。
        if (set.isEmpty()) mounted.remove(key)
    }

    fun isMounted(key: String, requester: androidx.compose.ui.focus.FocusRequester): Boolean = synchronized(lock) {
        mounted[key]?.contains(requester) == true
    }

    /**
     * 等到 [key] 由 **[requester] 自己**登记、且 `requestFocus()` 真正成功为止。
     *
     * 不再「key 在就返回 true」：key 可能来自同名的另一个节点，也可能节点刚组合还没测量，
     * 此时返回 true 会让调用方以为落点成功，实际焦点环没出来。
     */
    suspend fun await(key: String, requester: androidx.compose.ui.focus.FocusRequester, timeoutMs: Long): Boolean {
        // 单调时钟：盒子联网校时回拨时 System.currentTimeMillis 会让 deadline 变大而无限轮询。
        val start = System.nanoTime()
        val budgetNs = timeoutMs * 1_000_000L
        while (System.nanoTime() - start < budgetNs) {
            // requestFocus() 返回 false（节点已挂载但尚不可聚焦）不算成功：判返回值，
            // 只判「没抛异常」会假报落点成功，调用方不再走下一级兜底，页面就没有焦点环。
            if (isMounted(key, requester) && runCatching { requester.requestFocus() }.getOrDefault(false)) return true
            delay(POLL_MS)
        }
        return false
    }

    private const val POLL_MS = 16L
}

/**
 * 把 [requester] 与稳定 [key] 绑定：节点组合后登记为「已挂载」，离开组合时注销。
 * 只附加 testTag 与语义，不创建焦点节点（焦点节点仍由调用方原有的 focusable / clickable 提供）。
 */
fun Modifier.tvFocusAnchor(key: String, requester: FocusRequester): Modifier =
    this.tvFocusMount(key, requester)
        .testTag(key)
        .semantics { tvFocusKey = key }

/**
 * 只登记挂载、不加语义：给 [LinkRow] / [SwitchRow] 这类内部自建焦点节点的组件用。
 * 必须紧挨在 `focusRequester(...)` 之前，保证和真实焦点节点同时进出组合。
 */
fun Modifier.tvFocusMount(key: String, requester: FocusRequester): Modifier = composed {
    DisposableEffect(key, requester) {
        TvFocusRegistry.mount(key, requester)
        onDispose { TvFocusRegistry.unmount(key, requester) }
    }
    this
}

/** 一次页面访问的焦点落点状态。 */
@Stable
class TvFocusLanding {
    /** 本页上次停留的焦点 key（页面离开时写入）。 */
    var remembered: String? = null
        private set

    /** 记录本次离开时的落点。 */
    fun remember(key: String?) {
        if (key != null) remembered = key
    }

    /**
     * 请求焦点：等到 [requester] 自己登记在 [key] 下、且 `requestFocus()` 真正成功（最多 [timeoutMs]）。
     * 返回 true 表示确实请求成功；失败不抛异常，交给调用方的下一级兜底。
     */
    suspend fun await(key: String, requester: FocusRequester, timeoutMs: Long = DEFAULT_TIMEOUT_MS): Boolean {
        return TvFocusRegistry.await(key, requester, timeoutMs)
    }

    /**
     * 按优先级依次尝试多个候选：`(key, requester)` 列表。
     * 第一个挂载并请求成功的目标胜出；全部失败返回 false（调用方保持现状，不抢焦点）。
     */
    suspend fun land(candidates: List<Pair<String, FocusRequester>>, timeoutMs: Long = DEFAULT_TIMEOUT_MS): Boolean {
        val rememberedKey = remembered
        if (rememberedKey != null) {
            candidates.firstOrNull { it.first == rememberedKey }?.let { (k, r) ->
                if (await(k, r, timeoutMs)) return true
            }
        }
        for ((k, r) in candidates) {
            if (k == rememberedKey) continue
            if (await(k, r, timeoutMs)) return true
        }
        return false
    }

    companion object {
        /** 低端盒子首帧后布局完成通常在 300ms 内；留到 1.2s 覆盖慢速海报 / 列表。 */
        const val DEFAULT_TIMEOUT_MS = 1_200L
    }
}

/** 记住页面级焦点落点（Activity 生命周期内有效，由调用方持有）。 */
@Composable
fun rememberTvFocusLanding(scopeKey: String): TvFocusLanding = remember(scopeKey) { TvFocusLanding() }

/**
 * 进入页面时落焦点：等到首个挂载的候选节点再请求，替代 `delay(120) + 盲请求`。
 * [enabled] 为 false（手机 / 平板）时不做任何事，行为与原来一致。
 */
@Composable
fun TvFocusLandingEffect(
    landing: TvFocusLanding,
    enabled: Boolean,
    candidates: () -> List<Pair<String, FocusRequester>>,
    timeoutMs: Long = TvFocusLanding.DEFAULT_TIMEOUT_MS,
) {
    if (!enabled) return
    LaunchedEffect(landing) {
        val list = candidates()
        if (list.isEmpty()) return@LaunchedEffect
        withTimeoutOrNull(timeoutMs + 200L) { landing.land(list, timeoutMs) }
    }
}
