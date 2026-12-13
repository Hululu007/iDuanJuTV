@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package app.iduanju.ui.player

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.io.InputStream
import java.util.TreeMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * 并行分片读取（progressive 点播专用），借鉴 JieBuDiao 的 ParallelRangeDataSource，按盒子能力缩小。
 *
 * 解决的现实问题：不少网盘直链 / CDN 对**单条连接**限速（匿名夸克直链常见 0.1–0.3MB/s），
 * 单连接 4K 必然起播慢、频繁缓冲。这里把一个读取窗口拆成固定大小的块，用 4 条连接并发取，
 * 读侧仍严格按序交付，所以对 ExoPlayer 完全透明。
 *
 * 降级策略（任何一步异常都回到原路径，不新增播放失败点）：
 * 1. 首个 Range 请求不是 206、或服务器无视 Range 返回 200 → 整个 open 交给原来的单连接 HTTP 源；
 * 2. Content-Range 里拿不到总长度、或文件小于 2 个块 → 交给原单连接；
 * 3. 首块读到一半断流 → 交给原单连接重开；
 * 4. 某个块取失败（重试 1 次仍失败）→ 抛 IOException，由 PlayerSession 既有的换线 / 换画质逻辑处理。
 *
 * 并发上限刻意压到 [MAX_CONNECTIONS]（6）：低端盒子的 socket / IO 承受不了手机上的 16–96 路。
 */
