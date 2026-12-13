package app.iduanju.ui.player

import android.media.MediaCodecList
import app.iduanju.core.hongguo.HGStream

/**
 * iOS always has HEVC in hardware; Android devices (and the emulator's software decoder) may not
 * handle 1080p HEVC. Pick the best stream a local decoder reports it can play at its size and ~30 fps.
 */
object DecoderCaps {
    /**
     * 开关：为 Dolby Vision 流补齐缺失的 ColorInfo（借鉴 JieBuDiao / WebHTV 的 `asHdr10` 做法）。
     *
     * 背景：部分盒子把 DV 片源交给普通 HEVC 解码器（没有任何 DV 元数据消费能力）时，
     * ExoPlayer 拿到的 Format 里 colorSpace/colorTransfer/colorRange 大量是 NO_VALUE，
     * 渲染出来就是偏绿/偏红/发灰。只有**设备没有原生 DV 解码器**时才补 BT2020/LIMITED/ST2084；
     * 有原生 DV 解码器（如 c2.qti.dv.decoder、mtk dv）时必须保持原样，否则会被当成普通 HDR10 二次处理。
     */
    @Volatile
    var dvPipeline: Boolean = true

    /** 设备是否存在真正的 Dolby Vision 解码器（Media3 解析出的解码器列表非空）。 */
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    private val hasNativeDvDecoder: Boolean by lazy {
        runCatching {
            androidx.media3.exoplayer.mediacodec.MediaCodecUtil
                .getDecoderInfos(androidx.media3.common.MimeTypes.VIDEO_DOLBY_VISION, false, false)
                .isNotEmpty()
        }.getOrDefault(false)
    }

    /**
     * 只补 DV 流缺失的字段，已有值一律不动。
     * 注意：调用方只在 [dvPipeline] 打开时调用，避免普通片源多一次对象拷贝。
     */
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    internal fun withDvColorInfo(f: androidx.media3.common.Format): androidx.media3.common.Format {
        if (f.sampleMimeType != androidx.media3.common.MimeTypes.VIDEO_DOLBY_VISION) return f
        if (hasNativeDvDecoder) return f
        val ci = f.colorInfo
        if (ci != null &&
            ci.colorSpace != androidx.media3.common.Format.NO_VALUE &&
            ci.colorTransfer != androidx.media3.common.Format.NO_VALUE &&
            ci.colorRange != androidx.media3.common.Format.NO_VALUE
        ) return f
        val b = ci?.buildUpon() ?: androidx.media3.common.ColorInfo.Builder()
        if (ci == null || ci.colorSpace == androidx.media3.common.Format.NO_VALUE)
            b.setColorSpace(androidx.media3.common.C.COLOR_SPACE_BT2020)
        if (ci == null || ci.colorRange == androidx.media3.common.Format.NO_VALUE)
            b.setColorRange(androidx.media3.common.C.COLOR_RANGE_LIMITED)
        if (ci == null || ci.colorTransfer == androidx.media3.common.Format.NO_VALUE)
            b.setColorTransfer(androidx.media3.common.C.COLOR_TRANSFER_ST2084)
        val out = f.buildUpon().setColorInfo(b.build()).build()
        android.util.Log.i("idj", "DV colorInfo patched codecs=${f.codecs} -> ${out.colorInfo}")
        return out
    }

    private val infos by lazy { runCatching { MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { !it.isEncoder } }.getOrDefault(emptyList()) }
    private val memo = HashMap<String, Boolean>()

