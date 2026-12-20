package com.example.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.local.UserScriptEntity
import com.example.data.local.WebAiProfileEntity
import com.example.security.ClipboardHelper
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.viewmodel.JsConsoleLogItem

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun JsConsoleBottomSheet(
    jsCode: String,
    logs: List<JsConsoleLogItem>,
    userScripts: List<UserScriptEntity>,
    currentUrl: String,
    onCodeChange: (String) -> Unit,
    onRunJs: () -> Unit,
    onRunScriptCode: (String) -> Unit,
    onSaveUserScript: (name: String, urlPattern: String, code: String, runOnPageLoad: Boolean) -> Unit,
    onToggleScriptRunOnLoad: (UserScriptEntity) -> Unit,
    onDeleteUserScript: (Long) -> Unit,
    onRunDomInspector: () -> Unit,
    onClearLogs: () -> Unit,
    onCopyFeedback: (String) -> Unit = {},
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var activeTab by remember { mutableIntStateOf(0) }
    var showSaveScriptDialog by remember { mutableStateOf(false) }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Code, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "JavaScript-Werkbank",
                        style = MaterialTheme.typography.titleLarge
                    )
                }
                IconButton(
                    onClick = onClearLogs,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("js_console_clear_button")
                ) {
                    Icon(Icons.Default.DeleteSweep, contentDescription = "Logs leeren")
                }
            }

            PrimaryTabRow(selectedTabIndex = activeTab) {
                Tab(
                    selected = activeTab == 0,
                    onClick = { activeTab = 0 },
                    text = { Text("Konsole & Logs") }
                )
                Tab(
                    selected = activeTab == 1,
                    onClick = { activeTab = 1 },
                    text = { Text("User-Scripts (${userScripts.size})") }
                )
            }

            if (activeTab == 0) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AssistChip(
                        onClick = onRunDomInspector,
                        leadingIcon = {
                            Icon(Icons.Default.BugReport, contentDescription = null, modifier = Modifier.size(16.dp))
                        },
                        label = { Text("DOM-Inspektor") },
                        modifier = Modifier.testTag("js_snippet_inspector")
                    )
                    AssistChip(
                        onClick = {
                            onCodeChange("return querySelectorAllDeep('textarea, [contenteditable=\"true\"]').length + ' Eingabefelder gefunden';")
                        },
                        label = { Text("Eingaben zählen") }
                    )
                    AssistChip(
                        onClick = {
                            onCodeChange("querySelectorAllDeep('[role=\"dialog\"], .cookie-banner, [class*=\"modal\"]').forEach(e => e.style.display='none'); return 'Overlays ausgeblendet';")
                        },
                        label = { Text("Overlays ausblenden") }
                    )
                    AssistChip(
                        onClick = {
                            onCodeChange("return Array.from(querySelectorAllDeep('.prose, article, [class*=\"assistant\"], [class*=\"message\"]')).slice(-2).map(e => e.innerText.trim());")
                        },
                        label = { Text("Antworten lesen") }
                    )
                }

                OutlinedTextField(
                    value = jsCode,
                    onValueChange = onCodeChange,
                    label = { Text("JavaScript-Ausdruck / Skript") },
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
                    minLines = 3,
                    maxLines = 5,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("js_console_input")
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = onRunJs,
                        enabled = jsCode.isNotBlank(),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("run_js_console_button")
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Ausführen")
                    }
                    OutlinedButton(
                        onClick = { showSaveScriptDialog = true },
                        enabled = jsCode.isNotBlank(),
                        modifier = Modifier.testTag("save_as_userscript_button")
                    ) {
                        Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Speichern")
                    }
                }

                HorizontalDivider()

                Text(
                    text = "Konsolen-Ausgabe",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (logs.isEmpty()) {
                    Text(
                        text = "Noch keine Ausgaben. Starte ein Skript oder den DOM-Inspektor.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 12.dp)
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 220.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(logs, key = { it.id }) { item ->
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = if (item.level == "ERR") {
                                    MaterialTheme.colorScheme.errorContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainerLowest
                                }
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 8.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.Top
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "[${item.timestamp}] ${item.level}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (item.level == "ERR") {
                                                MaterialTheme.colorScheme.onErrorContainer
                                            } else {
                                                MaterialTheme.colorScheme.primary
                                            }
                                        )
                                        Text(
                                            text = item.text,
                                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                            color = if (item.level == "ERR") {
                                                MaterialTheme.colorScheme.onErrorContainer
                                            } else {
                                                MaterialTheme.colorScheme.onSurface
                                            }
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            val copyRes = ClipboardHelper.copyText(
                                                context = context,
                                                label = "NexusRelay JS-Log",
                                                text = item.text,
                                                isSensitive = false
                                            )
                                            onCopyFeedback(
                                                copyRes.fold(
                                                    onSuccess = { "Log-Eintrag kopiert." },
                                                    onFailure = { it.message ?: "Log-Eintrag zu groß für Zwischenablage." }
                                                )
                                            )
                                        },
                                        modifier = Modifier.minimumInteractiveComponentSize()
                                    ) {
                                        Icon(
                                            Icons.Default.ContentCopy,
                                            contentDescription = "Log kopieren",
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Gespeicherte JS-Snippets für schnelle Ausführung oder Auto-Load.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    FilledTonalButton(
                        onClick = { showSaveScriptDialog = true },
                        modifier = Modifier.testTag("add_userscript_button")
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Neu")
                    }
                }

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(userScripts, key = { it.id }) { script ->
                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = script.name,
                                            style = MaterialTheme.typography.titleSmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "URL-Filter: ${script.urlPattern}",
                                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        IconButton(
                                            onClick = { onRunScriptCode(script.code) },
                                            modifier = Modifier.minimumInteractiveComponentSize()
                                        ) {
                                            Icon(Icons.Default.PlayArrow, contentDescription = "Script ausführen")
                                        }
                                        IconButton(
                                            onClick = { onDeleteUserScript(script.id) },
                                            modifier = Modifier.minimumInteractiveComponentSize()
                                        ) {
                                            Icon(Icons.Default.DeleteOutline, contentDescription = "Script löschen")
                                        }
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "Automatisch nach Laden ausführen",
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                    Switch(
                                        checked = script.runOnPageLoad,
                                        onCheckedChange = { onToggleScriptRunOnLoad(script) }
                                    )
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }

    if (showSaveScriptDialog) {
        SaveUserScriptDialog(
            initialCode = jsCode,
            suggestedUrlPattern = runCatching { java.net.URI(currentUrl).host }.getOrNull() ?: "*",
            onSave = { name, pattern, code, runOnLoad ->
                onSaveUserScript(name, pattern, code, runOnLoad)
                showSaveScriptDialog = false
            },
            onDismiss = { showSaveScriptDialog = false }
        )
    }
}

@Composable
private fun SaveUserScriptDialog(
    initialCode: String,
    suggestedUrlPattern: String,
    onSave: (name: String, urlPattern: String, code: String, runOnPageLoad: Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    var name by remember { mutableStateOf("") }
    var urlPattern by remember { mutableStateOf(suggestedUrlPattern) }
    var code by remember { mutableStateOf(initialCode) }
    var runOnLoad by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("User-Script speichern") },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.verticalScroll(rememberScrollState())
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Name") },
                    placeholder = { Text("z. B. Dark-Theme / Banner-Blocker") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = urlPattern,
                    onValueChange = { urlPattern = it },
                    label = { Text("Domain/URL-Muster (* für alle)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = code,
                    onValueChange = { code = it },
                    label = { Text("JavaScript-Code") },
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
                    minLines = 3,
                    maxLines = 5,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clickable { runOnLoad = !runOnLoad }
                ) {
                    Checkbox(checked = runOnLoad, onCheckedChange = { runOnLoad = it })
                    Text("Automatisch bei Seitenende ausführen", style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(name, urlPattern, code, runOnLoad) },
                enabled = name.isNotBlank() && code.isNotBlank()
            ) {
                Text("Speichern")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Abbrechen") }
        }
    )
}

@Composable
fun WebProfileConfigDialog(
    profile: WebAiProfileEntity,
    onRunDomInspector: () -> Unit,
    onPickElement: (role: String) -> Unit,
    onSave: (
        inputSelector: String,
        sendButtonSelector: String,
        responseSelector: String,
        useDesktopUa: Boolean,
        allowLocalHttp: Boolean,
        javaScriptEnabled: Boolean,
        autoWatchReplies: Boolean,
        incognitoMode: Boolean,
        onPageFinishedScript: String,
        customSendScript: String,
        customExtractScript: String
    ) -> Unit,
    onDismiss: () -> Unit
) {
    var inputSel by remember(profile.id) { mutableStateOf(profile.inputSelector) }
    var btnSel by remember(profile.id) { mutableStateOf(profile.sendButtonSelector) }
    var respSel by remember(profile.id) { mutableStateOf(profile.responseSelector) }
    var desktopUa by remember(profile.id) { mutableStateOf(profile.useDesktopUserAgent) }
    var allowHttp by remember(profile.id) { mutableStateOf(profile.allowLocalHttp) }
    var jsEnabled by remember(profile.id) { mutableStateOf(profile.javaScriptEnabled) }
    var autoWatch by remember(profile.id) { mutableStateOf(profile.autoWatchReplies) }
    var incognito by remember(profile.id) { mutableStateOf(profile.incognitoMode) }
    var pageInitJs by remember(profile.id) { mutableStateOf(profile.onPageFinishedScript) }
    var customSendJs by remember(profile.id) { mutableStateOf(profile.customSendScript) }
    var customExtractJs by remember(profile.id) { mutableStateOf(profile.customExtractScript) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("JS & Steuerung: ${profile.name}") },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.verticalScroll(rememberScrollState())
            ) {
                Text(
                    text = "Element-Picker (auf Seite antippen):",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FilterChip(
                        selected = false,
                        onClick = {
                            onPickElement("input")
                            onDismiss()
                        },
                        leadingIcon = { Icon(Icons.Default.MyLocation, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        label = { Text("Eingabe") }
                    )
                    FilterChip(
                        selected = false,
                        onClick = {
                            onPickElement("send")
                            onDismiss()
                        },
                        leadingIcon = { Icon(Icons.Default.MyLocation, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        label = { Text("Senden") }
                    )
                    FilterChip(
                        selected = false,
                        onClick = {
                            onPickElement("response")
                            onDismiss()
                        },
                        leadingIcon = { Icon(Icons.Default.MyLocation, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        label = { Text("Antwort") }
                    )
                }

                FilledTonalButton(
                    onClick = {
                        onRunDomInspector()
                        onDismiss()
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.BugReport, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Aktuelle Seite per JS inspizieren")
                }

                OutlinedTextField(
                    value = inputSel,
                    onValueChange = { inputSel = it },
                    label = { Text("Eingabefeld-Selektor") },
                    placeholder = { Text("z. B. textarea") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = btnSel,
                    onValueChange = { btnSel = it },
                    label = { Text("Senden-Button-Selektor") },
                    placeholder = { Text("z. B. button[type=\"submit\"]") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = respSel,
                    onValueChange = { respSel = it },
                    label = { Text("Antwort-Container-Selektor") },
                    placeholder = { Text("z. B. .prose") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clickable { jsEnabled = !jsEnabled }
                ) {
                    Checkbox(checked = jsEnabled, onCheckedChange = { jsEnabled = it })
                    Text("JavaScript in WebView aktivieren", style = MaterialTheme.typography.bodySmall)
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clickable { autoWatch = !autoWatch }
                ) {
                    Checkbox(checked = autoWatch, onCheckedChange = { autoWatch = it })
                    Text("Auto-Watch (MutationObserver)", style = MaterialTheme.typography.bodySmall)
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clickable { incognito = !incognito }
                ) {
                    Checkbox(checked = incognito, onCheckedChange = { incognito = it })
                    Text("Standardmäßig im Inkognito-Modus öffnen", style = MaterialTheme.typography.bodySmall)
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clickable { desktopUa = !desktopUa }
                ) {
                    Checkbox(checked = desktopUa, onCheckedChange = { desktopUa = it })
                    Text("Desktop-Browser-Kennung senden", style = MaterialTheme.typography.bodySmall)
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clickable { allowHttp = !allowHttp }
                ) {
                    Checkbox(checked = allowHttp, onCheckedChange = { allowHttp = it })
                    Text("Lokales HTTP erlauben (Termux/LAN)", style = MaterialTheme.typography.bodySmall)
                }

                HorizontalDivider()
                Text(
                    text = "Optionale Custom-JavaScript-Hooks",
                    style = MaterialTheme.typography.labelMedium
                )
                OutlinedTextField(
                    value = pageInitJs,
                    onValueChange = { pageInitJs = it },
                    label = { Text("Page-Ready JS (nach Laden)") },
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = customSendJs,
                    onValueChange = { customSendJs = it },
                    label = { Text("Custom Send JS (nutzt NEXUS_PROMPT)") },
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = customExtractJs,
                    onValueChange = { customExtractJs = it },
                    label = { Text("Custom Extract JS (return text)") },
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSave(
                        inputSel,
                        btnSel,
                        respSel,
                        desktopUa,
                        allowHttp,
                        jsEnabled,
                        autoWatch,
                        incognito,
                        pageInitJs,
                        customSendJs,
                        customExtractJs
                    )
                    onDismiss()
                }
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
