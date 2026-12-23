package com.example.export

import android.content.Context
import android.util.Base64
import com.example.BuildConfig
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.zip.GZIPInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

enum class ProjectFileCategory(val label: String) {
    ALL("Alle"),
    KOTLIN("Kotlin"),
    GRADLE("Gradle & CI"),
    MEDIA("Medien"),
    OTHER("Sonstige")
}

data class ProjectBundleFile(
    val path: String,
    val fileName: String,
    val sizeBytes: Long,
    val category: ProjectFileCategory,
    val isText: Boolean,
    val fromMediaBundle: Boolean
)

data class TermuxExportInfo(
    val fileCount: Int,
    val filePaths: List<String>,
    val files: List<ProjectBundleFile> = emptyList(),
    val coreBundleBytes: Long = 0L,
    val mediaBundleBytes: Long = 0L
)

object TermuxScriptExporter {

    const val ASSET_CORE_BUNDLE = "termux_core_bundle.tar.gz"
    const val ASSET_MEDIA_BUNDLE = "termux_media_bundle.tar.gz"
    const val FILE_COMPILE_SCRIPT = "compile_android_termux.sh"
    const val FILE_ALL_IN_ONE_SCRIPT = "nexusrelay_all_in_one.sh"
    const val FILE_GITHUB_BOOTSTRAP_SCRIPT = "termux_bootstrap_github_build.sh"
    const val FILE_GITHUB_WORKFLOW = ".github/workflows/android-build.yml"
    const val FILE_GITHUB_WORKFLOW_NAME = "android-build.yml"
    const val GITHUB_SECRETS_CHECKLIST =
        "GitHub Secrets (Settings -> Secrets and variables -> Actions):\n" +
            "- KEYSTORE_BASE64 (Base64 der .jks-Datei mit Alias 'upload')\n" +
            "- STORE_PASSWORD\n" +
            "- KEY_PASSWORD\n" +
            "- Optional: DEBUG_KEYSTORE_BASE64"
    private const val ASSET_MANIFEST = "termux_bundle_manifest.txt"

    suspend fun loadExportInfo(context: Context): TermuxExportInfo = withContext(Dispatchers.IO) {
        val coreBytes = runCatching { loadAssetBytes(context, ASSET_CORE_BUNDLE) }.getOrNull()
        val mediaBytes = runCatching { loadAssetBytes(context, ASSET_MEDIA_BUNDLE) }.getOrNull()

        val parsedFiles = mutableListOf<ProjectBundleFile>()
        if (coreBytes != null) {
            parsedFiles += listTarEntries(coreBytes, fromMediaBundle = false)
        }
        if (mediaBytes != null) {
            parsedFiles += listTarEntries(mediaBytes, fromMediaBundle = true)
        }

        val manifestPaths = if (parsedFiles.isNotEmpty()) {
            parsedFiles.map { it.path }
        } else {
            runCatching {
                context.assets.open(ASSET_MANIFEST).bufferedReader(StandardCharsets.UTF_8).use { reader ->
                    reader.readLines().filter { it.isNotBlank() }
                }
            }.getOrDefault(emptyList())
        }

        TermuxExportInfo(
            fileCount = manifestPaths.size,
            filePaths = manifestPaths,
            files = parsedFiles.sortedBy { it.path },
            coreBundleBytes = coreBytes?.size?.toLong() ?: 0L,
            mediaBundleBytes = mediaBytes?.size?.toLong() ?: 0L
        )
    }

    suspend fun loadAssetBytes(context: Context, assetName: String): ByteArray = withContext(Dispatchers.IO) {
        context.assets.open(assetName).use { it.readBytes() }
    }

    suspend fun extractFileBytes(context: Context, file: ProjectBundleFile): ByteArray? =
        extractEntryBytesByPath(context, file.path, file.fromMediaBundle)

