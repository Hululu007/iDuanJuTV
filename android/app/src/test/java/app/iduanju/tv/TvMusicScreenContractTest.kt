package app.iduanju.tv

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * TV 音乐页焦点契约：
 * - 所有可聚焦节点必须走全工程唯一的一套 [tvFocusHighlight] + [tvRemoteClick]（不自造焦点环、不自造确认键）；
 * - 方向规则必须写在 focusable 之前，否则规则会挂到高亮节点而不是真正的焦点目标；
 * - 请求器不能复用：同一 FocusRequester 绑两个节点会导致焦点目标不确定（WebDAV 页面踩过的坑）；
 * - 音乐对象必须惰性，进入页面之前不得创建 ExoPlayer（启动性能约束）。
 */
class TvMusicScreenContractTest {

    private val path = "android/app/src/main/java/app/iduanju/ui/music/MusicTvScreen.kt"
    private val screen = TvRepo.read(path)

    @Test
    fun focusRingAndConfirmComeFromSharedComponents() {
        assertTrue("必须使用共享焦点环", screen.contains(".tvFocusHighlight("))
        assertTrue("必须使用共享遥控确认（含 280ms 防抖）", screen.contains(".tvRemoteClick("))
        assertTrue("不得自造焦点环", !screen.contains("drawRoundRect("))
        // onFocusChanged 只允许榜单卡「焦点即选中」一处观察，不绘制焦点环。
        assertTrue("onFocusChanged 只许榜单卡选中观察", Regex("\\.onFocusChanged \\{" ).findAll(screen).count() == 1)
        assertTrue("不得自造确认键拦截", Regex("KEYCODE_DPAD_CENTER").findAll(screen).count() == 0)
    }

    @Test
    fun directionRulesPrecedeFocusable() {
        // 榜单卡：focusRequester → focusProperties → onFocusChanged → tvFocusHighlight → tvRemoteClick。
        val src = screen.replace("\r\n", "\n")
        val start = src.indexOf("private fun ChartCard(")
        val end = src.indexOf(".tvRemoteClick(onClick = onClick)", start)
        assertTrue("榜单卡必须存在", start >= 0 && end > start)
        val chain = src.substring(start, end)
        assertTrue("方向规则必须在焦点节点之前", chain.indexOf(".focusProperties {") in 0 until chain.indexOf(".tvFocusHighlight("))
        assertTrue("焦点环必须在焦点节点之前", chain.indexOf(".tvFocusHighlight(") > chain.indexOf(".onFocusChanged"))
    }

    /** 修「焦点断链」：不得再有未挂节点的 firstRowFocus；下键目标必须走已组合节点兜底。 */
    @Test
    fun noDeadFocusTargets() {
        assertTrue("firstRowFocus 断链请求器必须删除", !screen.contains("val firstRowFocus"))
        assertTrue("榜单整行单焦点必须删除", !screen.contains("chartRowFocus"))
        assertTrue("页签下键走 tabDownFocus", screen.contains("down = tabDownFocus()"))
        assertTrue("空列表下键退迷你条", screen.contains("if (currentTracks().isNotEmpty()) listFocus else miniPlayFocus"))
        assertTrue("歌单页签下键进歌单行", screen.contains("MusicTab.Playlists -> if (store.playlists.isNotEmpty()) playlistRowFocus"))
    }

    /** 榜单卡片化 + 曲目名次/音质/来源标 + 双列网格。 */
    @Test
    fun chartCardsAndTrackBadges() {
        assertTrue("榜单逐卡焦点", screen.contains("focus = chartFocusOf(chart.id)"))
        assertTrue("榜单横向滚动跟随", screen.contains("LazyRow("))
        assertTrue("卡片显示来源与首数", screen.contains("chart.displaySourceLabel") && screen.contains("chart.tracks.size"))
        assertTrue("卡片显示封面", screen.contains("chart.coverURLs"))
        assertTrue("选中态填充+描边+加粗", screen.contains("c.accentSoft") && screen.contains("c.accentLine"))
        assertTrue("曲目双列网格", screen.contains("GridCells.Fixed(2)"))
        assertTrue("名次前三高亮", screen.contains("rank <= 3") && screen.contains("c.accentWarm"))
        assertTrue("音质标", screen.contains("track.qualityLabel"))
        assertTrue("来源标", screen.contains("track.sourceDisplayLabel"))
    }

