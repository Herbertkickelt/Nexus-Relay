package com.example.ui.screens

import android.os.Build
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.local.AiProviderEntity
import com.example.data.local.WebAiProfileEntity
import com.example.security.BiometricLockHelper
import com.example.security.DecryptStatus
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.ThemePreference
import com.example.ui.viewmodel.ConnectionTestState
import com.example.ui.viewmodel.VaultViewModel
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VaultScreen(
    viewModel: VaultViewModel,
    snackbarHostState: SnackbarHostState,
    modifier: Modifier = Modifier
) {
    val providers by viewModel.providers.collectAsStateWithLifecycle()
    val webProfiles by viewModel.webProfiles.collectAsStateWithLifecycle()
    val themePreference by viewModel.themePreference.collectAsStateWithLifecycle()
    val dynamicColorEnabled by viewModel.dynamicColorEnabled.collectAsStateWithLifecycle()
    val biometricVaultLock by viewModel.biometricVaultLock.collectAsStateWithLifecycle()
    val flagSecureEnabled by viewModel.flagSecureEnabled.collectAsStateWithLifecycle()
    val thirdPartyCookiesAllowed by viewModel.thirdPartyCookiesAllowed.collectAsStateWithLifecycle()
    val isVaultUnlocked by viewModel.isVaultUnlocked.collectAsStateWithLifecycle()
    val testState by viewModel.testState.collectAsStateWithLifecycle()
    val feedbackMessage by viewModel.feedbackMessage.collectAsStateWithLifecycle()

    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var editingProvider by remember { mutableStateOf<AiProviderEntity?>(null) }
    var showProviderDialog by remember { mutableStateOf(false) }

    var editingWebProfile by remember { mutableStateOf<WebAiProfileEntity?>(null) }
    var showWebProfileDialog by remember { mutableStateOf(false) }

    var showClearChatsConfirm by remember { mutableStateOf(false) }
    var authErrorText by remember { mutableStateOf<String?>(null) }

    val triggerBiometricUnlock: () -> Unit = {
        authErrorText = null
        BiometricLockHelper.authenticate(
            context = context,
            onSuccess = { viewModel.unlockVault() },
            onError = { err -> authErrorText = err }
        )
    }

    LaunchedEffect(biometricVaultLock, isVaultUnlocked) {
        if (biometricVaultLock && !isVaultUnlocked) {
            triggerBiometricUnlock()
        }
    }

    LaunchedEffect(feedbackMessage) {
        feedbackMessage?.let {
            snackbarHostState.showSnackbar(it)
            viewModel.clearFeedback()
        }
    }

    if (biometricVaultLock && !isVaultUnlocked) {
        VaultLockedGate(
            errorMessage = authErrorText,
            onUnlockClick = triggerBiometricUnlock,
            modifier = modifier
        )
        return
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Column(modifier = Modifier.widthIn(max = 760.dp).fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Endpunkte & Tresor",
                            style = MaterialTheme.typography.headlineMedium
                        )
                        Text(
                            text = "Alle Schlüssel werden per Android Keystore (AES-256) lokal verschlüsselt.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (biometricVaultLock) {
                            IconButton(
                                onClick = viewModel::lockVaultIfEnabled,
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("lock_vault_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Lock,
                                    contentDescription = "Tresor sperren"
                                )
                            }
                        }
                        FilledTonalButton(
                            onClick = {
                                editingProvider = null
                                showProviderDialog = true
                            },
                            modifier = Modifier.testTag("add_provider_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Add,
                                contentDescription = stringResource(R.string.cd_add_provider),
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text("API")
                        }
                    }
                }
            }
        }

        items(providers, key = { "provider_${it.id}" }) { provider ->
            val decryptStatus = remember(provider.encryptedApiKey) {
                viewModel.decryptStatusFor(provider)
            }
            ProviderVaultCard(
                provider = provider,
                decryptStatus = decryptStatus,
                testState = testState,
                onTestModels = { viewModel.testProviderConnection(provider) },
                onEdit = {
                    editingProvider = provider
                    showProviderDialog = true
                },
                onDelete = { viewModel.deleteProvider(provider.id) },
                modifier = Modifier.widthIn(max = 760.dp)
            )
        }

        item {
            Row(
                modifier = Modifier.widthIn(max = 760.dp).fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Web-KI-Steuerungsprofile",
                    style = MaterialTheme.typography.titleLarge
                )
                FilledTonalButton(
                    onClick = {
                        editingWebProfile = null
                        showWebProfileDialog = true
                    },
                    modifier = Modifier.testTag("add_web_profile_button")
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Web-KI")
                }
            }
        }

        items(webProfiles, key = { "web_${it.id}" }) { profile ->
            WebProfileVaultCard(
                profile = profile,
                onEdit = {
                    editingWebProfile = profile
                    showWebProfileDialog = true
                },
                onDelete = { viewModel.deleteWebProfile(profile.id) },
                modifier = Modifier.widthIn(max = 760.dp)
            )
        }

        item {
            SecurityPrivacyCard(
                biometricVaultLock = biometricVaultLock,
                flagSecureEnabled = flagSecureEnabled,
                thirdPartyCookiesAllowed = thirdPartyCookiesAllowed,
                onToggleBiometric = { enable ->
                    if (enable && !BiometricLockHelper.isDeviceAuthAvailable(context)) {
                        scope.launch {
                            snackbarHostState.showSnackbar("Keine Biometrie oder Geräte-PIN auf diesem Gerät eingerichtet.")
                        }
                    } else {
                        viewModel.setBiometricVaultLock(enable)
                    }
                },
                onToggleFlagSecure = viewModel::setFlagSecureEnabled,
                onToggleThirdPartyCookies = viewModel::setThirdPartyCookiesAllowed,
                modifier = Modifier.widthIn(max = 760.dp)
            )
        }

        item {
            Card(
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                ),
                modifier = Modifier.widthIn(max = 760.dp).fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "Erscheinungsbild",
                        style = MaterialTheme.typography.titleMedium
                    )
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        val options = listOf(
                            ThemePreference.SYSTEM to "System",
                            ThemePreference.LIGHT to "Hell",
                            ThemePreference.DARK to "Dunkel"
                        )
                        options.forEachIndexed { idx, (pref, label) ->
                            SegmentedButton(
                                selected = themePreference == pref,
                                onClick = { viewModel.setThemePreference(pref) },
                                shape = SegmentedButtonDefaults.itemShape(idx, options.size),
                                modifier = Modifier.testTag("theme_option_${pref.name.lowercase()}")
                            ) {
                                Text(label)
                            }
                        }
                    }

                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Material You (Dynamic Color)",
                                    style = MaterialTheme.typography.titleSmall
                                )
                                Text(
                                    text = "Passt Farben automatisch an dein Hintergrundbild an.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = dynamicColorEnabled,
                                onCheckedChange = viewModel::setDynamicColorEnabled,
                                modifier = Modifier.testTag("dynamic_color_switch")
                            )
                        }
                    }
                }
            }
        }

        item {
            TermuxExportCard(
                snackbarHostState = snackbarHostState,
                modifier = Modifier.widthIn(max = 760.dp)
            )
        }

        item {
            Card(
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                ),
                modifier = Modifier.widthIn(max = 760.dp).fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Terminal,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.tertiary
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Termux & Lokale Brücke",
                            style = MaterialTheme.typography.titleMedium
                        )
                    }
                    Text(
                        text = "Wenn du auf demselben Gerät einen lokalen Server in Termux (z. B. ollama serve oder llama-server) startest, nutze http://127.0.0.1:11434 mit Dialekt \"Ollama\" oder http://127.0.0.1:11434/v1 mit aktivierter Option \"Lokales HTTP erlauben\".",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(4.dp))
                    OutlinedButton(
                        onClick = { showClearChatsConfirm = true },
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = MaterialTheme.colorScheme.error
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("clear_all_chats_button")
                    ) {
                        Icon(Icons.Default.DeleteOutline, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Alle lokalen Chatverläufe löschen")
                    }
                }
            }
        }
    }

    if (showProviderDialog) {
        ProviderEditorDialog(
            initialProvider = editingProvider,
            onDismiss = { showProviderDialog = false },
            onClearKey = viewModel::clearApiKey,
            onSave = { existingId, name, baseUrl, modelId, systemPrompt, temperature, maxTokens, allowLocalHttp, plainApiKey, apiDialect, topP, contextTokenBudget ->
                viewModel.saveProvider(
                    existingId = existingId,
                    name = name,
                    baseUrl = baseUrl,
                    modelId = modelId,
                    systemPrompt = systemPrompt,
                    temperature = temperature,
                    maxTokens = maxTokens,
                    allowLocalHttp = allowLocalHttp,
                    plainApiKey = plainApiKey,
                    apiDialect = apiDialect,
                    topP = topP,
                    contextTokenBudget = contextTokenBudget
                )
            }
        )
    }

    if (showWebProfileDialog) {
        WebProfileEditorDialog(
            initialProfile = editingWebProfile,
            onDismiss = { showWebProfileDialog = false },
            onSave = { existingId, name, url, inputSel, btnSel, respSel, desktopUa, allowHttp, incognito ->
                viewModel.saveWebProfile(
                    existingId = existingId,
                    name = name,
                    url = url,
                    inputSelector = inputSel,
                    sendButtonSelector = btnSel,
                    responseSelector = respSel,
                    useDesktopUa = desktopUa,
                    allowLocalHttp = allowHttp,
                    incognitoMode = incognito
                )
            }
        )
    }

    val currentTest = testState
    if (currentTest is ConnectionTestState.Success) {
        val targetProvider = providers.firstOrNull { it.id == currentTest.providerId }
        if (targetProvider != null) {
            DiscoveredModelsDialog(
                provider = targetProvider,
                models = currentTest.models,
                onSelectModel = { chosenModel ->
                    viewModel.applyDiscoveredModel(targetProvider, chosenModel)
                },
                onDismiss = viewModel::dismissTestState
            )
        }
    } else if (currentTest is ConnectionTestState.Failure) {
        AlertDialog(
            onDismissRequest = viewModel::dismissTestState,
            title = { Text("Verbindung fehlgeschlagen") },
            text = { Text(currentTest.error) },
            confirmButton = {
                TextButton(onClick = viewModel::dismissTestState) {
                    Text("OK")
                }
            }
        )
    }

    if (showClearChatsConfirm) {
        AlertDialog(
            onDismissRequest = { showClearChatsConfirm = false },
            title = { Text("Alle Chats löschen?") },
            text = { Text("Alle lokal gespeicherten Konversationen und Nachrichten werden unwiderruflich entfernt. Deine API-Endpunkte bleiben erhalten.") },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.clearAllChats()
                        showClearChatsConfirm = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) {
                    Text("Löschen")
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearChatsConfirm = false }) {
                    Text("Abbrechen")
                }
            }
        )
    }
}

