package eu.kanade.tachiyomi.ui.browse.external

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.components.TabContent
import eu.kanade.tachiyomi.extension.external.CloudStreamRepoParser
import eu.kanade.tachiyomi.extension.external.ExternalUrlGuard
import eu.kanade.tachiyomi.extension.external.NuvioRepoParser
import eu.kanade.tachiyomi.extension.external.StremioAddonClient
import eu.kanade.tachiyomi.extension.external.StremioManifest
import eu.kanade.tachiyomi.extension.external.StremioMetaDetail
import eu.kanade.tachiyomi.extension.external.StremioMetaPreview
import eu.kanade.tachiyomi.extension.external.StremioStreamItem
import eu.kanade.tachiyomi.extension.external.StremioVideoItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import tachiyomi.i18n.MR
import tachiyomi.i18n.label_extensions

@Serializable
data class ExternalAddonEntry(
    val id: String,
    val name: String,
    val format: String,
    val url: String,
    val enabled: Boolean = true,
    val itemCount: Int = 0,
)

/**
 * Isolated persistent store for external addons/plugins (Stremio, Nuvio JS, CloudStream).
 * Zero pre-installed external addons; strictly separated from traditional Mihon/Aniyomi/Novel stores.
 */
object ExternalAddonsStore {
    private const val PREFS_NAME = "nox_external_addons_store"
    private const val KEY_ENTRIES = "addons_json"
    private val json = Json { ignoreUnknownKeys = true }

    fun list(context: Context): List<ExternalAddonEntry> {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_ENTRIES, null) ?: return emptyList()
        return runCatching { json.decodeFromString<List<ExternalAddonEntry>>(raw) }.getOrDefault(emptyList())
    }

    private fun save(context: Context, entries: List<ExternalAddonEntry>) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_ENTRIES, json.encodeToString(entries)).apply()
    }

    fun add(context: Context, rawUrl: String, formatHint: String = ""): Result<ExternalAddonEntry> = runCatching {
        val normalized = ExternalUrlGuard.normalizeAndValidate(rawUrl)
        val existing = list(context)
        val stremioClient = StremioAddonClient()
        val chosen = formatHint.lowercase()

        val entry = when {
            chosen == "stremio" || normalized.endsWith("/manifest.json", ignoreCase = true) || rawUrl.trim().startsWith("stremio://", ignoreCase = true) -> {
                val canon = stremioClient.canonicalizeManifestUrl(rawUrl)
                require(existing.none { it.format == "Stremio" && stremioClient.canonicalizeManifestUrl(it.url) == canon }) {
                    "Este addon Stremio já está instalado (URL duplicada)."
                }
                val manifest = stremioClient.fetchManifest(canon)
                ExternalAddonEntry(
                    id = "stremio:${manifest.id.lowercase()}",
                    name = manifest.name,
                    format = "Stremio",
                    url = canon,
                    enabled = true,
                    itemCount = manifest.catalogs.size,
                )
            }
            chosen == "cloudstream" -> {
                require(existing.none { it.url.equals(normalized, ignoreCase = true) }) {
                    "Este repositório CloudStream já está instalado."
                }
                val repo = CloudStreamRepoParser().fetchRepository(normalized)
                ExternalAddonEntry(
                    id = "cloudstream:${normalized.hashCode()}",
                    name = repo.name,
                    format = "CloudStream",
                    url = normalized,
                    enabled = true,
                    itemCount = repo.plugins.size,
                )
            }
            chosen == "nuvio_js" -> {
                require(existing.none { it.url.equals(normalized, ignoreCase = true) }) {
                    "Este repositório Nuvio JS já está instalado."
                }
                val repo = NuvioRepoParser().fetchRepository(normalized)
                ExternalAddonEntry(
                    id = "nuvio:${normalized.hashCode()}",
                    name = repo.name,
                    format = "Nuvio JS",
                    url = normalized,
                    enabled = true,
                    itemCount = repo.plugins.size,
                )
            }
            else -> {
                // Auto-detect Stremio first, then CloudStream, then Nuvio JS.
                runCatching {
                    val canon = stremioClient.canonicalizeManifestUrl(rawUrl)
                    val manifest = stremioClient.fetchManifest(canon)
                    require(existing.none { it.format == "Stremio" && stremioClient.canonicalizeManifestUrl(it.url) == canon }) {
                        "Este addon Stremio já está instalado (URL duplicada)."
                    }
                    ExternalAddonEntry(
                        id = "stremio:${manifest.id.lowercase()}",
                        name = manifest.name,
                        format = "Stremio",
                        url = canon,
                        enabled = true,
                        itemCount = manifest.catalogs.size,
                    )
                }.getOrElse {
                    runCatching {
                        val repo = CloudStreamRepoParser().fetchRepository(normalized)
                        ExternalAddonEntry(
                            id = "cloudstream:${normalized.hashCode()}",
                            name = repo.name,
                            format = "CloudStream",
                            url = normalized,
                            enabled = true,
                            itemCount = repo.plugins.size,
                        )
                    }.getOrElse {
                        val repo = NuvioRepoParser().fetchRepository(normalized)
                        ExternalAddonEntry(
                            id = "nuvio:${normalized.hashCode()}",
                            name = repo.name,
                            format = "Nuvio JS",
                            url = normalized,
                            enabled = true,
                            itemCount = repo.plugins.size,
                        )
                    }
                }
            }
        }
        save(context, existing + entry)
        entry
    }

    fun toggle(context: Context, id: String, enabled: Boolean): List<ExternalAddonEntry> {
        val next = list(context).map { if (it.id == id) it.copy(enabled = enabled) else it }
        save(context, next)
        return next
    }

    fun remove(context: Context, id: String): List<ExternalAddonEntry> {
        val next = list(context).filterNot { it.id == id }
        save(context, next)
        return next
    }
}

