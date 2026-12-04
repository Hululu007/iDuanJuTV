package app.iduanju.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import app.iduanju.data.Catalog
import app.iduanju.performance.DevicePerformanceProfile
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 电视端详情预取：卡片获得焦点并停留 [delayMs] 后，在 IO 线程把详情写进 `Catalog` 缓存，
 * 用户按确认进入详情时直接命中。焦点移开 / 快速滑动会取消，最多 2 个并发（见 [Catalog.prefetch]）。
 *
 * 只在 [LocalTvMode] 下生效：手机 / 平板拿到原 Modifier，行为与网络请求完全不变。
 */
@Composable
fun Modifier.tvPrefetchDetail(sid: String, delayMs: Long = 250L): Modifier {
    if (!LocalTvMode.current) return this
    val context = androidx.compose.ui.platform.LocalContext.current
    // ≤2GB / lowRam 盒子完全关闭详情预取，避免遥控滑动时触发网络、QuickJS 与图片并发。
    if (DevicePerformanceProfile.current(context).detailPrefetchConcurrency == 0) return this
    val scope = rememberCoroutineScope()
    var job by remember(sid) { mutableStateOf<Job?>(null) }
    DisposableEffect(sid) {
        onDispose { job?.cancel() }
    }
    return this.onFocusChanged { st ->
        if (st.isFocused) {
            job?.cancel()
            job = scope.launch {
                delay(delayMs)
                Catalog.prefetch(sid)
            }
        } else {
            job?.cancel()
            job = null
        }
    }
}