    suspend fun extractEntryBytesByPath(
        context: Context,
        targetPath: String,
        fromMediaBundle: Boolean = false
    ): ByteArray? = withContext(Dispatchers.IO) {
        val assetName = if (fromMediaBundle) ASSET_MEDIA_BUNDLE else ASSET_CORE_BUNDLE
        runCatching {
            context.assets.open(assetName).use { raw ->
                GZIPInputStream(BufferedInputStream(raw)).use { gzip ->
                    val header = ByteArray(512)
                    var paxPathOverride: String? = null
                    while (true) {
                        val readHeader = readFully(gzip, header)
                        if (readHeader < 512 || isZeroBlock(header)) break

                        val typeFlag = header[156].toInt().toChar()
                        val entrySize = parseTarSize(header)

                        if (typeFlag == 'x') {
                            val paxBytes = readTarEntryBytes(gzip, entrySize)
                            paxPathOverride = parsePaxPayloadForPath(paxBytes)
                            continue
                        } else if (typeFlag == 'g') {
                            val paddedSize = ((entrySize + 511L) / 512L) * 512L
                            skipFully(gzip, paddedSize)
                            continue
                        }

                        val entryPath = paxPathOverride ?: parseTarPath(header)
                        paxPathOverride = null

                        if (entryPath == targetPath) {
                            return@use readTarEntryBytes(gzip, entrySize)
                        } else {
                            val paddedSize = ((entrySize + 511L) / 512L) * 512L
                            skipFully(gzip, paddedSize)
                        }
                    }
                    null
                }
            }
        }.getOrNull()
    }

    suspend fun buildCompileAndroidScript(context: Context): String {
        val bytes = extractEntryBytesByPath(context, FILE_COMPILE_SCRIPT, fromMediaBundle = false)
            ?: error("$FILE_COMPILE_SCRIPT wurde im Projekt-Bundle nicht gefunden.")
        return String(bytes, StandardCharsets.UTF_8)
    }

    suspend fun buildGitHubWorkflow(context: Context): String {
        val bytes = extractEntryBytesByPath(context, FILE_GITHUB_WORKFLOW, fromMediaBundle = false)
            ?: error("$FILE_GITHUB_WORKFLOW wurde im Projekt-Bundle nicht gefunden.")
        return String(bytes, StandardCharsets.UTF_8)
    }

    suspend fun buildGitHubBootstrapScript(context: Context): String {
        val bytes = extractEntryBytesByPath(context, FILE_GITHUB_BOOTSTRAP_SCRIPT, fromMediaBundle = false)
            ?: error("$FILE_GITHUB_BOOTSTRAP_SCRIPT wurde im Projekt-Bundle nicht gefunden.")
        val raw = String(bytes, StandardCharsets.UTF_8)
        return applyGitHubConfigToBootstrapScript(
            rawScript = raw,
            repo = configuredGitHubRepo().orEmpty(),
            token = configuredGitHubToken().orEmpty()
        )
    }

    fun configuredGitHubRepo(): String? = sanitizeSecretValue(BuildConfig.GITHUB_REPO)

    fun hasConfiguredGitHubToken(): Boolean = !configuredGitHubToken().isNullOrBlank()

    internal fun configuredGitHubToken(): String? = sanitizeSecretValue(BuildConfig.GITHUB_TOKEN)

    internal fun sanitizeSecretValue(raw: String?): String? {
        val cleaned = raw.orEmpty()
            .replace("\r", "")
            .replace("\n", "")
            .trim()
        if (cleaned.isEmpty()) return null
        if (cleaned.startsWith("MY_", ignoreCase = true) || cleaned.startsWith("YOUR_", ignoreCase = true)) {
            return null
        }
        return cleaned
    }

    internal fun applyGitHubConfigToBootstrapScript(
        rawScript: String,
        repo: String,
        token: String
    ): String {
        val safeRepo = sanitizeSecretValue(repo).orEmpty()
        val safeToken = sanitizeSecretValue(token).orEmpty()
        return rawScript
            .replace("DEFAULT_GITHUB_REPO=''", "DEFAULT_GITHUB_REPO=${toSingleQuotedBash(safeRepo)}")
            .replace("DEFAULT_GITHUB_TOKEN=''", "DEFAULT_GITHUB_TOKEN=${toSingleQuotedBash(safeToken)}")
    }

    private fun toSingleQuotedBash(value: String): String =
        "'" + value.replace("'", "'\"'\"'") + "'"

    fun formatByteSize(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(Locale.GERMAN, "%.1f KB", kb)
        val mb = kb / 1024.0
        return String.format(Locale.GERMAN, "%.2f MB", mb)
    }

