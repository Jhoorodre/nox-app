package eu.kanade.presentation.more.settings.screen.data

import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import com.hippo.unifile.UniFile
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.util.Screen
import eu.kanade.tachiyomi.data.cache.ChapterCache
import eu.kanade.tachiyomi.data.cache.CoverCache
import eu.kanade.tachiyomi.util.storage.DiskUtil
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tachiyomi.domain.storage.service.StorageManager
import tachiyomi.presentation.core.components.material.Scaffold
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File

private data class StorageBucket(
    val id: String,
    val title: String,
    val description: String,
    val bytes: Long,
    val canClear: Boolean,
    val clearAction: suspend () -> Unit,
)

/**
 * Storage breakdown overview (inspired by Mihon PR #1974 / Kumo storage screen).
 * Keeps library works safe by default and requires explicit confirmation per bucket.
 */
object StorageScreen : Screen() {

    private fun uniFileSize(dir: UniFile?): Long {
        if (dir == null || !dir.exists()) return 0L
        if (dir.isFile) return dir.length().coerceAtLeast(0L)
        var total = 0L
        dir.listFiles()?.forEach { child ->
            total += if (child.isDirectory) uniFileSize(child) else child.length().coerceAtLeast(0L)
        }
        return total
    }

    private fun deleteUniFileContents(dir: UniFile?) {
        if (dir == null || !dir.exists() || !dir.isDirectory) return
        dir.listFiles()?.forEach { child ->
            runCatching { child.delete() }
        }
    }

    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val context = androidx.compose.ui.platform.LocalContext.current
        val scope = rememberCoroutineScope()
        val chapterCache = remember { Injekt.get<ChapterCache>() }
        val storageManager = remember { Injekt.get<StorageManager>() }

        var reloadTick by remember { mutableIntStateOf(0) }
        var isScanning by remember { mutableStateOf(true) }
        var buckets by remember { mutableStateOf<List<StorageBucket>>(emptyList()) }
        var confirmTarget by remember { mutableStateOf<StorageBucket?>(null) }

        LaunchedEffect(reloadTick) {
            isScanning = true
            buckets = withContext(Dispatchers.IO) {
                val chapterCacheDir = File(context.cacheDir, "chapter_disk_cache")
                val chapterCacheBytes = DiskUtil.getDirectorySize(chapterCacheDir)
                val coverCacheDir = context.getExternalFilesDir("covers") ?: File(context.filesDir, "covers")
                val coverCacheBytes = DiskUtil.getDirectorySize(coverCacheDir)
                val translationsDir = storageManager.getTranslationsDirectory()
                val ocrCacheDir = File(context.cacheDir, "ocr_cache")
                val ocrModelsDir = File(context.filesDir, "ocr_models")
                val trTmpFiles = mutableListOf<UniFile>()
                val trOrphanDirs = mutableListOf<UniFile>()
                fun scanTrExtras(dir: UniFile?) {
                    if (dir == null || !dir.exists() || !dir.isDirectory) return
                    dir.listFiles()?.forEach { child ->
                        val n = child.name.orEmpty().lowercase()
                        if (child.isFile && (n.endsWith(".tmp") || n.endsWith(".part") || child.length() == 0L)) {
                            trTmpFiles.add(child)
                        } else if (child.isDirectory) {
                            val sub = child.listFiles().orEmpty()
                            if (sub.isEmpty()) trOrphanDirs.add(child) else scanTrExtras(child)
                        }
                    }
                }
                scanTrExtras(translationsDir)
                val trTmpBytes = trTmpFiles.sumOf { it.length().coerceAtLeast(0L) }
                val backupsDir = storageManager.getAutomaticBackupsDirectory()
                val mangaDlDir = storageManager.getDownloadsDirectory()
                val animeDlDir = storageManager.getAnimeDownloadsDirectory()
                val novelDlDir = storageManager.getNovelDownloadsDirectory()

                listOf(
                    StorageBucket(
                        id = "chapter_cache",
                        title = "Cache de capítulos",
                        description = "Páginas temporárias carregadas durante a leitura online. Sua biblioteca permanece intacta.",
                        bytes = chapterCacheBytes,
                        canClear = chapterCacheBytes > 0L,
                        clearAction = { chapterCache.clear() },
                    ),
                    StorageBucket(
                        id = "cover_cache",
                        title = "Cache de capas",
                        description = "Capas em cache local (capas personalizadas salvas são preservadas).",
                        bytes = coverCacheBytes,
                        canClear = coverCacheBytes > 0L,
                        clearAction = { coverCacheDir.listFiles()?.forEach { f -> if (f.name != "custom") f.deleteRecursively() } },
                    ),
                    StorageBucket(
                        id = "translations",
                        title = "Traduções salvas",
                        description = "Arquivos de tradução em disco (inclui capítulos completos e parciais). Não remove obras nem downloads originais.",
                        bytes = uniFileSize(translationsDir),
                        canClear = uniFileSize(translationsDir) > 0L,
                        clearAction = {
                            deleteUniFileContents(translationsDir)
                            eu.kanade.translation.TranslatedChapterIndex.invalidate()
                        },
                    ),
                    StorageBucket(
                        id = "ocr_cache",
                        title = "Cache de OCR",
                        description = "Resultados temporários de reconhecimento de texto. Não apaga traduções concluídas.",
                        bytes = DiskUtil.getDirectorySize(ocrCacheDir),
                        canClear = DiskUtil.getDirectorySize(ocrCacheDir) > 0L,
                        clearAction = { ocrCacheDir.deleteRecursively() },
                    ),
                    StorageBucket(
                        id = "ocr_models",
                        title = "Modelos locais de OCR/Tradução",
                        description = "Modelos baixados para processamento 100% offline.",
                        bytes = DiskUtil.getDirectorySize(ocrModelsDir),
                        canClear = DiskUtil.getDirectorySize(ocrModelsDir) > 0L,
                        clearAction = { ocrModelsDir.deleteRecursively() },
                    ),
                    StorageBucket(
                        id = "translation_temp_orphans",
                        title = "Temporários e órfãos de tradução (${trTmpFiles.size} arq / ${trOrphanDirs.size} pastas)",
                        description = "Arquivos incompletos (.tmp/.part) e pastas vazias. Seguro limpar sem afetar originais.",
                        bytes = trTmpBytes,
                        canClear = trTmpFiles.isNotEmpty() || trOrphanDirs.isNotEmpty(),
                        clearAction = {
                            trTmpFiles.forEach { runCatching { it.delete() } }
                            trOrphanDirs.forEach { runCatching { it.delete() } }
                            eu.kanade.translation.TranslatedChapterIndex.invalidate()
                        },
                    ),
                    StorageBucket(
                        id = "autobackups",
                        title = "Backups automáticos",
                        description = "Cópias locais geradas automaticamente. Recomendado manter ao menos a mais recente.",
                        bytes = uniFileSize(backupsDir),
                        canClear = uniFileSize(backupsDir) > 0L,
                        clearAction = { deleteUniFileContents(backupsDir) },
                    ),
                    StorageBucket(
                        id = "downloads_manga",
                        title = "Downloads de mangá",
                        description = "Capítulos baixados. Limpar aqui não remove mangás da biblioteca.",
                        bytes = uniFileSize(mangaDlDir),
                        canClear = uniFileSize(mangaDlDir) > 0L,
                        clearAction = { deleteUniFileContents(mangaDlDir) },
                    ),
                    StorageBucket(
                        id = "downloads_anime",
                        title = "Downloads de anime",
                        description = "Episódios baixados. Limpar aqui não remove animes da biblioteca.",
                        bytes = uniFileSize(animeDlDir),
                        canClear = uniFileSize(animeDlDir) > 0L,
                        clearAction = { deleteUniFileContents(animeDlDir) },
                    ),
                    StorageBucket(
                        id = "downloads_novel",
                        title = "Downloads de Light Novel",
                        description = "Capítulos baixados. Limpar aqui não remove novels da biblioteca.",
                        bytes = uniFileSize(novelDlDir),
                        canClear = uniFileSize(novelDlDir) > 0L,
                        clearAction = { deleteUniFileContents(novelDlDir) },
                    ),
                )
            }
            isScanning = false
        }