@Composable
fun addonsStoreTab(): TabContent {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var addons by remember { mutableStateOf(ExternalAddonsStore.list(context)) }
    var urlInput by remember { mutableStateOf("") }
    var formatFilter by remember { mutableStateOf("Todos") }
    var formatHint by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    val filtered = remember(addons, formatFilter) {
        addons.filter { formatFilter == "Todos" || it.format == formatFilter }
    }

    return TabContent(
        titleRes = MR.strings.label_extensions,
        titleOverride = "Addons e Plugins",
        content = { contentPadding, _ ->
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 12.dp,
                    bottom = contentPadding.calculateBottomPadding() + 24.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "Addons e Plugins",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = "Loja independente para Stremio, Nuvio JS e CloudStream (.cs3). Nenhum addon externo vem pré-instalado. P2P/BitTorrent: Desativado por padrão.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            OutlinedTextField(
                                value = urlInput,
                                onValueChange = { urlInput = it },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true,
                                label = { Text("URL HTTPS do manifesto ou repositório") },
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                listOf("" to "Auto", "stremio" to "Stremio", "nuvio_js" to "Nuvio", "cloudstream" to "CS3").forEach { (key, label) ->
                                    FilterChip(
                                        selected = formatHint == key,
                                        onClick = { formatHint = key },
                                        label = { Text(label) },
                                    )
                                }
                            }
                            Button(
                                enabled = !busy && urlInput.isNotBlank(),
                                onClick = {
                                    busy = true
                                    message = null
                                    val target = urlInput.trim()
                                    val hint = formatHint
                                    scope.launch {
                                        val res = withContext(Dispatchers.IO) {
                                            ExternalAddonsStore.add(context, target, hint)
                                        }
                                        busy = false
                                        res.onSuccess { added ->
                                            addons = ExternalAddonsStore.list(context)
                                            urlInput = ""
                                            message = "Adicionado: ${added.name} (${added.format})."
                                        }.onFailure { t ->
                                            message = t.message ?: "Manifesto inválido."
                                        }
                                    }
                                },
                            ) {
                                Text(if (busy) "Validando..." else "Adicionar")
                            }
                            message?.let { msg ->
                                Text(
                                    text = msg,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    }
                }

                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("Todos", "Stremio", "Nuvio JS", "CloudStream").forEach { label ->
                            FilterChip(
                                selected = formatFilter == label,
                                onClick = { formatFilter = label },
                                label = { Text(label) },
                            )
                        }
                    }
                }

                if (filtered.isEmpty()) {
                    item {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                        ) {
                            Text(
                                text = "Nenhum addon instalado. Extensões tradicionais de Mangá, Anime e Light Novel continuam na aba Extensões.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(16.dp),
                            )
                        }
                    }
                } else {
                    items(filtered, key = { it.id }) { entry ->
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = entry.name,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = "${entry.format} · ${entry.itemCount} itens",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Switch(
                                    checked = entry.enabled,
                                    onCheckedChange = { enabled ->
                                        addons = ExternalAddonsStore.toggle(context, entry.id, enabled)
                                    },
                                )
                                TextButton(
                                    onClick = {
                                        addons = ExternalAddonsStore.remove(context, entry.id)
                                    },
                                ) {
                                    Text("Remover")
                                }
                            }
                        }
                    }
                }
            }
        },
    )
}

