package app.iduanju.tv

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 任务1 契约：TV 版插件页遥控可操作、设置子页有初始焦点。
 * 所有 TV 行为必须以 LocalTvMode 门控（硬规定：手机/平板不改）。
 */
class TvPluginRemoteContractTest {
    private val glassControls = TvRepo.read("android/app/src/main/java/app/iduanju/ui/components/GlassControls.kt")
    private val plugins = TvRepo.read("android/app/src/main/java/app/iduanju/ui/profile/PluginsScreen.kt")
    private val kit = TvRepo.read("android/app/src/main/java/app/iduanju/ui/profile/SettingsKit.kt")
    private val overlays = TvRepo.read("android/app/src/main/java/app/iduanju/ui/components/GlassOverlays.kt")
    private val design = TvRepo.read("android/app/src/main/java/app/iduanju/ui/components/DesignKit.kt")

    /** 开关的 toggleable 分支必须有 tvFocusHighlight，且环在 toggleable 之前。 */
    @Test
    fun glassSwitch_toggleableBranchHasFocusRing() {
        val body = TvRepo.methodBody(glassControls, "fun GlassSwitch(")
        val ring = body.indexOf("tvFocusHighlight")
        val tog = body.indexOf(".toggleable")
        assertTrue("GlassSwitch 缺少 tvFocusHighlight", ring >= 0)
        assertTrue("焦点环必须在 toggleable 之前", ring in 0 until tog)
    }

    @Test
    fun glassCheckbox_toggleableBranchHasFocusRing() {
        val body = TvRepo.methodBody(glassControls, "fun GlassCheckbox(")
        val ring = body.indexOf("tvFocusHighlight")
        val tog = body.indexOf(".toggleable")
        assertTrue("GlassCheckbox 缺少 tvFocusHighlight", ring >= 0)
        assertTrue("焦点环必须在 toggleable 之前", ring in 0 until tog)
    }

    /** SourceRow：TV 下整行 rowClick 开关 + 菜单键删除；开关 TV 只绘制（不抢占焦点）。 */
    @Test
    fun sourceRow_tvWholeRowIsFocusable() {
        val body = TvRepo.methodBody(plugins, "private fun SourceRow")
        assertTrue("SourceRow 缺少 TV 门控 rowClick", body.contains("if (isTv) Modifier.tvLongPressKey"))
        assertTrue("SourceRow 缺少 rowClick", body.contains(".rowClick { onToggle(!on) }"))
        assertTrue("TV 下开关应只绘制", body.contains("if (isTv) GlassSwitch(on, null"))
        // 手机端保持原交互：onToggle 仍传给开关（else 分支）。
        assertTrue("手机端开关仍需 onToggle", body.contains("else GlassSwitch(on, onToggle, label = title)"))
    }

    /** EntryRow：TV 下有动作的整行可点（安装/更新/进设置）。 */
    @Test
    fun entryRow_tvRowClickWhenActionExists() {
        val body = TvRepo.methodBody(plugins, "private fun EntryRow")
        assertTrue("EntryRow 缺少 TV 门控行点击", body.contains(".rowClick(onClick = onAction)"))
    }

    @Test
    fun rowClick_tvAddsRealFocusableTarget() {
        val row = TvRepo.methodBody(design, "fun Modifier.rowClick(")
        assertTrue("TV 行使用自定义单一确认焦点节点", row.contains(".tvRemoteClick(enabled = enabled"))
    }

    @Test
    fun tvRemoteActivationUsesTheFocusedTarget() {
        val helper = TvRepo.methodBody(design, "fun Modifier.tvRemoteClick(")
        // 方向规则绑定在 focusable 之前，因此这里断言「焦点节点仍然由 focusable 创建」而不是固定参数写法。
        assertTrue(helper.contains(".focusable(enabled = enabled)"))
        assertTrue(helper.contains("KEYCODE_DPAD_CENTER"))
        assertTrue(helper.contains("KEYCODE_ENTER"))
        assertTrue(helper.contains("onClick()"))
        assertTrue(helper.contains("if (!tv) return@composed clickable"))
    }

