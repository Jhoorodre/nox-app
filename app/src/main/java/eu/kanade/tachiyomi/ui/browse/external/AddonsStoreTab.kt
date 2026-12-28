package eu.kanade.tachiyomi.ui.browse.external

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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
import eu.kanade.presentation.components.TabContent
import eu.kanade.tachiyomi.extension.external.CloudStreamPluginEntry
import eu.kanade.tachiyomi.extension.external.CloudStreamRepoParser
import eu.kanade.tachiyomi.extension.external.CloudStreamRuntimeShim
import eu.kanade.tachiyomi.extension.external.Cs3CatalogItem
import eu.kanade.tachiyomi.extension.external.Cs3EpisodeItem
import eu.kanade.tachiyomi.extension.external.Cs3LoadDetails
import eu.kanade.tachiyomi.extension.external.Cs3StreamLink
import eu.kanade.tachiyomi.extension.external.ExternalUrlGuard
import eu.kanade.tachiyomi.extension.external.NuvioJsRuntime
import eu.kanade.tachiyomi.extension.external.NuvioPluginEntry
import eu.kanade.tachiyomi.extension.external.NuvioPluginSafety
import eu.kanade.tachiyomi.extension.external.NuvioRepoParser
import eu.kanade.tachiyomi.extension.external.StremioAddonClient
import eu.kanade.tachiyomi.extension.external.StremioManifest
import eu.kanade.tachiyomi.extension.external.StremioMetaDetail
import eu.kanade.tachiyomi.extension.external.StremioMetaPreview
import eu.kanade.tachiyomi.extension.external.StremioStreamItem
import eu.kanade.tachiyomi.extension.external.StremioVideoItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import tachiyomi.i18n.MR
import tachiyomi.i18n.label_extensions
import java.io.File
import java.util.concurrent.TimeUnit

@Serializable
data class ExternalAddonEntry(
    val id: String,
    val name: String,
    val format: String,
    val url: String,
    val enabled: Boolean = true,
    val itemCount: Int = 0,
)

@Serializable
data class InstalledExternalPlugin(
    val id: String,
    val repoId: String,
    val name: String,
    val format: String, // "CloudStream" | "Nuvio JS"
    val pluginUrl: String,
    val version: String,
    val language: String,
    val enabled: Boolean = true,
    val localPath: String = "",
    val providerNames: List<String> = emptyList(),
)

/**
 * Isolated persistent store for external addons/plugins (Stremio, Nuvio JS, CloudStream).
 * Zero pre-installed external addons; strictly separated from traditional Mihon/Aniyomi/Novel stores.
 */
object ExternalAddonsStore {
    private const val PREFS_NAME = "nox_external_addons_store"
    private const val KEY_ENTRIES = "addons_json"
    private const val KEY_PLUGINS = "installed_plugins_json"
    private val json = Json { ignoreUnknownKeys = true }
    private val _revision = MutableStateFlow(0)
    val revision: StateFlow<Int> = _revision.asStateFlow()

