package eu.kanade.tachiyomi.data.backup

import eu.kanade.tachiyomi.data.backup.models.BackupExtensionStore
import eu.kanade.tachiyomi.data.backup.restore.restorers.ExtensionStoreRestorer
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import tachiyomi.data.Database
import tachiyomi.data.Extension_storeQueries

class ExtensionStoreRestorerTest {

    @Test
    fun `modern pb url with null isLegacy defaults to false and trims fields`() = runBlocking {
        val queries = mockk<Extension_storeQueries>(relaxed = true)
        val db = mockk<Database> { every { extension_storeQueries } returns queries }
        val restorer = ExtensionStoreRestorer(db)

        restorer(
            BackupExtensionStore(
                indexUrl = "  https://raw.githubusercontent.com/ProjectNox-org/manga-extensoes/repo/index.pb  ",
                name = "  Project Nox Mangá  ",
                badgeLabel = "  Nox Mangá  ",
                signingKey = "  144f44e8  ",
                contactWebsite = "  https://example.org  ",
                contactDiscord = "   ",
                isLegacy = null,
                extensionListUrl = null,
            ),
        )

        coVerify {
            queries.upsert(
                indexUrl = "https://raw.githubusercontent.com/ProjectNox-org/manga-extensoes/repo/index.pb",
                name = "Project Nox Mangá",
                badgeLabel = "Nox Mangá",
                signingKey = "144f44e8",
                contactWebsite = "https://example.org",
                contactDiscord = null,
                isLegacy = false,
                extensionListUrl = null,
            )
        }
    }

    @Test
    fun `legacy repo json without extensionListUrl infers isLegacy true and explicit value wins`() = runBlocking {
        val queries = mockk<Extension_storeQueries>(relaxed = true)
        val db = mockk<Database> { every { extension_storeQueries } returns queries }
        val restorer = ExtensionStoreRestorer(db)

        restorer(
            BackupExtensionStore(
                indexUrl = "https://example.org/repo.json",
                name = "Legacy Repo",
                isLegacy = null,
                extensionListUrl = null,
            ),
        )
        restorer(
            BackupExtensionStore(
                indexUrl = "https://example.org/explicit.pb",
                name = "Explicit Repo",
                isLegacy = true,
                extensionListUrl = null,
            ),
        )

        coVerify {
            queries.upsert(
                indexUrl = "https://example.org/repo.json",
                name = "Legacy Repo",
                badgeLabel = "Legacy Repo",
                signingKey = "",
                contactWebsite = "",
                contactDiscord = null,
                isLegacy = true,
                extensionListUrl = null,
            )
            queries.upsert(
                indexUrl = "https://example.org/explicit.pb",
                name = "Explicit Repo",
                badgeLabel = "Explicit Repo",
                signingKey = "",
                contactWebsite = "",
                contactDiscord = null,
                isLegacy = true,
                extensionListUrl = null,
            )
        }
    }
}
