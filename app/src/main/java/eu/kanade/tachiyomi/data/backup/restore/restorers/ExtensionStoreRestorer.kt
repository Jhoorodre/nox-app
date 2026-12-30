package eu.kanade.tachiyomi.data.backup.restore.restorers

import eu.kanade.tachiyomi.data.backup.models.BackupExtensionStore
import tachiyomi.data.Database
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

class ExtensionStoreRestorer(
    private val database: Database = Injekt.get(),
) {

    suspend operator fun invoke(
        backupStore: BackupExtensionStore,
    ) {
        val cleanUrl = backupStore.indexUrl.trim()
        if (cleanUrl.isBlank()) return
        val cleanName = backupStore.name.trim().ifBlank { cleanUrl }
        val cleanListUrl = backupStore.extensionListUrl?.trim()?.takeIf { it.isNotEmpty() }
        val resolvedIsLegacy = backupStore.isLegacy
            ?: (cleanUrl.endsWith("/repo.json", ignoreCase = true) && cleanListUrl == null)
        database.extension_storeQueries.upsert(
            indexUrl = cleanUrl,
            name = cleanName,
            badgeLabel = backupStore.badgeLabel?.trim()?.takeIf { it.isNotBlank() } ?: cleanName,
            signingKey = backupStore.signingKey.trim(),
            contactWebsite = backupStore.contactWebsite.trim(),
            contactDiscord = backupStore.contactDiscord?.trim()?.takeIf { it.isNotEmpty() },
            isLegacy = resolvedIsLegacy,
            extensionListUrl = cleanListUrl,
        )
    }
}