        val totalBytes = remember(buckets) { buckets.sumOf { it.bytes } }

        Scaffold(
            topBar = { scrollBehavior ->
                AppBar(
                    title = "Visão geral de armazenamento",
                    navigateUp = navigator::pop,
                    scrollBehavior = scrollBehavior,
                )
            },
        ) { paddingValues ->
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    top = paddingValues.calculateTopPadding() + 12.dp,
                    bottom = paddingValues.calculateBottomPadding() + 24.dp,
                    start = 16.dp,
                    end = 16.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item(key = "storage_summary") {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            StorageInfo()
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = if (isScanning) {
                                    "Calculando uso do Project Nox..."
                                } else {
                                    "Total gerenciado pelo Nox: ${Formatter.formatFileSize(context, totalBytes)}"
                                },
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = "Nenhuma obra da biblioteca é excluída automaticamente.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (isScanning) {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            }
                        }
                    }
                }

                items(buckets, key = { it.id }) { bucket ->
                    val share = if (totalBytes > 0L) (bucket.bytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = bucket.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    text = Formatter.formatFileSize(context, bucket.bytes),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                            LinearProgressIndicator(
                                progress = { share },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Text(
                                text = bucket.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (bucket.canClear) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.End,
                                ) {
                                    TextButton(
                                        onClick = { confirmTarget = bucket },
                                        colors = ButtonDefaults.textButtonColors(
                                            contentColor = MaterialTheme.colorScheme.error,
                                        ),
                                    ) {
                                        Text("Limpar")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        confirmTarget?.let { bucket ->
            AlertDialog(
                onDismissRequest = { confirmTarget = null },
                title = { Text("Limpar ${bucket.title}?") },
                text = {
                    Text(
                        "Isso removerá ${Formatter.formatFileSize(context, bucket.bytes)}. " +
                            "Sua biblioteca, progresso e favoritos serão preservados.",
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            val target = bucket
                            confirmTarget = null
                            scope.launch {
                                runCatching {
                                    withContext(Dispatchers.IO) { target.clearAction() }
                                }.onSuccess {
                                    context.toast("${target.title} limpo")
                                }.onFailure {
                                    context.toast("Falha ao limpar ${target.title}")
                                }
                                reloadTick++
                            }
                        },
                        colors = ButtonDefaults.textButtonColors(
                            contentColor = MaterialTheme.colorScheme.error,
                        ),
                    ) {
                        Text("Limpar")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { confirmTarget = null }) {
                        Text("Cancelar")
                    }
                },
            )
        }
    }
}
