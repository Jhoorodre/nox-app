package eu.kanade.tachiyomi.data.sync

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.UUID

enum class NoxSyncUiStatus {
    DISABLED,
    SEARCHING,
    PAIRED,
    SYNCING,
    UP_TO_DATE,
    OFFLINE_PENDING,
    PAUSED,
    BLOCKED_DIVERGENCE,
    ERROR,
}

@Serializable
data class TrustedSyncPeer(
    val deviceId: String,
    val displayName: String,
    val platform: String,
    val ed25519PubkeyB64: String,
    val lastHost: String,
    val lastPort: Int,
    val firstSyncDone: Boolean = false,
    val revoked: Boolean = false,
    val lastSeenMs: Long = System.currentTimeMillis(),
)

@Serializable
data class SyncSnapshotMeta(
    val snapshotId: String,
    val reason: String,
    val createdAtMs: Long,
    val fileName: String,
)

@Serializable
data class NoxSyncStateData(
    val enabled: Boolean = false,
    val deviceId: String = "",
    val displayName: String = "Android Device",
    val lamport: Long = 0L,
    val peers: List<TrustedSyncPeer> = emptyList(),
    val pendingOutboxCount: Int = 0,
    val snapshots: List<SyncSnapshotMeta> = emptyList(),
    val lastSyncMs: Long = 0L,
)

/**
 * Atomic local store for Nox Sync state, peer trust, snapshots, and device Ed25519 identity.
 * Secrets (`identity_secret`) stay strictly in app-private storage (`MODE_PRIVATE`) and are
 * NEVER exported, logged, or synced.
 */
class NoxSyncStore(private val context: Context) {
    private val baseDir = File(context.applicationContext.filesDir, "nox_sync").apply { mkdirs() }
    private val stateFile = File(baseDir, "state.json")
    private val snapshotDir = File(baseDir, "snapshots").apply { mkdirs() }
    private val prefs = context.applicationContext.getSharedPreferences("nox_sync_identity_priv", Context.MODE_PRIVATE)

    private val _state = MutableStateFlow(loadState())
    val state: StateFlow<NoxSyncStateData> = _state.asStateFlow()

    private val _status = MutableStateFlow(
        if (_state.value.enabled) NoxSyncUiStatus.SEARCHING else NoxSyncUiStatus.DISABLED,
    )
    val status: StateFlow<NoxSyncUiStatus> = _status.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    fun getOrCreateIdentity(): NoxSyncCrypto.DeviceIdentity {
        val persistedId = prefs.getString("device_id", null)?.takeIf { it.isNotBlank() }
        val currentId = _state.value.deviceId.ifBlank {
            persistedId ?: "and_${UUID.randomUUID().toString().replace("-", "").take(12)}"
        }
        val storedSecretB64 = prefs.getString("ed25519_secret_b64", null)
        return if (!storedSecretB64.isNullOrBlank()) {
            if (_state.value.deviceId != currentId) {
                updateState { it.copy(deviceId = currentId) }
            }
            if (persistedId != currentId) {
                prefs.edit().putString("device_id", currentId).apply()
            }
            NoxSyncCrypto.DeviceIdentity.fromSecretBytes(currentId, NoxSyncCrypto.b64Decode(storedSecretB64))
        } else {
            val fresh = NoxSyncCrypto.DeviceIdentity.generate(currentId)
            prefs.edit()
                .putString("device_id", currentId)
                .putString("ed25519_secret_b64", NoxSyncCrypto.b64Encode(fresh.secretBytes))
                .apply()
            updateState { it.copy(deviceId = currentId) }
            fresh
        }
    }

    fun setStatus(status: NoxSyncUiStatus, error: String? = null) {
        _status.value = status
        _lastError.value = error
    }

    fun setEnabled(enabled: Boolean) {
        updateState { it.copy(enabled = enabled) }
        setStatus(if (enabled) NoxSyncUiStatus.SEARCHING else NoxSyncUiStatus.DISABLED)
    }

    fun upsertPeer(peer: TrustedSyncPeer) {
        updateState { cur ->
            val rest = cur.peers.filterNot { it.deviceId == peer.deviceId }
            cur.copy(peers = listOf(peer) + rest)
        }
    }

    fun revokePeer(deviceId: String) {
        updateState { cur ->
            cur.copy(peers = cur.peers.map { if (it.deviceId == deviceId) it.copy(revoked = true) else it })
        }
    }

    fun removePeer(deviceId: String) {
        updateState { cur ->
            cur.copy(peers = cur.peers.filterNot { it.deviceId == deviceId })
        }
    }

    fun markFirstSyncDone(deviceId: String) {
        updateState { cur ->
            cur.copy(
                peers = cur.peers.map { if (it.deviceId == deviceId) it.copy(firstSyncDone = true) else it },
                lastSyncMs = System.currentTimeMillis(),
            )
        }
    }

    fun createSafetySnapshot(reason: String, payloadJson: String): SyncSnapshotMeta {
        val now = System.currentTimeMillis()
        val id = "snap_${now}_${UUID.randomUUID().toString().take(6)}"
        val fileName = "$id.json"
        val tmp = File(snapshotDir, "$fileName.tmp")
        val dst = File(snapshotDir, fileName)
        tmp.writeText(payloadJson, StandardCharsets.UTF_8)
        check(tmp.renameTo(dst)) { "Failed to atomically commit safety snapshot" }
        val meta = SyncSnapshotMeta(snapshotId = id, reason = reason, createdAtMs = now, fileName = fileName)
        updateState { cur -> cur.copy(snapshots = (listOf(meta) + cur.snapshots).take(10)) }
        return meta
    }

    fun readSnapshot(snapshotId: String): String? {
        val meta = _state.value.snapshots.firstOrNull { it.snapshotId == snapshotId } ?: return null
        val f = File(snapshotDir, meta.fileName)
        return if (f.isFile) f.readText(StandardCharsets.UTF_8) else null
    }

    @Synchronized
    fun updateState(transform: (NoxSyncStateData) -> NoxSyncStateData) {
        val next = transform(_state.value)
        val tmp = File(baseDir, "state.json.tmp")
        tmp.writeText(noxSyncJson.encodeToString(next), StandardCharsets.UTF_8)
        if (!tmp.renameTo(stateFile)) {
            stateFile.writeText(noxSyncJson.encodeToString(next), StandardCharsets.UTF_8)
            tmp.delete()
        }
        _state.value = next
    }

    private fun loadState(): NoxSyncStateData {
        if (!stateFile.isFile) return NoxSyncStateData()
        return runCatching {
            noxSyncJson.decodeFromString<NoxSyncStateData>(stateFile.readText(StandardCharsets.UTF_8))
        }.getOrDefault(NoxSyncStateData())
    }
}
