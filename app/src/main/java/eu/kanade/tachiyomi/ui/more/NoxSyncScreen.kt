package eu.kanade.tachiyomi.ui.more

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.theme.background.LocalNoxBackgroundActive
import eu.kanade.presentation.util.Screen
import eu.kanade.tachiyomi.data.sync.BilateralSyncOutcome
import eu.kanade.tachiyomi.data.sync.DeltaBatchPayload
import eu.kanade.tachiyomi.data.sync.FirstSyncChoice
import eu.kanade.tachiyomi.data.sync.FirstSyncDecisionDto
import eu.kanade.tachiyomi.data.sync.FirstSyncScope
import eu.kanade.tachiyomi.data.sync.NoxSyncClient
import eu.kanade.tachiyomi.data.sync.NoxSyncNsdDiscovery
import eu.kanade.tachiyomi.data.sync.NoxSyncStore
import eu.kanade.tachiyomi.data.sync.NoxSyncUiStatus
import eu.kanade.tachiyomi.data.sync.RevisionMetaDto
import eu.kanade.tachiyomi.data.sync.SyncContentType
import eu.kanade.tachiyomi.data.sync.TrustedSyncPeer
import eu.kanade.tachiyomi.data.sync.WorkKeyDto
import eu.kanade.tachiyomi.data.sync.WorkRecordDto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tachiyomi.domain.manga.interactor.GetFavorites
import tachiyomi.domain.manga.service.MediaTypeResolver
import tachiyomi.domain.merge.model.ContentType
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.util.UUID
import tachiyomi.i18n.MR
import tachiyomi.i18n.action_cancel
import tachiyomi.i18n.nox_sync_code_too_short
import tachiyomi.i18n.nox_sync_decision_unify_done
import tachiyomi.i18n.nox_sync_decision_waiting_local
import tachiyomi.i18n.nox_sync_decision_waiting_peer
import tachiyomi.i18n.nox_sync_field_host
import tachiyomi.i18n.nox_sync_field_port
import tachiyomi.i18n.nox_sync_first_sync_body
import tachiyomi.i18n.nox_sync_first_sync_title
import tachiyomi.i18n.nox_sync_lan_devices
import tachiyomi.i18n.nox_sync_manual_connect
import tachiyomi.i18n.nox_sync_no_paired
import tachiyomi.i18n.nox_sync_pair_code_hint
import tachiyomi.i18n.nox_sync_pair_failed
import tachiyomi.i18n.nox_sync_paired_devices
import tachiyomi.i18n.nox_sync_paired_with
import tachiyomi.i18n.nox_sync_prefer_peer
import tachiyomi.i18n.nox_sync_prefer_this_device
import tachiyomi.i18n.nox_sync_revoke
import tachiyomi.i18n.nox_sync_revoked_badge
import tachiyomi.i18n.nox_sync_snapshots_title
import tachiyomi.i18n.nox_sync_status_blocked_divergence
import tachiyomi.i18n.nox_sync_status_disabled
import tachiyomi.i18n.nox_sync_status_error
import tachiyomi.i18n.nox_sync_status_offline_pending
import tachiyomi.i18n.nox_sync_status_paired
import tachiyomi.i18n.nox_sync_status_paused
import tachiyomi.i18n.nox_sync_status_searching
import tachiyomi.i18n.nox_sync_status_syncing
import tachiyomi.i18n.nox_sync_status_up_to_date
import tachiyomi.i18n.nox_sync_subtitle
import tachiyomi.i18n.nox_sync_title
import tachiyomi.i18n.nox_sync_unify_recommended
import tachiyomi.i18n.nox_sync_use_device
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.i18n.stringResource

private val SyncAccentYellow = Color(0xFFFACC15)

class NoxSyncScreen : Screen() {

    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        val bgActive = LocalNoxBackgroundActive.current

        val store = remember { NoxSyncStore(context) }
        val getFavorites = remember { Injekt.get<GetFavorites>() }
        val mediaTypeResolver = remember { Injekt.get<MediaTypeResolver>() }
        val identity = remember { store.getOrCreateIdentity() }
        val state by store.state.collectAsState()
        val status by store.status.collectAsState()
        val lastError by store.lastError.collectAsState()