    internal fun listTarEntries(tarGzBytes: ByteArray, fromMediaBundle: Boolean): List<ProjectBundleFile> {
        val list = mutableListOf<ProjectBundleFile>()
        runCatching {
            GZIPInputStream(tarGzBytes.inputStream()).use { gzip ->
                val header = ByteArray(512)
                var paxPathOverride: String? = null
                while (true) {
                    val readHeader = readFully(gzip, header)
                    if (readHeader < 512 || isZeroBlock(header)) break

                    val typeFlag = header[156].toInt().toChar()
                    val entrySize = parseTarSize(header)

                    if (typeFlag == 'x') {
                        val paxBytes = readTarEntryBytes(gzip, entrySize)
                        paxPathOverride = parsePaxPayloadForPath(paxBytes)
                        continue
                    } else if (typeFlag == 'g') {
                        val paddedSize = ((entrySize + 511L) / 512L) * 512L
                        skipFully(gzip, paddedSize)
                        continue
                    }

                    val entryPath = paxPathOverride ?: parseTarPath(header)
                    paxPathOverride = null

                    val paddedSize = ((entrySize + 511L) / 512L) * 512L
                    skipFully(gzip, paddedSize)

                    if (entryPath.isNotBlank()) {
                        val fileName = entryPath.substringAfterLast('/')
                        val category = classifyFile(entryPath, fromMediaBundle)
                        list.add(
                            ProjectBundleFile(
                                path = entryPath,
                                fileName = fileName,
                                sizeBytes = entrySize,
                                category = category,
                                isText = !fromMediaBundle && isTextExtension(fileName),
                                fromMediaBundle = fromMediaBundle
                            )
                        )
                    }
                }
            }
        }
        return list
    }

    internal fun parsePaxPayloadForPath(payload: ByteArray): String? {
        var offset = 0
        while (offset < payload.size) {
            val spaceIdx = (offset until payload.size).firstOrNull { payload[it] == ' '.code.toByte() } ?: break
            val lenStr = String(payload, offset, spaceIdx - offset, StandardCharsets.US_ASCII).trim()
            val recordLen = lenStr.toIntOrNull() ?: break
            if (recordLen <= 0 || offset + recordLen > payload.size) break
            val contentStart = spaceIdx + 1
            val contentLen = (recordLen - (spaceIdx - offset) - 1).coerceAtLeast(0)
            val record = String(payload, contentStart, contentLen, StandardCharsets.UTF_8)
                .removeSuffix("\n")
            if (record.startsWith("path=")) {
                return record.removePrefix("path=")
            }
            offset += recordLen
        }
        return null
    }

    private fun readTarEntryBytes(gzip: GZIPInputStream, entrySize: Long): ByteArray {
        val out = ByteArrayOutputStream(entrySize.toInt().coerceAtLeast(0))
        val buf = ByteArray(4096)
        var remaining = entrySize
        while (remaining > 0) {
            val toRead = minOf(buf.size.toLong(), remaining).toInt()
            val n = gzip.read(buf, 0, toRead)
            if (n <= 0) break
            out.write(buf, 0, n)
            remaining -= n
        }
        val remPadding = ((512L - (entrySize % 512L)) % 512L)
        if (remPadding > 0L) {
            skipFully(gzip, remPadding)
        }
        return out.toByteArray()
    }

    private fun classifyFile(path: String, fromMedia: Boolean): ProjectFileCategory {
        val lower = path.lowercase()
        return when {
            fromMedia || lower.endsWith(".png") || lower.endsWith(".jpg") || lower.endsWith(".webp") || lower.endsWith(".ttf") ->
                ProjectFileCategory.MEDIA
            lower.endsWith(".kt") || (lower.endsWith(".kts") && path.contains("src/")) ->
                ProjectFileCategory.KOTLIN
            lower.endsWith(".gradle.kts") || lower.endsWith(".toml") || lower.endsWith(".sh") ||
                lower.endsWith(".yml") || lower.endsWith(".yaml") || lower.endsWith("gradle.properties") ->
                ProjectFileCategory.GRADLE
            else -> ProjectFileCategory.OTHER
        }
    }

    private fun isTextExtension(fileName: String): Boolean {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        return ext in setOf("kt", "kts", "xml", "json", "toml", "properties", "pro", "txt", "md", "gitignore", "example", "sh", "yml", "yaml") ||
            fileName.startsWith(".")
    }

    private fun readFully(stream: GZIPInputStream, dest: ByteArray): Int {
        var total = 0
        while (total < dest.size) {
            val n = stream.read(dest, total, dest.size - total)
            if (n <= 0) break
            total += n
        }
        return total
    }

    private fun skipFully(stream: GZIPInputStream, bytesToSkip: Long) {
        var remaining = bytesToSkip
        val discard = ByteArray(4096)
        while (remaining > 0) {
            val toRead = minOf(discard.size.toLong(), remaining).toInt()
            val n = stream.read(discard, 0, toRead)
            if (n <= 0) break
            remaining -= n
        }
    }

    private fun isZeroBlock(block: ByteArray): Boolean = block.all { it == 0.toByte() }

