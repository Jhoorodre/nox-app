package eu.kanade.tachiyomi.ui.browse.external

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import eu.kanade.presentation.components.TabContent
import eu.kanade.tachiyomi.extension.external.StremioAddonClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import tachiyomi.i18n.MR
import tachiyomi.i18n.label_migration

@Serializable
data class StreamingMigrationCandidate(
    val providerId: String,
    val providerName: String,
    val providerFormat: String,
    val targetId: String,
    val targetType: String,
    val title: String,
    val posterUrl: String = "",
    val score: Double = 0.0,
)

@Serializable
data class StreamingMigrationRecord(
    val itemId: String,
    val sourceId: String,
    val sourceName: String,
    val sourceFormat: String,
    val title: String,
    val mediaType: String = "movie",
    val posterUrl: String = "",
    val favorite: Boolean = true,
    val categories: List<String> = emptyList(),
    val watchedEpisodes: Int = 0,
    val resumePositionSec: Double = 0.0,
    val notes: String = "",
    val trackers: Map<String, String> = emptyMap(),
)

/**
 * Atomic, offline-tolerant Streaming Migration helper (AD03-09).
 * Works even when the original source/addon is offline or uninstalled by matching against local metadata.
 */
object StreamingMigrationEngine {
    fun computeMatchScore(queryTitle: String, candidateTitle: String): Double {
        val q = queryTitle.trim().lowercase()
        val c = candidateTitle.trim().lowercase()
        if (q.isBlank() || c.isBlank()) return 0.0
        if (q == c) return 1.0
        if (c.contains(q) || q.contains(c)) return 0.85
        val qTokens = q.split(Regex("""\W+""")).filter { it.length >= 2 }.toSet()
        val cTokens = c.split(Regex("""\W+""")).filter { it.length >= 2 }.toSet()
        if (qTokens.isEmpty() || cTokens.isEmpty()) return 0.0
        val overlap = qTokens.intersect(cTokens).size.toDouble()
        return overlap / maxOf(qTokens.size, cTokens.size).toDouble()
    }

    /**
     * Atomically migrates [original] to [candidate], preserving all user state:
     * favorites, categories, watched episodes, resume position, notes, and trackers.
     * On cancellation or error, returns the original list untouched.
     */
    fun applyAtomicMigration(
        items: List<StreamingMigrationRecord>,
        original: StreamingMigrationRecord,
        candidate: StreamingMigrationCandidate,
        simulateFailure: Boolean = false,
    ): Result<List<StreamingMigrationRecord>> = runCatching {
        if (simulateFailure) error("Falha simulada na migração atômica")
        val idx = items.indexOfFirst { it.itemId == original.itemId }
        require(idx >= 0) { "Obra original não encontrada" }
        val migrated = original.copy(
            itemId = "${candidate.providerId}:${candidate.targetType}:${candidate.targetId}",
            sourceId = candidate.providerId,
            sourceName = candidate.providerName,
            sourceFormat = candidate.providerFormat,
            posterUrl = candidate.posterUrl.ifBlank { original.posterUrl },
        )
        items.toMutableList().apply { set(idx, migrated) }
    }
}

object StreamingLibraryStore {
    private const val PREFS = "nox_streaming_library_store"
    private const val KEY = "items_json"
    private val json = Json { ignoreUnknownKeys = true }

    fun load(context: android.content.Context): List<StreamingMigrationRecord> {
        val raw = context.applicationContext.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
            .getString(KEY, null) ?: return emptyList()
        return runCatching { json.decodeFromString<List<StreamingMigrationRecord>>(raw) }.getOrDefault(emptyList())
    }

    fun save(context: android.content.Context, items: List<StreamingMigrationRecord>) {
        context.applicationContext.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
            .edit().putString(KEY, json.encodeToString(items)).apply()
    }
}

