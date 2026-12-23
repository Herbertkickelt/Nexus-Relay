package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.RocketLaunch
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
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
import androidx.compose.ui.unit.dp
import com.example.export.TermuxExportInfo
import com.example.export.TermuxScriptExporter
import com.example.security.ClipboardHelper
import com.example.ui.theme.JetBrainsMonoFontFamily
import java.nio.charset.StandardCharsets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun TermuxExportCard(
    snackbarHostState: SnackbarHostState,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var exportInfo by remember { mutableStateOf(TermuxExportInfo(0, emptyList())) }
    var isExporting by remember { mutableStateOf(false) }
    var previewScript by remember { mutableStateOf<String?>(null) }
    var showProjectFilesDialog by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        exportInfo = TermuxScriptExporter.loadExportInfo(context)
    }

    val saveFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/x-shellscript")
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                isExporting = true
                val result = runCatching {
                    val fullScript = TermuxScriptExporter.buildFullDownloadScript(context)
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri)?.use { stream ->
                            stream.write(fullScript.toByteArray(StandardCharsets.UTF_8))
                        } ?: error("Ziel-Datei konnte nicht geöffnet werden.")
                    }
                }
                isExporting = false
                result.onSuccess {
                    snackbarHostState.showSnackbar("setup_nexusrelay.sh vollständig gespeichert.")
                }.onFailure { err ->
                    snackbarHostState.showSnackbar("Fehler beim Speichern: ${err.localizedMessage ?: "Unbekannt"}")
                }
            }
        }
    }

    val saveCompileScriptLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/x-shellscript")
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                isExporting = true
                val result = runCatching {
                    val compileScript = TermuxScriptExporter.buildCompileAndroidScript(context)
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri)?.use { stream ->
                            stream.write(compileScript.toByteArray(StandardCharsets.UTF_8))
                        } ?: error("Ziel-Datei konnte nicht geöffnet werden.")
                    }
                }
                isExporting = false
                result.onSuccess {
                    snackbarHostState.showSnackbar("compile_android_termux.sh gespeichert.")
                }.onFailure { err ->
                    snackbarHostState.showSnackbar("Fehler beim Speichern: ${err.localizedMessage ?: "Unbekannt"}")
                }
            }
        }
    }

    val saveAllInOneLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/x-shellscript")
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                isExporting = true
                val result = runCatching {
                    val allInOneScript = TermuxScriptExporter.buildAllInOneScript(context)
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri)?.use { stream ->
                            stream.write(allInOneScript.toByteArray(StandardCharsets.UTF_8))
                        } ?: error("Ziel-Datei konnte nicht geöffnet werden.")
                    }
                }
                isExporting = false
                result.onSuccess {
                    snackbarHostState.showSnackbar("All-in-One-Skript gespeichert: nexusrelay_all_in_one.sh")
                }.onFailure { err ->
                    snackbarHostState.showSnackbar("Fehler beim Speichern: ${err.localizedMessage ?: "Unbekannt"}")
                }
            }
        }
    }

    val saveGitHubWorkflowLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/x-yaml")
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                isExporting = true
                val result = runCatching {
                    val workflowYaml = TermuxScriptExporter.buildGitHubWorkflow(context)
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri)?.use { stream ->
                            stream.write(workflowYaml.toByteArray(StandardCharsets.UTF_8))
                        } ?: error("Ziel-Datei konnte nicht geöffnet werden.")
                    }
                }
                isExporting = false
                result.onSuccess {
                    snackbarHostState.showSnackbar("GitHub-Workflow gespeichert: android-build.yml")
                }.onFailure { err ->
                    snackbarHostState.showSnackbar("Fehler beim Speichern: ${err.localizedMessage ?: "Unbekannt"}")
                }
            }
        }
    }

    val saveGitHubBootstrapLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/x-shellscript")
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                isExporting = true
                val result = runCatching {
                    val script = TermuxScriptExporter.buildGitHubBootstrapScript(context)
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri)?.use { stream ->
                            stream.write(script.toByteArray(StandardCharsets.UTF_8))
                        } ?: error("Ziel-Datei konnte nicht geöffnet werden.")
                    }
                }
                isExporting = false
                result.onSuccess {
                    snackbarHostState.showSnackbar("termux_bootstrap_github_build.sh gespeichert.")
                }.onFailure { err ->
                    snackbarHostState.showSnackbar("Fehler beim Speichern: ${err.localizedMessage ?: "Unbekannt"}")
                }
            }
        }
    }

    val configuredRepo = remember { TermuxScriptExporter.configuredGitHubRepo() }
    val hasConfiguredToken = remember { TermuxScriptExporter.hasConfiguredGitHubToken() }

    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
        ),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Download,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Termux Projekt-Download",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        text = if (exportInfo.fileCount > 0) {
                            "${exportInfo.fileCount} Projektdateien bereit für aktuellen Ordner"
                        } else {
                            "Erstellt alle Projektdateien im aktuellen Termux-Ordner"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Surface(
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.surfaceContainerLowest
            ) {
                Text(
                    text = "bash nexusrelay_all_in_one.sh",
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 8.dp)
                )
            }

            Button(
                onClick = { saveAllInOneLauncher.launch(TermuxScriptExporter.FILE_ALL_IN_ONE_SCRIPT) },
                enabled = !isExporting && exportInfo.files.isNotEmpty(),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("download_all_in_one_termux_button")
            ) {
                if (isExporting) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                } else {
                    Icon(Icons.Default.RocketLaunch, contentDescription = null, modifier = Modifier.size(18.dp))
                }
                Spacer(Modifier.width(8.dp))
                Text("All-in-One Termux Skript (.sh)")
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilledTonalButton(
                    onClick = {
                        scope.launch {
                            isExporting = true
                            val result = runCatching {
                                val script = TermuxScriptExporter.buildClipboardScript(context)
                                ClipboardHelper.copyText(
                                    context = context,
                                    label = "NexusRelay Termux Setup",
                                    text = script,
                                    isSensitive = false
                                ).getOrThrow()
                            }
                            isExporting = false
                            result.onSuccess {
                                snackbarHostState.showSnackbar(
                                    "Termux-Skript kopiert (${exportInfo.fileCount} Projektdateien). In Termux einfügen & starten."
                                )
                            }.onFailure { err ->
                                if (err is IllegalArgumentException) {
                                    snackbarHostState.showSnackbar("Zu groß für Zwischenablage – wird als .sh gespeichert")
                                    saveFileLauncher.launch("setup_nexusrelay.sh")
                                } else {
                                    snackbarHostState.showSnackbar(
                                        "Kopieren fehlgeschlagen: ${err.localizedMessage ?: "Unbekannt"}"
                                    )
                                }
                            }
                        }
                    },
                    enabled = !isExporting,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("copy_termux_script_button")
                ) {
                    if (isExporting) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                    }
                    Spacer(Modifier.width(6.dp))
                    Text("Skript kopieren")
                }

                FilledTonalButton(
                    onClick = { saveFileLauncher.launch("setup_nexusrelay.sh") },
                    enabled = !isExporting,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("download_termux_script_button")
                ) {
                    Icon(Icons.Default.SaveAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Als .sh laden")
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        scope.launch {
                            isExporting = true
                            val result = runCatching {
                                val script = TermuxScriptExporter.buildCompileAndroidScript(context)
                                ClipboardHelper.copyText(
                                    context = context,
                                    label = "NexusRelay Build-Skript",
                                    text = script,
                                    isSensitive = false
                                ).getOrThrow()
                            }
                            isExporting = false
                            result.onSuccess {
                                snackbarHostState.showSnackbar("compile_android_termux.sh in Zwischenablage kopiert.")
                            }.onFailure { err ->
                                if (err is IllegalArgumentException) {
                                    snackbarHostState.showSnackbar("Zu groß für Zwischenablage – wird als .sh gespeichert")
                                    saveCompileScriptLauncher.launch(TermuxScriptExporter.FILE_COMPILE_SCRIPT)
                                } else {
                                    snackbarHostState.showSnackbar("Fehler: ${err.localizedMessage ?: "Unbekannt"}")
                                }
                            }
                        }
                    },
                    enabled = !isExporting && exportInfo.files.isNotEmpty(),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("copy_compile_script_button")
                ) {
                    Icon(Icons.Default.Terminal, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Build-Skript")
                }

                FilledTonalButton(
                    onClick = { saveCompileScriptLauncher.launch(TermuxScriptExporter.FILE_COMPILE_SCRIPT) },
                    enabled = !isExporting && exportInfo.files.isNotEmpty(),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("download_compile_script_button")
                ) {
                    Icon(Icons.Default.Build, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Compile .sh")
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = { showProjectFilesDialog = true },
                    enabled = !isExporting && exportInfo.files.isNotEmpty(),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("browse_project_files_button")
                ) {
                    Icon(Icons.Default.FolderZip, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Einzeldateien & Archive")
                }

                OutlinedButton(
                    onClick = {
                        scope.launch {
                            isExporting = true
                            previewScript = runCatching {
                                TermuxScriptExporter.buildClipboardScript(context)
                            }.getOrNull()
                            isExporting = false
                        }
                    },
                    enabled = !isExporting,
                    modifier = Modifier.testTag("preview_termux_script_button")
                ) {
                    Icon(Icons.Default.Visibility, contentDescription = "Skript-Vorschau", modifier = Modifier.size(18.dp))
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilledTonalButton(
                    onClick = { saveGitHubWorkflowLauncher.launch(TermuxScriptExporter.FILE_GITHUB_WORKFLOW_NAME) },
                    enabled = !isExporting && exportInfo.files.isNotEmpty(),
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .testTag("download_github_workflow_button")
                ) {
                    Icon(Icons.Default.CloudUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("GitHub Workflow")
                }

                OutlinedButton(
                    onClick = {
                        scope.launch {
                            val res = ClipboardHelper.copyText(
                                context = context,
                                label = "NexusRelay GitHub Secrets",
                                text = TermuxScriptExporter.GITHUB_SECRETS_CHECKLIST,
                                isSensitive = false
                            )
                            res.onSuccess {
                                snackbarHostState.showSnackbar("GitHub-Secrets-Liste in Zwischenablage kopiert.")
                            }.onFailure { err ->
                                snackbarHostState.showSnackbar("Kopieren fehlgeschlagen: ${err.localizedMessage ?: "Unbekannt"}")
                            }
                        }
                    },
                    enabled = !isExporting,
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .testTag("copy_github_secrets_button")
                ) {
                    Icon(Icons.Default.Key, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Secrets-Liste")
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = { saveGitHubBootstrapLauncher.launch(TermuxScriptExporter.FILE_GITHUB_BOOTSTRAP_SCRIPT) },
                    enabled = !isExporting && exportInfo.files.isNotEmpty(),
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .testTag("download_github_bootstrap_button")
                ) {
                    Icon(Icons.Default.Terminal, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        if (configuredRepo != null) {
                            "GitHub Auto-Build ($configuredRepo)"
                        } else {
                            "GitHub Auto-Build (.sh)"
                        }
                    )
                }

                OutlinedButton(
                    onClick = {
                        scope.launch {
                            isExporting = true
                            val result = runCatching {
                                val script = TermuxScriptExporter.buildGitHubBootstrapScript(context)
                                ClipboardHelper.copyText(
                                    context = context,
                                    label = "NexusRelay Termux GitHub Auto-Build",
                                    text = script,
                                    isSensitive = false
                                ).getOrThrow()
                            }
                            isExporting = false
                            result.onSuccess {
                                snackbarHostState.showSnackbar("Vollautomatisches Termux GitHub-Skript kopiert.")
                            }.onFailure { err ->
                                if (err is IllegalArgumentException) {
                                    snackbarHostState.showSnackbar("Zu groß für Zwischenablage – wird als .sh gespeichert")
                                    saveGitHubBootstrapLauncher.launch(TermuxScriptExporter.FILE_GITHUB_BOOTSTRAP_SCRIPT)
                                } else {
                                    snackbarHostState.showSnackbar("Kopieren fehlgeschlagen: ${err.localizedMessage ?: "Unbekannt"}")
                                }
                            }
                        }
                    },
                    enabled = !isExporting && exportInfo.files.isNotEmpty(),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("copy_github_bootstrap_button")
                ) {
                    Icon(Icons.Default.ContentCopy, contentDescription = "GitHub Auto-Build kopieren", modifier = Modifier.size(18.dp))
                }
            }

            Text(
                text = if (configuredRepo != null) {
                    val tokenHint = if (hasConfiguredToken) " · Token aktiv" else ""
                    "GitHub-Secret aktiv: $configuredRepo$tokenHint"
                } else {
                    "Tipp: GITHUB_REPO (und optional GITHUB_TOKEN) in AI Studio Secrets eintragen."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }

    if (showProjectFilesDialog) {
        ProjectFilesDownloadDialog(
            exportInfo = exportInfo,
            snackbarHostState = snackbarHostState,
            onDismiss = { showProjectFilesDialog = false }
        )
    }

    previewScript?.let { scriptText ->
        AlertDialog(
            onDismissRequest = { previewScript = null },
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Terminal, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Termux-Setup-Skript")
                }
            },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    Text(
                        text = "Enthaltene Dateien (${exportInfo.fileCount}):",
                        style = MaterialTheme.typography.labelMedium
                    )
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.surfaceContainerLowest
                    ) {
                        Text(
                            text = exportInfo.filePaths.joinToString("\n"),
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(8.dp)
                        )
                    }
                    Text(
                        text = "Skript-Vorschau (Anfang):",
                        style = MaterialTheme.typography.labelMedium
                    )
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.surfaceContainerLowest
                    ) {
                        Text(
                            text = scriptText.take(1800) + if (scriptText.length > 1800) "\n..." else "",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(8.dp)
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val copyResult = ClipboardHelper.copyText(
                            context = context,
                            label = "NexusRelay Termux Setup",
                            text = scriptText,
                            isSensitive = false
                        )
                        previewScript = null
                        scope.launch {
                            copyResult.onSuccess {
                                snackbarHostState.showSnackbar("Termux-Skript in Zwischenablage kopiert.")
                            }.onFailure { err ->
                                if (err is IllegalArgumentException) {
                                    snackbarHostState.showSnackbar("Zu groß für Zwischenablage – wird als .sh gespeichert")
                                    saveFileLauncher.launch("setup_nexusrelay.sh")
                                } else {
                                    snackbarHostState.showSnackbar("Kopieren fehlgeschlagen: ${err.localizedMessage ?: "Unbekannt"}")
                                }
                            }
                        }
                    }
                ) {
                    Text("Kopieren")
                }
            },
            dismissButton = {
                TextButton(onClick = { previewScript = null }) {
                    Text("Schließen")
                }
            }
        )
    }
}

@Composable
fun TermuxExportDialog(
    snackbarHostState: SnackbarHostState,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Projekt für Termux exportieren") },
        text = {
            TermuxExportCard(snackbarHostState = snackbarHostState)
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Fertig")
            }
        }
    )
}