    private fun parseTarPath(header: ByteArray): String {
        val name = extractNullTerminatedAscii(header, 0, 100)
        val prefix = extractNullTerminatedAscii(header, 345, 155)
        return if (prefix.isNotBlank()) "$prefix/$name" else name
    }

    private fun parseTarSize(header: ByteArray): Long {
        val octal = extractNullTerminatedAscii(header, 124, 12).trim()
        return octal.toLongOrNull(8) ?: 0L
    }

    private fun extractNullTerminatedAscii(buf: ByteArray, offset: Int, len: Int): String {
        var end = offset
        val limit = minOf(buf.size, offset + len)
        while (end < limit && buf[end] != 0.toByte()) {
            end++
        }
        return String(buf, offset, end - offset, StandardCharsets.UTF_8).trim()
    }

    suspend fun buildClipboardScript(context: Context): String = withContext(Dispatchers.IO) {
        val coreBytes = context.assets.open(ASSET_CORE_BUNDLE).use { it.readBytes() }
        val coreB64 = Base64.encodeToString(coreBytes, Base64.DEFAULT).trim()
        assembleScript(
            coreBase64 = coreB64,
            mediaBase64 = null
        )
    }

    suspend fun buildFullDownloadScript(context: Context): String = withContext(Dispatchers.IO) {
        val coreBytes = context.assets.open(ASSET_CORE_BUNDLE).use { it.readBytes() }
        val mediaBytes = context.assets.open(ASSET_MEDIA_BUNDLE).use { it.readBytes() }
        val coreB64 = Base64.encodeToString(coreBytes, Base64.DEFAULT).trim()
        val mediaB64 = Base64.encodeToString(mediaBytes, Base64.DEFAULT).trim()
        assembleScript(
            coreBase64 = coreB64,
            mediaBase64 = mediaB64
        )
    }

    suspend fun buildAllInOneScript(context: Context): String = withContext(Dispatchers.IO) {
        val coreBytes = context.assets.open(ASSET_CORE_BUNDLE).use { it.readBytes() }
        val mediaBytes = context.assets.open(ASSET_MEDIA_BUNDLE).use { it.readBytes() }
        val coreB64 = Base64.encodeToString(coreBytes, Base64.DEFAULT).trim()
        val mediaB64 = Base64.encodeToString(mediaBytes, Base64.DEFAULT).trim()
        val compileScript = runCatching {
            extractEntryBytesByPath(context, FILE_COMPILE_SCRIPT, fromMediaBundle = false)
                ?.let { String(it, StandardCharsets.UTF_8) }
        }.getOrNull().orEmpty()
        assembleAllInOneScript(
            coreBase64 = coreB64,
            mediaBase64 = mediaB64,
            embeddedCompileScript = compileScript
        )
    }

