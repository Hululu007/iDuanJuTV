package app.iduanju.ui.components

import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import coil.compose.AsyncImage
import coil.request.ImageRequest
import app.iduanju.performance.DevicePerformanceProfile

/**
 * 列表海报统一入口。请求严格按设备档位采样，避免把 2K/4K 封面完整解码进内存。
 * Item 滑出 Lazy 列表并离开 Composition 后，AsyncImage 自动取消请求；DisposableEffect
 * 明确结束该 Item 的生命周期，但不清共享缓存，快速滚回无需重新下载。
 */
@Composable
fun AdaptivePosterImage(
    data: Any?, contentDescription: String?, modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
) {
    val ctx = LocalContext.current
    val profile = DevicePerformanceProfile.current(ctx)
    // P2-C：列表滚动会频繁重组，请求对象按 data / 档位缓存，避免每次重组都重建 ImageRequest。
    val request = remember(data, profile.posterWidthPx, profile.tier) {
        ImageRequest.Builder(ctx)
            .data(data)
            // 只限制宽度、让 Coil 按原图比例缩放；详情页竖版海报不能被 4:3 尺寸裁掉主体。
            .size(profile.posterWidthPx)
            .allowHardware(!profile.lowEnd)
            .bitmapConfig(if (profile.lowEnd) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888)
            .crossfade(profile.animationsEnabled)
            .build()
    }
    AsyncImage(request, contentDescription, modifier, contentScale = contentScale)
}

/**
 * 小型头像 / 台标统一入口：按 [sizePx] 限宽解码，避免把原图整张进内存。
 * 单图或少量列表（演员头像、榜单头像）使用，不做档位区分。
 */
@Composable
fun SizedImage(
    data: Any?, sizePx: Int, contentDescription: String? = null,
    modifier: Modifier = Modifier, contentScale: ContentScale = ContentScale.Crop,
) {
    val ctx = LocalContext.current
    val request = remember(data, sizePx) {
        ImageRequest.Builder(ctx).data(data).size(sizePx).crossfade(false).build()
    }
    AsyncImage(request, contentDescription, modifier, contentScale = contentScale)
}
