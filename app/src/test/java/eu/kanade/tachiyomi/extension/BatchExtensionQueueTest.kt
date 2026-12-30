package eu.kanade.tachiyomi.extension

import eu.kanade.presentation.browse.components.buildBatchLanguageGroups
import eu.kanade.tachiyomi.extension.model.InstallStep
import eu.kanade.tachiyomi.extension.util.ExtensionInstaller
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BatchExtensionQueueTest {

    private data class FakeRow(val pkgName: String, val lang: String)

    @Test
    fun `canonicalPackageKey strips positive and negative source id suffixes`() {
        assertEquals(
            "eu.kanade.tachiyomi.extension.all.comikey",
            ExtensionInstaller.canonicalPackageKey("eu.kanade.tachiyomi.extension.all.comikey-123456789"),
        )
        assertEquals(
            "eu.kanade.tachiyomi.animeextension.pt.animesfhd",
            ExtensionInstaller.canonicalPackageKey("eu.kanade.tachiyomi.animeextension.pt.animesfhd--5924398965361986024"),
        )
        assertEquals(
            "eu.kanade.tachiyomi.extension.pt.zinnes",
            ExtensionInstaller.canonicalPackageKey("eu.kanade.tachiyomi.extension.pt.zinnes"),
        )
    }

    @Test
    fun `buildBatchLanguageGroups deduplicates duplicate canonical packages like Comikey pt-BR`() {
        val rows = listOf(
            FakeRow("eu.kanade.tachiyomi.extension.all.comikey-111", "pt-BR"),
            FakeRow("eu.kanade.tachiyomi.extension.all.comikey-222", "pt-BR"),
            FakeRow("eu.kanade.tachiyomi.extension.pt.zinnes-333", "pt-BR"),
        )
        val groups = buildBatchLanguageGroups(
            available = rows,
            idSelector = { ExtensionInstaller.canonicalPackageKey(it.pkgName) },
            langSelector = { it.lang },
            displayNameProvider = { it },
        )
        assertEquals(1, groups.size)
        assertEquals("pt-BR", groups.single().langCode)
        assertEquals(2, groups.single().count)
    }

    @Test
    fun `InstallStep isCompleted terminates on Idle Installed and Error only`() {
        assertTrue(InstallStep.Idle.isCompleted())
        assertTrue(InstallStep.Installed.isCompleted())
        assertTrue(InstallStep.Error.isCompleted())
        assertFalse(InstallStep.Pending.isCompleted())
        assertFalse(InstallStep.Downloading.isCompleted())
        assertFalse(InstallStep.Installing.isCompleted())
    }
}
