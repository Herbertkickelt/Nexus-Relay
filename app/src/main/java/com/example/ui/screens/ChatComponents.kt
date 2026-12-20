package com.example.ui.screens

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.SmartToy
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.local.AiProviderEntity
import com.example.data.local.ChatMessageEntity
import com.example.data.local.ChatSessionEntity
import com.example.data.local.WebAiProfileEntity
import com.example.web.HeadlessWebState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ChatTopHeader(
    providers: List<AiProviderEntity>,
    activeProvider: AiProviderEntity?,
    webProfiles: List<WebAiProfileEntity>,
    activeWebProfile: WebAiProfileEntity?,
    isHeadlessWebMode: Boolean,
    headlessState: HeadlessWebState,
    estimatedTokens: Int,
    showHistoryButton: Boolean,
    hasMessages: Boolean,
    onOpenHistory: () -> Unit,
    onNewChat: () -> Unit,
    onSelectProvider: (Long) -> Unit,
    onSelectWebProfile: (Long) -> Unit,
    onReloadHeadlessWeb: () -> Unit,
    onOpenWebControl: () -> Unit,
    onExportMarkdown: () -> Unit,
    onOpenTermuxExport: () -> Unit,
    onOpenVault: () -> Unit
) {
    var providerMenuExpanded by remember { mutableStateOf(false) }

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 2.dp
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (showHistoryButton) {
                    IconButton(
                        onClick = onOpenHistory,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("chat_history_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.History,
                            contentDescription = "Chat-Verlauf öffnen"
                        )
                    }
                }

                Box(modifier = Modifier.weight(1f)) {
                    val chipText = if (isHeadlessWebMode) {
                        activeWebProfile?.let { "Web-Auto: ${it.name}" } ?: "Web-Auto wählen"
                    } else {
                        activeProvider?.let { "${it.name} · ${it.modelId}" } ?: "Kein Endpunkt gewählt"
                    }

                    AssistChip(
                        onClick = { providerMenuExpanded = true },
                        label = {
                            Text(
                                text = chipText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = if (isHeadlessWebMode) Icons.Default.Language else Icons.Outlined.SmartToy,
                                contentDescription = null,
                                tint = if (isHeadlessWebMode) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                        },
                        colors = AssistChipDefaults.assistChipColors(
                            containerColor = if (isHeadlessWebMode) {
                                MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.7f)
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerHigh
                            }
                        ),
                        modifier = Modifier.testTag("provider_selector_chip")
                    )

                    DropdownMenu(
                        expanded = providerMenuExpanded,
                        onDismissRequest = { providerMenuExpanded = false }
                    ) {
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = "UNSICHTBARE WEB-KI (IM HINTERGRUND)",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.tertiary
                                )
                            },
                            enabled = false,
                            onClick = {}
                        )
                        webProfiles.forEach { webProfile ->
                            val isSelected = isHeadlessWebMode && activeWebProfile?.id == webProfile.id
                            DropdownMenuItem(
                                text = {
                                    Column {
                                        Text(
                                            text = if (isSelected) "✓ ${webProfile.name}" else webProfile.name,
                                            style = MaterialTheme.typography.titleSmall,
                                            color = if (isSelected) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            text = "Autonomer WebView · ${webProfile.url}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                },
                                leadingIcon = {
                                    Icon(Icons.Default.Language, contentDescription = null, tint = MaterialTheme.colorScheme.tertiary)
                                },
                                onClick = {
                                    onSelectWebProfile(webProfile.id)
                                    providerMenuExpanded = false
                                }
                            )
                        }
                        HorizontalDivider()
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = "DIREKTE API-ENDPUNKTE",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            },
                            enabled = false,
                            onClick = {}
                        )
                        providers.forEach { provider ->
                            val isSelected = !isHeadlessWebMode && activeProvider?.id == provider.id
                            DropdownMenuItem(
                                text = {
                                    Column {
                                        Text(
                                            text = if (isSelected) "✓ ${provider.name} (${provider.apiDialect})" else "${provider.name} (${provider.apiDialect})",
                                            style = MaterialTheme.typography.titleSmall
                                        )
                                        Text(
                                            text = provider.modelId,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                },
                                onClick = {
                                    onSelectProvider(provider.id)
                                    providerMenuExpanded = false
                                }
                            )
                        }
                        HorizontalDivider()
                        DropdownMenuItem(
                            text = { Text("Endpunkte im Tresor verwalten") },
                            leadingIcon = {
                                Icon(Icons.Default.Tune, contentDescription = null)
                            },
                            onClick = {
                                providerMenuExpanded = false
                                onOpenVault()
                            }
                        )
                    }
                }

                IconButton(
                    onClick = onOpenTermuxExport,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("header_termux_export_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Download,
                        contentDescription = "Termux-Skript herunterladen oder kopieren"
                    )
                }

                if (hasMessages) {
                    IconButton(
                        onClick = onExportMarkdown,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("export_chat_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Share,
                            contentDescription = "Chat als Markdown teilen"
                        )
                    }
                }

                FilledIconButton(
                    onClick = onNewChat,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("new_chat_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = stringResource(R.string.cd_new_chat)
                    )
                }
            }

            if (isHeadlessWebMode && activeWebProfile != null) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 8.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Hintergrund-WebView: ${headlessState.phaseLabel}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.tertiary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = onReloadHeadlessWeb,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("headless_reload_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = "Web-KI im Hintergrund neu laden",
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        IconButton(
                            onClick = onOpenWebControl,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("headless_open_web_tab_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Language,
                                contentDescription = "Webseite bei Bedarf sichtbar öffnen",
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                    if (headlessState.loadProgress in 1..99) {
                        LinearProgressIndicator(
                            progress = { headlessState.loadProgress / 100f },
                            color = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(2.dp)
                        )
                    }
                }
            } else if (activeProvider != null && hasMessages) {
                Text(
                    text = "Dialekt: ${activeProvider.apiDialect} · Kontext: ~$estimatedTokens / ${activeProvider.contextTokenBudget} Tokens",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 6.dp)
                )
            }
        }
    }
}

