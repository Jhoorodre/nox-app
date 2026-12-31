package eu.kanade.tachiyomi.data.backup

import android.content.Context
import android.net.Uri
import eu.kanade.tachiyomi.data.track.TrackerManager
import tachiyomi.domain.source.service.SourceManager
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

class BackupFileValidator(
    private val context: Context,

    private val sourceManager: SourceManager = Injekt.get(),
    private val trackerManager: TrackerManager = Injekt.get(),
) {

    /**
     * Checks for critical backup file data using streaming inspection so large backups open fast
     * without decompressing chapters, history or embedded APKs into memory.
     *
     * @return List of missing sources, missing trackers, and aggregate counts summary.
     */
    fun validate(
        uri: Uri,
        onProgress: ((stage: String, fraction: Float?) -> Unit)? = null,
    ): Results {
        val summary = try {
            BackupDecoder(context).inspect(uri, onProgress)
        } catch (e: Exception) {
            throw IllegalStateException(e)
        }

        val sources = summary.sources.associate { it.sourceId to it.name }
        val missingSources = sanitizeMissingSources(
            rawEntries = sources.filterKeys { sourceManager.get(it) == null },
            resolveStubName = { id -> sourceManager.getOrStub(id).name },
        )

        val missingTrackers = summary.trackerIds
            .distinct()
            .mapNotNull { id ->
                val tracker = trackerManager.get(id.toLong())
                when {
                    tracker == null -> "Tracker desconhecido ($id)"
                    !tracker.isLoggedIn -> tracker.name
                    else -> null
                }
            }
            .distinct()
            .sorted()

        return Results(
            missingSources = missingSources,
            missingTrackers = missingTrackers,
            summary = summary,
        )
    }

    data class Results(
        val missingSources: List<String>,
        val missingTrackers: List<String>,
        val summary: BackupInspectionSummary? = null,
    )

    companion object {
        internal fun sanitizeMissingSources(
            rawEntries: Map<Long, String>,
            resolveStubName: (Long) -> String,
        ): List<String> {
            return rawEntries
                .map { (sourceId, rawName) ->
                    val cleaned = rawName.trim().takeIf { it.isNotEmpty() && it != "-" && it != "—" }
                    val id = cleaned?.toLongOrNull() ?: sourceId
                    when {
                        cleaned != null && cleaned.toLongOrNull() == null -> cleaned
                        else -> {
                            val stubName = resolveStubName(id).trim()
                            if (stubName.isNotEmpty() && stubName != "-" && stubName != "—") {
                                stubName
                            } else {
                                "Fonte desconhecida ($id)"
                            }
                        }
                    }
                }
                .filter { it.isNotBlank() && it.trim() != "-" && it.trim() != "—" }
                .distinct()
                .sorted()
        }
    }
}
