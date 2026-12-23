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
import eu.kanade.tachiyomi.data.sync.FirstSyncChoice
import eu.kanade.tachiyomi.data.sync.FirstSyncDecisionDto
import eu.kanade.tachiyomi.data.sync.FirstSyncScope
import eu.kanade.tachiyomi.data.sync.NoxSyncClient
import eu.kanade.tachiyomi.data.sync.NoxSyncNsdDiscovery
import eu.kanade.tachiyomi.data.sync.NoxSyncStore
import eu.kanade.tachiyomi.data.sync.NoxSyncUiStatus
import eu.kanade.tachiyomi.data.sync.TrustedSyncPeer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tachiyomi.i18n.MR
import tachiyomi.i18n.action_cancel
import tachiyomi.i18n.nox_sync_manual_connect
import tachiyomi.i18n.nox_sync_pair_code_hint
import tachiyomi.i18n.nox_sync_paired_devices
import tachiyomi.i18n.nox_sync_revoke
import tachiyomi.i18n.nox_sync_status_disabled
import tachiyomi.i18n.nox_sync_status_searching
import tachiyomi.i18n.nox_sync_subtitle
import tachiyomi.i18n.nox_sync_title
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

        val statusLabel = when (status) {
            NoxSyncUiStatus.DISABLED -> stringResource(MR.strings.nox_sync_status_disabled)
            NoxSyncUiStatus.SEARCHING -> stringResource(MR.strings.nox_sync_status_searching)
            NoxSyncUiStatus.PAIRED -> "Pareado"
            NoxSyncUiStatus.SYNCING -> "Sincronizando..."
            NoxSyncUiStatus.UP_TO_DATE -> "Atualizado"
            NoxSyncUiStatus.OFFLINE_PENDING -> "Offline (${state.pendingOutboxCount} pendentes)"
            NoxSyncUiStatus.PAUSED -> "Pausado"
            NoxSyncUiStatus.BLOCKED_DIVERGENCE -> "Bloqueado por divergência"
            NoxSyncUiStatus.ERROR -> lastError ?: "Erro"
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
                                    label = { Text("IP / Host") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1.6f),
                                )
                                OutlinedTextField(
                                    value = manualPort,
                                    onValueChange = { manualPort = it.filter(Char::isDigit) },
                                    label = { Text("Port") },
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
                                        feedback = "Código deve ter ao menos 6 caracteres."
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
                                            feedback = "Pareado com ${peer.displayName} (${peer.platform})"
                                            showFirstSyncModal = true
                                        }.onFailure { err ->
                                            store.setStatus(NoxSyncUiStatus.ERROR, err.message)
                                            isError = true
                                            feedback = err.message ?: "Falha no pareamento"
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
                            text = "Dispositivos na LAN (${lanPeers.size})",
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
                                    Text("Usar")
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
                            text = "Nenhum dispositivo pareado ainda.",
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
                                        text = "${peer.platform} • ${peer.lastHost}:${peer.lastPort}" + if (peer.revoked) " (Revogado)" else "",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (peer.revoked) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                if (!peer.revoked) {
                                    OutlinedButton(onClick = { store.revokePeer(peer.deviceId) }) {
                                        Text(stringResource(MR.strings.nox_sync_revoke))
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
                        Text("Snapshots de segurança (${state.snapshots.size})", style = MaterialTheme.typography.labelLarge)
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
            AlertDialog(
                onDismissRequest = { showFirstSyncModal = false },
                title = { Text("1ª Sincronização Bilateral") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "Escolha a mesma opção nos dois dispositivos (${state.displayName} e ${peer.displayName}). Escolhas divergentes bloqueiam a sincronização automaticamente.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Button(
                            onClick = {
                                showFirstSyncModal = false
                                store.createSafetySnapshot("pre_first_sync_unify", "{\"peer\":\"${peer.deviceId}\"}")
                                store.markFirstSyncDone(peer.deviceId)
                                store.setStatus(NoxSyncUiStatus.UP_TO_DATE)
                                feedback = "Decisão selecionada: Unificar bibliotecas (snapshot criado)."
                                isError = false
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Unificar bibliotecas (Recomendado)") }
                        OutlinedButton(
                            onClick = {
                                showFirstSyncModal = false
                                store.createSafetySnapshot("pre_first_sync_prefer_a", "{\"peer\":\"${peer.deviceId}\"}")
                                feedback = "Aguardando confirmação bilateral: Prevalecer este celular."
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Prevalecer este celular") }
                        OutlinedButton(
                            onClick = {
                                showFirstSyncModal = false
                                store.createSafetySnapshot("pre_first_sync_prefer_b", "{\"peer\":\"${peer.deviceId}\"}")
                                feedback = "Aguardando confirmação bilateral: Prevalecer PC."
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Prevalecer ${peer.displayName}") }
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