@Composable
fun streamingSourcesTab(onOpenAddonsStore: () -> Unit): TabContent {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val stremioClient = remember { StremioAddonClient() }
    val activeAddons = remember(context) {
        ExternalAddonsStore.list(context).filter { it.enabled && it.format == "Stremio" }
    }
    var selectedManifest by remember { mutableStateOf<StremioManifest?>(null) }
    var items by remember { mutableStateOf<List<StremioMetaPreview>>(emptyList()) }
    var selectedMeta by remember { mutableStateOf<StremioMetaDetail?>(null) }
    var selectedVideo by remember { mutableStateOf<StremioVideoItem?>(null) }
    var streams by remember { mutableStateOf<List<StremioStreamItem>>(emptyList()) }
    var search by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var statusMsg by remember { mutableStateOf<String?>(null) }

    return TabContent(
        titleRes = MR.strings.label_extensions,
        titleOverride = "Streaming",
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
                if (activeAddons.isEmpty()) {
                    item {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text("Nenhum addon de Streaming ativo", fontWeight = FontWeight.SemiBold)
                                Text(
                                    "Adicione um addon Stremio, Nuvio JS ou CloudStream em Addons e Plugins. Nenhum trabalho em segundo plano roda enquanto Streaming está ocioso.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Button(onClick = onOpenAddonsStore) {
                                    Text("Abrir Addons e Plugins")
                                }
                            }
                        }
                    }
                } else {
                    item {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            activeAddons.forEach { entry ->
                                FilterChip(
                                    selected = selectedManifest?.manifestUrl == entry.url,
                                    onClick = {
                                        loading = true
                                        statusMsg = null
                                        selectedMeta = null
                                        streams = emptyList()
                                        scope.launch {
                                            val res = withContext(Dispatchers.IO) {
                                                runCatching {
                                                    val m = stremioClient.fetchManifest(entry.url)
                                                    val cat = m.catalogs.firstOrNull()
                                                    val list = if (cat != null) stremioClient.fetchCatalog(m, cat.type, cat.id) else emptyList()
                                                    m to list
                                                }
                                            }
                                            loading = false
                                            res.onSuccess { (m, list) ->
                                                selectedManifest = m
                                                items = list
                                            }.onFailure { t ->
                                                statusMsg = t.message ?: "Erro ao carregar addon."
                                            }
                                        }
                                    },
                                    label = { Text(entry.name) },
                                )
                            }
                        }
                    }

                    selectedManifest?.let { manifest ->
                        val firstCat = manifest.catalogs.firstOrNull()
                        if (firstCat != null) {
                            item {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    OutlinedTextField(
                                        value = search,
                                        onValueChange = { search = it },
                                        modifier = Modifier.weight(1f),
                                        singleLine = true,
                                        label = { Text("Buscar") },
                                    )
                                    OutlinedButton(
                                        enabled = !loading,
                                        onClick = {
                                            loading = true
                                            selectedMeta = null
                                            streams = emptyList()
                                            scope.launch {
                                                val res = withContext(Dispatchers.IO) {
                                                    runCatching {
                                                        stremioClient.fetchCatalog(manifest, firstCat.type, firstCat.id, search.trim().ifBlank { null })
                                                    }
                                                }
                                                loading = false
                                                res.onSuccess { items = it }
                                                    .onFailure { statusMsg = it.message }
                                            }
                                        },
                                    ) {
                                        Text("Ir")
                                    }
                                }
                            }
                        }
                    }

                    statusMsg?.let { msg ->
                        item {
                            Text(msg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        }
                    }

                    if (loading) {
                        item { Text("Carregando...", style = MaterialTheme.typography.bodySmall) }
                    }

                    val meta = selectedMeta
                    if (meta != null) {
                        item {
                            Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(meta.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                        TextButton(onClick = { selectedMeta = null; streams = emptyList() }) { Text("Voltar") }
                                    }
                                    if (meta.description.isNotBlank()) {
                                        Text(meta.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    selectedVideo?.let { v ->
                                        Text("Selecionado: ${v.title}", style = MaterialTheme.typography.labelMedium)
                                    }
                                }
                            }
                        }
                        if (streams.isNotEmpty()) {
                            items(streams) { s ->
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            if (s.url.isNotBlank()) {
                                                runCatching {
                                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(s.url)))
                                                }.onFailure { statusMsg = it.message }
                                            } else {
                                                statusMsg = s.unsupportedReason ?: "Fonte requer Debrid ou motor P2P desativado por padrão."
                                            }
                                        },
                                ) {
                                    Column(modifier = Modifier.padding(12.dp)) {
                                        Text(s.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                        if (s.isTorrentInfoHash) {
                                            Text("Magnet/P2P (requer Debrid ou consentimento P2P)", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                }
                            }
                        }
                        if (meta.videos.isNotEmpty()) {
                            items(meta.videos, key = { it.id }) { v ->
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            val m = selectedManifest ?: return@clickable
                                            selectedVideo = v
                                            loading = true
                                            scope.launch {
                                                val res = withContext(Dispatchers.IO) {
                                                    runCatching { stremioClient.fetchStreams(m, meta.type, v.id) }
                                                }
                                                loading = false
                                                res.onSuccess { streams = it }
                                                    .onFailure { statusMsg = it.message }
                                            }
                                        },
                                ) {
                                    Text(
                                        text = v.title,
                                        style = MaterialTheme.typography.bodyMedium,
                                        modifier = Modifier.padding(12.dp),
                                    )
                                }
                            }
                        }
                    } else {
                        items(items, key = { it.id }) { preview ->
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        val m = selectedManifest ?: return@clickable
                                        loading = true
                                        scope.launch {
                                            val res = withContext(Dispatchers.IO) {
                                                runCatching {
                                                    val d = stremioClient.fetchMeta(m, preview.type, preview.id)
                                                    val direct = if (d.videos.isEmpty()) stremioClient.fetchStreams(m, d.type, d.id) else emptyList()
                                                    d to direct
                                                }
                                            }
                                            loading = false
                                            res.onSuccess { (d, direct) ->
                                                selectedMeta = d
                                                streams = direct
                                            }.onFailure { statusMsg = it.message }
                                        }
                                    },
                            ) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    Text(preview.name, fontWeight = FontWeight.Medium)
                                    if (preview.description.isNotBlank()) {
                                        Text(
                                            preview.description,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
    )
}
