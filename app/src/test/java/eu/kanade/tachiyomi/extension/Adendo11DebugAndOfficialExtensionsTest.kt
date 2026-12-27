package eu.kanade.tachiyomi.extension

import eu.kanade.domain.extension.interactor.isExtensionInstalledOrUntrustedForStore
import eu.kanade.domain.extension.interactor.signaturesCompatibleForStore
import eu.kanade.tachiyomi.extension.model.Extension
import eu.kanade.tachiyomi.extension.novel.model.NovelExtension
import eu.kanade.tachiyomi.extension.novel.model.NovelPlugin
import eu.kanade.tachiyomi.extension.novel.reconcileNovelPluginCatalog
import eu.kanade.tachiyomi.extension.util.ExtensionOriginStore
import mihon.domain.extension.model.ExtensionStore
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Permanent regression tests for Adendo 11:
 * Official extensions MUST stay visible in both the normal catalog listing and manual search
 * when a Debug or differently-signed sideloaded/ADB build shares the same packageName.
 */
class Adendo11DebugAndOfficialExtensionsTest {

    private val officialSig = "aaaa1111bbbb2222cccc3333dddd4444eeee5555ffff66667777888899990000"
    private val debugSig = "9999888877776666555544443333222211110000aaaabbbbccccddddeeeeffff"

    private fun noxMangaStore() = ExtensionStore(
        indexUrl = "https://raw.githubusercontent.com/ProjectNox-org/manga-extensoes/repo/index.pb",
        name = "Project Nox Mangá",
        badgeLabel = "Manga",
        signingKey = officialSig,
        contact = ExtensionStore.Contact("https://github.com/ProjectNox-org", null),
        isLegacy = false,
        extensionListUrl = null,
    )

    private fun noxAnimeStore() = ExtensionStore(
        indexUrl = "https://raw.githubusercontent.com/ProjectNox-org/anime-extensoes/repo/index.pb",
        name = "Project Nox Anime",
        badgeLabel = "Anime",
        signingKey = officialSig,
        contact = ExtensionStore.Contact("https://github.com/ProjectNox-org", null),
        isLegacy = false,
        extensionListUrl = null,
    )

    private fun portalYaoiAvailable(store: ExtensionStore = noxMangaStore(), vc: Long = 71L) = Extension.Available(
        name = "Portal Yaoi",
        pkgName = "eu.kanade.tachiyomi.extension.pt.portalyaoi",
        versionName = "1.6.$vc",
        versionCode = vc,
        libVersion = 1.6,
        lang = "pt-BR",
        isNsfw = true,
        sources = emptyList(),
        apkUrl = "https://example.org/portalyaoi.apk",
        iconUrl = "https://example.org/portalyaoi.png",
        store = store,
    )

    @Test
    fun `debug build with lower equal or higher versionCode keeps official extension visible`() {
        val store = noxMangaStore()
        val official = portalYaoiAvailable(store, vc = 71L)

        for (debugVc in listOf(70L, 71L, 72L)) {
            val debugInstalled = Extension.Installed(
                name = "Portal Yaoi",
                pkgName = official.pkgName,
                versionName = "1.6.$debugVc",
                versionCode = debugVc,
                libVersion = 1.6,
                lang = "pt-BR",
                isNsfw = true,
                pkgFactory = null,
                sources = emptyList(),
                icon = null,
                isShared = true,
                signatureHash = debugSig,
                isDebuggable = true,
            )
            assertFalse(
                isExtensionInstalledOrUntrustedForStore(
                    available = official,
                    installedList = listOf(debugInstalled),
                    untrustedList = emptyList(),
                    allAvailable = listOf(official),
                ),
                "Official extension must remain visible when Debug vc=$debugVc is installed",
            )
            val reconciled = reconcileInstalledExtension(
                extension = debugInstalled,
                candidatesForPkg = listOf(official),
                configuredStores = listOf(store),
            )
            assertFalse(reconciled.hasUpdate, "Debug build must never offer incompatible repo update")
            assertTrue(reconciled.hasSignatureMismatch, "Debug build must flag signature mismatch")
            assertNull(reconciled.resolvedStoreIndexUrl, "Debug build must not inherit official store origin")
        }
    }

    @Test
    fun `untrusted debug APK installed via ADB keeps official extension visible`() {
        val store = noxMangaStore()
        val official = portalYaoiAvailable(store, vc = 71L)
        val untrustedDebug = Extension.Untrusted(
            name = "Portal Yaoi",
            pkgName = official.pkgName,
            versionName = "1.6.71",
            versionCode = 71L,
            libVersion = 1.6,
            signatureHash = debugSig,
            isDebuggable = true,
        )
        assertFalse(
            isExtensionInstalledOrUntrustedForStore(
                available = official,
                installedList = emptyList(),
                untrustedList = listOf(untrustedDebug),
                allAvailable = listOf(official),
            ),
        )
    }

