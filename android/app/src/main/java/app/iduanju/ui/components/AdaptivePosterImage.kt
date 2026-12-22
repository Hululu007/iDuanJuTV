package app.iduanju.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import coil.compose.AsyncImage
import coil.compose.AsyncImagePainter
import coil.compose.rememberAsyncImagePainter
import coil.request.ImageRequest
import app.iduanju.performance.DevicePerformanceProfile
import app.iduanju.ui.theme.IdjThemeColors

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
            // 性能第一批-4 请求限高：宽高双限（FIT 等比，不裁主体）。此前只限宽，
            // 超高竖图（如 1:2 长海报）按宽解码高度可达宽的 2 倍，位图内存翻倍；
            // 限高后最坏位图 = posterWidthPx × posterHeightPx。横图/方图与此前一致。
            .size(profile.posterWidthPx, profile.posterHeightPx)
            .allowHardware(!profile.lowEnd)
            .bitmapConfig(if (profile.lowEnd) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888)
            .crossfade(profile.animationsEnabled)
            .build()
    }
    // 性能第一批-4 海报卡减层：占位图标只在空封面/加载失败时组合。此前每张卡常驻
    // 一个 Icon 节点垫在图下（整墙几十个节点参与组合/绘制），成功图完全遮住它纯属浪费；
    // 加载中显示调用方的玻璃底色，失败/为空才出图标，不整墙空白（上游 5dd9e5b 语义保留）。
    val painter = rememberAsyncImagePainter(request)
    val failed = data == null || (data is String && data.isBlank()) ||
        painter.state is AsyncImagePainter.State.Error
    Box(modifier, contentAlignment = Alignment.Center) {
        if (failed) Icon(Icons.Outlined.Movie, null, tint = IdjThemeColors.secondary.copy(alpha = 0.45f), modifier = Modifier.size(26.dp))
        Image(painter, contentDescription, Modifier.fillMaxSize(), contentScale = contentScale)
    }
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