    @Test
    fun everyFocusRequesterIsDistinct() {
        val declared = Regex("""val (\w+)(?:Focus)? = remember \{ FocusRequester\(\) \}""").findAll(screen).map { it.groupValues[1] }.toList()
        assertTrue("必须声明多个独立请求器", declared.size >= 7)
        // 每个节点只能绑一个请求器；同名请求器出现在两处 .focusRequester() 就是复用。
        for (name in declared) {
            val uses = Regex("""\.focusRequester\($name\)""").findAll(screen).count()
            assertTrue("请求器 $name 被绑定到 $uses 个节点（只允许 1 个）", uses <= 1)
        }
    }

    @Test
    fun initialFocusLandsOnFirstTab() {
        // 第 4 批：改为等页签挂载后请求（内部 runCatching），不再 6 次 × 120ms 盲重试。
        assertTrue("进入页面焦点必须落到第一个页签", screen.contains("landing.await(\"music:tab0\", tabFocus[0])"))
        assertTrue("首个页签必须登记挂载 key",
            screen.contains("tvFocusMount(if (i == 0) \"music:tab0\"") && screen.contains("tabFocus[i])"))
    }

    @Test
    fun backKeyReturnsHomeInsteadOfExiting() {
        val root = TvRepo.read("android/app/src/main/java/app/iduanju/ui/RootScreen.kt")
        assertTrue("音乐页返回必须回首页", root.contains("if (nav.currentBackStackEntry?.destination?.route == \"music\") goHome()"))
    }

    @Test
    fun musicObjectsStayLazy() {
        val app = TvRepo.read("android/app/src/main/java/app/iduanju/IdjApp.kt")
        // 委托放在私有字段上（退出清理要用 isInitialized 只读探测），属性仍必须是 by 委托。
        assertTrue("musicStore 委托必须惰性", app.contains("private val musicStoreDelegate = lazy(LazyThreadSafetyMode.SYNCHRONIZED)"))
        assertTrue("musicStore 属性必须走委托", app.contains("val musicStore: app.iduanju.music.MusicStore by musicStoreDelegate"))
        assertTrue("musicPlayer 委托必须惰性", app.contains("private val musicPlayerDelegate = lazy(LazyThreadSafetyMode.SYNCHRONIZED)"))
        assertTrue("musicPlayer 属性必须走委托", app.contains("val musicPlayer: app.iduanju.music.MusicPlayerController by musicPlayerDelegate"))
        assertTrue("页面内只在进入时 remember 一次", screen.contains("val player = remember { ia.musicPlayer }"))
    }

    @Test
    fun listImagesUseAdaptivePosterImage() {
        assertTrue("封面必须走设备档位采样入口", screen.contains("AdaptivePosterImage("))
        assertTrue("不得直接用 AsyncImage 绕开采样策略", !screen.contains("AsyncImage("))
    }

    // ── 退出 App 必须停音乐 ────────────────────────────────────────────────────────────────

    @Test
    fun exitStopsMusicPlayback() {
        val main = TvRepo.read("android/app/src/main/java/app/iduanju/MainActivity.kt")
        assertTrue("退出（isFinishing 且非配置变更）必须收播放会话", main.contains("if (isFinishing && !isChangingConfigurations) stopMusicForExit()"))
        assertTrue("onDestroy 也要兜底", main.contains("override fun onDestroy()"))
        assertTrue("不能无条件构造音乐栈", main.contains("if (!app.musicStackInitialized) return"))
        val controller = TvRepo.read("android/app/src/main/java/app/iduanju/music/MusicPlayerController.kt")
        val body = TvRepo.methodBody(controller, "fun shutdown()")
        assertTrue("必须停前台服务", body.contains("stopService(Intent(appCtx, MusicPlaybackService::class.java))"))
        assertTrue("必须释放 ExoPlayer", body.contains("exo?.release()"))
        assertTrue("必须让出音频焦点", body.contains("release(AppAudioArbiter.Owner.MUSIC)"))
        assertTrue("必须清空当前曲目（避免回来时显示旧状态）", body.contains("currentTrack = null"))
    }