    internal fun assembleAllInOneScript(
        coreBase64: String,
        mediaBase64: String,
        embeddedCompileScript: String
    ): String = buildString {
        appendLine("#!/data/data/com.termux/files/usr/bin/bash")
        appendLine("set -euo pipefail")
        appendLine("trap 'echo \"[FEHLER] All-in-One Termux-Lauf abgebrochen in Zeile \$LINENO.\" >&2' ERR")
        appendLine()
        appendLine("EXTRACT_ONLY=0")
        appendLine("BUILD_ONLY=0")
        appendLine("NO_APK_COPY=0")
        appendLine("TARGET_DIR=\"\$PWD\"")
        appendLine()
        appendLine("print_help() {")
        appendLine("  cat <<'HELP_EOF'")
        appendLine("NexusRelay – All-in-One Termux Setup & Android APK-Build")
        appendLine()
        appendLine("Aufruf:")
        appendLine("  bash nexusrelay_all_in_one.sh [OPTIONEN]")
        appendLine()
        appendLine("Optionen:")
        appendLine("  --target <ordner>   Zielordner für Projektdateien (Standard: aktueller Ordner)")
        appendLine("  --extract-only      Nur Projektdateien entpacken, APK-Build überspringen")
        appendLine("  --build-only        Entpacken überspringen, nur vorhandenen Ordner kompilieren")
        appendLine("  --no-apk-copy       APK nicht zusätzlich in ~/storage/downloads kopieren")
        appendLine("  -h, --help          Diese Hilfe anzeigen")
        appendLine("HELP_EOF")
        appendLine("}")
        appendLine()
        appendLine("while [ \"\$#\" -gt 0 ]; do")
        appendLine("  case \"\$1\" in")
        appendLine("    --extract-only) EXTRACT_ONLY=1 ;;")
        appendLine("    --build-only) BUILD_ONLY=1 ;;")
        appendLine("    --no-apk-copy) NO_APK_COPY=1 ;;")
        appendLine("    --target)")
        appendLine("      shift")
        appendLine("      if [ \"\$#\" -eq 0 ] || [ -z \"\$1\" ]; then")
        appendLine("        echo \"[FEHLER] Option --target erwartet einen Verzeichnispfad.\" >&2")
        appendLine("        exit 1")
        appendLine("      fi")
        appendLine("      TARGET_DIR=\"\$1\"")
        appendLine("      ;;")
        appendLine("    -h|--help)")
        appendLine("      print_help")
        appendLine("      exit 0")
        appendLine("      ;;")
        appendLine("    *)")
        appendLine("      echo \"[FEHLER] Unbekannte Option: \$1\" >&2")
        appendLine("      print_help")
        appendLine("      exit 1")
        appendLine("      ;;")
        appendLine("  esac")
        appendLine("  shift")
        appendLine("done")
        appendLine()
        appendLine("if [ \"\$EXTRACT_ONLY\" -eq 1 ] && [ \"\$BUILD_ONLY\" -eq 1 ]; then")
        appendLine("  echo \"[FEHLER] --extract-only und --build-only schließen sich gegenseitig aus.\" >&2")
        appendLine("  exit 1")
        appendLine("fi")
        appendLine()
        appendLine("echo \"=================================================\"")
        appendLine("echo \" NexusRelay – All-in-One Termux Setup & Build\"")
        appendLine("echo \"=================================================\"")
        appendLine("mkdir -p \"\$TARGET_DIR\"")
        appendLine("cd \"\$TARGET_DIR\"")
        appendLine("echo \"Arbeitsordner: \$PWD\"")
        appendLine()
        appendLine("PREFIX_DIR=\"\${PREFIX:-/data/data/com.termux/files/usr}\"")
        appendLine("export PATH=\"\$PREFIX_DIR/bin:\$PATH\"")
        appendLine("export DEBIAN_FRONTEND=noninteractive")
        appendLine()
        appendLine("ensure_termux_base_tools() {")
        appendLine("  local needed=()")
        appendLine("  local cmd")
        appendLine("  for cmd in base64 tar gzip mkdir chmod find wc; do")
        appendLine("    command -v \"\$cmd\" >/dev/null 2>&1 || needed+=(\"\$cmd\")")
        appendLine("  done")
        appendLine("  [ \"\${#needed[@]}\" -eq 0 ] && return 0")
        appendLine()
        appendLine("  if ! command -v pkg >/dev/null 2>&1 && ! command -v apt-get >/dev/null 2>&1; then")
        appendLine("    echo \"[FEHLER] Fehlende Werkzeuge: \${needed[*]}\" >&2")
        appendLine("    exit 1")
        appendLine("  fi")
        appendLine("  echo \"Installiere fehlende Basis-Tools (\${needed[*]})...\"")
        appendLine("  if command -v apt-get >/dev/null 2>&1 && apt-get install -y --no-install-recommends coreutils tar gzip findutils >/dev/null 2>&1; then")
        appendLine("    return 0")
        appendLine("  fi")
        appendLine("  if command -v pkg >/dev/null 2>&1 && pkg update -y && pkg install -y coreutils tar gzip findutils; then")
        appendLine("    return 0")
        appendLine("  fi")
        appendLine("  echo \"Standard-Mirror fehlerhaft – versuche Ausweich-Mirrors...\"")
        appendLine("  local sources_file=\"\$PREFIX_DIR/etc/apt/sources.list\"")
        appendLine("  [ -f \"\$sources_file\" ] && [ ! -f \"\${sources_file}.nexus_bak\" ] && cp \"\$sources_file\" \"\${sources_file}.nexus_bak\" || true")
        appendLine("  local m")
        appendLine("  for m in \"https://packages-cf.termux.dev/apt/termux-main\" \"https://packages.termux.dev/apt/termux-main\" \"https://mirror.fcix.net/termux/termux-main\" \"https://grimler.se/termux/termux-main\" \"https://ftp.fau.de/termux/apt/termux-main\"; do")
        appendLine("    mkdir -p \"\$(dirname \"\$sources_file\")\"")
        appendLine("    printf 'deb %s stable main\\n' \"\$m\" > \"\$sources_file\"")
        appendLine("    if apt-get update -o Dir::Etc::sourceparts=/dev/null -o Acquire::Retries=2 -y && apt-get install -y --no-install-recommends -o Dir::Etc::sourceparts=/dev/null coreutils tar gzip findutils; then")
        appendLine("      return 0")
        appendLine("    fi")
        appendLine("  done")
        appendLine("  echo \"[FEHLER] Basis-Tools konnten nicht installiert werden. Tipp: termux-change-repo\" >&2")
        appendLine("  exit 1")
        appendLine("}")
        appendLine()
        appendLine("ensure_termux_base_tools")
        appendLine()
        appendLine("if [ \"\$BUILD_ONLY\" -eq 0 ]; then")
        appendLine("  if [ -f \"settings.gradle.kts\" ] || [ -f \"app/build.gradle.kts\" ]; then")
        appendLine("    BACKUP_DIR=\".nexusrelay_backup_\$(date +%Y%m%d_%H%M%S)\"")
        appendLine("    mkdir -p \"\$BACKUP_DIR\"")
        appendLine("    for item in settings.gradle.kts build.gradle.kts gradle.properties compile_android_termux.sh termux_bootstrap_github_build.sh app gradle .github metadata.json; do")
        appendLine("      [ -e \"\$item\" ] && cp -r \"\$item\" \"\$BACKUP_DIR/\"")
        appendLine("    done")
        appendLine("    echo \"Backup erstellt unter: \$BACKUP_DIR\"")
        appendLine("  fi")
        appendLine()
        appendLine("  echo \"[1/3] Entpacke Quellcode, Gradle-Konfiguration & Skripte...\"")
        appendLine("  base64 -d <<'NEXUS_CORE_TAR_GZ_B64' | tar -xzf - --no-same-owner -C .")
        appendLine(coreBase64)
        appendLine("NEXUS_CORE_TAR_GZ_B64")
        appendLine()
        appendLine("  rm -f app/src/main/res/drawable/nexus_relay_icon_1797371408617.xml \\")
        appendLine("        app/src/main/res/drawable/img_nexus_hero_1797371409949.xml \\")
        appendLine("        app/src/main/res/mipmap-anydpi/ic_launcher.xml \\")
        appendLine("        app/src/main/res/mipmap-anydpi/ic_launcher_round.xml")
        appendLine()
        appendLine("  echo \"[2/3] Entpacke Original-Icons & Medien-Ressourcen...\"")
        appendLine("  base64 -d <<'NEXUS_MEDIA_TAR_GZ_B64' | tar -xzf - --no-same-owner -C .")
        appendLine(mediaBase64)
        appendLine("NEXUS_MEDIA_TAR_GZ_B64")
        appendLine()
        if (embeddedCompileScript.isNotBlank()) {
            appendLine("  cat <<'NEXUS_COMPILE_SCRIPT_EOF' > compile_android_termux.sh")
            appendLine(embeddedCompileScript.trimEnd('\n'))
            appendLine("NEXUS_COMPILE_SCRIPT_EOF")
        }
        appendLine("  [ -f \"compile_android_termux.sh\" ] && chmod +x compile_android_termux.sh")
        appendLine()
        appendLine("  REQUIRED_FILES=(")
        appendLine("    \"settings.gradle.kts\"")
        appendLine("    \"build.gradle.kts\"")
        appendLine("    \"app/build.gradle.kts\"")
        appendLine("    \"compile_android_termux.sh\"")
        appendLine("    \"app/src/main/AndroidManifest.xml\"")
        appendLine("    \"app/src/main/java/com/example/MainActivity.kt\"")
        appendLine("  )")
        appendLine("  for f in \"\${REQUIRED_FILES[@]}\"; do")
        appendLine("    if [ ! -s \"\$f\" ]; then")
        appendLine("      echo \"[FEHLER] Pflichtdatei fehlt oder ist leer: \$f\" >&2")
        appendLine("      exit 1")
        appendLine("    fi")
        appendLine("  done")
        appendLine("  TOTAL_COUNT=\$(find . -maxdepth 8 -type f ! -path './.nexusrelay_backup_*' | wc -l)")
        appendLine("  echo \"[OK] \$TOTAL_COUNT Projektdateien entpackt und geprüft.\"")
        appendLine("fi")
        appendLine()
        appendLine("if [ \"\$EXTRACT_ONLY\" -eq 1 ]; then")
        appendLine("  echo \"[FERTIG] Nur Entpacken gewählt (--extract-only). Starte Build später mit: bash compile_android_termux.sh\"")
        appendLine("  exit 0")
        appendLine("fi")
        appendLine()
        appendLine("if [ ! -f \"compile_android_termux.sh\" ]; then")
        appendLine("  echo \"[FEHLER] compile_android_termux.sh wurde nicht gefunden.\" >&2")
        appendLine("  exit 1")
        appendLine("fi")
        appendLine()
        appendLine("echo \"[3/3] Starte automatischen Android-SDK-, aapt2-, Signierungs- & APK-Build...\"")
        appendLine("export NEXUS_NO_APK_COPY=\"\$NO_APK_COPY\"")
        appendLine("bash \"./compile_android_termux.sh\"")
    }

