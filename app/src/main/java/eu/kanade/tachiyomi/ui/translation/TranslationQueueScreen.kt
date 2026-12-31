package eu.kanade.tachiyomi.ui.translation

import tachiyomi.i18n.MR
import tachiyomi.i18n.label_translation_queue
import tachiyomi.presentation.core.i18n.stringResource

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.Cancel
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material.icons.outlined.VerticalAlignTop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallExtendedFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.components.AppBarActions
import eu.kanade.presentation.util.Screen
import eu.kanade.tachiyomi.util.system.toast
import eu.kanade.translation.PersistedTranslationJob
import eu.kanade.translation.PersistedTranslationState
import eu.kanade.translation.TranslationManager
import eu.kanade.translation.TranslationQueueStore
import tachiyomi.presentation.core.components.material.Scaffold
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File

/**
 * Dedicated Translation Queue screen (Issue #111 §22.1–§22.2), mirroring DownloadQueueScreen
 * with real per-page progress, ETA, 12 states, full queue controls, and link to History.
 */
object TranslationQueueScreen : Screen() {

    @Suppress("unused")
    private fun readResolve(): Any = TranslationQueueScreen

    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val context = LocalContext.current
        val manager = remember { Injekt.get<TranslationManager>() }
        val queueStore = remember(context) {
            TranslationQueueStore(File(context.filesDir, "translation_queue.json"))
        }
        val liveQueue by manager.queueState.collectAsState()
        var refreshTick by remember { mutableIntStateOf(0) }
        var confirmCancelAll by remember { mutableStateOf(false) }
        var errorDetailJob by remember { mutableStateOf<PersistedTranslationJob?>(null) }

        DisposableEffect(Unit) {
            refreshTick++
            onDispose { }
        }

        val persistedJobs = remember(liveQueue, refreshTick) {
            queueStore.loadAll()
        }
        val pendingCount = remember(persistedJobs) {
            persistedJobs.count {
                it.state in setOf(
                    PersistedTranslationState.PENDING,
                    PersistedTranslationState.PREPARING,
                    PersistedTranslationState.EXTRACTING_OCR,
                    PersistedTranslationState.TRANSLATING,
                    PersistedTranslationState.RENDERING,
                    PersistedTranslationState.FINALIZING,
                    PersistedTranslationState.WAITING_NETWORK,
                    PersistedTranslationState.WAITING_TRANSLATOR,
                    PersistedTranslationState.WAITING_MODELS,
                    PersistedTranslationState.PAUSED,
                )
            }
        }
        val completedCount = remember(persistedJobs) {
            persistedJobs.count {
                it.state == PersistedTranslationState.COMPLETED ||
                    it.state == PersistedTranslationState.SKIPPED_SAME_LANGUAGE
            }
        }
        val failedCount = remember(persistedJobs) {
            persistedJobs.count { it.state == PersistedTranslationState.FAILED }
        }
        val isRunning = manager.isRunning