    @Test
    fun exitProbeNeverBuildsMusicStack() {
        val app = TvRepo.read("android/app/src/main/java/app/iduanju/IdjApp.kt")
        assertTrue("探测必须走 lazy 委托的 isInitialized()", app.contains("musicStoreDelegate.isInitialized() && musicPlayerDelegate.isInitialized()"))
        assertTrue("探测不得解引用 lazy 属性本身（会触发构造）", !app.contains("get() = musicStore !="))
    }

    // ── 发现页：榜单 + 搜索同一行 ───────────────────────────────────────────────────────────

    @Test
    fun discoverRowHostsSearchAndScan() {
        assertTrue("榜单行必须有搜索框", screen.contains(".focusRequester(searchFocus)"))
        assertTrue("榜单行必须有扫码入口", screen.contains(".focusRequester(qrFocus)"))
        assertTrue("搜索框与扫码必须复用 QrSearchServer（与全局搜索同一套扫码协议）", screen.contains("app.iduanju.ui.search.QrSearchServer()"))
        assertTrue("推送后自动关闭窗口并直接出结果", screen.contains("onPush = { q -> qrSearch = null; submitSearch(q) }"))
        assertTrue("搜索结果优先于榜单", screen.contains("MusicTab.Discover -> searchResults"))
        assertTrue("必须有清除搜索的入口", screen.contains(".focusRequester(clearFocus)"))
    }

    @Test
    fun discoverRowKeepsPerChartFocusTargets() {
        // 榜单逐榜一个焦点目标（旧整行单焦点左右盲切已修），末页签右键仍直达搜索框。
        assertTrue("逐榜请求器", screen.contains("val chartFocus = remember { mutableStateMapOf<String, FocusRequester>() }"))
        assertTrue("焦点即选中", screen.contains("onFocused = { if (chart.id != selectedChartId) selectChart(chart.id) }"))
        assertTrue("末页签右键必须交给搜索框", screen.contains("right = if (i < tabFocus.lastIndex) tabFocus[i + 1] else searchFocus"))
    }

    /** 搜索框必须与三个页签在同一排，而不是只挂在「发现」分支里。 */
    @Test
    fun searchRowIsSharedByAllThreeTabs() {
        val src = screen.replace("\r\n", "\n")
        // 页签行 = 「发现 / 我的收藏 / 最近播放」+ 行尾搜索框 + 扫码，图上红圈就是这里。
        val rowStart = src.indexOf("// ── 页签行：发现 / 我的收藏 / 最近播放 + 行尾音乐搜索")
        val rowEnd = src.indexOf("// ── 榜单行", rowStart)
        assertTrue("页签行必须存在", rowStart >= 0 && rowEnd > rowStart)
        val row = src.substring(rowStart, rowEnd)
        assertTrue("搜索框必须在页签行内", row.contains(".focusRequester(searchFocus)"))
        assertTrue("扫码入口必须在页签行内", row.contains(".focusRequester(qrFocus)"))
        assertTrue("清除键也必须在页签行内", row.contains(".focusRequester(clearFocus)"))
        assertTrue("搜索区必须推到行尾", row.contains("Spacer(Modifier.weight(1f))"))
        assertTrue("页签行不得按页签条件隐藏搜索", !row.contains("if (tab == MusicTab.Discover) {"))
    }

    /** 最后一个页签的右键必须直达搜索框，不能跳过或停在原地。 */
    @Test
    fun lastTabRightMovesToSearch() {
        val src = screen.replace("\r\n", "\n")
        assertTrue(
            "末页签右键必须交给 searchFocus",
            src.contains("right = if (i < tabFocus.lastIndex) tabFocus[i + 1] else searchFocus"),
        )
    }

    /** 榜单行独立成行，只属于「发现」，卡片「上」键回搜索框、「下」键进曲目。 */
    @Test
    fun chartRowIsBelowTabsAndOwnedByDiscover() {
        val src = screen.replace("\r\n", "\n")
        val start = src.indexOf("// ── 榜单行（仅「发现」）")
        val end = src.indexOf("// ── 歌单选择行", start)
        assertTrue("榜单行必须存在", start >= 0 && end > start)
        val row = src.substring(start, end)
        assertTrue("榜单行只属于发现页签", row.contains("if (tab == MusicTab.Discover) {"))
        assertTrue("榜单卡上回搜索框", row.contains("focusUp = searchFocus"))
        assertTrue("榜单卡下进曲目首行/迷你条", row.contains("focusDown = listOrMiniFocus()"))
        assertTrue("首卡左回私人 FM", row.contains("focusLeft = if (i == 0) quickFmFocus else null"))
    }