    private fun assembleScript(
        coreBase64: String,
        mediaBase64: String?
    ): String = buildString {
        appendLine("#!/data/data/com.termux/files/usr/bin/bash")
        appendLine("set -euo pipefail")
        appendLine("trap 'echo \"[FEHLER] Einrichtung abgebrochen in Zeile \$LINENO.\" >&2' ERR")
        appendLine()
        appendLine("echo \"=== NexusRelay Termux Projekt-Setup ===\"")
        appendLine("echo \"Zielverzeichnis: \$PWD\"")
        appendLine()
        appendLine("for cmd in base64 tar gzip mkdir chmod; do")
        appendLine("  if ! command -v \"\$cmd\" >/dev/null 2>&1; then")
        appendLine("    if command -v pkg >/dev/null 2>&1; then")
        appendLine("      echo \"Installiere fehlende Basis-Tools (\$cmd)...\"")
        appendLine("      apt-get install -y coreutils tar gzip >/dev/null 2>&1 || { pkg update -y && pkg install -y coreutils tar gzip; }")
        appendLine("      break")
        appendLine("    else")
        appendLine("      echo \"[FEHLER] Benötigtes Tool fehlt: \$cmd\" >&2")
        appendLine("      exit 1")
        appendLine("    fi")
        appendLine("  fi")
        appendLine("done")
        appendLine()
        appendLine("if [ -f \"settings.gradle.kts\" ] || [ -f \"app/build.gradle.kts\" ]; then")
        appendLine("  BACKUP_DIR=\".nexusrelay_backup_\$(date +%Y%m%d_%H%M%S)\"")
        appendLine("  mkdir -p \"\$BACKUP_DIR\"")
        appendLine("  for item in settings.gradle.kts build.gradle.kts gradle.properties compile_android_termux.sh termux_bootstrap_github_build.sh app gradle .github metadata.json; do")
        appendLine("    [ -e \"\$item\" ] && cp -r \"\$item\" \"\$BACKUP_DIR/\"")
        appendLine("  done")
        appendLine("  echo \"Bestehende Projektdateien gesichert unter: \$BACKUP_DIR\"")
        appendLine("fi")
        appendLine()
        appendLine("echo \"Erstelle alle Quellcode-, Gradle-, Skript- und XML-Dateien im aktuellen Ordner...\"")
        appendLine("base64 -d <<'NEXUS_CORE_TAR_GZ_B64' | tar -xzf - --no-same-owner -C .")
        appendLine(coreBase64)
        appendLine("NEXUS_CORE_TAR_GZ_B64")
        appendLine()

        if (mediaBase64 != null) {
            appendLine("# Entferne evtl. kompakte Fallback-XMLs vor dem Entpacken der Original-Medien")
            appendLine("rm -f app/src/main/res/drawable/nexus_relay_icon_1797371408617.xml \\")
            appendLine("      app/src/main/res/drawable/img_nexus_hero_1797371409949.xml \\")
            appendLine("      app/src/main/res/mipmap-anydpi/ic_launcher.xml \\")
            appendLine("      app/src/main/res/mipmap-anydpi/ic_launcher_round.xml")
            appendLine()
            appendLine("echo \"Entpacke vollständige Bild- und Icon-Ressourcen...\"")
            appendLine("base64 -d <<'NEXUS_MEDIA_TAR_GZ_B64' | tar -xzf - --no-same-owner -C .")
            appendLine(mediaBase64)
            appendLine("NEXUS_MEDIA_TAR_GZ_B64")
            appendLine()
        } else {
            appendLine("# Kompakte Vektor- & Mipmap-Ressourcen für den Zwischenablage-Export (AAPT2-kompatibel ab API 24)")
            appendLine("if [ ! -f \"app/src/main/res/drawable/nexus_relay_icon_1797371408617.jpg\" ]; then")
            appendLine("  mkdir -p app/src/main/res/drawable app/src/main/res/mipmap-anydpi")
            appendLine("  cat <<'NEXUS_VECTOR_ICON_EOF' > app/src/main/res/drawable/nexus_relay_icon_1797371408617.xml")
            appendLine("<vector xmlns:android=\"http://schemas.android.com/apk/res/android\"")
            appendLine("    android:width=\"108dp\"")
            appendLine("    android:height=\"108dp\"")
            appendLine("    android:viewportWidth=\"108\"")
            appendLine("    android:viewportHeight=\"108\">")
            appendLine("    <path android:fillColor=\"#101C2C\" android:pathData=\"M0,0h108v108h-108z\" />")
            appendLine("    <path android:fillColor=\"#5C6BC0\" android:pathData=\"M28,34L54,20L80,34L66,54L54,44L42,54Z\" />")
            appendLine("    <path android:fillColor=\"#26A69A\" android:pathData=\"M28,74L42,54L54,64L66,54L80,74L54,88Z\" />")
            appendLine("    <path android:fillColor=\"#80DEEA\" android:pathData=\"M54,44L64,54L54,64L44,54Z\" />")
            appendLine("</vector>")
            appendLine("NEXUS_VECTOR_ICON_EOF")
            appendLine()
            appendLine("  cat <<'NEXUS_VECTOR_HERO_EOF' > app/src/main/res/drawable/img_nexus_hero_1797371409949.xml")
            appendLine("<vector xmlns:android=\"http://schemas.android.com/apk/res/android\"")
            appendLine("    android:width=\"320dp\"")
            appendLine("    android:height=\"180dp\"")
            appendLine("    android:viewportWidth=\"320\"")
            appendLine("    android:viewportHeight=\"180\">")
            appendLine("    <path android:fillColor=\"#0F172A\" android:pathData=\"M0,0h320v180h-320z\" />")
            appendLine("    <path android:fillColor=\"#283593\" android:pathData=\"M40,90L120,40L200,90L120,140Z\" />")
            appendLine("    <path android:fillColor=\"#00695C\" android:pathData=\"M120,90L200,40L280,90L200,140Z\" />")
            appendLine("    <path android:fillColor=\"#4DD0E1\" android:pathData=\"M152,82h16v16h-16z\" />")
            appendLine("</vector>")
            appendLine("NEXUS_VECTOR_HERO_EOF")
            appendLine()
            appendLine("  cat <<'NEXUS_MIPMAP_FALLBACK_EOF' > app/src/main/res/mipmap-anydpi/ic_launcher.xml")
            appendLine("<layer-list xmlns:android=\"http://schemas.android.com/apk/res/android\">")
            appendLine("    <item android:drawable=\"@drawable/ic_launcher_background\" />")
            appendLine("    <item android:drawable=\"@drawable/ic_launcher_foreground\" />")
            appendLine("</layer-list>")
            appendLine("NEXUS_MIPMAP_FALLBACK_EOF")
            appendLine("  cp app/src/main/res/mipmap-anydpi/ic_launcher.xml app/src/main/res/mipmap-anydpi/ic_launcher_round.xml")
            appendLine("fi")
            appendLine()
        }

        appendLine("[ -f \"compile_android_termux.sh\" ] && chmod +x compile_android_termux.sh")
        appendLine()
        appendLine("REQUIRED_FILES=(")
        appendLine("  \"settings.gradle.kts\"")
        appendLine("  \"build.gradle.kts\"")
        appendLine("  \"app/build.gradle.kts\"")
        appendLine("  \"compile_android_termux.sh\"")
        appendLine("  \"app/src/main/AndroidManifest.xml\"")
        appendLine("  \"app/src/main/java/com/example/MainActivity.kt\"")
        appendLine(")")
        appendLine("for f in \"\${REQUIRED_FILES[@]}\"; do")
        appendLine("  if [ ! -s \"\$f\" ]; then")
        appendLine("    echo \"[FEHLER] Datei fehlt oder ist leer: \$f\" >&2")
        appendLine("    exit 1")
        appendLine("  fi")
        appendLine("done")
        appendLine()
        appendLine("TOTAL_COUNT=\$(find . -maxdepth 8 -type f ! -path './.nexusrelay_backup_*' | wc -l)")
        appendLine("echo \"[ERFOLG] \$TOTAL_COUNT Projektdateien in \$PWD erstellt und verifiziert.\"")
        appendLine("echo \"Nächster Schritt – automatische Android-APK-Kompilierung in Termux starten:\"")
        appendLine("echo \"  bash compile_android_termux.sh\"")
    }
}