    @Test
    fun `official release APK installed via ADB matches repo without duplicate and keeps updates working`() {
        val store = noxMangaStore()
        val officialNewer = portalYaoiAvailable(store, vc = 72L)
        val officialInstalledViaAdb = Extension.Installed(
            name = "Portal Yaoi",
            pkgName = officialNewer.pkgName,
            versionName = "1.6.71",
            versionCode = 71L,
            libVersion = 1.6,
            lang = "pt-BR",
            isNsfw = true,
            pkgFactory = null,
            sources = emptyList(),
            icon = null,
            isShared = true,
            signatureHash = officialSig,
            isDebuggable = false,
            storeName = null,
            storeIndexUrl = null,
        )
        assertTrue(
            isExtensionInstalledOrUntrustedForStore(
                available = officialNewer,
                installedList = listOf(officialInstalledViaAdb),
                untrustedList = emptyList(),
                allAvailable = listOf(officialNewer),
            ),
        )
        val reconciled = reconcileInstalledExtension(
            extension = officialInstalledViaAdb,
            candidatesForPkg = listOf(officialNewer),
            configuredStores = listOf(store),
        )
        assertFalse(reconciled.hasSignatureMismatch)
        assertTrue(reconciled.hasUpdate)
        assertEquals(store.indexUrl, reconciled.resolvedStoreIndexUrl)
    }

    @Test
    fun `stale recordedOrigin with blank or mismatched signature never attributes debug build to official repo`() {
        val store = noxMangaStore()
        val pkg = "eu.kanade.tachiyomi.extension.pt.portalyaoi"
        val recordedBlank = ExtensionOriginStore.RecordedOrigin(
            storeIndexUrl = store.indexUrl,
            storeName = store.name,
            signatureHash = "",
            versionCode = 71L,
        )
        assertNull(
            ExtensionOriginStore.resolveInstalledExtensionOrigin(
                pkgName = pkg,
                signatureHashes = listOf(debugSig),
                recordedOrigin = recordedBlank,
                configuredStores = listOf(store),
                isDebuggable = false,
            ),
        )
        assertNull(
            ExtensionOriginStore.resolveInstalledExtensionOrigin(
                pkgName = pkg,
                signatureHashes = listOf(officialSig),
                recordedOrigin = recordedBlank,
                configuredStores = listOf(store),
                isDebuggable = true,
            ),
        )
        assertNotNull(
            ExtensionOriginStore.resolveInstalledExtensionOrigin(
                pkgName = pkg,
                signatureHashes = listOf(officialSig),
                recordedOrigin = recordedBlank,
                configuredStores = listOf(store),
                isDebuggable = false,
            ),
        )
    }

    @Test
    fun `anime debug extension and tomato homonymous extensions respect signature rules`() {
        val animeStore = noxAnimeStore()
        val tomatoAnimeAvail = Extension.Available(
            name = "Tomato",
            pkgName = "eu.kanade.tachiyomi.animeextension.pt.tomato",
            versionName = "16.19",
            versionCode = 19L,
            libVersion = 1.6,
            lang = "pt-BR",
            isNsfw = false,
            isAnime = true,
            sources = emptyList(),
            apkUrl = "https://example.org/tomato_anime.apk",
            iconUrl = "https://example.org/tomato_anime.png",
            store = animeStore,
        )
        val tomatoMangaOfficial = Extension.Installed(
            name = "Tomato",
            pkgName = "eu.kanade.tachiyomi.extension.pt.tomato",
            versionName = "1.6.2",
            versionCode = 2L,
            libVersion = 1.6,
            lang = "pt-BR",
            isNsfw = true,
            isAnime = false,
            pkgFactory = null,
            sources = emptyList(),
            icon = null,
            isShared = true,
            signatureHash = officialSig,
            isDebuggable = false,
        )
        val tomatoAnimeDebug = tomatoMangaOfficial.copy(
            pkgName = tomatoAnimeAvail.pkgName,
            versionName = "16.19",
            versionCode = 19L,
            isAnime = true,
            signatureHash = debugSig,
            isDebuggable = true,
        )
        assertFalse(
            isExtensionInstalledOrUntrustedForStore(
                available = tomatoAnimeAvail,
                installedList = listOf(tomatoMangaOfficial, tomatoAnimeDebug),
                untrustedList = emptyList(),
                allAvailable = listOf(tomatoAnimeAvail),
            ),
        )
    }

    @Test
    fun `novel local dev plugin keeps official novel extension visible and never offers incompatible update`() {
        val official = NovelPlugin(
            id = "centralnovel",
            name = "Central Novel",
            lang = "pt-BR",
            version = "1.2.0",
            url = "https://example.org/centralnovel.js",
            repoName = "Project Nox Novel",
            repoUrl = "https://raw.githubusercontent.com/ProjectNox-org/novel-extensoes/main/plugins.min.json",
        )
        val localDev = NovelExtension.Installed(
            plugin = official.copy(version = "1.0.0", repoName = null, repoUrl = null, isLocalDev = true),
            localPath = "/tmp/centralnovel.js",
            sources = emptyList(),
        )
        val (updatedInst, avail) = reconcileNovelPluginCatalog(
            installed = listOf(localDev),
            availablePlugins = listOf(official),
        )
        assertEquals(1, avail.size, "Official novel plugin must stay visible when local/dev copy is installed")
        assertFalse(updatedInst.first().hasUpdate, "Local/dev novel plugin must not trigger repo update")
        assertTrue(updatedInst.first().plugin.isLocalDev)

        // Ensure official catalog plugin is recognized as conflicting with local/dev copy
        val isLocalConflict = updatedInst.any { it.plugin.id == official.id && it.plugin.isLocalDev }
        assertTrue(isLocalConflict)
    }
}
