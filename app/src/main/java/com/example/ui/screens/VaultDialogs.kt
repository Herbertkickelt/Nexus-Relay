package com.example.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.local.AiProviderEntity
import com.example.data.local.WebAiProfileEntity
import com.example.security.UrlValidationResult
import com.example.security.UrlValidator
import com.example.ui.theme.JetBrainsMonoFontFamily
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProviderEditorDialog(
    initialProvider: AiProviderEntity?,
    onDismiss: () -> Unit,
    onClearKey: (Long) -> Unit,
    onSave: (
        existingId: Long?,
        name: String,
        baseUrl: String,
        modelId: String,
        systemPrompt: String,
        temperature: Float,
        maxTokens: Int,
        allowLocalHttp: Boolean,
        plainApiKey: String,
        apiDialect: String,
        topP: Float,
        contextTokenBudget: Int
    ) -> Boolean
) {
    var name by remember(initialProvider) { mutableStateOf(initialProvider?.name.orEmpty()) }
    var baseUrl by remember(initialProvider) { mutableStateOf(initialProvider?.baseUrl.orEmpty()) }
    var modelId by remember(initialProvider) { mutableStateOf(initialProvider?.modelId.orEmpty()) }
    var systemPrompt by remember(initialProvider) { mutableStateOf(initialProvider?.systemPrompt.orEmpty()) }
    var temperature by remember(initialProvider) { mutableFloatStateOf(initialProvider?.temperature ?: 0.7f) }
    var topP by remember(initialProvider) { mutableFloatStateOf(initialProvider?.topP ?: 0.95f) }
    var maxTokensText by remember(initialProvider) { mutableStateOf((initialProvider?.maxTokens ?: 2048).toString()) }
    var contextBudgetText by remember(initialProvider) {
        mutableStateOf((initialProvider?.contextTokenBudget ?: 6000).toString())
    }
    var apiDialect by remember(initialProvider) {
        mutableStateOf(initialProvider?.apiDialect ?: AiProviderEntity.DIALECT_OPENAI)
    }
    var allowLocalHttp by remember(initialProvider) { mutableStateOf(initialProvider?.allowLocalHttp ?: false) }
    var apiKey by remember(initialProvider) { mutableStateOf("") }
    var showApiKey by remember { mutableStateOf(false) }
    var nameError by remember(initialProvider) { mutableStateOf<String?>(null) }
    var urlError by remember(initialProvider) { mutableStateOf<String?>(null) }
    var modelError by remember(initialProvider) { mutableStateOf<String?>(null) }

    val hasExistingKey = !initialProvider?.encryptedApiKey.isNullOrBlank()
    val dialects = listOf(
        AiProviderEntity.DIALECT_OPENAI to "OpenAI",
        AiProviderEntity.DIALECT_OLLAMA to "Ollama",
        AiProviderEntity.DIALECT_ANTHROPIC to "Anthropic"
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(if (initialProvider == null) "Neuer API-Anbieter" else "Anbieter bearbeiten")
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            ) {
                Text(
                    text = "API-Dialekt",
                    style = MaterialTheme.typography.labelMedium
                )
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    dialects.forEachIndexed { idx, (key, label) ->
                        SegmentedButton(
                            selected = apiDialect == key,
                            onClick = { apiDialect = key },
                            shape = SegmentedButtonDefaults.itemShape(idx, dialects.size),
                            modifier = Modifier.testTag("dialect_option_${key.lowercase()}")
                        ) {
                            Text(label, maxLines = 1)
                        }
                    }
                }

                OutlinedTextField(
                    value = name,
                    onValueChange = {
                        name = it
                        if (nameError != null) nameError = null
                    },
                    label = { Text("Name") },
                    placeholder = { Text("z. B. Venice AI / Ollama Termux") },
                    isError = nameError != null,
                    supportingText = nameError?.let { msg -> { Text(msg) } },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("provider_name_input")
                )
                OutlinedTextField(
                    value = baseUrl,
                    onValueChange = {
                        baseUrl = it
                        if (urlError != null) urlError = null
                    },
                    label = { Text("Basis-URL ($apiDialect)") },
                    placeholder = {
                        Text(
                            when (apiDialect) {
                                AiProviderEntity.DIALECT_OLLAMA -> "http://127.0.0.1:11434"
                                AiProviderEntity.DIALECT_ANTHROPIC -> "https://api.anthropic.com"
                                else -> "https://api.venice.ai/api/v1"
                            }
                        )
                    },
                    isError = urlError != null,
                    supportingText = urlError?.let { msg -> { Text(msg) } },
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("provider_url_input")
                )
                OutlinedTextField(
                    value = modelId,
                    onValueChange = {
                        modelId = it
                        if (modelError != null) modelError = null
                    },
                    label = { Text("Modell-ID") },
                    placeholder = { Text("z. B. venice-uncensored / llama3.2") },
                    isError = modelError != null,
                    supportingText = modelError?.let { msg -> { Text(msg) } },
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("provider_model_input")
                )
                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    label = {
                        Text(
                            if (hasExistingKey) "Neuer API-Schlüssel (leer = behalten)"
                            else "API-Schlüssel (Keystore-verschlüsselt)"
                        )
                    },
                    visualTransformation = if (showApiKey) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(
                            onClick = { showApiKey = !showApiKey },
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Icon(
                                imageVector = if (showApiKey) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                contentDescription = stringResource(R.string.cd_toggle_visibility)
                            )
                        }
                    },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("provider_apikey_input")
                )
                if (hasExistingKey) {
                    TextButton(
                        onClick = {
                            onClearKey(initialProvider.id)
                            onDismiss()
                        }
                    ) {
                        Text("Gespeicherten API-Schlüssel löschen", color = MaterialTheme.colorScheme.error)
                    }
                }
                OutlinedTextField(
                    value = systemPrompt,
                    onValueChange = { systemPrompt = it },
                    label = { Text("System-Prompt (optional)") },
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth()
                )
                Column {
                    val displayTemp = (temperature * 10f).roundToInt() / 10f
                    Text(
                        text = "Temperatur: $displayTemp",
                        style = MaterialTheme.typography.labelMedium
                    )
                    Slider(
                        value = temperature,
                        onValueChange = { temperature = it },
                        valueRange = 0f..1.5f
                    )
                }
                Column {
                    val displayTopP = (topP * 100f).roundToInt() / 100f
                    Text(
                        text = "Top-P Sampling: $displayTopP",
                        style = MaterialTheme.typography.labelMedium
                    )
                    Slider(
                        value = topP,
                        onValueChange = { topP = it },
                        valueRange = 0.1f..1.0f
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    OutlinedTextField(
                        value = maxTokensText,
                        onValueChange = { maxTokensText = it.filter { ch -> ch.isDigit() } },
                        label = { Text("Max. Antwort") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = contextBudgetText,
                        onValueChange = { contextBudgetText = it.filter { ch -> ch.isDigit() } },
                        label = { Text("Kontext-Budget") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("provider_context_budget_input")
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clickable {
                            allowLocalHttp = !allowLocalHttp
                            if (urlError != null) urlError = null
                        }
                ) {
                    Checkbox(
                        checked = allowLocalHttp,
                        onCheckedChange = {
                            allowLocalHttp = it
                            if (urlError != null) urlError = null
                        },
                        modifier = Modifier.testTag("provider_http_checkbox")
                    )
                    Text(
                        text = "Lokales HTTP erlauben (nur localhost / LAN)",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val trimmedName = name.trim()
                    val trimmedModel = modelId.trim()
                    val urlValidation = UrlValidator.validateApiBaseUrl(baseUrl, allowLocalHttp)

                    nameError = if (trimmedName.isEmpty()) "Bitte einen Namen angeben." else null
                    modelError = if (trimmedModel.isEmpty()) "Bitte eine Modell-ID angeben." else null
                    urlError = (urlValidation as? UrlValidationResult.Invalid)?.errorMessage

                    if (nameError == null && modelError == null && urlValidation is UrlValidationResult.Valid) {
                        val tokens = maxTokensText.toIntOrNull()?.coerceIn(128, 32768) ?: 2048
                        val budget = contextBudgetText.toIntOrNull()?.coerceIn(512, 128000) ?: 6000
                        val ok = onSave(
                            initialProvider?.id,
                            trimmedName,
                            urlValidation.normalizedUrl,
                            trimmedModel,
                            systemPrompt,
                            temperature,
                            tokens,
                            allowLocalHttp,
                            apiKey,
                            apiDialect,
                            topP,
                            budget
                        )
                        if (ok) onDismiss()
                    }
                },
                modifier = Modifier.testTag("save_provider_button")
            ) {
                Text("Speichern")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Abbrechen")
            }
        }
    )
}

@Composable
fun WebProfileEditorDialog(
    initialProfile: WebAiProfileEntity?,
    onDismiss: () -> Unit,
    onSave: (
        existingId: Long?,
        name: String,
        url: String,
        inputSelector: String,
        sendButtonSelector: String,
        responseSelector: String,
        useDesktopUa: Boolean,
        allowLocalHttp: Boolean,
        incognitoMode: Boolean
    ) -> Boolean
) {
    var name by remember(initialProfile) { mutableStateOf(initialProfile?.name.orEmpty()) }
    var url by remember(initialProfile) { mutableStateOf(initialProfile?.url.orEmpty()) }
    var inputSel by remember(initialProfile) { mutableStateOf(initialProfile?.inputSelector.orEmpty()) }
    var btnSel by remember(initialProfile) { mutableStateOf(initialProfile?.sendButtonSelector.orEmpty()) }
    var respSel by remember(initialProfile) { mutableStateOf(initialProfile?.responseSelector.orEmpty()) }
    var desktopUa by remember(initialProfile) { mutableStateOf(initialProfile?.useDesktopUserAgent ?: false) }
    var allowHttp by remember(initialProfile) { mutableStateOf(initialProfile?.allowLocalHttp ?: false) }
    var incognitoMode by remember(initialProfile) { mutableStateOf(initialProfile?.incognitoMode ?: false) }
    var nameError by remember(initialProfile) { mutableStateOf<String?>(null) }
    var urlError by remember(initialProfile) { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(if (initialProfile == null) "Neues Web-KI-Profil" else "Web-Profil bearbeiten")
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = {
                        name = it
                        if (nameError != null) nameError = null
                    },
                    label = { Text("Profilname") },
                    isError = nameError != null,
                    supportingText = nameError?.let { msg -> { Text(msg) } },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("web_profile_name_input")
                )
                OutlinedTextField(
                    value = url,
                    onValueChange = {
                        url = it
                        if (urlError != null) urlError = null
                    },
                    label = { Text("Web-URL") },
                    placeholder = { Text("https://venice.ai/chat") },
                    isError = urlError != null,
                    supportingText = urlError?.let { msg -> { Text(msg) } },
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("web_profile_url_input")
                )
                OutlinedTextField(
                    value = inputSel,
                    onValueChange = { inputSel = it },
                    label = { Text("Eingabefeld-Selektor (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = btnSel,
                    onValueChange = { btnSel = it },
                    label = { Text("Senden-Button-Selektor (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = respSel,
                    onValueChange = { respSel = it },
                    label = { Text("Antwort-Selektor (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clickable { desktopUa = !desktopUa }
                ) {
                    Checkbox(checked = desktopUa, onCheckedChange = { desktopUa = it })
                    Text("Desktop-User-Agent verwenden", style = MaterialTheme.typography.bodySmall)
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clickable {
                            allowHttp = !allowHttp
                            if (urlError != null) urlError = null
                        }
                ) {
                    Checkbox(
                        checked = allowHttp,
                        onCheckedChange = {
                            allowHttp = it
                            if (urlError != null) urlError = null
                        }
                    )
                    Text("Lokales HTTP erlauben (localhost / LAN)", style = MaterialTheme.typography.bodySmall)
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clickable { incognitoMode = !incognitoMode }
                ) {
                    Checkbox(
                        checked = incognitoMode,
                        onCheckedChange = { incognitoMode = it },
                        modifier = Modifier.testTag("web_profile_incognito_checkbox")
                    )
                    Text("Standardmäßig im Inkognito-Modus öffnen", style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val trimmedName = name.trim()
                    val urlValidation = UrlValidator.validateWebUrl(url, allowHttp)
                    nameError = if (trimmedName.isEmpty()) "Bitte einen Profilnamen angeben." else null
                    urlError = (urlValidation as? UrlValidationResult.Invalid)?.errorMessage

                    if (nameError == null && urlValidation is UrlValidationResult.Valid) {
                        val ok = onSave(
                            initialProfile?.id,
                            trimmedName,
                            urlValidation.normalizedUrl,
                            inputSel,
                            btnSel,
                            respSel,
                            desktopUa,
                            allowHttp,
                            incognitoMode
                        )
                        if (ok) onDismiss()
                    }
                },
                modifier = Modifier.testTag("save_web_profile_button")
            ) {
                Text("Speichern")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Abbrechen")
            }
        }
    )
}

@Composable
fun DiscoveredModelsDialog(
    provider: AiProviderEntity,
    models: List<String>,
    onSelectModel: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var filter by remember { mutableStateOf("") }
    val uniqueModels = remember(models) { models.distinct() }
    val filtered = remember(uniqueModels, filter) {
        if (filter.isBlank()) uniqueModels
        else uniqueModels.filter { it.contains(filter, ignoreCase = true) }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Modelle von ${provider.name}") },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = filter,
                    onValueChange = { filter = it },
                    placeholder = { Text("Modell filtern…") },
                    trailingIcon = if (filter.isNotEmpty()) {
                        {
                            IconButton(
                                onClick = { filter = "" },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Icon(Icons.Default.Clear, contentDescription = "Filter zurücksetzen")
                            }
                        }
                    } else null,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 280.dp)
                ) {
                    items(filtered, key = { it }) { modelId ->
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelectModel(modelId) }
                        ) {
                            Text(
                                text = modelId,
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontFamily = JetBrainsMonoFontFamily
                                ),
                                modifier = Modifier.padding(vertical = 10.dp, horizontal = 6.dp)
                            )
                        }
                        HorizontalDivider()
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Schließen")
            }
        }
    )
}