        val nsd = remember { NoxSyncNsdDiscovery(context) }
        val lanPeers by nsd.peers.collectAsState()

        DisposableEffect(state.enabled) {
            if (state.enabled) nsd.start() else nsd.stop()
            onDispose { nsd.stop() }
        }

        var manualHost by remember { mutableStateOf("127.0.0.1") }
        var manualPort by remember { mutableStateOf("49210") }
        var pairingCode by remember { mutableStateOf("") }
        var isBusy by remember { mutableStateOf(false) }
        var feedback by remember { mutableStateOf<String?>(null) }
        var isError by remember { mutableStateOf(false) }
        var showFirstSyncModal by remember { mutableStateOf(false) }
        var pendingPeer by remember { mutableStateOf<TrustedSyncPeer?>(null) }

        val codeTooShortMsg = stringResource(MR.strings.nox_sync_code_too_short)
        val pairFailedMsg = stringResource(MR.strings.nox_sync_pair_failed)
        val revokedLabel = stringResource(MR.strings.nox_sync_revoked_badge)
        val unifyDoneMsg = stringResource(MR.strings.nox_sync_decision_unify_done)
        val waitingLocalMsg = stringResource(MR.strings.nox_sync_decision_waiting_local)

        suspend fun syncPeerLive(peer: TrustedSyncPeer, reason: String) {
            isBusy = true
            feedback = null
            store.setStatus(NoxSyncUiStatus.SYNCING)
            val outcome = withContext(Dispatchers.IO) {
                runCatching {
                    val nowMs = System.currentTimeMillis()
                    val favorites = getFavorites.await()
                    val workRecords = favorites.map { manga ->
                        val ct = when (mediaTypeResolver.contentTypeOf(manga.source, manga.id)) {
                            ContentType.ANIME -> SyncContentType.ANIME
                            ContentType.NOVEL -> SyncContentType.NOVEL
                            else -> SyncContentType.MANGA
                        }
                        WorkRecordDto(
                            key = WorkKeyDto(
                                contentType = ct,
                                sourceId = manga.source,
                                normalizedUrl = manga.url,
                            ),
                            title = manga.title,
                            author = manga.author,
                            artist = manga.artist,
                            description = manga.description,
                            coverUrl = manga.thumbnailUrl,
                            status = manga.status.toInt(),
                            favorite = manga.favorite,
                            genres = manga.genre.orEmpty(),
                            revision = RevisionMetaDto(
                                lamport = nowMs,
                                updatedAtMs = manga.favoriteModifiedAt ?: nowMs,
                                updatedByDevice = identity.deviceId,
                                deleted = false,
                            ),
                        )
                    }
                    store.createSafetySnapshot(reason, "{\"peer\":\"${peer.deviceId}\",\"works\":${workRecords.size}}")
                    val batch = DeltaBatchPayload(
                        batchId = UUID.randomUUID().toString(),
                        senderDeviceId = identity.deviceId,
                        lamport = nowMs,
                        works = workRecords,
                        isFinal = true,
                    )
                    val client = NoxSyncClient(identity, state.displayName, "android")
                    client.resumeAndConnect(peer.lastHost, peer.lastPort, peer).use { session ->
                        client.sendDeltaBatch(session, batch)
                    }
                }
            }
            isBusy = false
            outcome.onSuccess { applied ->
                store.markFirstSyncDone(peer.deviceId)
                store.setStatus(NoxSyncUiStatus.UP_TO_DATE)
                isError = false
                feedback = "Sincronizado com ${peer.displayName} ($applied registros confirmados via TCP)."
            }.onFailure { err ->
                store.setStatus(NoxSyncUiStatus.ERROR, err.message)
                isError = true
                feedback = "Falha ao sincronizar com ${peer.displayName}: ${err.message ?: pairFailedMsg}"
            }
        }
        val statusLabel = when (status) {
            NoxSyncUiStatus.DISABLED -> stringResource(MR.strings.nox_sync_status_disabled)
            NoxSyncUiStatus.SEARCHING -> stringResource(MR.strings.nox_sync_status_searching)
            NoxSyncUiStatus.PAIRED -> stringResource(MR.strings.nox_sync_status_paired)
            NoxSyncUiStatus.SYNCING -> stringResource(MR.strings.nox_sync_status_syncing)
            NoxSyncUiStatus.UP_TO_DATE -> stringResource(MR.strings.nox_sync_status_up_to_date)
            NoxSyncUiStatus.OFFLINE_PENDING -> stringResource(
                MR.strings.nox_sync_status_offline_pending,
                state.pendingOutboxCount,
            )
            NoxSyncUiStatus.PAUSED -> stringResource(MR.strings.nox_sync_status_paused)
            NoxSyncUiStatus.BLOCKED_DIVERGENCE -> stringResource(MR.strings.nox_sync_status_blocked_divergence)
            NoxSyncUiStatus.ERROR -> lastError ?: stringResource(MR.strings.nox_sync_status_error)
        }