    fun list(context: Context): List<ExternalAddonEntry> {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_ENTRIES, null) ?: return emptyList()
        return runCatching { json.decodeFromString<List<ExternalAddonEntry>>(raw) }.getOrDefault(emptyList())
    }

    private fun save(context: Context, entries: List<ExternalAddonEntry>) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_ENTRIES, json.encodeToString(entries)).apply()
        _revision.value += 1
    }

    fun listPlugins(context: Context): List<InstalledExternalPlugin> {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_PLUGINS, null) ?: return emptyList()
        return runCatching { json.decodeFromString<List<InstalledExternalPlugin>>(raw) }.getOrDefault(emptyList())
    }

    private fun savePlugins(context: Context, plugins: List<InstalledExternalPlugin>) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_PLUGINS, json.encodeToString(plugins)).apply()
        _revision.value += 1
    }

    fun installPlugin(context: Context, plugin: InstalledExternalPlugin): List<InstalledExternalPlugin> {
        val next = listPlugins(context).filterNot { it.id == plugin.id } + plugin
        savePlugins(context, next)
        return next
    }

    fun togglePlugin(context: Context, id: String, enabled: Boolean): List<InstalledExternalPlugin> {
        val next = listPlugins(context).map { if (it.id == id) it.copy(enabled = enabled) else it }
        savePlugins(context, next)
        return next
    }

    fun uninstallPlugin(context: Context, id: String): List<InstalledExternalPlugin> {
        val current = listPlugins(context)
        current.firstOrNull { it.id == id }?.localPath?.takeIf { it.isNotBlank() }?.let { path ->
            runCatching { File(path).delete() }
        }
        val next = current.filterNot { it.id == id }
        savePlugins(context, next)
        return next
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

private fun formatItemCount(count: Int): String = if (count == 1) "1 item" else "$count itens"

@Composable
fun addonsStoreTab(): TabContent {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val revision by ExternalAddonsStore.revision.collectAsState()
    val addons = remember(revision) { ExternalAddonsStore.list(context) }
    val installedPlugins = remember(revision) { ExternalAddonsStore.listPlugins(context) }
    var subTab by remember { mutableStateOf("Instalados") }
    var urlInput by remember { mutableStateOf("") }
    var formatFilter by remember { mutableStateOf("Todos") }
    var formatHint by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    // Drill-down state for CloudStream / Nuvio JS repositories (e.g. lietrepo 12 plugins)
    var openRepo by remember { mutableStateOf<ExternalAddonEntry?>(null) }
    var repoLoading by remember { mutableStateOf(false) }
    var cs3Plugins by remember { mutableStateOf<List<CloudStreamPluginEntry>>(emptyList()) }
    var nuvioPlugins by remember { mutableStateOf<List<NuvioPluginEntry>>(emptyList()) }
    var installingId by remember { mutableStateOf<String?>(null) }

    val filteredAddons = remember(addons, formatFilter) {
        addons.filter { formatFilter == "Todos" || it.format == formatFilter }
    }
    val filteredPlugins = remember(installedPlugins, formatFilter) {
        installedPlugins.filter { formatFilter == "Todos" || it.format == formatFilter }
    }
    val httpClient = remember {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    return TabContent(
        titleRes = MR.strings.label_extensions,
        titleOverride = "Addons",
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
                if (openRepo != null) {
                    val repo = openRepo!!
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(repo.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(repo.url, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            TextButton(onClick = { openRepo = null; cs3Plugins = emptyList(); nuvioPlugins = emptyList() }) {
                                Text("Voltar")
                            }
                        }
                    }
                    message?.let { msg ->
                        item { Text(msg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
                    }
                    if (repoLoading) {
                        item { Text("Carregando plugins do repositório...", style = MaterialTheme.typography.bodySmall) }
                    } else if (repo.format == "CloudStream") {
                        items(cs3Plugins, key = { it.internalName }) { p ->
                            val pluginId = "cs3:${repo.id}:${p.internalName}"
                            val installed = installedPlugins.any { it.id == pluginId }
                            Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(p.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(
                                            "${p.language.uppercase()} · v${p.version} · ${p.tvTypes.joinToString(", ").ifBlank { "Geral" }}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    if (installed) {
                                        OutlinedButton(onClick = {
                                            ExternalAddonsStore.uninstallPlugin(context, pluginId)
                                            message = "Removido: ${p.name}"
                                        }) { Text("Desinstalar") }
                                    } else {
                                        Button(
                                            enabled = installingId == null,
                                            onClick = {
                                                installingId = pluginId
                                                message = null
                                                scope.launch {
                                                    val res = withContext(Dispatchers.IO) {
                                                        runCatching {
                                                            val file = CloudStreamRuntimeShim.downloadCs3Archive(context, p.url, httpClient = httpClient)
                                                            val loaded = CloudStreamRuntimeShim.inspectAndGate(file, allowNativeLibs = false, context = context)
                                                            require(loaded.status != eu.kanade.tachiyomi.extension.external.CloudStreamLoadResult.CompatibilityStatus.BLOCKED_NATIVE_LIBS) {
                                                                loaded.message
                                                            }
                                                            ExternalAddonsStore.installPlugin(
                                                                context,
                                                                InstalledExternalPlugin(
                                                                    id = pluginId,
                                                                    repoId = repo.id,
                                                                    name = p.name,
                                                                    format = "CloudStream",
                                                                    pluginUrl = p.url,
                                                                    version = "v${p.version}",
                                                                    language = p.language,
                                                                    enabled = true,
                                                                    localPath = file.absolutePath,
                                                                    providerNames = loaded.registeredProviders,
                                                                ),
                                                            )
                                                            loaded
                                                        }
                                                    }
                                                    installingId = null
                                                    res.onSuccess { message = "Instalado: ${p.name} (${it.status.name})" }
                                                        .onFailure { message = it.message ?: "Erro instalando ${p.name}" }
                                                }
                                            },
                                        ) { Text(if (installingId == pluginId) "Instalando..." else "Instalar") }
                                    }
                                }
                            }
                        }
                    } else {
                        items(nuvioPlugins, key = { it.id }) { p ->
                            val pluginId = "nuvio:${repo.id}:${p.id}"
                            val installed = installedPlugins.any { it.id == pluginId }
                            Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(p.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(
                                            "${p.lang.uppercase()} · v${p.version} · ${p.contentTypes.joinToString(", ").ifBlank { "Streaming" }}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    if (installed) {
                                        OutlinedButton(onClick = {
                                            ExternalAddonsStore.uninstallPlugin(context, pluginId)
                                            message = "Removido: ${p.name}"
                                        }) { Text("Desinstalar") }
                                    } else {
                                        Button(
                                            enabled = installingId == null,
                                            onClick = {
                                                installingId = pluginId
                                                message = null
                                                scope.launch {
                                                    val res = withContext(Dispatchers.IO) {
                                                        runCatching {
                                                            val safeUrl = ExternalUrlGuard.normalizeAndValidate(p.scriptUrl)
                                                            val src = httpClient.newCall(Request.Builder().url(safeUrl).get().build()).execute().use { resp ->
                                                                require(resp.isSuccessful) { "HTTP ${resp.code} baixando plugin JS" }
                                                                resp.body.string()
                                                            }
                                                            NuvioPluginSafety.validateScriptSource(src)
                                                            val dir = File(context.applicationContext.filesDir, "external_ecosystems/nuvio").apply { mkdirs() }
                                                            val file = File(dir, "${p.id.replace(Regex("[^a-zA-Z0-9_-]"), "_")}.js")
                                                            file.writeText(src, Charsets.UTF_8)
                                                            ExternalAddonsStore.installPlugin(
                                                                context,
                                                                InstalledExternalPlugin(
                                                                    id = pluginId,
                                                                    repoId = repo.id,
                                                                    name = p.name,
                                                                    format = "Nuvio JS",
                                                                    pluginUrl = safeUrl,
                                                                    version = p.version,
                                                                    language = p.lang,
                                                                    enabled = true,
                                                                    localPath = file.absolutePath,
                                                                ),
                                                            )
                                                        }
                                                    }
                                                    installingId = null
                                                    res.onSuccess { message = "Instalado: ${p.name}" }
                                                        .onFailure { message = it.message ?: "Erro instalando ${p.name}" }
                                                }
                                            },
                                        ) { Text(if (installingId == pluginId) "Instalando..." else "Instalar") }
                                    }
                                }
                            }
                        }
                    }
                    return@LazyColumn
                }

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
                                text = "Loja independente para Stremio, Nuvio JS e CloudStream (.cs3). P2P/BitTorrent: Desativado por padrão.",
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
                                            urlInput = ""
                                            subTab = if (added.format == "Stremio") "Instalados" else "Repositórios"
                                            message = "Adicionado: ${added.name} (${added.format} · ${formatItemCount(added.itemCount)})."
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
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("Instalados", "Repositórios").forEach { t ->
                            FilterChip(selected = subTab == t, onClick = { subTab = t }, label = { Text(t) })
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

                if (subTab == "Instalados") {
                    val stremioInstalled = filteredAddons.filter { it.format == "Stremio" }
                    if (stremioInstalled.isEmpty() && filteredPlugins.isEmpty()) {
                        item {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                            ) {
                                Text(
                                    text = "Nenhum addon ou plugin instalado. Adicione um addon Stremio ou abra um repositório em Repositórios.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(16.dp),
                                )
                            }
                        }
                    }
                    items(stremioInstalled, key = { it.id }) { entry ->
                        Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(entry.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("${entry.format} · ${formatItemCount(entry.itemCount)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text(entry.url, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                Switch(checked = entry.enabled, onCheckedChange = { ExternalAddonsStore.toggle(context, entry.id, it) })
                                TextButton(onClick = { ExternalAddonsStore.remove(context, entry.id) }) { Text("Remover") }
                            }
                        }
                    }
                    items(filteredPlugins, key = { it.id }) { plugin ->
                        Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(plugin.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("${plugin.format} · ${plugin.language.uppercase()} · ${plugin.version}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Switch(checked = plugin.enabled, onCheckedChange = { ExternalAddonsStore.togglePlugin(context, plugin.id, it) })
                                TextButton(onClick = { ExternalAddonsStore.uninstallPlugin(context, plugin.id) }) { Text("Remover") }
                            }
                        }
                    }
                } else {
                    if (filteredAddons.isEmpty()) {
                        item {
                            Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
                                Text(
                                    text = "Nenhum repositório cadastrado.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(16.dp),
                                )
                            }
                        }
                    } else {
                        items(filteredAddons, key = { it.id }) { entry ->
                            Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                                Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(entry.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text("${entry.format} · ${formatItemCount(entry.itemCount)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            Text(entry.url, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                        Switch(checked = entry.enabled, onCheckedChange = { ExternalAddonsStore.toggle(context, entry.id, it) })
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        if (entry.format == "CloudStream" || entry.format == "Nuvio JS") {
                                            OutlinedButton(onClick = {
                                                openRepo = entry
                                                repoLoading = true
                                                message = null
                                                cs3Plugins = emptyList()
                                                nuvioPlugins = emptyList()
                                                scope.launch {
                                                    val res = withContext(Dispatchers.IO) {
                                                        runCatching {
                                                            if (entry.format == "CloudStream") {
                                                                CloudStreamRepoParser().fetchRepository(entry.url).plugins to emptyList<NuvioPluginEntry>()
                                                            } else {
                                                                emptyList<CloudStreamPluginEntry>() to NuvioRepoParser().fetchRepository(entry.url).plugins
                                                            }
                                                        }
                                                    }
                                                    repoLoading = false
                                                    res.onSuccess { (cs3, nuv) ->
                                                        cs3Plugins = cs3
                                                        nuvioPlugins = nuv
                                                    }.onFailure { t ->
                                                        message = t.message ?: "Erro abrindo repositório."
                                                    }
                                                }
                                            }) {
                                                Text("Abrir repositório")
                                            }
                                        }
                                        TextButton(onClick = { ExternalAddonsStore.remove(context, entry.id) }) {
                                            Text("Remover")
                                        }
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

@Composable
fun streamingSourcesTab(onOpenAddonsStore: () -> Unit): TabContent {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val revision by ExternalAddonsStore.revision.collectAsState()
    val stremioClient = remember { StremioAddonClient() }
    val activeStremioAddons = remember(revision) {
        ExternalAddonsStore.list(context).filter { it.enabled && it.format == "Stremio" }
    }
    val activePlugins = remember(revision) {
        ExternalAddonsStore.listPlugins(context).filter { it.enabled }
    }

    var selectedSourceKey by remember { mutableStateOf<String?>(null) }
    var selectedManifest by remember { mutableStateOf<StremioManifest?>(null) }
    var selectedPlugin by remember { mutableStateOf<InstalledExternalPlugin?>(null) }
    var stremioItems by remember { mutableStateOf<List<StremioMetaPreview>>(emptyList()) }
    var stremioMeta by remember { mutableStateOf<StremioMetaDetail?>(null) }
    var stremioVideo by remember { mutableStateOf<StremioVideoItem?>(null) }
    var stremioStreams by remember { mutableStateOf<List<StremioStreamItem>>(emptyList()) }

    var cs3Items by remember { mutableStateOf<List<Cs3CatalogItem>>(emptyList()) }
    var cs3Details by remember { mutableStateOf<Cs3LoadDetails?>(null) }
    var cs3Links by remember { mutableStateOf<List<Cs3StreamLink>>(emptyList()) }

    var search by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var statusMsg by remember { mutableStateOf<String?>(null) }

    val hasAnySource = activeStremioAddons.isNotEmpty() || activePlugins.isNotEmpty()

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
                if (!hasAnySource) {
                    item {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text("Nenhum addon ou plugin de Streaming ativo", fontWeight = FontWeight.SemiBold)
                                Text(
                                    "Adicione um addon Stremio ou instale um plugin Nuvio JS / CloudStream em Addons e Plugins.",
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
                            activeStremioAddons.forEach { entry ->
                                FilterChip(
                                    selected = selectedSourceKey == entry.id,
                                    onClick = {
                                        selectedSourceKey = entry.id
                                        selectedPlugin = null
                                        cs3Items = emptyList(); cs3Details = null; cs3Links = emptyList()
                                        stremioMeta = null; stremioStreams = emptyList()
                                        loading = true; statusMsg = null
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
                                            res.onSuccess { (m, list) -> selectedManifest = m; stremioItems = list }
                                                .onFailure { statusMsg = it.message ?: "Erro ao carregar addon." }
                                        }
                                    },
                                    label = { Text(entry.name) },
                                )
                            }
                            activePlugins.forEach { plugin ->
                                FilterChip(
                                    selected = selectedSourceKey == plugin.id,
                                    onClick = {
                                        selectedSourceKey = plugin.id
                                        selectedManifest = null
                                        selectedPlugin = plugin
                                        stremioItems = emptyList(); stremioMeta = null; stremioStreams = emptyList()
                                        cs3Items = emptyList(); cs3Details = null; cs3Links = emptyList()
                                        loading = true; statusMsg = null
                                        scope.launch {
                                            val res = withContext(Dispatchers.IO) {
                                                runCatching {
                                                    if (plugin.format == "CloudStream") {
                                                        val file = File(plugin.localPath)
                                                        val loaded = CloudStreamRuntimeShim.inspectAndGate(file, allowNativeLibs = false, context = context)
                                                        val pName = loaded.registeredProviders.firstOrNull()
                                                            ?: plugin.providerNames.firstOrNull()
                                                            ?: plugin.name
                                                        val provider = CloudStreamRuntimeShim.findProvider(pName)
                                                            ?: error("Provedor CloudStream indisponível (${loaded.message})")
                                                        CloudStreamRuntimeShim.fetchMainPageOrSearch(provider, query = null, page = 1)
                                                    } else {
                                                        val script = File(plugin.localPath).readText(Charsets.UTF_8)
                                                        NuvioJsRuntime(plugin.id, context = context).use { rt ->
                                                            rt.loadPlugin(script)
                                                            val raw = rt.evaluateAsync("(typeof getCatalog === 'function' ? getCatalog() : (typeof getHome === 'function' ? getHome() : Promise.resolve([])))")
                                                            parseNuvioCatalog(raw)
                                                        }
                                                    }
                                                }
                                            }
                                            loading = false
                                            res.onSuccess { cs3Items = it }
                                                .onFailure { statusMsg = it.message ?: "Erro ao carregar plugin." }
                                        }
                                    },
                                    label = { Text("${plugin.name} (${if (plugin.format == "CloudStream") "CS3" else "JS"})") },
                                )
                            }
                        }
                    }

                    if (selectedManifest != null || selectedPlugin != null) {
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
                                        loading = true; statusMsg = null
                                        val q = search.trim()
                                        val manifest = selectedManifest
                                        val plugin = selectedPlugin
                                        scope.launch {
                                            val res = withContext(Dispatchers.IO) {
                                                runCatching {
                                                    if (manifest != null) {
                                                        val firstCat = manifest.catalogs.firstOrNull()
                                                            ?: error("Addon sem catálogo disponível.")
                                                        stremioMeta = null; stremioStreams = emptyList()
                                                        stremioItems = stremioClient.fetchCatalog(manifest, firstCat.type, firstCat.id, q.ifBlank { null })
                                                    } else if (plugin != null && plugin.format == "CloudStream") {
                                                        val pName = plugin.providerNames.firstOrNull() ?: plugin.name
                                                        val provider = CloudStreamRuntimeShim.findProvider(pName)
                                                            ?: error("Provedor CloudStream não carregado.")
                                                        cs3Details = null; cs3Links = emptyList()
                                                        cs3Items = CloudStreamRuntimeShim.fetchMainPageOrSearch(provider, q.ifBlank { null }, 1)
                                                    } else if (plugin != null) {
                                                        val script = File(plugin.localPath).readText(Charsets.UTF_8)
                                                        cs3Details = null; cs3Links = emptyList()
                                                        cs3Items = NuvioJsRuntime(plugin.id, context = context).use { rt ->
                                                            rt.loadPlugin(script)
                                                            val escaped = Json.encodeToString(q)
                                                            val raw = rt.evaluateAsync("(typeof search === 'function' ? search($escaped) : Promise.resolve([]))")
                                                            parseNuvioCatalog(raw)
                                                        }
                                                    }
                                                }
                                            }
                                            loading = false
                                            res.onFailure { statusMsg = it.message ?: "Erro na busca." }
                                        }
                                    },
                                ) {
                                    Text("Ir")
                                }
                            }
                        }
                    }

                    statusMsg?.let { msg ->
                        item { Text(msg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                    }

                    if (loading) {
                        item { Text("Carregando...", style = MaterialTheme.typography.bodySmall) }
                    }

                    if (selectedManifest != null) {
                        val meta = stremioMeta
                        if (meta != null) {
                            item {
                                Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                            Text(meta.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                            TextButton(onClick = { stremioMeta = null; stremioStreams = emptyList() }) { Text("Voltar") }
                                        }
                                        if (meta.description.isNotBlank()) Text(meta.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        stremioVideo?.let { Text("Selecionado: ${it.title}", style = MaterialTheme.typography.labelMedium) }
                                    }
                                }
                            }
                            items(stremioStreams) { s ->
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    modifier = Modifier.fillMaxWidth().clickable {
                                        if (s.url.isNotBlank()) {
                                            context.startActivity(
                                                ExternalStreamPlayerActivity.newIntent(
                                                    context = context,
                                                    url = s.url,
                                                    title = "${meta.name} — ${s.title}",
                                                    headers = s.headers,
                                                ),
                                            )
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
                            items(meta.videos, key = { it.id }) { v ->
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                    modifier = Modifier.fillMaxWidth().clickable {
                                        val m = selectedManifest ?: return@clickable
                                        stremioVideo = v
                                        loading = true
                                        scope.launch {
                                            val res = withContext(Dispatchers.IO) { runCatching { stremioClient.fetchStreams(m, meta.type, v.id) } }
                                            loading = false
                                            res.onSuccess { stremioStreams = it }.onFailure { statusMsg = it.message }
                                        }
                                    },
                                ) {
                                    Text(v.title, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(12.dp))
                                }
                            }
                        } else {
                            items(stremioItems, key = { it.id }) { preview ->
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    modifier = Modifier.fillMaxWidth().clickable {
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
                                            res.onSuccess { (d, direct) -> stremioMeta = d; stremioStreams = direct }
                                                .onFailure { statusMsg = it.message }
                                        }
                                    },
                                ) {
                                    Column(modifier = Modifier.padding(12.dp)) {
                                        Text(preview.name, fontWeight = FontWeight.Medium)
                                        if (preview.description.isNotBlank()) {
                                            Text(preview.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                }
                            }
                        }
                    } else if (selectedPlugin != null) {
                        val plugin = selectedPlugin!!
                        val details = cs3Details
                        if (details != null) {
                            item {
                                Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                            Text(details.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                            TextButton(onClick = { cs3Details = null; cs3Links = emptyList() }) { Text("Voltar") }
                                        }
                                        if (details.plot.isNotBlank()) Text(details.plot, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                            items(cs3Links) { link ->
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    modifier = Modifier.fillMaxWidth().clickable {
                                        val hdrs = buildMap {
                                            putAll(link.headers)
                                            if (link.referer.isNotBlank() && keys.none { it.equals("referer", ignoreCase = true) }) {
                                                put("Referer", link.referer)
                                            }
                                        }
                                        context.startActivity(
                                            ExternalStreamPlayerActivity.newIntent(
                                                context = context,
                                                url = link.url,
                                                title = "${details.name} — ${link.name}",
                                                headers = hdrs,
                                                subtitles = link.subtitles.map { it.second },
                                            ),
                                        )
                                    },
                                ) {
                                    Column(modifier = Modifier.padding(12.dp)) {
                                        Text("${link.name} (${link.source})", fontWeight = FontWeight.Medium)
                                        Text(if (link.isM3u8) "HLS Stream" else "Vídeo direto", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                            items(details.episodes, key = { it.data }) { ep ->
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                    modifier = Modifier.fillMaxWidth().clickable {
                                        loading = true
                                        scope.launch {
                                            val res = withContext(Dispatchers.IO) {
                                                runCatching {
                                                    if (plugin.format == "CloudStream") {
                                                        val pName = plugin.providerNames.firstOrNull() ?: plugin.name
                                                        val provider = CloudStreamRuntimeShim.findProvider(pName)
                                                            ?: error("Provedor CloudStream indisponível.")
                                                        CloudStreamRuntimeShim.loadLinks(provider, ep.data)
                                                    } else {
                                                        val script = File(plugin.localPath).readText(Charsets.UTF_8)
                                                        NuvioJsRuntime(plugin.id, context = context).use { rt ->
                                                            rt.loadPlugin(script)
                                                            val arg = Json.encodeToString(ep.data)
                                                            val raw = rt.evaluateAsync("(typeof getStreams === 'function' ? getStreams($arg) : Promise.resolve([]))")
                                                            parseNuvioStreams(raw)
                                                        }
                                                    }
                                                }
                                            }
                                            loading = false
                                            res.onSuccess { links ->
                                                cs3Links = links
                                                if (links.isEmpty()) statusMsg = "Nenhum stream retornado para ${ep.name}."
                                            }.onFailure { statusMsg = it.message }
                                        }
                                    },
                                ) {
                                    Text(ep.name, modifier = Modifier.padding(12.dp))
                                }
                            }
                        } else {
                            items(cs3Items, key = { it.url }) { item ->
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    modifier = Modifier.fillMaxWidth().clickable {
                                        if (plugin.format == "CloudStream") {
                                            loading = true
                                            scope.launch {
                                                val res = withContext(Dispatchers.IO) {
                                                    runCatching {
                                                        val pName = plugin.providerNames.firstOrNull() ?: plugin.name
                                                        val provider = CloudStreamRuntimeShim.findProvider(pName)
                                                            ?: error("Provedor CloudStream indisponível.")
                                                        CloudStreamRuntimeShim.loadDetails(provider, item.url)
                                                    }
                                                }
                                                loading = false
                                                res.onSuccess { cs3Details = it }.onFailure { statusMsg = it.message }
                                            }
                                        } else {
                                            cs3Details = Cs3LoadDetails(
                                                name = item.name,
                                                url = item.url,
                                                posterUrl = item.posterUrl,
                                                episodes = listOf(Cs3EpisodeItem(item.name, item.url, null, 1)),
                                            )
                                        }
                                    },
                                ) {
                                    Row(
                                        modifier = Modifier.padding(10.dp),
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        if (item.posterUrl.isNotBlank()) {
                                            AsyncImage(
                                                model = item.posterUrl,
                                                contentDescription = item.name,
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier
                                                    .size(width = 52.dp, height = 74.dp)
                                                    .clip(RoundedCornerShape(8.dp)),
                                            )
                                        }
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                item.name,
                                                fontWeight = FontWeight.Medium,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            if (item.type.isNotBlank()) {
                                                Text(
                                                    item.type,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                        }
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

private fun parseNuvioCatalog(raw: String): List<Cs3CatalogItem> {
    val el = runCatching { Json.parseToJsonElement(raw) }.getOrNull() ?: return emptyList()
    val arr: JsonArray = when (el) {
        is JsonArray -> el
        is JsonObject -> (el["items"] as? JsonArray) ?: (el["metas"] as? JsonArray) ?: return emptyList()
        else -> return emptyList()
    }
    return arr.mapNotNull { item ->
        val obj = item as? JsonObject ?: return@mapNotNull null
        val name = obj["name"]?.jsonPrimitive?.contentOrNull
            ?: obj["title"]?.jsonPrimitive?.contentOrNull
            ?: return@mapNotNull null
        val url = obj["id"]?.jsonPrimitive?.contentOrNull
            ?: obj["url"]?.jsonPrimitive?.contentOrNull
            ?: return@mapNotNull null
        val poster = obj["poster"]?.jsonPrimitive?.contentOrNull
            ?: obj["posterUrl"]?.jsonPrimitive?.contentOrNull
            ?: ""
        val type = obj["type"]?.jsonPrimitive?.contentOrNull.orEmpty()
        Cs3CatalogItem(name = name, url = url, posterUrl = poster, type = type)
    }
}

private fun parseNuvioStreams(raw: String): List<Cs3StreamLink> {
    val el = runCatching { Json.parseToJsonElement(raw) }.getOrNull() ?: return emptyList()
    val arr: JsonArray = when (el) {
        is JsonArray -> el
        is JsonObject -> (el["streams"] as? JsonArray) ?: return emptyList()
        else -> return emptyList()
    }
    return arr.mapNotNull { item ->
        val obj = item as? JsonObject ?: return@mapNotNull null
        val url = obj["url"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (url.isBlank()) return@mapNotNull null
        val name = obj["name"]?.jsonPrimitive?.contentOrNull
            ?: obj["title"]?.jsonPrimitive?.contentOrNull
            ?: "Stream"
        val source = obj["provider"]?.jsonPrimitive?.contentOrNull ?: "Nuvio JS"
        val hdrs = (obj["headers"] as? JsonObject)?.mapValues { it.value.jsonPrimitive.contentOrNull.orEmpty() }.orEmpty()
        Cs3StreamLink(
            name = name,
            source = source,
            url = url,
            isM3u8 = url.contains(".m3u8", ignoreCase = true),
            headers = hdrs,
        )
    }
}
