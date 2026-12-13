package app.iduanju.ui.player

import android.content.Context
import android.os.Handler
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.FormatHolder
import androidx.media3.exoplayer.mediacodec.MediaCodecAdapter
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.video.MediaCodecVideoRenderer
import androidx.media3.exoplayer.video.VideoRendererEventListener

/**
 * 标准 MediaCodec 视频渲染器，只在输入 Format 变化时补一次 Dolby Vision 的 ColorInfo。
 *
 * 为什么不在 `DecoderCaps.pick` 里改：那只影响选流，改不到 ExoPlayer 最终喂给解码器的 Format；
 * 而 DV 偏色恰恰发生在“解码器接收 Format”这一步。
 *
 * 判断逻辑全部在 [DecoderCaps.withDvColorInfo] 内：
 * - 不是 DV 流 → 原样返回（零成本）；
 * - 设备有原生 DV 解码器 → 原样返回；
 * - 字段已齐全 → 原样返回；
 * - 否则只补缺失的 BT2020 / LIMITED / ST2084。
 */
@OptIn(UnstableApi::class)
internal class DvColorInfoVideoRenderer(
    context: Context,
    adapterFactory: MediaCodecAdapter.Factory,
    selector: MediaCodecSelector,
    joiningMs: Long,
    fallback: Boolean,
    handler: Handler?,
    listener: VideoRendererEventListener?,
) : MediaCodecVideoRenderer(context, adapterFactory, selector, joiningMs, fallback, handler, listener, 50) {

    override fun getName(): String = "DvColorInfoVideoRenderer"

    override fun onInputFormatChanged(formatHolder: FormatHolder): DecoderReuseEvaluation? {
        if (DecoderCaps.dvPipeline) {
            formatHolder.format?.let { formatHolder.format = DecoderCaps.withDvColorInfo(it) }
        }
        return super.onInputFormatChanged(formatHolder)
    }
}
