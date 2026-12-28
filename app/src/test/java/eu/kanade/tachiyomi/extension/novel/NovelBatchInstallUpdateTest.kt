package eu.kanade.tachiyomi.extension.novel

import eu.kanade.presentation.browse.components.BatchInstallProgress
import eu.kanade.presentation.browse.components.buildBatchLanguageGroups
import eu.kanade.tachiyomi.extension.novel.model.NovelExtension
import eu.kanade.tachiyomi.extension.novel.model.NovelPlugin
import eu.kanade.tachiyomi.util.system.LocaleHelper
import org.junit.jupiter.api.Assertions.assertDoesNotThrow
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class NovelBatchInstallUpdateTest {

    @Test
    fun `validateNovelPluginScript accepts valid JS plugin and rejects HTML or truncated payloads`() {
        assertDoesNotThrow {
            validateNovelPluginScript("module.exports = { id: 'rezero', popularNovels: async function() { return []; } };")
        }
        assertThrows(IllegalArgumentException::class.java) {
            validateNovelPluginScript("<!doctype html><html><body>Cloudflare</body></html>")
        }
        assertThrows(IllegalArgumentException::class.java) {
            validateNovelPluginScript("tiny")
        }
        assertThrows(IllegalArgumentException::class.java) {
            validateNovelPluginScript("just some random prose without any plugin structure at all")
        }
    }

    @Test
    fun `reconcileNovelPluginCatalog detects semver updates accurately`() {
        val inst = NovelExtension.Installed(
            plugin = NovelPlugin(
                id = "novelmania",
                name = "Novel Mania",
                lang = "Português",
                version = "1.0.0",
                url = "https://example.test/nm-1.0.0.js",
                repoUrl = "https://example.test/index.json",
                isLocalDev = false,
            ),
            localPath = "/tmp/nm.js",
            sources = emptyList(),
        )
        val avail = NovelPlugin(
            id = "novelmania",
            name = "Novel Mania",
            lang = "Português",
            version = "1.2.0",
            url = "https://example.test/nm-1.2.0.js",
            repoUrl = "https://example.test/index.json",
            isLocalDev = false,
        )
        val (updatedInst, remainingAvail) = reconcileNovelPluginCatalog(listOf(inst), listOf(avail))
        assertEquals(1, updatedInst.size)
        assertTrue(updatedInst[0].hasUpdate)
        assertTrue(remainingAvail.isEmpty())
    }

    @Test
    fun `language grouping normalizes human readable LNReader labels without duplicates`() {
        val items = listOf(
            NovelPlugin("p1", "A", lang = "Português", version = "1.0.0", url = "https://x/1.js"),
            NovelPlugin("p2", "B", lang = "pt-BR", version = "1.0.0", url = "https://x/2.js"),
            NovelPlugin("p1", "A dup", lang = "pt-BR", version = "1.0.0", url = "https://x/1.js"),
        )
        val groups = buildBatchLanguageGroups(
            available = items,
            idSelector = { it.id },
            langSelector = { LocaleHelper.mapNovelLangToCode(it.lang) },
            displayNameProvider = { it },
        )
        assertEquals(1, groups.size)
        assertEquals("pt-BR", groups[0].langCode)
        assertEquals(2, groups[0].count)
        assertEquals(3, BatchInstallProgress(total = 5, completed = 1, failed = 1, currentName = "A").pending)
    }
}