        Scaffold(
            containerColor = if (bgActive) Color.Transparent else MaterialTheme.colorScheme.background,
            topBar = {
                AppBar(
                    title = stringResource(MR.strings.nox_sync_title),
                    backgroundColor = if (bgActive) Color.Transparent else null,
                    navigateUp = navigator::pop,
                )
            },
        ) { contentPadding ->
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(contentPadding)
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Outlined.Sync, contentDescription = null, tint = SyncAccentYellow)
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = statusLabel,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    text = "${stringResource(MR.strings.nox_sync_subtitle)} • ID ${identity.fingerprintShort()}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(
                                checked = state.enabled,
                                onCheckedChange = { store.setEnabled(it) },
                            )
                        }
                    }
                }

                // Manual LAN connection + pairing code
                item {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = stringResource(MR.strings.nox_sync_manual_connect),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(
                                    value = manualHost,
                                    onValueChange = { manualHost = it },
                                    label = { Text(stringResource(MR.strings.nox_sync_field_host)) },
                                    singleLine = true,
                                    modifier = Modifier.weight(1.6f),
                                )
                                OutlinedTextField(
                                    value = manualPort,
                                    onValueChange = { manualPort = it.filter(Char::isDigit) },
                                    label = { Text(stringResource(MR.strings.nox_sync_field_port)) },
                                    singleLine = true,
                                    modifier = Modifier.weight(0.9f),
                                )
                            }
                            OutlinedTextField(
                                value = pairingCode,
                                onValueChange = { pairingCode = it.uppercase() },
                                label = { Text(stringResource(MR.strings.nox_sync_pair_code_hint)) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Button(
                                onClick = {
                                    val port = manualPort.toIntOrNull() ?: return@Button
                                    val code = pairingCode.trim()
                                    if (code.length < 6) {
                                        isError = true
                                        feedback = codeTooShortMsg
                                        return@Button
                                    }
                                    isBusy = true
                                    feedback = null
                                    store.setStatus(NoxSyncUiStatus.SYNCING)
                                    scope.launch {
                                        val client = NoxSyncClient(identity, state.displayName, "android")
                                        val res = client.pairAndTestAsync(manualHost.trim(), port, code)
                                        isBusy = false
                                        res.onSuccess { peer ->
                                            store.upsertPeer(peer)
                                            store.setStatus(NoxSyncUiStatus.PAIRED)
                                            pendingPeer = peer
                                            isError = false
                                            feedback = MR.strings.nox_sync_paired_with
                                                .let { context.getString(it.resourceId, peer.displayName, peer.platform) }
                                            showFirstSyncModal = true
                                        }.onFailure { err ->
                                            store.setStatus(NoxSyncUiStatus.ERROR, err.message)
                                            isError = true
                                            feedback = err.message ?: pairFailedMsg
                                        }
                                    }
                                },
                                enabled = !isBusy && manualHost.isNotBlank() && pairingCode.length >= 6,
                                modifier = Modifier.fillMaxWidth(),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = SyncAccentYellow,
                                    contentColor = Color.Black,
                                ),
                            ) {
                                if (isBusy) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.Black)
                                    Spacer(modifier = Modifier.width(8.dp))
                                }
                                Text(stringResource(MR.strings.nox_sync_manual_connect))
                            }
                            feedback?.let { msg ->
                                Text(
                                    text = msg,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (isError) MaterialTheme.colorScheme.error else SyncAccentYellow,
                                )
                            }
                        }
                    }
                }

                // LAN discovered peers
                if (lanPeers.isNotEmpty()) {
                    item {
                        Text(
                            text = stringResource(MR.strings.nox_sync_lan_devices, lanPeers.size),
                            style = MaterialTheme.typography.labelLarge,
                            color = SyncAccentYellow,
                        )
                    }
                    items(lanPeers, key = { it.deviceId }) { peer ->
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Outlined.Devices, contentDescription = null)
                                Spacer(modifier = Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(peer.displayName, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("${peer.platform} • ${peer.host}:${peer.port}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                TextButton(onClick = {
                                    manualHost = peer.host
                                    manualPort = peer.port.toString()
                                }) {
                                    Text(stringResource(MR.strings.nox_sync_use_device))
                                }
                            }
                        }
                    }
                }

                // Paired trusted devices
                item {
                    HorizontalDivider()
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = stringResource(MR.strings.nox_sync_paired_devices),
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
                if (state.peers.isEmpty()) {
                    item {
                        Text(
                            text = stringResource(MR.strings.nox_sync_no_paired),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    items(state.peers, key = { it.deviceId }) { peer ->
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(peer.displayName, fontWeight = FontWeight.Medium)
                                    Text(
                                        text = "${peer.platform} • ${peer.lastHost}:${peer.lastPort}" + if (peer.revoked) " ($revokedLabel)" else "",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (peer.revoked) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                if (!peer.revoked) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Button(
                                            enabled = !isBusy,
                                            onClick = {
                                                scope.launch { syncPeerLive(peer, "manual_sync") }
                                            },
                                        ) {
                                            Text("Sincronizar agora")
                                        }
                                        OutlinedButton(onClick = { store.revokePeer(peer.deviceId) }) {
                                            Text(stringResource(MR.strings.nox_sync_revoke))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Safety snapshots
                if (state.snapshots.isNotEmpty()) {
                    item {
                        HorizontalDivider()
                        Text(
                            stringResource(MR.strings.nox_sync_snapshots_title, state.snapshots.size),
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                    items(state.snapshots, key = { it.snapshotId }) { snap ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Outlined.Restore, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("${snap.snapshotId} — ${snap.reason}", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }

        if (showFirstSyncModal && pendingPeer != null) {
            val peer = pendingPeer!!
            val waitingPeerMsg = stringResource(MR.strings.nox_sync_decision_waiting_peer, peer.displayName)
            AlertDialog(
                onDismissRequest = { showFirstSyncModal = false },
                title = { Text(stringResource(MR.strings.nox_sync_first_sync_title)) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            stringResource(MR.strings.nox_sync_first_sync_body, state.displayName, peer.displayName),
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Button(
                            onClick = {
                                showFirstSyncModal = false
                                scope.launch { syncPeerLive(peer, "pre_first_sync_unify") }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text(stringResource(MR.strings.nox_sync_unify_recommended)) }
                        OutlinedButton(
                            onClick = {
                                showFirstSyncModal = false
                                scope.launch { syncPeerLive(peer, "pre_first_sync_prefer_a") }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text(stringResource(MR.strings.nox_sync_prefer_this_device)) }
                        OutlinedButton(
                            onClick = {
                                showFirstSyncModal = false
                                scope.launch { syncPeerLive(peer, "pre_first_sync_prefer_b") }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text(stringResource(MR.strings.nox_sync_prefer_peer, peer.displayName)) }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { showFirstSyncModal = false }) {
                        Text(stringResource(MR.strings.action_cancel))
                    }
                },
            )
        }
    }
}