    @Test
    fun pluginPage_hasGroupScopedFocusChain() {
        assertTrue(plugins.contains("tvBack = remember { FocusRequester() }"))
        assertTrue(plugins.contains("tvUrl = remember { FocusRequester() }"))
        assertTrue(plugins.contains("tvFile = remember { FocusRequester() }"))
        assertTrue(plugins.contains("tvRefresh = remember { FocusRequester() }"))
        assertTrue(plugins.contains("tvReload = remember { FocusRequester() }"))
        assertTrue(plugins.contains("tvSubscription = remember { FocusRequester() }"))
        assertTrue(plugins.contains("tvCmsAdd = remember { FocusRequester() }"))
        assertTrue("同组内的添加动作串成一条链", plugins.contains("val tvAddChain = remember { listOf(tvUrl, tvFile, tvRefresh, tvReload) }"))
        assertTrue(plugins.contains("chainNeighbor(tvAddChain, tvUrl, +1)"))
        assertTrue(plugins.contains("chainNeighbor(tvAddChain, tvRefresh, +1)"))
        assertTrue("跨分组不得使用全局环形链", !plugins.contains("tvFocusChain"))
        assertTrue("初始焦点直接进入第一个可操作项", plugins.contains("tvInitialFocus = if (isTv) tvFirst else null"))
        assertTrue("返回键不显式指向列表末尾", plugins.contains("tvBackUp = null, tvBackDown = null"))
        assertTrue("订阅删除按钮必须加入焦点图", plugins.contains("val deleteFocus = subscriptionFocus[deleteKey]"))
        assertTrue("订阅全部安装必须加入焦点图", plugins.contains("val allFocus = subscriptionFocus"))
        assertTrue("每条订阅插件安装项必须有焦点请求器", plugins.contains("val focus = subscriptionFocus"))
        assertTrue(plugins.contains("tvBottomInset = if (isTv) 54.dp else 0.dp"))
    }

    /** 设置子页：TV 下初始焦点落在页面传的内容首项（返回键在 TV 不渲染，不能当落点）。 */
    @Test
    fun subPage_tvInitialFocusOnBackButton() {
        val body = TvRepo.methodBody(kit, "internal fun SubPage(")
        assertTrue("SubPage 缺少 LocalTvMode", body.contains("LocalTvMode.current"))
        assertTrue("SubPage 缺少 FocusRequester", body.contains("FocusRequester()"))
        // 第 4 批：改为「等节点挂载再请求」，替代 delay(160) 盲请求；门控与单次请求语义不变。
        assertTrue("SubPage 缺少 LaunchedEffect 初始聚焦", body.contains("landing.await(initialKey, initialFocus)"))
        assertTrue("初始焦点必须 TV 门控且成对传 key", body.contains("if (!isTv || initialFocus == null || initialKey == null) return@LaunchedEffect"))
        // 返回键在 SubPageHeader 里（同文件另一个 composable），不在 SubPage 函数体内。
        assertTrue("返回键必须登记挂载 key", kit.contains("Modifier.tvFocusMount(\"settings:back\", tvFocus)"))
    }


    @Test
    fun urlDialog_tvAllControlsAreFocusableAndScannerPrefillsUrl() {
        val input = TvRepo.methodBody(plugins, "private fun InputDialog(")
        assertTrue("输入框 TV 焦点", input.contains("focusRequester(inputFocus)"))
        assertTrue("扫码按钮 TV 焦点", input.contains("focusRequester(scanFocus)"))
        assertTrue("取消动作 TV 焦点", input.contains("focusRequester = if (isTv) cancelFocus else null"))
        assertTrue("添加动作 TV 焦点", input.contains("focusRequester = if (isTv) addFocus else null"))
        assertTrue("回填后焦点直接进入添加确认", input.contains("if (initialText.isNotBlank()) addFocus else inputFocus"))
        assertTrue("TV 扫码复用 TVBox 局域网推送服务器", plugins.contains("qrImport = QrImportServer()"))
        assertTrue("只有 TV 显示扫码", input.contains("if (isTv) PlainIconButton"))
        assertTrue("TV 粘贴插件入口隐藏", plugins.contains("if (!isTv) {"))
        assertTrue("推送后立即关闭扫码窗口", plugins.contains("qrImport = null; qrReturnDialog = null; qrNotice = null"))
        assertTrue("推送后自动执行导入", plugins.contains("run { describe(store.interpret(value)) }"))
        assertTrue("推送到的采集接口地址直接添加", plugins.contains("cms.add(host, value, false)"))
    }

    @Test
    fun subscriptionActions_areSeparateSingleClickTargets() {
        val source = plugins
        assertTrue("删除订阅按钮可聚焦", source.contains("Modifier.focusRequester(deleteFocus)"))
        assertTrue("删除按钮方向交给默认空间搜索", source.contains("focusUp = null"))
        assertTrue("全部安装动作可聚焦", source.contains("Modifier.focusRequester(allFocus)"))
        assertTrue("安装条目使用焦点请求器", source.contains("focusRequester = if (isTv && action != null) focus else null"))
        val entry = TvRepo.methodBody(source, "private fun EntryRow(")
        assertTrue("TV 行使用单一点击入口", entry.contains(".rowClick(onClick = onAction)"))
        assertTrue("TV 避免重复的内层按钮", entry.contains("if (isTv) Text(action"))
    }