        Scaffold(
            topBar = { scrollBehavior ->
                AppBar(
                    title = if (pendingCount > 0) "${stringResource(MR.strings.label_translation_queue)} ($pendingCount)" else stringResource(MR.strings.label_translation_queue),
                    navigateUp = navigator::pop,
                    scrollBehavior = scrollBehavior,
                    actions = {
                        AppBarActions(
                            listOf(
                                AppBar.Action(
                                    title = "Histórico de traduções",
                                    icon = Icons.Outlined.History,
                                    onClick = { navigator.push(TranslationHistoryScreen) },
                                ),
                                AppBar.OverflowAction(
                                    title = "Tentar novamente falhas",
                                    onClick = {
                                        val retried = queueStore.retryFailed()
                                        if (retried > 0) {
                                            manager.startTranslation()
                                            context.toast("$retried item(ns) recolocado(s) na fila")
                                        } else {
                                            context.toast("Nenhuma falha para tentar novamente")
                                        }
                                        refreshTick++
                                    },
                                ),
                                AppBar.OverflowAction(
                                    title = "Retomar incompletas",
                                    onClick = {
                                        val resumed = queueStore.resumeIncomplete()
                                        if (resumed > 0) {
                                            manager.startTranslation()
                                            context.toast("$resumed tradução(ões) retomada(s)")
                                        }
                                        refreshTick++
                                    },
                                ),
                                AppBar.OverflowAction(
                                    title = "Limpar concluídos da fila",
                                    onClick = {
                                        queueStore.clearCompleted()
                                        context.toast("Concluídos removidos da fila")
                                        refreshTick++
                                    },
                                ),
                                AppBar.OverflowAction(
                                    title = "Cancelar toda a fila",
                                    onClick = { confirmCancelAll = true },
                                ),
                            ),
                        )
                    },
                )
            },
            floatingActionButton = {
                if (persistedJobs.isNotEmpty()) {
                    SmallExtendedFloatingActionButton(
                        text = { Text(if (isRunning) "Pausar todas" else "Retomar todas") },
                        icon = {
                            Icon(
                                imageVector = if (isRunning) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                                contentDescription = null,
                            )
                        },
                        onClick = {
                            if (isRunning) {
                                manager.pauseTranslation()
                                queueStore.pauseAll()
                            } else {
                                queueStore.resumeIncomplete()
                                manager.startTranslation()
                            }
                            refreshTick++
                        },
                    )
                }
            },
        ) { contentPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(contentPadding),
            ) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        SummaryMetric("Pendentes", pendingCount)
                        SummaryMetric("Concluídos", completedCount)
                        SummaryMetric("Falhas", failedCount)
                    }
                }

                if (persistedJobs.isEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Translate,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(56.dp),
                        )
                        Spacer(Modifier.height(14.dp))
                        Text(
                            text = "Nenhuma tradução na fila",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "Adicione capítulos a partir da tela de uma obra ou ative a tradução automática após download.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 92.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        itemsIndexed(persistedJobs, key = { _, j -> j.chapterId }) { index, job ->
                            val liveItem = liveQueue.find { it.chapter.id == job.chapterId }
                            val donePages = maxOf(job.completedPages.size, liveItem?.progress?.completedPages ?: 0)
                            val totalPages = maxOf(job.totalPages, liveItem?.progress?.totalPages ?: 0)
                            val pct = (liveItem?.progress?.progressPercent ?: job.progressPercent)
                                ?: if (totalPages > 0) ((donePages * 100) / totalPages).coerceIn(0, 100) else 0
                            val etaLabel = computeEtaLabel(job, donePages, totalPages)

                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = job.mangaTitle,
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Text(
                                                text = job.chapterName,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            val metaParts = buildList {
                                                add("${job.fromLangName} → ${job.toLangName}")
                                                if (job.engineName.isNotBlank()) add(job.engineName)
                                            }.joinToString(" · ")
                                            Text(
                                                text = metaParts,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        Text(
                                            text = if (totalPages > 0) "$pct%" else job.state.displayLabelPtBr(),
                                            style = MaterialTheme.typography.labelLarge,
                                            color = if (job.state == PersistedTranslationState.FAILED) {
                                                MaterialTheme.colorScheme.error
                                            } else {
                                                MaterialTheme.colorScheme.primary
                                            },
                                        )
                                    }

                                    if (totalPages > 0) {
                                        LinearProgressIndicator(
                                            progress = { (pct / 100f).coerceIn(0f, 1f) },
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                    }

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        val pagesText = if (totalPages > 0) "$donePages/$totalPages págs" else ""
                                        val detail = listOfNotNull(
                                            job.state.displayLabelPtBr(),
                                            pagesText.takeIf { it.isNotBlank() },
                                            etaLabel,
                                        ).joinToString(" · ")
                                        Text(
                                            text = detail,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.weight(1f),
                                        )
                                    }

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.End,
                                    ) {
                                        if (index > 0) {
                                            IconButton(onClick = { queueStore.moveToTop(job.chapterId); refreshTick++ }) {
                                                Icon(Icons.Outlined.VerticalAlignTop, contentDescription = "Priorizar")
                                            }
                                            IconButton(onClick = { queueStore.moveJob(job.chapterId, -1); refreshTick++ }) {
                                                Icon(Icons.Outlined.ArrowUpward, contentDescription = "Mover para cima")
                                            }
                                        }
                                        if (index < persistedJobs.lastIndex) {
                                            IconButton(onClick = { queueStore.moveJob(job.chapterId, +1); refreshTick++ }) {
                                                Icon(Icons.Outlined.ArrowDownward, contentDescription = "Mover para baixo")
                                            }
                                        }
                                        if (!job.errorMessage.isNullOrBlank()) {
                                            IconButton(onClick = { errorDetailJob = job }) {
                                                Icon(
                                                    Icons.Outlined.ErrorOutline,
                                                    contentDescription = "Detalhes do erro",
                                                    tint = MaterialTheme.colorScheme.error,
                                                )
                                            }
                                        }
                                        if (job.state == PersistedTranslationState.PAUSED ||
                                            job.state == PersistedTranslationState.FAILED ||
                                            job.state == PersistedTranslationState.CANCELLED ||
                                            job.state == PersistedTranslationState.PARTIALLY_COMPLETED
                                        ) {
                                            IconButton(
                                                onClick = {
                                                    queueStore.updateState(job.chapterId, PersistedTranslationState.PENDING, null)
                                                    manager.startTranslation()
                                                    refreshTick++
                                                },
                                            ) {
                                                Icon(
                                                    if (job.state == PersistedTranslationState.FAILED) Icons.Outlined.Refresh else Icons.Outlined.PlayArrow,
                                                    contentDescription = "Retomar",
                                                )
                                            }
                                        } else if (job.state != PersistedTranslationState.COMPLETED &&
                                            job.state != PersistedTranslationState.SKIPPED_SAME_LANGUAGE
                                        ) {
                                            IconButton(
                                                onClick = {
                                                    queueStore.updateState(job.chapterId, PersistedTranslationState.PAUSED, null)
                                                    refreshTick++
                                                },
                                            ) {
                                                Icon(Icons.Outlined.Pause, contentDescription = "Pausar")
                                            }
                                        }
                                        IconButton(
                                            onClick = {
                                                liveItem?.let { manager.cancelQueuedTranslation(it) }
                                                queueStore.updateState(job.chapterId, PersistedTranslationState.CANCELLED, null)
                                                refreshTick++
                                            },
                                        ) {
                                            Icon(Icons.Outlined.Cancel, contentDescription = "Cancelar item")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (confirmCancelAll) {
            AlertDialog(
                onDismissRequest = { confirmCancelAll = false },
                title = { Text("Cancelar toda a fila de traduções?") },
                text = { Text("Os capítulos baixados e as traduções completas já salvas serão preservados.") },
                confirmButton = {
                    TextButton(
                        onClick = {
                            confirmCancelAll = false
                            manager.clearQueue()
                            queueStore.cancelAllActive()
                            refreshTick++
                        },
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    ) { Text("Cancelar todas") }
                },
                dismissButton = {
                    TextButton(onClick = { confirmCancelAll = false }) { Text("Voltar") }
                },
            )
        }

        errorDetailJob?.let { j ->
            AlertDialog(
                onDismissRequest = { errorDetailJob = null },
                title = { Text("Detalhes do erro") },
                text = { Text("${j.mangaTitle} — ${j.chapterName}\n\n${j.errorMessage.orEmpty()}") },
                confirmButton = {
                    TextButton(onClick = { errorDetailJob = null }) { Text("Fechar") }
                },
            )
        }
    }

    @Composable
    private fun SummaryMetric(label: String, value: Int) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = "$value",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    private fun computeEtaLabel(job: PersistedTranslationJob, donePages: Int, totalPages: Int): String? {
        if (donePages <= 0 || totalPages <= donePages) return null
        val start = job.startedAtMs ?: return null
        val elapsedMs = (System.currentTimeMillis() - start).coerceAtLeast(1_000L)
        val remSec = ((elapsedMs / donePages.toDouble()) * (totalPages - donePages) / 1000.0).toLong()
        return if (remSec >= 60) "~${remSec / 60}m ${remSec % 60}s" else "~${remSec}s"
    }
}
