package app.iduanju.tv

import org.junit.Assert.assertTrue
import org.junit.Test

/** TV-only second-batch contract: defaults and playback/JAR behavior remain unchanged unless the TV user saves settings. */
class TvFilterContractTest {
    private val filter = TvRepo.read("android/core/src/main/kotlin/app/iduanju/core/util/ContentFilter.kt")
    private val store = TvRepo.read("android/app/src/main/java/app/iduanju/data/ContentFilterStore.kt")
    private val app = TvRepo.read("android/app/src/main/java/app/iduanju/IdjApp.kt")
    private val sources = TvRepo.read("android/app/src/main/java/app/iduanju/ui/profile/SourcesScreen.kt")
    private val screen = TvRepo.read("android/app/src/main/java/app/iduanju/ui/profile/ContentFilterScreen.kt")
    private val jar = TvRepo.read("android/app/src/main/java/app/iduanju/tvbox/runtime/JarRuntime.kt")

    @Test
    fun filterDefaultsRemainSeedsAndLatinEmptyIsSafe() {
        assertTrue(filter.contains("val defaultCjk = listOf"))
        assertTrue(filter.contains("val defaultLatin = listOf"))
        assertTrue(filter.contains("if (latin.isEmpty()) null else Regex"))
        assertTrue(filter.contains("r.latinRegex?.containsMatchIn(value) == true"))
        assertTrue(filter.contains("fun update(cjk: List<String>, latin: List<String>)"))
    }

    @Test
    fun savedFiltersAreAppliedOnlyByTvStartupPath() {
        assertTrue(app.contains("contentFilter.apply()"))
        val tvInit = TvRepo.methodBody(app, "private fun initializeTvStores()")
        assertTrue("TV initialization applies saved filters", tvInit.contains("contentFilter.apply()"))
        assertTrue(store.contains("stv.contentFilter.cjk"))
        assertTrue(store.contains("stv.contentFilter.latin"))
        assertTrue(store.contains("stv.contentFilter.nonConsent"))
    }

    @Test
    fun contentFilterEntryAndRouteAreTvGated() {
        assertTrue(sources.contains("if (isTv) {"))
        assertTrue(sources.contains("LinkRow(\"内容过滤词表\""))
        assertTrue(screen.contains("if (!isTv) { onBack(); return }"))
        assertTrue(screen.contains("store.save(ContentFilter.parse(cjk), ContentFilter.parse(latin), ContentFilter.parse(nonConsent))"))
        assertTrue(screen.contains("store.resetToDefaults()"))
    }

    @Test
    fun jarRuntimeBehaviorRemainsUnchangedInThisBatch() {
        assertTrue("JAR runtime stays ungated as before", jar.contains("class JarRuntime(private val ctx: Context) : JarHost"))
        assertTrue("existing JAR uses app context", jar.contains("JarLoader(file.path, ctx.codeCacheDir.path"))
        assertTrue("no new default-off jar gate was added", !jar.contains("jarAllowed"))
    }
}