@Composable
private fun VaultLockedGate(
    errorMessage: String?,
    onUnlockClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Card(
            shape = MaterialTheme.shapes.extraLarge,
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow
            ),
            modifier = Modifier.widthIn(max = 420.dp).fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Fingerprint,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(56.dp)
                )
                Text(
                    text = "Tresor geschützt",
                    style = MaterialTheme.typography.headlineSmall
                )
                Text(
                    text = "Entsperre den Tresor per Biometrie oder Geräte-PIN, um API-Schlüssel und Sicherheitseinstellungen zu verwalten.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (!errorMessage.isNullOrBlank()) {
                    Text(
                        text = errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                Button(
                    onClick = onUnlockClick,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("unlock_vault_button")
                ) {
                    Icon(Icons.Default.LockOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Jetzt entsperren")
                }
            }
        }
    }
}

@Composable
private fun SecurityPrivacyCard(
    biometricVaultLock: Boolean,
    flagSecureEnabled: Boolean,
    thirdPartyCookiesAllowed: Boolean,
    onToggleBiometric: (Boolean) -> Unit,
    onToggleFlagSecure: (Boolean) -> Unit,
    onToggleThirdPartyCookies: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        ),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.Security,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "Sicherheit & Datenschutz",
                    style = MaterialTheme.typography.titleMedium
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text("Biometrie-Sperre für Tresor", style = MaterialTheme.typography.titleSmall)
                    Text(
                        text = "Schützt API-Schlüssel und Sicherheitsoptionen per Fingerabdruck oder Geräte-PIN.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = biometricVaultLock,
                    onCheckedChange = onToggleBiometric,
                    modifier = Modifier.testTag("biometric_lock_switch")
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text("Screenshot- & Vorschauschutz", style = MaterialTheme.typography.titleSmall)
                    Text(
                        text = "Aktiviert FLAG_SECURE gegen Screenshots und App-Switcher-Vorschauen.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = flagSecureEnabled,
                    onCheckedChange = onToggleFlagSecure,
                    modifier = Modifier.testTag("flag_secure_switch")
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text("Drittanbieter-Cookies im WebView", style = MaterialTheme.typography.titleSmall)
                    Text(
                        text = "Standardmäßig deaktiviert. Nur aktivieren, falls externe Logins dies verlangen.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = thirdPartyCookiesAllowed,
                    onCheckedChange = onToggleThirdPartyCookies,
                    modifier = Modifier.testTag("third_party_cookies_switch")
                )
            }
        }
    }
}

