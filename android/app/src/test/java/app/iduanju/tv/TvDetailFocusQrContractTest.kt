package app.iduanju.tv

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 本轮（第 5 批）契约：
 * 1. 进详情页时遥控焦点落在第一集 / 上次播放的集；
 * 2. TVBox 配置页在电视上去掉「粘贴内容」；
 * 3. 所有扫码导入推送后自动关闭窗口并自动执行，无需再按确认；
 * 4. 电视启动不再被 TVBox 引擎与插件自动更新拖慢。
 */
class TvDetailFocusQrContractTest {
    private val detail = TvRepo.read("android/app/src/main/java/app/iduanju/ui/detail/DetailScreen.kt")
    private val grid = TvRepo.read("android/app/src/main/java/app/iduanju/ui/components/EpisodeGrid.kt")
    private val config = TvRepo.read("android/app/src/main/java/app/iduanju/tvbox/TVBoxConfigScreen.kt")
    private val qr = TvRepo.read("android/app/src/main/java/app/iduanju/tvbox/QrImport.kt")
    private val plugins = TvRepo.read("android/app/src/main/java/app/iduanju/ui/profile/PluginsScreen.kt")
    private val root = TvRepo.read("android/app/src/main/java/app/iduanju/ui/RootScreen.kt")
    private val store = TvRepo.read("android/app/src/main/java/app/iduanju/plugin/PluginStore.kt")
    private val tvboxStore = TvRepo.read("android/app/src/main/java/app/iduanju/tvbox/TVBoxStore.kt")

    @Test
    fun episodeCell_acceptsFocusRequesterBeforePressClick() {
        val rows = TvRepo.methodBody(grid, "fun EpisodeRows(")
        assertTrue("选集网格要能接收焦点请求器", rows.contains("focusRequester: FocusRequester? = null"))
        assertTrue("只给目标格子挂请求器", rows.contains("focusIndex == i") && rows.contains("Modifier.focusRequester(focusRequester)"))
        assertTrue("请求器必须在 pressClick 之前", rows.contains(".then(focusMod)"))
    }

    @Test
    fun detailPage_tvFocusOnFirstOrResumeEpisode() {
        assertTrue("详情页创建选集焦点请求器", detail.contains("val episodeFocus = remember(seriesId) { FocusRequester() }"))
        assertTrue("有历史就用历史集，否则第一集", detail.contains("resume?.episodeIndex?.takeIf { it in eps.indices } ?: eps.indices.firstOrNull()"))
        assertTrue("只在 TV 请求一次", detail.contains("if (!isTvDetail || episodeFocusClaimed || eps.isEmpty() || d == null)"))
        assertTrue("请求焦点", detail.contains("episodeFocus.requestFocus()"))
        assertTrue("手机 / 平板不传请求器", detail.contains("episodeFocus = if (isTvDetail) episodeFocus else null"))
        assertTrue("直播频道同样处理", TvRepo.methodBody(detail, "private fun ChannelSection(").contains("focusIndex = focusTarget"))
    }

    @Test
    fun tvboxConfig_hidesPasteOnTv() {
        assertTrue("TVBox 配置页读取 TV 模式", config.contains("val isTv = LocalTvMode.current"))
        assertTrue("电视上不显示粘贴入口", config.contains("if (!isTv) CapsuleButton(\"粘贴内容\""))
        assertTrue("粘贴对话框同样只在非 TV 打开", config.contains("if (pasting && !isTv)"))
    }

    @Test
    fun tvboxConfig_focusStartsAtQrAndLinksImportActions() {
        assertTrue("TVBox 配置页必须为扫码入口创建请求器", config.contains("val qrFocus = remember { FocusRequester() }"))
        assertTrue("TVBox 配置页进入后首焦点必须落到扫码导入", config.contains("qrFocus.requestFocus()"))
        assertTrue("扫码窗口关闭后必须恢复扫码入口焦点", config.contains("LaunchedEffect(isTv, qr)"))
        assertTrue("返回键向下必须到扫码导入", config.contains("focusProperties { down = qrFocus }"))
        assertTrue("扫码入口必须连接本地文件", config.contains("right = fileFocus"))
        assertTrue("本地文件必须能返回扫码入口", config.contains("left = qrFocus"))
    }

    @Test
    fun qrImport_pushAutoClosesAndExecutes() {
        assertTrue("TVBox 扫码推送后立刻关闭窗口", config.contains("if (t.isNotEmpty())") && config.contains("qr = null"))
        assertTrue("TVBox 推送内容自动导入", config.contains("run(\"正在导入推送的内容…\""))
        assertTrue("插件扫码推送后立刻关闭窗口", plugins.contains("qrImport = null; qrReturnDialog = null; qrNotice = null"))
        assertTrue("插件扫码推送后自动导入", plugins.contains("run { describe(store.interpret(value)) }"))
        assertTrue("手机页说明自动导入", qr.contains("无需在电视上再按确认"))
        assertTrue("推送完成页说明自动导入", qr.contains("扫码窗口会自动关闭"))
    }

    @Test
    fun startup_tvboxAndPluginUpdateStayOffFirstFrame() {
        assertTrue("首页只读状态文件", root.contains("TVBoxStore.peekHasConfigs(appInstance)"))
        assertTrue("TVBox 引擎延迟到进入页面之后", root.contains("route == \"tvbox\" && hasTvbox && appInstance.tvboxOrNull == null"))
        assertTrue("TVBox 状态探测不启动引擎", tvboxStore.contains("fun peekHasConfigs(ctx: Context): Boolean"))
        assertTrue("预热与缓存清理推迟", tvboxStore.contains("delay(2_500)"))
        // P2-C：延迟改为按设备档位（低端 45s / 中端 30s / 高端 20s），仍必须在后台让出首屏。
        assertTrue("插件自动更新让出启动带宽", store.contains("Thread.sleep(delayMs)") && store.contains("45_000L") && store.contains("20_000L"))
        assertTrue("封面图片策略不再启动 QuickJS", store.contains("manifestOf(id)?.let") && store.contains("private fun manifestOf(id: String)"))
    }
}
