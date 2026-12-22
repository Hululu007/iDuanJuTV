package app.iduanju.tvbox.runtime

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Process
import android.util.Log
import app.iduanju.core.tvbox.PyEngine
import app.iduanju.core.tvbox.ScriptHost
import app.iduanju.core.util.ProviderException
import com.chaquo.python.PyException
import com.chaquo.python.PyObject
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** Embedded CPython (Chaquopy), started on first use on the calling spider thread. */
object PyRuntime {
    const val INCLUDED = true
    fun create(ctx: Context): PyEngine? = Engine(ctx.applicationContext)

    private class Engine(private val ctx: Context) : PyEngine {
        @Volatile private var runner: PyObject? = null
        @Volatile private var startFailed = false

        /**
         * Chaquopy 的 Python.start() 在同一进程只能成功一次：首次失败后再次调用只会抛
         * "Python startup previously failed, and cannot be retried"（真机截图）。
         * 自愈口径：首次失败先清掉 Chaquopy 提取缓存（覆盖升级后残留/损坏是最常见原因），
         * 报可读错误；用户再点重试时自动重启进程，重启后以干净缓存重新提取启动。
         */
        private fun ensureRunner(): PyObject {
            runner?.let { return it }
            synchronized(this) {
                runner?.let { return it }
                if (startFailed) restartProcess()
                try {
                    if (!Python.isStarted()) Python.start(AndroidPlatform(ctx))
                    val r = Python.getInstance().getModule("idj_runner")
                    runner = r
                    return r
                } catch (e: Throwable) {
                    startFailed = true
                    val cleared = runCatching { File(ctx.filesDir, "chaquopy").deleteRecursively() }.getOrDefault(false)
                    Log.e("IDJ-Python", "Python startup failed, extract cache cleared=$cleared", e)
                    val cause = (e.message ?: e.javaClass.simpleName).lineSequence().first().take(160)
                    throw ProviderException.unsupported(
                        "Python 启动失败：$cause。已清理运行缓存，再点重试将自动重启应用恢复"
                    )
                }
            }
        }

        /** 进程内无法重试 Chaquopy 启动，只能整进程重启；用 AlarmManager 拉起后杀掉当前进程。 */
        private fun restartProcess(): Nothing {
            val launch = ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)
                ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            if (launch != null) {
                val pi = PendingIntent.getActivity(
                    ctx, 0x1D1, launch,
                    PendingIntent.FLAG_CANCEL_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                val am = ctx.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
                am?.set(AlarmManager.RTC, System.currentTimeMillis() + 300, pi)
            }
            Process.killProcess(Process.myPid())
            throw ProviderException.unsupported("Python 启动失败，正在自动重启应用恢复")
        }

        private fun <T> guard(f: () -> T): T = try { f() } catch (e: PyException) {
            throw ProviderException.unsupported(e.message.orEmpty().substringAfter("RuntimeError: ").lineSequence().first().take(200))
        } catch (e: ProviderException) { throw e
        } catch (e: Throwable) {
            // UnsatisfiedLinkError / NoClassDefFoundError 等原生层失败也给可读错误，不裸抛英文堆栈
            throw ProviderException.unsupported("Python 运行时错误：${(e.message ?: e.javaClass.simpleName).take(160)}")
        }

        override fun load(key: String, source: String, ext: String, siteKey: String, url: String, host: ScriptHost) {
            PyHost.bind(key, siteKey, host)
            guard { ensureRunner().callAttr("load", key, source, ext, siteKey, url) }
        }
        override fun call(key: String, method: String, argsJson: String): String = guard { ensureRunner().callAttr("call", key, method, argsJson).toString() }
        override fun unload(key: String) { runCatching { guard { ensureRunner().callAttr("unload", key) } }; PyHost.unbind(key) }
    }
}

/** Entry point of `_idj_host.call`; scripts may call it from their own worker threads as well. */
object PyHost {
    private val current = ThreadLocal<ScriptHost>()
    private val bySite = ConcurrentHashMap<String, ScriptHost>()
    private val keys = ConcurrentHashMap<String, String>()

    fun bind(key: String, siteKey: String, host: ScriptHost) { current.set(host); bySite[siteKey] = host; keys[key] = siteKey }
    fun unbind(key: String) { keys.remove(key)?.let { if (it !in keys.values) bySite.remove(it) } }

    @JvmStatic fun call(name: String, args: String): String {
        val host = current.get() ?: runCatching { JSONObject(args) }.getOrNull()?.let { o -> bySite[o.optString("siteKey")] ?: bySite[o.optString("ns")] } ?: bySite.values.firstOrNull()
            ?: return "{\"e\":\"脚本还没有加载\"}"
        return host.call(name, args)
    }
}
