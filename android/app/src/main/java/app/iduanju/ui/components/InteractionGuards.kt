package app.iduanju.ui.components

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/** 按业务 key 加载锁；不同影片/站点互不阻塞，超时后自动解锁，异常不会留下死锁。 */
object LoadingGate {
    private val active = ConcurrentHashMap<String, Long>()
    fun enter(key: String, timeoutMs: Long = 10_000): Boolean {
        val now = SystemClock.elapsedRealtime()
        active.entries.removeIf { now - it.value > timeoutMs }
        return active.putIfAbsent(key, now) == null
    }
    fun leave(key: String) { active.remove(key) }
    inline fun run(key: String, block: () -> Unit) {
        if (!enter(key)) return
        try { block() } finally { leave(key) }
    }
    fun clear() = active.clear()
}

/** 视觉焦点立即生效，只对昂贵副作用做延迟；移走焦点立即取消。 */
@Composable
fun Modifier.debouncedTvFocus(delayMs: Long = 180, onSettled: () -> Unit): Modifier {
    if (!LocalTvMode.current) return this
    val scope = rememberCoroutineScope()
    var job by remember { mutableStateOf<Job?>(null) }
    DisposableEffect(Unit) { onDispose { job?.cancel() } }
    return onFocusChanged { state ->
        job?.cancel()
        job = if (state.isFocused) scope.launch { delay(delayMs); onSettled() } else null
    }
}
