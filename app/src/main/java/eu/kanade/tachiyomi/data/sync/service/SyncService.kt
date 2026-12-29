package eu.kanade.tachiyomi.data.sync.service

import eu.kanade.domain.sync.SyncPreferences
import eu.kanade.tachiyomi.data.backup.models.Backup
import eu.kanade.tachiyomi.data.backup.models.BackupCategory
import eu.kanade.tachiyomi.data.backup.models.BackupChapter
import eu.kanade.tachiyomi.data.backup.models.BackupHistory
import eu.kanade.tachiyomi.data.backup.models.BackupManga
import eu.kanade.tachiyomi.data.backup.models.BackupMergeGroup
import eu.kanade.tachiyomi.data.backup.models.BackupTracking
import kotlinx.serialization.Serializable

@Serializable
data class SyncData(
    val deviceId: String = "",
    val backup: Backup? = null,
)

/**
 * Base for the sync backends. The merge is deliberately local-first: everything that is not a
 * conflict keeps the local value, read/bookmark flags are unioned so no progress is ever lost, and
 * the remaining fields come from whichever entry changed last.
 */
abstract class SyncService(
    protected val syncPreferences: SyncPreferences,
) {
    abstract suspend fun doSync(local: Backup): Backup?

    /**
     * Returns a structurally independent normalized copy with every list in a stable order.
     *
     * Never mutates the input [backup] or any nested mutable object (Issue #97): comparisons
     * against `local` or `remote` after `mergeSyncData` depend on input immutability.
     */
    internal fun normalize(backup: Backup): Backup = Backup(
        backupManga = backup.backupManga
            .sortedWith(compareBy({ it.source }, { it.url }))
            .map { manga ->
                manga.deepCopy(
                    chapters = manga.chapters.sortedBy { it.url }.map { it.deepCopy() },
                    history = manga.history.sortedBy { it.url }.map { it.copy() },
                    tracking = manga.tracking.sortedBy { it.syncId }.map { it.copy() },
                    excludedScanlators = manga.excludedScanlators.sorted(),
                    categories = manga.categories.sorted(),
                )
            },
        backupCategories = backup.backupCategories.sortedBy { it.order }.map { it.deepCopy() },
        backupSources = backup.backupSources.sortedBy { it.sourceId }.map { it.copy() },
        backupPreferences = backup.backupPreferences.sortedBy { it.key }.map { it.copy() },
        backupSourcePreferences = backup.backupSourcePreferences
            .sortedBy { it.sourceKey }
            .map { sp -> sp.copy(prefs = sp.prefs.sortedBy { it.key }.map { it.copy() }) },
        backupExtensionStores = backup.backupExtensionStores.sortedBy { it.indexUrl }.map { it.deepCopy() },
        backupPrivateExtensions = backup.backupPrivateExtensions
            .sortedBy { it.name }
            .map { it.copy(data = it.data.copyOf()) },
        backupNovelPlugins = backup.backupNovelPlugins.sortedBy { it.id }.map { it.copy() },
        backupMergeGroups = backup.backupMergeGroups
            .map { group ->
                group.copy(
                    members = group.members
                        .map { it.copy() }
                        .sortedWith(compareBy({ it.source }, { it.url })),
                )
            }
            .sortedWith(
                compareBy({ it.contentType }, { it.members.joinToString(",") { member -> member.source.toString() } }),
            ),
        backupEntryMediaTypes = backup.backupEntryMediaTypes
            .sortedWith(compareBy({ it.source }, { it.url }))
            .map { it.copy() },
    )

    /** Returns true when two backups have identical normalized structural content. */
    internal fun structurallyEquals(a: Backup, b: Backup): Boolean = normalize(a) == normalize(b)

    /** Whether both backups hold the same data, regardless of instances and list order (#97). */
    fun hasSameContent(first: Backup, second: Backup): Boolean = structurallyEquals(first, second)

    /** Merges [remote] into [local] without mutating either input or sharing mutable objects. */
    protected fun mergeSyncData(local: Backup, remote: Backup): Backup {
        val (categories, categoryRemap) = mergeCategoriesWithRemap(
            local.backupCategories,
            remote.backupCategories,
        )
        // Remote mangas still point at the remote category order; translate on fresh copies.
        val remoteMangas = remote.backupManga.map { manga ->
            manga.deepCopy(
                categories = manga.categories.mapNotNull { categoryRemap[it] },
            )
        }

        return Backup(
            backupManga = mergeMangas(local.backupManga, remoteMangas),
            backupCategories = categories,
            backupSources = (local.backupSources + remote.backupSources)
                .distinctBy { it.sourceId }
                .map { it.copy() },
            backupPreferences = (local.backupPreferences + remote.backupPreferences)
                .distinctBy { it.key }
                .map { it.copy() },
            backupSourcePreferences = (local.backupSourcePreferences + remote.backupSourcePreferences)
                .distinctBy { it.sourceKey }
                .map { sp -> sp.copy(prefs = sp.prefs.map { it.copy() }) },
            backupExtensionStores = (local.backupExtensionStores + remote.backupExtensionStores)
                .distinctBy { it.indexUrl }
                .map { it.deepCopy() },
            backupPrivateExtensions = (local.backupPrivateExtensions + remote.backupPrivateExtensions)
                .distinctBy { it.name }
                .map { it.copy(data = it.data.copyOf()) },
            backupNovelPlugins = (local.backupNovelPlugins + remote.backupNovelPlugins)
                .distinctBy { it.id }
                .map { it.copy() },
            backupMergeGroups = mergeMergeGroups(local.backupMergeGroups, remote.backupMergeGroups),
            backupEntryMediaTypes = (local.backupEntryMediaTypes + remote.backupEntryMediaTypes)
                .distinctBy { it.source to it.url }
                .map { it.copy() },
        )
    }

    /**
     * Merges categories by name and media flags, keeping the local order when both sides have the
     * same category and remapping the remote order otherwise. Deduplicating by `order` used to drop
     * a real category whenever two devices created one at the same position.
     */
    private fun mergeCategoriesWithRemap(
        local: List<BackupCategory>,
        remote: List<BackupCategory>,
    ): Pair<List<BackupCategory>, Map<Long, Long>> {
        val merged = local.map { it.deepCopy() }.toMutableList()
        var nextOrder = (local.maxOfOrNull { it.order } ?: -1L) + 1L
        val remap = HashMap<Long, Long>()

        remote.forEach { candidate ->
            val existing = merged.firstOrNull { it.name == candidate.name && it.flags == candidate.flags }
            if (existing != null) {
                remap[candidate.order] = existing.order
            } else {
                remap[candidate.order] = nextOrder
                merged.add(BackupCategory(candidate.name, nextOrder, candidate.id, candidate.flags))
                nextOrder++
            }
        }
        return merged to remap
    }

    /** Tracker progress is unioned: the furthest chapter read wins, other fields follow the newer side. */
    private fun mergeTracking(
        local: List<BackupTracking>,
        remote: List<BackupTracking>,
    ): List<BackupTracking> = (local + remote)
        .groupBy { it.syncId }
        .map { (_, copies) ->
            copies.maxByOrNull { it.lastChapterRead }!!.copy(
                lastChapterRead = copies.maxOf { it.lastChapterRead },
            )
        }
        .sortedBy { it.syncId }

    /**
     * Groups are the same when they share a content type and member set. A group that only exists
     * on one side is kept as-is, so restoring on a device that has not merged yet still works.
     */
    private fun mergeMergeGroups(
        local: List<BackupMergeGroup>,
        remote: List<BackupMergeGroup>,
    ): List<BackupMergeGroup> = (local + remote)
        .groupBy { group ->
            group.contentType to group.members.map { it.source to it.url }.sortedBy { "${it.first}|${it.second}" }
        }
        .map { (_, copies) ->
            copies.first().copy(
                overrideSourceRanking = copies.any { it.overrideSourceRanking },
                members = copies.first().members.map { it.copy() },
            )
        }

    private fun mergeMangas(local: List<BackupManga>, remote: List<BackupManga>): List<BackupManga> {
        val merged = LinkedHashMap<String, BackupManga>()
        local.forEach { merged[it.key()] = it.deepCopy() }
        remote.forEach { candidate ->
            val current = merged[candidate.key()]
            merged[candidate.key()] = if (current == null) candidate.deepCopy() else mergeManga(current, candidate)
        }
        return merged.values.toList()
    }

    private fun mergeManga(local: BackupManga, remote: BackupManga): BackupManga {
        val newer = if (remote.lastModifiedAt > local.lastModifiedAt) remote else local
        val older = if (newer === remote) local else remote

        // Union the chapter state by URL: a chapter read on either device stays read, and the
        // furthest page read wins. Everything else follows the newer entry.
        val chapters = (newer.chapters + older.chapters)
            .groupBy { it.url }
            .map { (_, copies) ->
                val base = copies.first()
                BackupChapter(
                    url = base.url,
                    name = base.name,
                    scanlator = base.scanlator,
                    read = copies.any { it.read },
                    bookmark = copies.any { it.bookmark },
                    lastPageRead = copies.maxOf { it.lastPageRead },
                    dateFetch = base.dateFetch,
                    dateUpload = base.dateUpload,
                    chapterNumber = base.chapterNumber,
                    sourceOrder = base.sourceOrder,
                    lastModifiedAt = copies.maxOf { it.lastModifiedAt },
                    version = base.version,
                    memo = base.memo.copyOf(),
                )
            }

        return newer.deepCopy(
            chapters = chapters,
            favorite = local.favorite || remote.favorite,
            categories = (local.categories + remote.categories).distinct(),
            excludedScanlators = (local.excludedScanlators + remote.excludedScanlators).distinct(),
            history = mergeHistory(local.history, remote.history),
            tracking = mergeTracking(local.tracking, remote.tracking),
            lastModifiedAt = maxOf(local.lastModifiedAt, remote.lastModifiedAt),
            favoriteModifiedAt = listOfNotNull(local.favoriteModifiedAt, remote.favoriteModifiedAt).maxOrNull(),
        )
    }

    /** One entry per chapter URL; the most recent read wins, no progress is lost. */
    private fun mergeHistory(
        local: List<BackupHistory>,
        remote: List<BackupHistory>,
    ): List<BackupHistory> = (local + remote)
        .groupBy { it.url }
        .map { (_, copies) -> copies.maxBy { it.lastRead }.copy() }

    private fun BackupManga.key(): String = "$source|$url"
}