    @Test
    fun sourcesPage_allInteractiveControlsUseFocusablePrimitives() {
        val sources = TvRepo.read("android/app/src/main/java/app/iduanju/ui/profile/SourcesScreen.kt")
        assertTrue("TV 片源管理 slider 必须实际可聚焦", TvRepo.read("android/app/src/main/java/app/iduanju/ui/components/GlassControls.kt").contains("LocalTvMode.current && enabled) Modifier.tvFocusHighlight(radius = 14.dp).focusable()"))
        assertTrue("TV slider 接收方向键调整", TvRepo.read("android/app/src/main/java/app/iduanju/ui/components/GlassControls.kt").contains("Key.DirectionLeft -> (value - step)"))
        assertTrue("片源管理所有行均使用可聚焦 LinkRow/SwitchRow", sources.contains("LinkRow") && sources.contains("SwitchRow"))
        assertTrue("片源管理通过 SettingsKit 统一门控 TV 焦点", sources.contains("LocalTvMode.current"))
    }

    @Test
    fun sourcesPage_explicitTvFocusChainCoversSectionsAndSlider() {
        val sources = TvRepo.read("android/app/src/main/java/app/iduanju/ui/profile/SourcesScreen.kt")
        assertTrue("TV 片源管理首焦点落在插件管理行", sources.contains("tvInitialFocus = if (isTv) pluginFocus else null"))
        assertTrue(sources.contains("focusDown = if (isTv) adultFocus else null"))
        assertTrue(sources.contains("focusDown = if (isTv) adFocus else null"))
        assertTrue(sources.contains("focusDown = if (isTv) prefetchFocus else null"))
        assertTrue(sources.contains("focusDown = if (isTv) cacheFocus else null"))
        // 滑块的方向规则由 GlassSlider 的 focusUp/focusDown 参数承载，不再写在控件外。
        assertTrue(sources.contains("Modifier.focusRequester(cacheFocus)"))
        assertTrue("滑块向下不再指向被 TV 隐藏的返回键", sources.contains("focusDown = null"))
        assertTrue(sources.contains("LocalTvMode.current"))
    }

    @Test
    fun backButton_passesModifierForFocusRequester() {
        assertTrue("BackButton 需要透传 modifier", design.contains("fun BackButton(tone: Tone = Tone.Glass, modifier: Modifier = Modifier, onClick: () -> Unit)"))
        assertTrue("TV 版 BackButton 必须整体隐藏", design.contains("if (LocalTvMode.current) return"))
        assertTrue("手机端 BackButton 仍使用返回三角", design.contains("RoundIconButton(Icons.AutoMirrored.Rounded.ArrowBackIos, \"返回\", tone, modifier = modifier)"))
        // modifier 必须在 pressClick 之前，focusRequester 才能挂到焦点目标。
        val body = TvRepo.methodBody(design, "fun RoundIconButton(")
        val m = body.indexOf("modifier.size(size)")
        val pc = body.indexOf(".pressClick(")
        assertTrue("RoundIconButton 缺少 modifier 参数使用", m >= 0)
        assertTrue("modifier 必须在 pressClick 之前", m in 0 until pc)
    }

    /** 对话框：打开后初始焦点落在第一个动作按钮（否则遥控按方向键无处落点）。 */
    @Test
    fun dialogActions_tvInitialFocus() {
        val body = TvRepo.methodBody(overlays, "private fun DialogActions")
        assertTrue("DialogActions 缺少 LocalTvMode", body.contains("LocalTvMode.current"))
        assertTrue("DialogActions 缺少 FocusRequester", body.contains("FocusRequester()"))
        // 第 4 批：等动作按钮挂载后再请求，不再 delay(120) 盲请求。
        assertTrue("DialogActions 缺少初始聚焦", body.contains("landing.await(key, target, timeoutMs = 800)"))
        assertTrue("初始目标仍是调用方指定 / 首个动作", body.contains("val target = initialFocusRequester ?: actions.first().focusRequester ?: tvFocus"))
        assertTrue("动作按钮必须登记挂载 key", body.contains("Modifier.tvFocusMount(\"dialog:action:") && body.contains(".focusRequester(requester)"))
        assertTrue("按钮要挂 focusRequester", body.contains("modFor(a)"))
    }
}
