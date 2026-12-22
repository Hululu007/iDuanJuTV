package app.iduanju.ui.profile

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.focusable
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.iduanju.IdjApp
import app.iduanju.ui.LocalNavigate
import app.iduanju.ui.components.LocalTvMode
import app.iduanju.ui.components.GlassConfirm
import app.iduanju.ui.components.GlassSlider
import app.iduanju.ui.theme.IdjThemeColors
import kotlin.math.roundToInt

/**
 * iOS SourcesView (我的 → 片源管理): 内置 sources, adult gate (with 18+ confirmation), 插件与采集站 link,
 * playback options. The 红果 device override is an advanced option, folded at the bottom.
 */
@Composable
fun SourcesScreen(onBack: () -> Unit) {
    val c = IdjThemeColors
    val ia = IdjApp.instance
    val go = LocalNavigate.current
    var confirmAdult by remember { mutableStateOf(false) }
    var adStrip by remember { mutableStateOf(app.iduanju.core.hls.HLSAdFilter.enabled) }
    var prefetch by remember { mutableStateOf(ia.settings.prefetchEnabled) }
    var cacheMB by remember { mutableIntStateOf(ia.settings.playbackCacheMB) }
    var longPrefetchMB by remember { mutableIntStateOf(ia.settings.longVideoPrefetchMB) }
    var message by remember { mutableStateOf<String?>(null) }
    val adult = ia.cms.adultUnlocked
    val isTv = LocalTvMode.current
    val pluginFocus = remember { FocusRequester() }
    val filterFocus = remember { FocusRequester() }
    val adultFocus = remember { FocusRequester() }
    val adFocus = remember { FocusRequester() }
    val prefetchFocus = remember { FocusRequester() }
    val cacheFocus = remember { FocusRequester() }
    val longPrefetchFocus = remember { FocusRequester() }

    SettingsPage(
        "片源管理", onBack,
        tvInitialFocus = if (isTv) pluginFocus else null,
        tvInitialFocusKey = if (isTv) "sources:plugins" else null,
    ) {
        Group("插件与采集站") {
            LinkRow("插件管理", ProfileIcons.plugin, sub = "导入 .idjplugin 插件、订阅、苹果 CMS 采集站；成人插件在这里解锁后才显示",
                anchorKey = "sources:plugins",
                focusRequester = if (isTv) pluginFocus else null,
                focusDown = if (isTv) filterFocus else null) { go("plugins") }
        }
        if (isTv) {
            RowDivider()
            LinkRow("内容过滤词表", ProfileIcons.block, sub = "自定义过滤词；默认列表保持不变",
                focusRequester = filterFocus, focusUp = if (isTv) pluginFocus else null,
                focusDown = if (isTv) adultFocus else null) { go("content-filter") }
        }
        Group("成人内容（默认隐藏）", footer = "开启后，你自行导入的成人采集站 / 插件 / Telegram 频道 / 漫画插件才会显示；所有结果一律过滤未成年人与非自愿题材。") {
            SwitchRow("显示成人片源", ProfileIcons.film, "控制已导入的成人插件 / 频道 / 漫画 · 仅限年满 18 周岁", adult, onChange = {
                if (it) confirmAdult = true else { ia.cms.adultUnlocked = false; message = "已隐藏成人片源" }
            }, focusRequester = if (isTv) adultFocus else null, focusUp = if (isTv) filterFocus else null, focusDown = if (isTv) adFocus else null)
        }
        Group("播放设置") {
            SwitchRow("去广告", ProfileIcons.adblock, "去掉 HLS 片源里插播的广告片段（adjump、异域名短片段、重复片段）", adStrip, onChange = {
                adStrip = it; app.iduanju.core.hls.HLSAdFilter.enabled = it
                ia.settings.adStripEnabled = it
            }, focusRequester = if (isTv) adFocus else null, focusUp = if (isTv) adultFocus else null, focusDown = if (isTv) prefetchFocus else null)
            RowDivider()
            SwitchRow("预加载下一集", ProfileIcons.download, "播放时提前缓存下一集，可减少切集等待", prefetch,
                onChange = { prefetch = it; ia.settings.prefetchEnabled = it },
                focusRequester = if (isTv) prefetchFocus else null, focusUp = if (isTv) adFocus else null, focusDown = if (isTv) cacheFocus else null)
            RowDivider()
            Column(Modifier.fillMaxWidth().padding(horizontal = if (isTv) 18.dp else 14.dp, vertical = if (isTv) 14.dp else 0.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("播放缓存上限", color = c.text, fontSize = 16.sp, modifier = Modifier.weight(1f))
                    Text("${cacheMB} MB", color = c.secondary, fontSize = 14.sp)
                }
                GlassSlider(cacheMB.toFloat(), { cacheMB = (it / 100f).roundToInt() * 100 },
                    modifier = if (isTv) Modifier.focusRequester(cacheFocus) else Modifier,
                    focusUp = prefetchFocus.takeIf { isTv },
                    focusDown = longPrefetchFocus.takeIf { isTv },
                    valueRange = 100f..2000f, steps = 18,
                    onValueChangeFinished = { ia.settings.playbackCacheMB = cacheMB }, label = "播放缓存上限", valueText = { "${it.roundToInt()} MB" })
            }
            RowDivider()
            Column(Modifier.fillMaxWidth().padding(horizontal = if (isTv) 18.dp else 14.dp, vertical = if (isTv) 14.dp else 0.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("长视频预缓冲", color = c.text, fontSize = 16.sp, modifier = Modifier.weight(1f))
                    Text(app.iduanju.core.playback.PrefetchSettings.label(longPrefetchMB), color = c.secondary, fontSize = 14.sp)
                }
                val options = app.iduanju.core.playback.PrefetchSettings.OPTIONS
                GlassSlider(options.indexOf(longPrefetchMB).coerceAtLeast(0).toFloat(),
                    { longPrefetchMB = options[it.roundToInt().coerceIn(0, options.lastIndex)] },
                    modifier = if (isTv) Modifier.focusRequester(longPrefetchFocus) else Modifier,
                    focusUp = cacheFocus.takeIf { isTv },
                    focusDown = null,
                    valueRange = 0f..options.lastIndex.toFloat(), steps = options.size - 2,
                    onValueChangeFinished = { ia.settings.longVideoPrefetchMB = longPrefetchMB }, label = "长视频预缓冲",
                    valueText = { app.iduanju.core.playback.PrefetchSettings.label(options[it.roundToInt().coerceIn(0, options.lastIndex)]) })
            }
        }
        Note(message)
    }
    if (confirmAdult) GlassConfirm(
        onDismissRequest = { confirmAdult = false },
        title = "显示成人片源？",
        message = "仅限年满 18 周岁的用户。开启后你自行导入的成人插件、频道与漫画会显示；可随时在这里关闭。",
        confirmText = "我已年满 18 周岁",
        onConfirm = { ia.cms.adultUnlocked = true; confirmAdult = false; message = "已显示成人片源" },
    )
}