@Composable
fun SessionSidebarContent(
    sessions: List<ChatSessionEntity>,
    selectedSessionId: Long?,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    onSelectSession: (Long) -> Unit,
    onNewChat: () -> Unit,
    onDeleteSession: (Long) -> Unit
) {
    val dateFormat = remember { SimpleDateFormat("dd.MM., HH:mm", Locale.GERMAN) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "Lokale Chats",
                style = MaterialTheme.typography.titleMedium
            )
            FilledTonalButton(
                onClick = onNewChat,
                modifier = Modifier.testTag("sidebar_new_chat_button")
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("Neu")
            }
        }

        OutlinedTextField(
            value = searchQuery,
            onValueChange = onSearchQueryChange,
            singleLine = true,
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = "Chats durchsuchen") },
            trailingIcon = if (searchQuery.isNotEmpty()) {
                {
                    IconButton(
                        onClick = { onSearchQueryChange("") },
                        modifier = Modifier.minimumInteractiveComponentSize()
                    ) {
                        Icon(Icons.Default.Clear, contentDescription = "Suche leeren")
                    }
                }
            } else null,
            placeholder = { Text("Chats & Inhalte durchsuchen…") },
            modifier = Modifier
                .fillMaxWidth()
                .testTag("chat_session_search_input")
        )

        if (sessions.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (searchQuery.isBlank()) "Noch keine gespeicherten Chats." else "Keine Treffer.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(sessions, key = { it.id }) { session ->
                    val isSelected = session.id == selectedSessionId
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = if (isSelected) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceContainer
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.medium)
                            .clickable { onSelectSession(session.id) }
                            .testTag("session_item_${session.id}")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = if (session.sourceType == ChatSessionEntity.SOURCE_WEB) {
                                    Icons.Default.Language
                                } else {
                                    Icons.Outlined.ChatBubbleOutline
                                },
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                                tint = if (isSelected) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = session.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${session.sourceType} · ${dateFormat.format(Date(session.updatedAt))}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            IconButton(
                                onClick = { onDeleteSession(session.id) },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("delete_session_${session.id}")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.DeleteOutline,
                                    contentDescription = stringResource(R.string.cd_delete),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ChatEmptyState(
    activeProvider: AiProviderEntity?,
    activeWebProfile: WebAiProfileEntity? = null,
    isHeadlessWebMode: Boolean = false,
    onQuickPrompt: (String) -> Unit,
    onOpenCatalog: () -> Unit,
    onOpenWebControl: () -> Unit,
    onOpenVault: () -> Unit,
    modifier: Modifier = Modifier
) {
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Card(
                shape = MaterialTheme.shapes.extraLarge,
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                ),
                modifier = Modifier.widthIn(max = 580.dp)
            ) {
                Column {
                    Image(
                        painter = painterResource(id = R.drawable.img_nexus_hero_1797371409949),
                        contentDescription = "NexusRelay KI-Verbindungsübersicht",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(170.dp)
                    )
                    Column(modifier = Modifier.padding(20.dp)) {
                        Text(
                            text = "NexusRelay KI-Zentrale",
                            style = MaterialTheme.typography.headlineSmall
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "Steuere OpenAI-, Ollama- und Anthropic-APIs sowie uncensored.ai & nofilter.ai direkt im Browser – komplett lokal verschlüsselt.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(14.dp))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Button(
                                onClick = onOpenCatalog,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("empty_open_catalog_button")
                            ) {
                                Icon(Icons.Default.Explore, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Katalog")
                            }
                            FilledTonalButton(
                                onClick = onOpenWebControl,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("empty_open_web_button")
                            ) {
                                Icon(Icons.Default.Language, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Web-KI")
                            }
                            OutlinedButton(
                                onClick = onOpenVault,
                                modifier = Modifier.testTag("empty_open_vault_button")
                            ) {
                                Icon(Icons.Default.Tune, contentDescription = "API-Tresor", modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }

        item {
            Column(
                modifier = Modifier.widthIn(max = 580.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val activeLabel = when {
                    isHeadlessWebMode && activeWebProfile != null ->
                        "Aktiv (unsichtbare Web-KI): ${activeWebProfile.name}"
                    activeProvider != null ->
                        "Aktiv: ${activeProvider.name} (${activeProvider.modelId})"
                    else -> "Schnellstart-Prompts"
                }
                Text(
                    text = activeLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (isHeadlessWebMode) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary
                )
                val starters = listOf(
                    "Analysiere die Vor- und Nachteile lokaler LLMs auf Android/Termux.",
                    "Schreibe ein sauberes Python-Skript zur JSON-Verarbeitung ohne externe Pakete.",
                    "Fasse die wichtigsten Sicherheitsregeln für selbst gehostete API-Endpunkte zusammen."
                )
                starters.forEachIndexed { idx, starter ->
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.medium)
                            .clickable { onQuickPrompt(starter) }
                            .testTag("starter_prompt_$idx")
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.AutoAwesome,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.tertiary,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = starter,
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ChatMessageBubble(
    message: ChatMessageEntity,
    isStreaming: Boolean,
    needsWebLoginAction: Boolean = false,
    onCopy: () -> Unit,
    onCodeCopied: () -> Unit,
    onCodeCopyFailed: (String) -> Unit = {},
    onRetry: () -> Unit,
    onRegenerate: () -> Unit,
    onEditPrompt: () -> Unit,
    onOpenWebControl: () -> Unit = {}
) {
    val isUser = message.role == ChatMessageEntity.ROLE_USER
    val alignment = if (isUser) Alignment.End else Alignment.Start
    val containerColor = when {
        message.isError -> MaterialTheme.colorScheme.errorContainer
        isUser -> MaterialTheme.colorScheme.primaryContainer
        else -> MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val contentColor = when {
        message.isError -> MaterialTheme.colorScheme.onErrorContainer
        isUser -> MaterialTheme.colorScheme.onPrimaryContainer
        else -> MaterialTheme.colorScheme.onSurface
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = alignment
    ) {
        Surface(
            shape = RoundedCornerShape(
                topStart = 18.dp,
                topEnd = 18.dp,
                bottomStart = if (isUser) 18.dp else 4.dp,
                bottomEnd = if (isUser) 4.dp else 18.dp
            ),
            color = containerColor,
            modifier = Modifier.widthIn(max = 560.dp)
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (isUser) "Du" else message.sourceLabel.ifBlank { "KI" },
                        style = MaterialTheme.typography.labelSmall,
                        color = contentColor.copy(alpha = 0.78f)
                    )
                    Row {
                        if (isUser && !isStreaming) {
                            IconButton(
                                onClick = onEditPrompt,
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("edit_message_${message.id}")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Edit,
                                    contentDescription = "Prompt bearbeiten",
                                    tint = contentColor,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                        if (!isUser && !message.isError && !isStreaming) {
                            IconButton(
                                onClick = onRegenerate,
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("regenerate_message_${message.id}")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Refresh,
                                    contentDescription = "Antwort neu generieren",
                                    tint = contentColor,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                        if (message.isError) {
                            IconButton(
                                onClick = onRetry,
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("retry_message_${message.id}")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Refresh,
                                    contentDescription = "Erneut versuchen",
                                    tint = contentColor,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                        IconButton(
                            onClick = onCopy,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("copy_message_${message.id}")
                        ) {
                            Icon(
                                imageVector = Icons.Default.ContentCopy,
                                contentDescription = stringResource(R.string.cd_copy_text),
                                tint = contentColor,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
                SelectionContainer {
                    RichMarkdownMessage(
                        rawText = message.content,
                        textColor = contentColor,
                        onCodeCopied = onCodeCopied,
                        onCodeCopyFailed = onCodeCopyFailed
                    )
                }
                if (message.isError && needsWebLoginAction) {
                    Spacer(Modifier.height(10.dp))
                    FilledTonalButton(
                        onClick = onOpenWebControl,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("open_web_recovery_${message.id}")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Language,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Im Web-Tab öffnen & anmelden")
                    }
                }
            }
        }
    }
}

@Composable
fun StreamingMessageBubble(
    content: String,
    modelLabel: String,
    phaseHint: String? = null
) {
    val infiniteTransition = rememberInfiniteTransition(label = "stream_pulse")
    val pulseAlpha by infiniteTransition.animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(650), RepeatMode.Reverse),
        label = "pulse_alpha"
    )

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.Start
    ) {
        Surface(
            shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = 4.dp, bottomEnd = 18.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.widthIn(max = 560.dp)
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .alpha(pulseAlpha)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.tertiary)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "$modelLabel · empfängt…",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.tertiary
                    )
                }
                Spacer(Modifier.height(6.dp))
                if (content.isEmpty()) {
                    Text(
                        text = phaseHint ?: "Verbinde mit KI-Endpunkt…",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                } else {
                    RichMarkdownMessage(
                        rawText = content,
                        textColor = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }
    }
}
