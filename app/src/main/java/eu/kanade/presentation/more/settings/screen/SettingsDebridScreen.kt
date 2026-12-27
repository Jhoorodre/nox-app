package eu.kanade.presentation.more.settings.screen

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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.util.Screen
import eu.kanade.tachiyomi.extension.external.AndroidKeystoreDebridVault
import eu.kanade.tachiyomi.extension.external.DebridAccountInfo
import eu.kanade.tachiyomi.extension.external.DebridClient
import eu.kanade.tachiyomi.extension.external.DebridProviderId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tachiyomi.presentation.core.components.material.Scaffold

/**
 * Native optional Debrid services configuration screen (Adendo 12 Sec. 8).
 * - All 5 providers start disconnected by default.
 * - API keys are encrypted strictly via Android Keystore (AES-256-GCM) and never logged or synced.
 * - Instant-cache checks are honestly disclosed per official provider docs.
 */
object SettingsDebridScreen : Screen() {

    @Suppress("unused")
    private fun readResolve(): Any = SettingsDebridScreen

    @Composable
    override fun Content() {
        val context = LocalContext.current
        val navigator = LocalNavigator.currentOrThrow
        val scope = rememberCoroutineScope()
        val vault = remember(context) { AndroidKeystoreDebridVault(context) }
        val client = remember { DebridClient() }

        val configuredMap = remember {
            mutableStateMapOf<DebridProviderId, Boolean>().apply {
                DebridProviderId.entries.forEach { put(it, vault.hasKey(it)) }
            }
        }
        val draftKeys = remember { mutableStateMapOf<DebridProviderId, String>() }
        val busyMap = remember { mutableStateMapOf<DebridProviderId, Boolean>() }
        val accountMap = remember { mutableStateMapOf<DebridProviderId, DebridAccountInfo?>() }
        val errorMap = remember { mutableStateMapOf<DebridProviderId, String?>() }
        var statusBanner by remember { mutableStateOf<String?>(null) }

        Scaffold(
            topBar = { scrollBehavior ->
                AppBar(
                    title = "Serviços Debrid",
                    navigateUp = navigator::pop,
                    scrollBehavior = scrollBehavior,
                )
            },
        ) { contentPadding ->
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(contentPadding),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 36.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = "Opcional e desconectado por padrão",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = "Chaves de API são protegidas no Android Keystore (AES-256-GCM) e nunca entram em logs, backups ou Nox Sync.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            statusBanner?.let { msg ->
                                Text(
                                    text = msg,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(top = 4.dp),
                                )
                            }
                        }
                    }
                }

                items(DebridProviderId.entries, key = { it.id }) { provider ->
                    val isConfigured = configuredMap[provider] == true
                    val isBusy = busyMap[provider] == true
                    val account = accountMap[provider]
                    val err = errorMap[provider]
                    val draft = draftKeys[provider].orEmpty()

                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = provider.displayName,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    text = if (isConfigured) "Configurado" else "Desconectado",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (isConfigured) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                )
                            }

                            Text(
                                text = provider.instantCacheNote,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )

                            OutlinedTextField(
                                value = draft,
                                onValueChange = { draftKeys[provider] = it },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true,
                                label = { Text("Chave de API (${provider.displayName})") },
                                visualTransformation = PasswordVisualTransformation(),
                            )

                            account?.let { info ->
                                Text(
                                    text = "Conectado como ${info.username} (${if (info.isPremium) "Premium" else "Gratuito"})",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }

                            err?.let { msg ->
                                Text(
                                    text = msg,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Button(
                                    enabled = !isBusy && draft.isNotBlank(),
                                    onClick = {
                                        val clean = draft.trim()
                                        errorMap[provider] = null
                                        runCatching { vault.saveKey(provider, clean) }
                                            .onSuccess {
                                                // Never retain plaintext secret in Compose state.
                                                draftKeys[provider] = ""
                                                configuredMap[provider] = true
                                                statusBanner = "Credencial de ${provider.displayName} salva no Keystore."
                                            }
                                            .onFailure { t ->
                                                errorMap[provider] = t.message ?: "Erro ao salvar chave."
                                            }
                                    },
                                ) {
                                    Text("Salvar")
                                }

                                OutlinedButton(
                                    enabled = !isBusy && (draft.isNotBlank() || isConfigured),
                                    onClick = {
                                        val keyToTest = draft.trim().ifEmpty { vault.loadKey(provider).orEmpty() }
                                        if (keyToTest.isEmpty()) return@OutlinedButton
                                        busyMap[provider] = true
                                        errorMap[provider] = null
                                        scope.launch {
                                            val res = withContext(Dispatchers.IO) {
                                                runCatching { client.checkAccount(provider, keyToTest) }
                                            }
                                            busyMap[provider] = false
                                            res.onSuccess { info ->
                                                accountMap[provider] = info
                                                statusBanner = "${provider.displayName}: conexão validada."
                                            }.onFailure { t ->
                                                accountMap[provider] = null
                                                errorMap[provider] = t.message ?: "Falha na validação."
                                            }
                                        }
                                    },
                                ) {
                                    Text(if (isBusy) "Validando..." else "Testar")
                                }

                                if (isConfigured) {
                                    TextButton(
                                        enabled = !isBusy,
                                        onClick = {
                                            vault.deleteKey(provider)
                                            draftKeys[provider] = ""
                                            configuredMap[provider] = false
                                            accountMap[provider] = null
                                            errorMap[provider] = null
                                            statusBanner = "Credencial de ${provider.displayName} removida."
                                        },
                                    ) {
                                        Text("Remover")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