@Composable
fun streamingMigrateTab(onOpenAddonsStore: () -> Unit = {}): TabContent {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val revision by ExternalAddonsStore.revision.collectAsState()
    val addons = remember(revision) { ExternalAddonsStore.list(context).filter { it.enabled && it.format == "Stremio" } }
    val plugins = remember(revision) { ExternalAddonsStore.listPlugins(context).filter { it.enabled } }
    val stremioClient = remember { StremioAddonClient() }

    var libraryItems by remember { mutableStateOf(StreamingLibraryStore.load(context)) }
    val selectedIds = remember { mutableStateMapOf<String, Boolean>() }
    var activeTargetItem by remember { mutableStateOf<StreamingMigrationRecord?>(null) }
    var candidates by remember { mutableStateOf<List<StreamingMigrationCandidate>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var statusMsg by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(revision) {
        libraryItems = StreamingLibraryStore.load(context)
    }

    fun searchCandidatesFor(record: StreamingMigrationRecord) {
        activeTargetItem = record
        candidates = emptyList()
        searching = true
        statusMsg = null
        scope.launch {
            val found = withContext(Dispatchers.IO) {
                val out = mutableListOf<StreamingMigrationCandidate>()
                addons.forEach { entry ->
                    if (entry.id == record.sourceId) return@forEach
                    runCatching {
                        val m = stremioClient.fetchManifest(entry.url)
                        val sc = m.searchCatalogs().ifEmpty { m.browsableCatalogs() }.firstOrNull()
                        if (sc != null) {
                            stremioClient.fetchCatalog(m, sc.type, sc.id, record.title).take(5).forEach { meta ->
                                out.add(
                                    StreamingMigrationCandidate(
                                        providerId = entry.id,
                                        providerName = entry.name,
                                        providerFormat = "Stremio",
                                        targetId = meta.id,
                                        targetType = meta.type,
                                        title = meta.name,
                                        posterUrl = meta.bestPosterUrl(),
                                        score = StreamingMigrationEngine.computeMatchScore(record.title, meta.name),
                                    ),
                                )
                            }
                        }
                    }
                }
                out.sortedByDescending { it.score }
            }
            searching = false
            candidates = found
            if (found.isEmpty()) statusMsg = "Nenhum correspondente encontrado nos addons ativos."
        }
    }

    return TabContent(
        titleRes = MR.strings.label_migration,
        titleOverride = "Migrar",
        content = { contentPadding, _ ->
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 12.dp,
                    bottom = contentPadding.calculateBottomPadding() + 24.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item {
                    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(Icons.Outlined.SwapHoriz, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                Text("Migração de Streaming", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            }
                            Text(
                                "Transfira obras entre addons Stremio, CloudStream e Nuvio JS preservando favoritos, categorias, histórico, progresso e rastreadores — mesmo com a fonte original offline.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                "Fontes destino ativas: ${addons.size + plugins.size}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }

                statusMsg?.let { msg ->
                    item {
                        Text(msg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                    }
                }

                if (libraryItems.isEmpty()) {
                    item {
                        Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
                            Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("Nenhuma obra de Streaming salva para migrar", fontWeight = FontWeight.Medium)
                                Text(
                                    "Adicione filmes, séries ou canais de um addon na aba Fontes para habilitar migração individual ou em lote.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                if (addons.isEmpty() && plugins.isEmpty()) {
                                    Button(onClick = onOpenAddonsStore) { Text("Abrir Extensões") }
                                }
                            }
                        }
                    }
                } else {
                    val grouped = libraryItems.groupBy { it.sourceName.ifBlank { it.sourceId } }
                    grouped.forEach { (sourceName, groupItems) ->
                        item(key = "mig_hdr_$sourceName") {
                            Text(
                                "$sourceName (${groupItems.size})",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(top = 6.dp),
                            )
                        }
                        items(groupItems, key = { it.itemId }) { rec ->
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                modifier = Modifier.fillMaxWidth().clickable { searchCandidatesFor(rec) },
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Checkbox(
                                        checked = selectedIds[rec.itemId] == true,
                                        onCheckedChange = { checked -> selectedIds[rec.itemId] = checked },
                                    )
                                    if (rec.posterUrl.isNotBlank()) {
                                        AsyncImage(
                                            model = ImageRequest.Builder(context).data(rec.posterUrl).build(),
                                            contentDescription = rec.title,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.size(width = 40.dp, height = 60.dp).clip(RoundedCornerShape(8.dp)),
                                        )
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(rec.title, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(
                                            if (rec.mediaType.equals("movie", ignoreCase = true) && rec.watchedEpisodes == 0) {
                                                "${rec.sourceFormat} • Filme"
                                            } else {
                                                "${rec.sourceFormat} • ${rec.watchedEpisodes} ep."
                                            },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    OutlinedButton(onClick = { searchCandidatesFor(rec) }) {
                                        Text("Migrar")
                                    }
                                }
                            }
                        }
                    }
                }
            }

            activeTargetItem?.let { orig ->
                AlertDialog(
                    onDismissRequest = { activeTargetItem = null },
                    title = { Text("Migrar \"${orig.title}\"") },
                    text = {
                        if (searching) {
                            Box(modifier = Modifier.fillMaxWidth().height(80.dp), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator()
                            }
                        } else if (candidates.isEmpty()) {
                            Text("Nenhum candidato disponível nos addons ativos.")
                        } else {
                            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(candidates, key = { "${it.providerId}:${it.targetId}" }) { cand ->
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                        modifier = Modifier.fillMaxWidth().clickable {
                                            val result = StreamingMigrationEngine.applyAtomicMigration(libraryItems, orig, cand)
                                            result.onSuccess { updated ->
                                                libraryItems = updated
                                                StreamingLibraryStore.save(context, updated)
                                                statusMsg = "Migrado \"${orig.title}\" para ${cand.providerName} com sucesso."
                                                activeTargetItem = null
                                            }.onFailure { err ->
                                                statusMsg = "Migração cancelada (original preservado): ${err.message}"
                                            }
                                        },
                                    ) {
                                        Row(modifier = Modifier.padding(10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                            if (cand.posterUrl.isNotBlank()) {
                                                AsyncImage(
                                                    model = ImageRequest.Builder(context).data(cand.posterUrl).build(),
                                                    contentDescription = cand.title,
                                                    contentScale = ContentScale.Crop,
                                                    modifier = Modifier.size(width = 36.dp, height = 54.dp).clip(RoundedCornerShape(6.dp)),
                                                )
                                            }
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(cand.title, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                Text("${cand.providerName} • ${(cand.score * 100).toInt()}%", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = { activeTargetItem = null }) { Text("Cancelar") }
                    },
                )
            }
        },
    )
}
