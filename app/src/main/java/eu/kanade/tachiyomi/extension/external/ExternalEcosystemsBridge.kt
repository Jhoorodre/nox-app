package eu.kanade.tachiyomi.extension.external

import android.content.Context
import eu.kanade.tachiyomi.animesource.AnimeCatalogueSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File

/**
 * Process-wide coordinator for user-configured external audiovisual ecosystems
 * (Stremio HTTP / Nuvio HTTP, Nuvio JS, CloudStream).
 *
 * Clean install starts empty. Stored atomically under `filesDir/external_ecosystems/repos.json`
 * and never stores or syncs credentials/tokens.
 */
object ExternalEcosystemsBridge {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var manager: ExternalEcosystemManager? = null

    private val _repos = MutableStateFlow<List<RegisteredExternalRepo>>(emptyList())
    val repos: StateFlow<List<RegisteredExternalRepo>> = _repos.asStateFlow()

    private val _animeSources = MutableStateFlow<List<AnimeCatalogueSource>>(emptyList())
    val animeSources: StateFlow<List<AnimeCatalogueSource>> = _animeSources.asStateFlow()

    fun getManager(context: Context): ExternalEcosystemManager {
        return manager ?: synchronized(this) {
            manager ?: ExternalEcosystemManager(
                File(context.applicationContext.filesDir, "external_ecosystems/repos.json"),
            ).also { mgr ->
                manager = mgr
                refresh(mgr)
            }
        }
    }

    fun initAsync(context: Context) {
        val appContext = context.applicationContext
        scope.launch {
            getManager(appContext)
        }
    }

    fun refresh(mgr: ExternalEcosystemManager) {
        val list = mgr.listRepos()
        _repos.value = list
        val client = StremioAddonClient()
        val resolved = ArrayList<AnimeCatalogueSource>()
        list.filter { it.enabled && it.format == ExternalRepoFormat.STREMIO }.forEach { record ->
            runCatching {
                val manifest = client.fetchManifest(record.url)
                resolved.add(StremioAnimeSource(manifest, client))
            }
        }
        _animeSources.value = resolved
    }

    fun addOrAutoDetect(
        context: Context,
        rawUrl: String,
        forcedFormat: ExternalRepoFormat? = null,
    ): ExternalRepoAddResult {
        val mgr = getManager(context)
        val result = mgr.addOrAutoDetect(rawUrl, forcedFormat)
        refresh(mgr)
        return result
    }

    fun setEnabled(context: Context, repoId: String, enabled: Boolean) {
        val mgr = getManager(context)
        mgr.setEnabled(repoId, enabled)
        refresh(mgr)
    }

    fun removeRepo(context: Context, repoId: String) {
        val mgr = getManager(context)
        mgr.removeRepo(repoId)
        refresh(mgr)
    }
}
