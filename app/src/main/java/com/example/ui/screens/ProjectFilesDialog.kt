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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.RocketLaunch
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.export.ProjectBundleFile
import com.example.export.ProjectFileCategory
import com.example.export.TermuxExportInfo
import com.example.export.TermuxScriptExporter
import com.example.security.ClipboardHelper
import com.example.ui.theme.JetBrainsMonoFontFamily
import java.nio.charset.StandardCharsets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun ProjectFilesDownloadDialog(
    exportInfo: TermuxExportInfo,
    snackbarHostState: SnackbarHostState,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var selectedCategory by remember { mutableStateOf(ProjectFileCategory.ALL) }
    var searchQuery by remember { mutableStateOf("") }
    var pendingDownloadFile by remember { mutableStateOf<ProjectBundleFile?>(null) }
    var pendingDownloadAsset by remember { mutableStateOf<String?>(null) }
    var previewFileAndText by remember { mutableStateOf<Pair<ProjectBundleFile, String>?>(null) }

    val saveSingleFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("*/*")
    ) { uri: Uri? ->
        val fileToSave = pendingDownloadFile
        val assetToSave = pendingDownloadAsset
        pendingDownloadFile = null
        pendingDownloadAsset = null

        if (uri != null) {
            scope.launch {
                val result = runCatching {
                    val bytes = when {
                        fileToSave != null -> TermuxScriptExporter.extractFileBytes(context, fileToSave)
                            ?: error("Datei konnte nicht aus dem Bundle entpackt werden.")
                        assetToSave != null -> TermuxScriptExporter.loadAssetBytes(context, assetToSave)
                        else -> error("Keine Datei ausgewählt.")
                    }
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri)?.use { stream ->
                            stream.write(bytes)
                        } ?: error("Zieldatei konnte nicht geschrieben werden.")
                    }
                    fileToSave?.fileName ?: assetToSave ?: "Datei"
                }
                result.onSuccess { savedName ->
                    snackbarHostState.showSnackbar("$savedName erfolgreich gespeichert.")
                }.onFailure { err ->
                    snackbarHostState.showSnackbar("Download-Fehler: ${err.localizedMessage ?: "Unbekannt"}")
                }
            }
        }
    }

    val saveShellLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/x-shellscript")
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val result = runCatching {
                    val fullScript = TermuxScriptExporter.buildFullDownloadScript(context)
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri)?.use { stream ->
                            stream.write(fullScript.toByteArray(StandardCharsets.UTF_8))
                        } ?: error("Zieldatei konnte nicht geöffnet werden.")
                    }
                }
                result.onSuccess {
                    snackbarHostState.showSnackbar("setup_nexusrelay.sh vollständig gespeichert.")
                }.onFailure { err ->
                    snackbarHostState.showSnackbar("Fehler: ${err.localizedMessage ?: "Unbekannt"}")
                }
            }
        }
    }

    val saveCompileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/x-shellscript")
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val result = runCatching {
                    val script = TermuxScriptExporter.buildCompileAndroidScript(context)
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri)?.use { stream ->
                            stream.write(script.toByteArray(StandardCharsets.UTF_8))
                        } ?: error("Zieldatei konnte nicht geöffnet werden.")
                    }
                }
                result.onSuccess {
                    snackbarHostState.showSnackbar("compile_android_termux.sh gespeichert.")
                }.onFailure { err ->
                    snackbarHostState.showSnackbar("Fehler: ${err.localizedMessage ?: "Unbekannt"}")
                }
            }
        }
    }

    val saveAllInOneLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/x-shellscript")
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val result = runCatching {
                    val script = TermuxScriptExporter.buildAllInOneScript(context)
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri)?.use { stream ->
                            stream.write(script.toByteArray(StandardCharsets.UTF_8))
                        } ?: error("Zieldatei konnte nicht geöffnet werden.")
                    }
                }
                result.onSuccess {
                    snackbarHostState.showSnackbar("nexusrelay_all_in_one.sh gespeichert.")
                }.onFailure { err ->
                    snackbarHostState.showSnackbar("Fehler: ${err.localizedMessage ?: "Unbekannt"}")
                }
            }
        }
    }

    val saveGitHubWorkflowLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/x-yaml")
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val result = runCatching {
                    val workflowYaml = TermuxScriptExporter.buildGitHubWorkflow(context)
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri)?.use { stream ->
                            stream.write(workflowYaml.toByteArray(StandardCharsets.UTF_8))
                        } ?: error("Zieldatei konnte nicht geöffnet werden.")
                    }
                }
                result.onSuccess {
                    snackbarHostState.showSnackbar("android-build.yml gespeichert.")
                }.onFailure { err ->
                    snackbarHostState.showSnackbar("Fehler: ${err.localizedMessage ?: "Unbekannt"}")
                }
            }
        }
    }

    val saveGitHubBootstrapLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/x-shellscript")
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val result = runCatching {
                    val script = TermuxScriptExporter.buildGitHubBootstrapScript(context)
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri)?.use { stream ->
                            stream.write(script.toByteArray(StandardCharsets.UTF_8))
                        } ?: error("Zieldatei konnte nicht geöffnet werden.")
                    }
                }
                result.onSuccess {
                    snackbarHostState.showSnackbar("termux_bootstrap_github_build.sh gespeichert.")
                }.onFailure { err ->
                    snackbarHostState.showSnackbar("Fehler: ${err.localizedMessage ?: "Unbekannt"}")
                }
            }
        }
    }

    val filteredFiles = remember(exportInfo.files, selectedCategory, searchQuery) {
        val q = searchQuery.trim().lowercase()
        exportInfo.files.filter { file ->
            val catOk = selectedCategory == ProjectFileCategory.ALL || file.category == selectedCategory
            val queryOk = q.isEmpty() || file.path.lowercase().contains(q)
            catOk && queryOk
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.FolderZip, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Alle Dateien zum Download (${exportInfo.fileCount})")
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 480.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Lade das komplette Termux-Setup, die Archive oder einzelne Projektdateien direkt herunter:",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Button(
                    onClick = { saveAllInOneLauncher.launch(TermuxScriptExporter.FILE_ALL_IN_ONE_SCRIPT) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("all_files_download_all_in_one_button")
                ) {
                    Icon(Icons.Default.RocketLaunch, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("nexusrelay_all_in_one.sh (Setup + APK-Build)")
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OutlinedButton(
                        onClick = { saveShellLauncher.launch("setup_nexusrelay.sh") },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("all_files_download_sh_button")
                    ) {
                        Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("setup.sh", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    OutlinedButton(
                        onClick = {
                            pendingDownloadAsset = TermuxScriptExporter.ASSET_CORE_BUNDLE
                            saveSingleFileLauncher.launch("nexusrelay_core.tar.gz")
                        },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("all_files_download_core_tar_button")
                    ) {
                        Icon(Icons.Default.Archive, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(
                            "Core (${TermuxScriptExporter.formatByteSize(exportInfo.coreBundleBytes)})",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                OutlinedButton(
                    onClick = { saveCompileLauncher.launch(TermuxScriptExporter.FILE_COMPILE_SCRIPT) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("all_files_download_compile_sh_button")
                ) {
                    Icon(Icons.Default.Build, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("compile_android_termux.sh (Android APK-Build)")
                }

                OutlinedButton(
                    onClick = { saveGitHubWorkflowLauncher.launch(TermuxScriptExporter.FILE_GITHUB_WORKFLOW_NAME) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .testTag("all_files_download_github_workflow_button")
                ) {
                    Icon(Icons.Default.CloudUpload, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("android-build.yml (GitHub Actions Build)")
                }

                OutlinedButton(
                    onClick = { saveGitHubBootstrapLauncher.launch(TermuxScriptExporter.FILE_GITHUB_BOOTSTRAP_SCRIPT) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .testTag("all_files_download_github_bootstrap_button")
                ) {
                    Icon(Icons.Default.Build, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("termux_bootstrap_github_build.sh (GitHub Clone & Build)")
                }

                if (exportInfo.mediaBundleBytes > 0L) {
                    OutlinedButton(
                        onClick = {
                            pendingDownloadAsset = TermuxScriptExporter.ASSET_MEDIA_BUNDLE
                            saveSingleFileLauncher.launch("nexusrelay_media.tar.gz")
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("all_files_download_media_tar_button")
                    ) {
                        Icon(Icons.Default.Image, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Media-Archiv herunterladen (${TermuxScriptExporter.formatByteSize(exportInfo.mediaBundleBytes)})")
                    }
                }

                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    singleLine = true,
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = "Dateien filtern") },
                    trailingIcon = if (searchQuery.isNotEmpty()) {
                        {
                            IconButton(
                                onClick = { searchQuery = "" },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Icon(Icons.Default.Clear, contentDescription = "Suche leeren")
                            }
                        }
                    } else null,
                    placeholder = { Text("Datei oder Pfad suchen…") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("project_files_search_input")
                )

                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    items(ProjectFileCategory.entries, key = { it.name }) { cat ->
                        FilterChip(
                            selected = selectedCategory == cat,
                            onClick = { selectedCategory = cat },
                            label = { Text(cat.label) },
                            modifier = Modifier.testTag("project_files_cat_${cat.name.lowercase()}")
                        )
                    }
                }

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(filteredFiles, key = { it.path }) { file ->
                        ProjectBundleFileRow(
                            file = file,
                            onDownload = {
                                pendingDownloadFile = file
                                saveSingleFileLauncher.launch(file.fileName)
                            },
                            onPreview = {
                                if (file.isText) {
                                    scope.launch {
                                        val bytes = TermuxScriptExporter.extractFileBytes(context, file)
                                        if (bytes != null) {
                                            previewFileAndText = file to String(bytes, StandardCharsets.UTF_8)
                                        }
                                    }
                                }
                            }
                        )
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

    previewFileAndText?.let { (file, content) ->
        AlertDialog(
            onDismissRequest = { previewFileAndText = null },
            title = {
                Text(
                    text = file.fileName,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "${file.path} (${TermuxScriptExporter.formatByteSize(file.sizeBytes)})",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                        color = MaterialTheme.colorScheme.primary
                    )
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.surfaceContainerLowest
                    ) {
                        Text(
                            text = content.take(4500) + if (content.length > 4500) "\n\n… (gekürzt in Vorschau, Download enthält 100%)" else "",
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
                        val copyRes = ClipboardHelper.copyText(
                            context = context,
                            label = file.fileName,
                            text = content,
                            isSensitive = false
                        )
                        previewFileAndText = null
                        scope.launch {
                            snackbarHostState.showSnackbar(
                                copyRes.fold(
                                    onSuccess = { "${file.fileName} in Zwischenablage kopiert." },
                                    onFailure = { it.message ?: "Datei für Zwischenablage zu groß." }
                                )
                            )
                        }
                    }
                ) {
                    Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Kopieren")
                }
            },
            dismissButton = {
                TextButton(onClick = { previewFileAndText = null }) {
                    Text("Zurück")
                }
            }
        )
    }
}

@Composable
private fun ProjectBundleFileRow(
    file: ProjectBundleFile,
    onDownload: () -> Unit,
    onPreview: () -> Unit
) {
    val icon = when (file.category) {
        ProjectFileCategory.KOTLIN -> Icons.Default.Code
        ProjectFileCategory.MEDIA -> Icons.Default.Image
        ProjectFileCategory.GRADLE -> Icons.Default.Settings
        else -> Icons.AutoMirrored.Filled.InsertDriveFile
    }

    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("download_file_row_${file.fileName}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = file.fileName,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${file.path} · ${TermuxScriptExporter.formatByteSize(file.sizeBytes)}",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (file.isText) {
                IconButton(
                    onClick = onPreview,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("preview_file_${file.fileName}")
                ) {
                    Icon(
                        imageVector = Icons.Default.Visibility,
                        contentDescription = "${file.fileName} ansehen",
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            IconButton(
                onClick = onDownload,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("download_file_${file.fileName}")
            ) {
                Icon(
                    imageVector = Icons.Default.Download,
                    contentDescription = "${file.fileName} herunterladen",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}