    // ── P2：设置页 / 每日推荐 / 私人 FM / 自动更新 ──────────────────────────────────────────

    @Test
    fun settingsEntrySitsInTopBarNotInTabRow() {
        val src = screen.replace("\r\n", "\n")
        val topStart = src.indexOf("// ── 顶部栏")
        val tabStart = src.indexOf("// ── 页签行")
        assertTrue("顶部栏必须存在", topStart >= 0 && tabStart > topStart)
        val top = src.substring(topStart, tabStart)
        assertTrue("设置入口在顶部栏", top.contains(".focusRequester(settingsFocus)"))
        assertTrue("设置入口打开设置页", top.contains("showSettings = true"))
        // TV 版不保留「刷新榜单」按钮：顶部栏只剩「返回 ↔ 设置」。
        assertTrue("顶部栏不得出现刷新图标", !top.contains("Refresh") && !top.contains("refreshFocus"))
        val tab = src.substring(tabStart, src.indexOf("// ── 榜单行", tabStart))
        assertTrue("页签行不得再塞设置按钮", !tab.contains(".focusRequester(settingsFocus)"))
        assertTrue("页签「上」统一回设置键", tab.contains("up = settingsFocus"))
        assertTrue("搜索区「上」必须回设置键", tab.contains("up = settingsFocus"))
        assertTrue("不得残留刷新请求器", !screen.contains("refreshFocus"))
    }

    /** TV 版统一清除「刷新」图标：音乐页顶部栏不出现转圈刷新。 */
    @Test
    fun noRefreshIconInMusicScreen() {
        assertTrue("音乐页不得出现 Refresh 图标", !screen.contains("Icons.Filled.Refresh"))
    }

    @Test
    fun musicSettingsDialogCoversP2Scope() {
        val src = screen.replace("\r\n", "\n")
        val start = src.indexOf("private fun MusicTvSettingsDialog(")
        assertTrue("设置页必须存在", start >= 0)
        val body = src.substring(start)
        assertTrue("音乐设置不再单独设订阅入口", !body.contains("添加音乐订阅"))
        assertTrue("音乐设置不再单独检查更新", !body.contains("autoUpdateMusicPlugins"))
        assertTrue("空音源指向插件管理统一订阅", body.contains("idj 插件订阅里安装音乐插件"))
        assertTrue("已安装插件扫码登录", body.contains("PluginLoginDialog("))
        assertTrue("均衡器", body.contains("fx.pick(preset)"))
        assertTrue("睡眠定时", body.contains("setSleepTimer("))
        assertTrue("不得在设置页自造焦点环", !body.contains("onFocusChanged"))
    }

    @Test
    fun dailyAndFmChipsFeedTheSameList() {
        assertTrue("每日推荐入口", screen.contains("MusicProviderHub.fetchDailyRecommendations("))
        assertTrue("私人 FM 入口", screen.contains("MusicProviderHub.fetchPersonalFM("))
        assertTrue("推荐优先于榜单", screen.contains("dailyTracks.takeIf { it.isNotEmpty() }"))
        assertTrue("选榜要清掉推荐占用", screen.contains("fun selectChart(id: String)"))
    }

    @Test
    fun musicSubscriptionUnifiedInPluginManagement() {
        assertTrue("音乐页不再单独检查订阅更新", !screen.contains("autoUpdateMusicPluginsOnStart"))
        val plugin = TvRepo.read("android/app/src/main/java/app/iduanju/plugin/PluginStore.kt")
        assertTrue("音乐专用更新函数已删除", !plugin.contains("fun autoUpdateMusicPlugins()"))
        assertTrue("统一订阅自动更新覆盖音乐", plugin.contains("fun autoUpdateInstalledFromSubscriptions()"))
        assertTrue("启动统一自动更新", plugin.contains("scheduleAutoUpdateOnStart()"))
    }
}