    /**
     * Enable Jellyfin FFmpeg extension renderers as fallback (`EXTENSION_RENDERER_MODE_ON`) so hardware
     * codecs still handle HEVC / HDR10 / Dolby Vision while FFmpeg transparently decodes DTS, TrueHD,
     * AC3, E-AC3, and other surround/lossless audio tracks.
     * Android 9 x86 images can crash the entire OMX service on HE-AAC v2 in the Google AAC decoder.
     */
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    fun renderers(context: android.content.Context): androidx.media3.exoplayer.DefaultRenderersFactory {
        val preferExtension = android.os.Build.VERSION.SDK_INT == 28 &&
            android.os.Build.SUPPORTED_ABIS.any { it.startsWith("x86") }
        return object : androidx.media3.exoplayer.DefaultRenderersFactory(context) {
            /**
             * 关掉 AudioTrack 的 playback-params 变速：让 Media3 的 Sonic 重采样维持确定性音频时钟，
             * 避免 OEM AudioTrack 在长播 / 变速后产生音画不同步（低端盒子常见）。
             */
            override fun buildAudioSink(
                context: android.content.Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean,
            ): androidx.media3.exoplayer.audio.AudioSink =
                androidx.media3.exoplayer.audio.DefaultAudioSink.Builder(context)
                    .setEnableFloatOutput(enableFloatOutput)
                    .setEnableAudioTrackPlaybackParams(false)
                    .build()

            /**
             * 用 [DvColorInfoVideoRenderer] 替换默认的 MediaCodecVideoRenderer。
             * 只替换类型完全等于 MediaCodecVideoRenderer 的项，扩展渲染器（FFmpeg）原样保留。
             */
            override fun buildVideoRenderers(
                context: android.content.Context,
                extensionRendererMode: Int,
                mediaCodecSelector: androidx.media3.exoplayer.mediacodec.MediaCodecSelector,
                enableDecoderFallback: Boolean,
                eventHandler: android.os.Handler,
                eventListener: androidx.media3.exoplayer.video.VideoRendererEventListener,
                allowedVideoJoiningTimeMs: Long,
                out: java.util.ArrayList<androidx.media3.exoplayer.Renderer>,
            ) {
                val built = java.util.ArrayList<androidx.media3.exoplayer.Renderer>()
                super.buildVideoRenderers(context, extensionRendererMode, mediaCodecSelector, enableDecoderFallback,
                    eventHandler, eventListener, allowedVideoJoiningTimeMs, built)
                if (!dvPipeline) { out.addAll(built); return }
                for (r in built) {
                    out.add(
                        if (r.javaClass == androidx.media3.exoplayer.video.MediaCodecVideoRenderer::class.java)
                            DvColorInfoVideoRenderer(
                                context, codecAdapterFactory, mediaCodecSelector, allowedVideoJoiningTimeMs,
                                enableDecoderFallback, eventHandler, eventListener,
                            )
                        else r,
                    )
                }
            }
        }
            .setEnableDecoderFallback(true)
            // 5s 内的视频拼接不重建解码器：切集/回看时少一次 codec 重配。
            .setAllowedVideoJoiningTimeMs(5_000L)
            .setExtensionRendererMode(
                if (preferExtension) androidx.media3.exoplayer.DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER
                else androidx.media3.exoplayer.DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON,
            )
    }

    fun mime(codec: String): String? = when (codec.lowercase()) {
        "bytevc1", "hevc", "h265", "hvc1", "hev1" -> "video/hevc"
        "h264", "avc1", "avc" -> "video/avc"
        else -> null
    }

    /**
     * Same check ExoPlayer applies to the decoder it will actually use (first in Media3's ordered list):
     * any-decoder matching let a 1080p HEVC stream through on the emulator (c2 decoder said yes, ExoPlayer
     * picked OMX.google.hevc.decoder → NO_EXCEEDS_CAPABILITIES → ERROR_CODE_DECODING_FAILED).
     */
    @Synchronized
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    fun canPlay(s: HGStream): Boolean {
        val m = mime(s.codec) ?: return true
        if (s.width <= 0 || s.height <= 0) return true
        val k = "$m ${s.width}x${s.height}"
        return memo.getOrPut(k) {
            val first = runCatching { androidx.media3.exoplayer.mediacodec.MediaCodecUtil.getDecoderInfos(m, false, false).firstOrNull() }.getOrNull()
            if (first != null) runCatching {
                first.isVideoSizeAndRateSupportedV21(s.width, s.height, 30.0) || first.isVideoSizeAndRateSupportedV21(s.height, s.width, 30.0)
            }.getOrDefault(false)
            else infos.any { ci ->
                ci.supportedTypes.any { it.equals(m, true) } && runCatching {
                    val vc = ci.getCapabilitiesForType(m).videoCapabilities
                    vc.areSizeAndRateSupported(s.width, s.height, 30.0) || vc.areSizeAndRateSupported(s.height, s.width, 30.0)
                }.getOrDefault(false)
            }
        }
    }

    /** [prefer] = the quality label the viewer chose for this series. */
    fun pick(streams: List<HGStream>, prefer: String? = null): HGStream? = (prefer?.let { q -> streams.firstOrNull { it.quality == q && canPlay(it) } }
        ?: streams.firstOrNull { canPlay(it) } ?: streams.firstOrNull()).also { p ->
        android.util.Log.i("idj", "DecoderCaps.pick " + streams.joinToString { "${it.quality}/${it.codec}/${it.width}x${it.height}" } + " -> " + p?.let { "${it.quality}/${it.codec}" })
    }
}
