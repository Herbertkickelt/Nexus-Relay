package com.example.ui.screens

import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.local.ChatMessageEntity
import com.example.ui.viewmodel.ChatViewModel
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    viewModel: ChatViewModel,
    snackbarHostState: SnackbarHostState,
    onOpenWebControl: () -> Unit,
    onOpenCatalog: () -> Unit,
    onOpenVault: () -> Unit,
    modifier: Modifier = Modifier
) {
    val providers by viewModel.providers.collectAsStateWithLifecycle()
    val sessions by viewModel.sessions.collectAsStateWithLifecycle()
    val sessionSearchQuery by viewModel.sessionSearchQuery.collectAsStateWithLifecycle()
    val selectedSessionId by viewModel.selectedSessionId.collectAsStateWithLifecycle()
    val activeProvider by viewModel.activeProvider.collectAsStateWithLifecycle()
    val messages by viewModel.messages.collectAsStateWithLifecycle()
    val estimatedTokens by viewModel.estimatedContextTokens.collectAsStateWithLifecycle()
    val streamingContent by viewModel.streamingContent.collectAsStateWithLifecycle()
    val isStreaming by viewModel.isStreaming.collectAsStateWithLifecycle()
    val promptInput by viewModel.promptInput.collectAsStateWithLifecycle()
    val statusFeedback by viewModel.statusFeedback.collectAsStateWithLifecycle()

    val clipboardManager = LocalClipboardManager.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showSessionSheet by remember { mutableStateOf(false) }
    var showTermuxExportDialog by remember { mutableStateOf(false) }
    var editingMessage by remember { mutableStateOf<ChatMessageEntity?>(null) }

    LaunchedEffect(statusFeedback) {
        statusFeedback?.let {
            snackbarHostState.showSnackbar(it)
            viewModel.clearStatusFeedback()
        }
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val showSidePane = maxWidth >= 720.dp

        Row(modifier = Modifier.fillMaxSize()) {
            if (showSidePane) {
                Surface(
                    modifier = Modifier
                        .width(280.dp)
                        .fillMaxHeight(),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    tonalElevation = 1.dp
                ) {
                    SessionSidebarContent(
                        sessions = sessions,
                        selectedSessionId = selectedSessionId,
                        searchQuery = sessionSearchQuery,
                        onSearchQueryChange = viewModel::updateSessionSearchQuery,
                        onSelectSession = viewModel::selectSession,
                        onNewChat = viewModel::startNewChat,
                        onDeleteSession = viewModel::deleteSession
                    )
                }
                HorizontalDivider(
                    modifier = Modifier
                        .width(1.dp)
                        .fillMaxHeight(),
                    color = MaterialTheme.colorScheme.outlineVariant
                )
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .imePadding()
            ) {
                ChatTopHeader(
                    providers = providers,
                    activeProvider = activeProvider,
                    estimatedTokens = estimatedTokens,
                    showHistoryButton = !showSidePane,
                    hasMessages = messages.isNotEmpty(),
                    onOpenHistory = { showSessionSheet = true },
                    onNewChat = viewModel::startNewChat,
                    onSelectProvider = viewModel::selectProvider,
                    onExportMarkdown = {
                        scope.launch {
                            val md = viewModel.exportCurrentSessionMarkdown()
                            if (md.isNullOrBlank()) {
                                snackbarHostState.showSnackbar("Keine Nachrichten zum Exportieren.")
                            } else {
                                val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_TEXT, md)
                                    putExtra(Intent.EXTRA_SUBJECT, "NexusRelay Chat-Export")
                                }
                                context.startActivity(Intent.createChooser(sendIntent, "Chat exportieren"))
                            }
                        }
                    },
                    onOpenTermuxExport = { showTermuxExportDialog = true },
                    onOpenVault = onOpenVault
                )

                if (messages.isEmpty() && !isStreaming) {
                    ChatEmptyState(
                        activeProvider = activeProvider,
                        onQuickPrompt = viewModel::updatePromptInput,
                        onOpenCatalog = onOpenCatalog,
                        onOpenWebControl = onOpenWebControl,
                        onOpenVault = onOpenVault,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    )
                } else {
                    val listState = rememberLazyListState()
                    LaunchedEffect(messages.size, streamingContent.length) {
                        val target = (messages.size + if (isStreaming) 1 else 0) - 1
                        if (target >= 0) {
                            listState.animateScrollToItem(target)
                        }
                    }

                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        items(messages, key = { it.id }) { msg ->
                            ChatMessageBubble(
                                message = msg,
                                isStreaming = isStreaming,
                                onCopy = {
                                    clipboardManager.setText(AnnotatedString(msg.content))
                                    scope.launch {
                                        snackbarHostState.showSnackbar("Text in Zwischenablage kopiert.")
                                    }
                                },
                                onCodeCopied = {
                                    scope.launch {
                                        snackbarHostState.showSnackbar("Codeblock kopiert.")
                                    }
                                },
                                onRetry = { viewModel.retryLastError(msg.id) },
                                onRegenerate = { viewModel.regenerateAssistantMessage(msg.id) },
                                onEditPrompt = { editingMessage = msg }
                            )
                        }

                        if (isStreaming) {
                            item(key = "streaming_bubble") {
                                StreamingMessageBubble(
                                    content = streamingContent,
                                    modelLabel = activeProvider?.modelId ?: "KI"
                                )
                            }
                        }
                    }
                }

                ChatInputBar(
                    value = promptInput,
                    onValueChange = viewModel::updatePromptInput,
                    isStreaming = isStreaming,
                    activeProviderName = activeProvider?.name,
                    onSend = viewModel::sendMessage,
                    onStop = viewModel::stopStreaming
                )
            }
        }
    }

    if (showSessionSheet) {
        ModalBottomSheet(
            onDismissRequest = { showSessionSheet = false }
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(460.dp)
            ) {
                SessionSidebarContent(
                    sessions = sessions,
                    selectedSessionId = selectedSessionId,
                    searchQuery = sessionSearchQuery,
                    onSearchQueryChange = viewModel::updateSessionSearchQuery,
                    onSelectSession = {
                        viewModel.selectSession(it)
                        showSessionSheet = false
                    },
                    onNewChat = {
                        viewModel.startNewChat()
                        showSessionSheet = false
                    },
                    onDeleteSession = viewModel::deleteSession
                )
            }
        }
    }

    if (showTermuxExportDialog) {
        TermuxExportDialog(
            snackbarHostState = snackbarHostState,
            onDismiss = { showTermuxExportDialog = false }
        )
    }

    editingMessage?.let { targetMsg ->
        EditPromptDialog(
            initialContent = targetMsg.content,
            onDismiss = { editingMessage = null },
            onConfirm = { newText ->
                viewModel.editUserMessageAndResend(targetMsg.id, newText)
                editingMessage = null
            }
        )
    }
}

