package app.iduanju.ui.profile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.iduanju.IdjApp
import app.iduanju.core.util.ContentFilter
import app.iduanju.ui.components.ButtonSize
import app.iduanju.ui.components.GlassButton
import app.iduanju.ui.components.GlassTextField
import app.iduanju.ui.components.LocalTvMode
import app.iduanju.ui.components.tvFocusHighlight
import app.iduanju.ui.components.tvFocusMount
import app.iduanju.ui.components.rowClick
import app.iduanju.ui.theme.IdjThemeColors

/** TV-only editor for the host content filter; defaults remain unchanged until the user saves. */
@Composable
fun ContentFilterScreen(onBack: () -> Unit) {
    val isTv = LocalTvMode.current
    if (!isTv) { onBack(); return }
    val c = IdjThemeColors
    val store = IdjApp.instance.contentFilter
    var cjk by remember { mutableStateOf(ContentFilter.encode(store.cjk)) }
    var latin by remember { mutableStateOf(ContentFilter.encode(store.latin)) }
    var nonConsent by remember { mutableStateOf(ContentFilter.encode(store.nonConsent)) }
    var notice by remember { mutableStateOf<String?>(null) }
    val cjkFocus = remember { FocusRequester() }
    val latinFocus = remember { FocusRequester() }
    val nonConsentFocus = remember { FocusRequester() }
    val saveFocus = remember { FocusRequester() }
    val resetFocus = remember { FocusRequester() }
    val dirty = ContentFilter.parse(cjk) != store.cjk || ContentFilter.parse(latin) != store.latin || ContentFilter.parse(nonConsent) != store.nonConsent
    LaunchedEffect(store.cjk, store.latin, store.nonConsent) {
        cjk = ContentFilter.encode(store.cjk)
        latin = ContentFilter.encode(store.latin)
        nonConsent = ContentFilter.encode(store.nonConsent)
    }
    SettingsPage("内容过滤词表", onBack, tvInitialFocus = cjkFocus, tvInitialFocusKey = "content-filter:cjk") {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("TV 端可编辑过滤词表。默认词表保持不变，保存后立即生效；清空一组即关闭该组过滤。", color = c.secondary, fontSize = 14.sp, lineHeight = 20.sp)
            WordField("未成年相关 · 中文", cjk, cjkFocus, latinFocus, anchorKey = "content-filter:cjk") { cjk = it }
            WordField("未成年相关 · 拉丁字母", latin, latinFocus, nonConsentFocus) { latin = it }
            WordField("非自愿题材", nonConsent, nonConsentFocus, saveFocus) { nonConsent = it }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                GlassButton(
                    if (dirty) "保存并立即生效" else "已是最新", Modifier.weight(1f).then(Modifier.focusRequester(saveFocus)),
                    focusUp = nonConsentFocus, focusDown = resetFocus,
                    size = ButtonSize.Regular, enabled = dirty,
                ) {
                    store.save(ContentFilter.parse(cjk), ContentFilter.parse(latin), ContentFilter.parse(nonConsent))
                    notice = "已保存并立即生效"
                }
                GlassButton(
                    "恢复默认", Modifier.focusRequester(resetFocus),
                    focusUp = saveFocus, focusDown = cjkFocus,
                    size = ButtonSize.Regular,
                ) {
                    store.resetToDefaults()
                    cjk = ContentFilter.encode(store.cjk); latin = ContentFilter.encode(store.latin); nonConsent = ContentFilter.encode(store.nonConsent)
                    notice = "已恢复默认词表"
                }
            }
            notice?.let { Text(it, color = c.accent, fontSize = 13.sp) }
        }
    }
}

@Composable
private fun WordField(title: String, value: String, focus: FocusRequester, down: FocusRequester, anchorKey: String? = null, onChange: (String) -> Unit) {
    val c = IdjThemeColors
    Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title + " · " + ContentFilter.parse(value).size + " 词", color = c.secondary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        GlassTextField(
            value, onChange, modifier = Modifier.fillMaxWidth(), placeholder = "每行一个词，也支持逗号分隔",
            singleLine = false, minLines = 3, maxLines = 8, fontSize = 14.sp,
            fieldModifier = (if (anchorKey != null) Modifier.tvFocusMount(anchorKey, focus) else Modifier)
                .focusRequester(focus).focusProperties { this.down = down }
                .tvFocusHighlight(radius = 12.dp),
        )
    }
}
