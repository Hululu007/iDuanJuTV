package app.iduanju.tv

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 本轮契约：TV 清理所有页面手机风格的返回三角，并为直播频道提供长按 OK 收藏。
 * 手机 / 平板行为不变；遥控 BACK 键统一返回，不新增显式焦点目标。
 */
class TvBackCleanupContractTest {
    private val tvSupport = TvRepo.read("android/app/src/main/java/app/iduanju/ui/components/TvSupport.kt")
    private val hub = TvRepo.read("android/app/src/main/java/app/iduanju/tvbox/TVBoxHubScreen.kt")
    private val livePlayer = TvRepo.read("android/app/src/main/java/app/iduanju/ui/player/PlayerLive.kt")
    private val design = TvRepo.read("android/app/src/main/java/app/iduanju/ui/components/DesignKit.kt")
    private val playerTv = TvRepo.read("android/app/src/main/java/app/iduanju/ui/player/PlayerTv.kt")
    private val detail = TvRepo.read("android/app/src/main/java/app/iduanju/ui/detail/DetailScreen.kt")
    private val search = TvRepo.read("android/app/src/main/java/app/iduanju/ui/search/SearchScreen.kt")
    private val config = TvRepo.read("android/app/src/main/java/app/iduanju/tvbox/TVBoxConfigScreen.kt")
    private val webdav = TvRepo.read("android/app/src/main/java/app/iduanju/ui/profile/WebDAVSyncScreen.kt")
    private val sources = TvRepo.read("android/app/src/main/java/app/iduanju/ui/profile/SourcesScreen.kt")

    @Test
    fun liveChannelRow_longPressOkTogglesFavoriteAndHidesStar() {
        assertTrue("TvSupport 提供 TV 长按 OK 收藏修饰符", tvSupport.contains("fun Modifier.tvLongPressOkFavorite("))
        assertTrue("拦截实体 OK 键", tvSupport.contains("KEYCODE_DPAD_CENTER"))
        assertTrue("拦截遥控确认键", tvSupport.contains("KEYCODE_BUTTON_A"))
        assertTrue("TV 直播频道列表走长按 OK", hub.contains("tvLongPressOkFavorite(onClick, onFavorite)"))
        assertTrue("TV 播放器频道抽屉走长按 OK", livePlayer.contains("tvLongPressOkFavorite(onClick, onStar)"))
        assertTrue("TV 频道行隐藏触摸星形按钮", hub.contains("if (!isTv) Icon(if (favorite) Icons.Rounded.Star") && livePlayer.contains("if (!isTv) PlainIconButton(if (starred)"))
    }

    @Test
    fun tvHidesAllPhoneBackTriangles() {
        assertTrue("BackButton 统一 TV 门控", design.contains("fun BackButton(") && design.contains("if (LocalTvMode.current) return"))
        assertTrue("TV 播放器顶栏不再包含返回三角", !playerTv.contains("ArrowBackIos"))
        assertTrue("详情页 TV 隐藏返回三角", detail.contains("if (!isTvDetail) GlassIconButton("))
        assertTrue("搜索页 TV 隐藏返回三角", search.contains("if (onBack != null && !isTv) {"))
        assertTrue("漫画页面已删除", !java.io.File("android/app/src/main/java/app/iduanju/manga").exists())
    }

    @Test
    fun removedBackFocusDoesNotLeaveDeadFocusLinks() {
        assertTrue("TVBox 配置页不再绑定返回请求器", !config.contains("val backFocus = remember { FocusRequester() }"))
        assertTrue("TVBox 配置扫码入口不再向上指向返回键", !config.contains("up = backFocus"))
        assertTrue("WebDAV 页不再绑定返回请求器", !webdav.contains("val backFocus = remember { FocusRequester() }"))
        assertTrue("WebDAV 服务器入口不再向上指向返回键", !webdav.contains("up = backFocus"))
        assertTrue("WebDAV TV 首焦点落在服务器配置", webdav.contains("tvInitialFocus = if (remoteWebDav) serverFocus else null"))
        assertTrue("片源管理不再绑定返回请求器", !sources.contains("val backFocus = remember { FocusRequester() }"))
        assertTrue("片源管理 TV 首焦点落在插件管理", sources.contains("tvInitialFocus = if (isTv) pluginFocus else null"))
    }
}