@Composable
private fun ProviderVaultCard(
    provider: AiProviderEntity,
    decryptStatus: DecryptStatus,
    testState: ConnectionTestState,
    onTestModels: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isKeyInvalidated = decryptStatus is DecryptStatus.KeyInvalidated
    val isCorrupted = decryptStatus is DecryptStatus.Corrupted
    val isKeyBroken = isKeyInvalidated || isCorrupted
    val hasKey = decryptStatus is DecryptStatus.Success
    val isTesting = testState is ConnectionTestState.Testing && testState.providerId == provider.id

    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        ),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = provider.name,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = provider.baseUrl,
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = JetBrainsMonoFontFamily,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row {
                    IconButton(
                        onClick = onEdit,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("edit_provider_${provider.id}")
                    ) {
                        Icon(Icons.Default.Edit, contentDescription = "Anbieter bearbeiten")
                    }
                    IconButton(
                        onClick = onDelete,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("delete_provider_${provider.id}")
                    ) {
                        Icon(Icons.Default.DeleteOutline, contentDescription = stringResource(R.string.cd_delete))
                    }
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = when {
                        isKeyBroken -> MaterialTheme.colorScheme.errorContainer
                        hasKey -> MaterialTheme.colorScheme.tertiaryContainer
                        else -> MaterialTheme.colorScheme.surfaceContainerHigh
                    }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = when {
                                isKeyBroken -> Icons.Default.Warning
                                hasKey -> Icons.Default.Lock
                                else -> Icons.Default.Key
                            },
                            contentDescription = null,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = when (decryptStatus) {
                                is DecryptStatus.KeyInvalidated -> "Key ungültig"
                                is DecryptStatus.Corrupted -> "Schlüssel defekt"
                                is DecryptStatus.Success -> "Keystore"
                                is DecryptStatus.Empty -> "Ohne Key"
                            },
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                }

                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.primaryContainer
                ) {
                    Text(
                        text = provider.apiDialect,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }

                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier.weight(1f, fill = false)
                ) {
                    Text(
                        text = provider.modelId,
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            if (decryptStatus is DecryptStatus.KeyInvalidated) {
                Text(
                    text = "Keystore-Schlüssel nach Biometrie-/PIN-Änderung invalidiert. Bitte Key über Bearbeiten neu speichern.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            } else if (decryptStatus is DecryptStatus.Corrupted) {
                Text(
                    text = "Entschlüsselungsfehler: ${decryptStatus.reason}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }

            OutlinedButton(
                onClick = onTestModels,
                enabled = !isTesting,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("test_provider_${provider.id}")
            ) {
                if (isTesting) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("Prüfe Endpunkt…")
                } else {
                    Icon(Icons.Default.CloudSync, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Verbindung & Modelle abrufen")
                }
            }
        }
    }
}

@Composable
private fun WebProfileVaultCard(
    profile: WebAiProfileEntity,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        ),
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Default.Language,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (profile.incognitoMode) "${profile.name} · Inkognito" else profile.name,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = profile.url,
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = JetBrainsMonoFontFamily,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            IconButton(
                onClick = onEdit,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("edit_web_profile_${profile.id}")
            ) {
                Icon(Icons.Default.Edit, contentDescription = "Web-Profil bearbeiten")
            }
            IconButton(
                onClick = onDelete,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("delete_web_profile_${profile.id}")
            ) {
                Icon(Icons.Default.DeleteOutline, contentDescription = stringResource(R.string.cd_delete))
            }
        }
    }
}
