package app.iduanju.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.iduanju.core.huangguo.HuangguoClient
import app.iduanju.core.util.ContentFilter

/** TV-only UI facade over the persisted configurable content filters. */
class ContentFilterStore(ctx: Context) {
    private val sp = ctx.getSharedPreferences("idj", Context.MODE_PRIVATE)

    var cjk by mutableStateOf(read(KEY_CJK) ?: ContentFilter.defaultCjk)
        private set
    var latin by mutableStateOf(read(KEY_LATIN) ?: ContentFilter.defaultLatin)
        private set
    var nonConsent by mutableStateOf(read(KEY_NON_CONSENT) ?: HuangguoClient.defaultNonConsent)
        private set
    var updatedAtMs: Long = sp.getLong(KEY_UPDATED_AT, 0L)
        private set

    val isDefault: Boolean
        get() = cjk == ContentFilter.defaultCjk && latin == ContentFilter.defaultLatin && nonConsent == HuangguoClient.defaultNonConsent
    val minorsFilterOff: Boolean get() = cjk.isEmpty() && latin.isEmpty()

    fun apply() {
        ContentFilter.update(cjk, latin)
        HuangguoClient.nonConsent = nonConsent
    }

    fun save(cjk: List<String>, latin: List<String>, nonConsent: List<String>) {
        val nextCjk = ContentFilter.normalize(cjk)
        val nextLatin = ContentFilter.normalize(latin)
        val nextNonConsent = ContentFilter.normalize(nonConsent)
        val stamp = maxOf(System.currentTimeMillis(), updatedAtMs + 1L)
        this.cjk = nextCjk
        this.latin = nextLatin
        this.nonConsent = nextNonConsent
        updatedAtMs = stamp
        sp.edit()
            .putString(KEY_CJK, ContentFilter.encode(nextCjk))
            .putString(KEY_LATIN, ContentFilter.encode(nextLatin))
            .putString(KEY_NON_CONSENT, ContentFilter.encode(nextNonConsent))
            .putLong(KEY_UPDATED_AT, stamp)
            .apply()
        apply()
    }

    fun resetToDefaults() = save(ContentFilter.defaultCjk, ContentFilter.defaultLatin, HuangguoClient.defaultNonConsent)

    private fun read(key: String): List<String>? = sp.getString(key, null)?.let(ContentFilter::parse)

    private companion object {
        const val KEY_CJK = "stv.contentFilter.cjk"
        const val KEY_LATIN = "stv.contentFilter.latin"
        const val KEY_NON_CONSENT = "stv.contentFilter.nonConsent"
        const val KEY_UPDATED_AT = "stv.contentFilter.updatedAt"
    }
}