@Composable
private fun EditPromptDialog(
    initialContent: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var draft by remember(initialContent) { mutableStateOf(initialContent) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Prompt bearbeiten & neu senden") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Nachfolgende Antworten in diesem Verlauf werden ersetzt und neu generiert.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    maxLines = 6,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("edit_prompt_dialog_input")
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(draft) },
                enabled = draft.isNotBlank(),
                modifier = Modifier.testTag("confirm_edit_prompt_button")
            ) {
                Text("Neu senden")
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
private fun ChatInputBar(
    value: String,
    onValueChange: (String) -> Unit,
    isStreaming: Boolean,
    activeProviderName: String?,
    onSend: () -> Unit,
    onStop: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 3.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = value,
                    onValueChange = onValueChange,
                    placeholder = {
                        Text(
                            text = activeProviderName?.let { "Nachricht an $it…" }
                                ?: "Nachricht eingeben…",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    maxLines = 5,
                    shape = MaterialTheme.shapes.large,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLowest
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("chat_prompt_input")
                )

                AnimatedVisibility(visible = isStreaming) {
                    FilledIconButton(
                        onClick = onStop,
                        modifier = Modifier
                            .size(52.dp)
                            .testTag("chat_stop_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Stop,
                            contentDescription = stringResource(R.string.cd_stop_stream)
                        )
                    }
                }

                AnimatedVisibility(visible = !isStreaming) {
                    FilledIconButton(
                        onClick = onSend,
                        enabled = value.isNotBlank(),
                        modifier = Modifier
                            .size(52.dp)
                            .testTag("chat_send_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Send,
                            contentDescription = stringResource(R.string.cd_send_message)
                        )
                    }
                }
            }
        }
    }
}
