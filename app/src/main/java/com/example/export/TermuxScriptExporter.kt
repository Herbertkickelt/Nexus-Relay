package com.example.export

import android.content.Context
import android.util.Base64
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
    GRADLE("Gradle & Build"),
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
                    while (true) {
                        val readHeader = readFully(gzip, header)
                        if (readHeader < 512 || isZeroBlock(header)) break

                        val entryPath = parseTarPath(header)
                        val entrySize = parseTarSize(header)

                        if (entryPath == targetPath) {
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
                            return@use out.toByteArray()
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

    fun formatByteSize(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(Locale.GERMAN, "%.1f KB", kb)
        val mb = kb / 1024.0
        return String.format(Locale.GERMAN, "%.2f MB", mb)
    }

    private fun listTarEntries(tarGzBytes: ByteArray, fromMediaBundle: Boolean): List<ProjectBundleFile> {
        val list = mutableListOf<ProjectBundleFile>()
        runCatching {
            GZIPInputStream(tarGzBytes.inputStream()).use { gzip ->
                val header = ByteArray(512)
                while (true) {
                    val readHeader = readFully(gzip, header)
                    if (readHeader < 512 || isZeroBlock(header)) break

                    val entryPath = parseTarPath(header)
                    val entrySize = parseTarSize(header)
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

    private fun classifyFile(path: String, fromMedia: Boolean): ProjectFileCategory {
        val lower = path.lowercase()
        return when {
            fromMedia || lower.endsWith(".png") || lower.endsWith(".jpg") || lower.endsWith(".webp") || lower.endsWith(".ttf") ->
                ProjectFileCategory.MEDIA
            lower.endsWith(".kt") || (lower.endsWith(".kts") && path.contains("src/")) ->
                ProjectFileCategory.KOTLIN
            lower.endsWith(".gradle.kts") || lower.endsWith(".toml") || lower.endsWith(".sh") || lower.endsWith("gradle.properties") ->
                ProjectFileCategory.GRADLE
            else -> ProjectFileCategory.OTHER
        }
    }

    private fun isTextExtension(fileName: String): Boolean {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        return ext in setOf("kt", "kts", "xml", "json", "toml", "properties", "pro", "txt", "md", "gitignore", "example", "sh") ||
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
        appendLine("  for item in settings.gradle.kts build.gradle.kts gradle.properties compile_android_termux.sh app gradle metadata.json; do")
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