internal class ParallelRangeDataSource(
    private val client: OkHttpClient,
    private val headers: Map<String, String>,
    private val userAgent: String,
    private val connections: Int,
    private val blockBytes: Int,
    private val fallbackFactory: DataSource.Factory,
) : DataSource {

    class Factory(
        private val client: OkHttpClient,
        private val headers: Map<String, String>,
        private val userAgent: String,
        private val connections: Int = DEFAULT_CONNECTIONS,
        private val blockBytes: Int = DEFAULT_BLOCK_BYTES,
        private val fallbackFactory: DataSource.Factory,
    ) : DataSource.Factory {
        override fun createDataSource(): DataSource =
            ParallelRangeDataSource(client, headers, userAgent, connections, blockBytes, fallbackFactory)
    }

    private val listeners = ArrayList<TransferListener>(2)

    private var spec: DataSpec? = null
    private var uri: Uri? = null
    private var fallback: DataSource? = null

    /** 请求起点（dataSpec.position）。 */
    private var startPos = 0L
    /** 请求终点（不含）；-1 = 到文件尾。 */
    private var endPos = -1L
    private var total = -1L
    private var readPos = 0L
    private var lastIndex = -1L
    private var nextIndex = 0L

    private val lock = Object()
    private val ready = TreeMap<Long, ByteArray>()
    private val activeCalls = HashSet<Call>()
    private var failure: IOException? = null
    private var closed = false
    private var executor: ExecutorService? = null
    /** 当前正在读的块：一次 read 可能只消耗块的一部分，必须保留到跨块为止。 */
    private var currentIndex = -1L
    private var currentBlock: ByteArray? = null

    private val workerCount = connections.coerceIn(1, MAX_CONNECTIONS)
    /** 未读块的内存上限（块数），避免低端盒子被 4K 前向缓冲撑爆。 */
    private val windowBlocks = (MAX_WINDOW_BYTES / blockBytes).coerceIn(4, 16)

    override fun addTransferListener(transferListener: TransferListener) {
        listeners.add(transferListener)
    }

    override fun getUri(): Uri? = uri

    override fun open(dataSpec: DataSpec): Long {
        spec = dataSpec
        uri = dataSpec.uri
        startPos = dataSpec.position
        endPos = if (dataSpec.length != C.LENGTH_UNSET.toLong()) startPos + dataSpec.length else -1L
        closed = false
        failure = null
        ready.clear()
        currentIndex = -1L
        currentBlock = null
        readPos = startPos
        listeners.forEach { it.onTransferInitializing(this, dataSpec, true) }

        // 首个块自己取：既是探测（206 + Content-Range），也是真正的数据，不多一次往返。
        val block = try {
            fetchBlock(0)
        } catch (e: IOException) {
            return delegate(dataSpec)
        }
        if (block == null) return delegate(dataSpec)
        val t = block.total
        if (t <= startPos + blockBytes.toLong() * 2) return delegate(dataSpec)

        total = t
        // 首块直接进有序缓冲：读侧可能多次读取同一块（块内跨多次 read），不能只交付一次。
        ready[0L] = block.bytes
        lastIndex = (minOf(if (endPos > 0) endPos else total, total) - 1 - startPos) / blockBytes
        nextIndex = 1
        listeners.forEach { it.onTransferStart(this, dataSpec, true) }
        listeners.forEach { it.onBytesTransferred(this, dataSpec, true, block.bytes.size) }
        startWorkers()
        return if (endPos > 0) endPos - startPos else total - startPos
    }

    /** 交给原来的单连接源，并返还它需要的监听器。 */
    private fun delegate(dataSpec: DataSpec): Long {
        val f = fallbackFactory.createDataSource()
        listeners.forEach(f::addTransferListener)
        fallback = f
        return f.open(dataSpec)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        fallback?.let { return it.read(buffer, offset, length) }
        if (length == 0) return 0
        var copied = 0
        while (copied < length) {
            val idx = (readPos - startPos) / blockBytes
            val blockStart = startPos + idx * blockBytes
            if (currentIndex != idx) {
                var got: ByteArray? = null
                var eof = false
                synchronized(lock) {
                    while (got == null && !eof) {
                        failure?.let { throw it }
                        if (closed) throw IOException("closed")
                        got = ready.remove(idx)
                        if (got == null) {
                            if (idx > lastIndex || (endPos > 0 && readPos >= endPos)) eof = true
                            else lock.wait(200L)
                        }
                    }
                }
                if (got == null) return if (copied == 0) C.RESULT_END_OF_INPUT else copied
                currentBlock = got
                currentIndex = idx
            }
            val data = currentBlock ?: throw IOException("range block missing at $blockStart")
            val within = (readPos - blockStart).toInt().coerceAtLeast(0)
            val n = minOf(length - copied, data.size - within)
            if (n <= 0) {
                // 块比预期短且不在文件尾：视为上游异常，交给既有失败路径。
                throw IOException("range block truncated at $blockStart")
            }
            System.arraycopy(data, within, buffer, offset + copied, n)
            copied += n
            readPos += n
            spec?.let { s -> listeners.forEach { it.onBytesTransferred(this, s, true, n) } }
            synchronized(lock) { lock.notifyAll() }
        }
        return copied
    }

    override fun close() {
        synchronized(lock) {
            closed = true
            failure = null
            ready.clear()
            currentBlock = null
            currentIndex = -1L
            activeCalls.toList().forEach { runCatching { it.cancel() } }
            activeCalls.clear()
            lock.notifyAll()
        }
        executor?.shutdownNow()
        executor = null
        try { fallback?.close() } finally { fallback = null }
        spec?.let { s -> listeners.forEach { it.onTransferEnd(this, s, true) } }
        spec = null
        uri = null
    }

    // ── 工作线程 ──────────────────────────────────────────────────────────────────────────────────────

    private fun startWorkers() {
        val pool = Executors.newFixedThreadPool(workerCount) { r ->
            Thread(r, "idj-range").apply { isDaemon = true; priority = Thread.NORM_PRIORITY - 1 }
        }
        executor = pool
        repeat(workerCount) { pool.execute { workerLoop() } }
    }

    private fun workerLoop() {
        while (true) {
            val idx: Long
            synchronized(lock) {
                while (true) {
                    if (closed || failure != null) return
                    if (nextIndex > lastIndex) return
                    val readIndex = (readPos - startPos) / blockBytes
                    // 读侧之后只允许领先 windowBlocks 个块：内存有上界，弱网也不会无限预取。
                    if (nextIndex - readIndex < windowBlocks) break
                    lock.wait(200L)
                }
                idx = nextIndex++
            }
            val bytes = try {
                fetchBlock(idx)?.bytes
            } catch (e: IOException) {
                // 单块失败重试一次，仍失败就交给播放器既有的换线逻辑。
                try { fetchBlock(idx)?.bytes } catch (e2: IOException) {
                    synchronized(lock) {
                        if (failure == null) failure = e2
                        lock.notifyAll()
                    }
                    return
                }
            } ?: run {
                // open() 成功后不应再出现“不支持 Range”；出现了也不能让读线程永久等待。
                synchronized(lock) {
                    if (failure == null) failure = IOException("range not supported")
                    lock.notifyAll()
                }
                return
            }
            synchronized(lock) {
                if (closed) return
                ready[idx] = bytes
                lock.notifyAll()
            }
        }
    }

    private class Probe(val bytes: ByteArray, val total: Long)

    /**
     * 取一个块。返回 null 表示服务器不支持 Range（200 / 非 206 / 无 Content-Range），调用方应降级。
     * 任何网络/协议错误抛 IOException。
     */
    private fun fetchBlock(index: Long): Probe? {
        val from = startPos + index * blockBytes
        val limit = if (endPos > 0) endPos else Long.MAX_VALUE
        if (from >= limit) return Probe(ByteArray(0), total.coerceAtLeast(from))
        val to = minOf(from + blockBytes, limit) - 1
        val request = Request.Builder().url(uri.toString())
            .header("Range", "bytes=$from-$to")
            .apply {
                if (headers.keys.none { it.equals("user-agent", true) }) header("User-Agent", userAgent)
                headers.forEach { (k, v) -> if (!k.equals("range", true)) header(k, v) }
            }
            .build()
        val call = client.newCall(request)
        synchronized(lock) {
            if (closed) throw IOException("closed")
            activeCalls.add(call)
        }
        try {
            call.execute().use { resp ->
                if (resp.code != 206) return null
                val total = parseTotal(resp.header("Content-Range")) ?: return null
                val body = resp.body ?: return null
                val bytes = readExactly(body.byteStream(), (to - from + 1).toInt())
                if (bytes.size < (to - from + 1).toInt()) return null
                return Probe(bytes, total)
            }
        } finally {
            synchronized(lock) { activeCalls.remove(call) }
        }
    }

    private fun readExactly(input: InputStream, size: Int): ByteArray {
        val out = ByteArray(size)
        var read = 0
        while (read < size) {
            val n = input.read(out, read, size - read)
            if (n < 0) break
            read += n
        }
        return if (read == size) out else out.copyOf(read)
    }

    /** `Content-Range: bytes 0-524287/123456789` → 123456789 */
    private fun parseTotal(header: String?): Long? =
        header?.substringAfterLast('/', "")?.trim()?.toLongOrNull()?.takeIf { it > 0L }

    companion object {
        /** 盒子上的并发上限：超过 6 条连接对单网卡盒子是负收益。 */
        const val MAX_CONNECTIONS = 6
        const val DEFAULT_CONNECTIONS = 4
        const val DEFAULT_BLOCK_BYTES = 512 * 1024
        private const val MAX_WINDOW_BYTES = 16L * 1024 * 1024
    }
}
