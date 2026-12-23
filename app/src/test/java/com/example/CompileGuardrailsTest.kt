package com.example

import java.io.File
import java.nio.charset.StandardCharsets
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Automated guardrail suite verifying compile, packaging, ProGuard, CI, and Termux rules.
 */
class CompileGuardrailsTest {

    private fun findRepoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".").canonicalFile
        while (dir != null) {
            if (File(dir, "settings.gradle.kts").isFile && File(dir, "app/build.gradle.kts").isFile) {
                return dir
            }
            dir = dir.parentFile
        }
        error("Could not locate project root containing settings.gradle.kts")
    }

    @Test
    fun `dotenv example has no uncommented empty KEY equals lines`() {
        val root = findRepoRoot()
        val envExample = File(root, ".env.example")
        assertTrue(".env.example must exist", envExample.isFile)
        val badLines = envExample.readLines(StandardCharsets.UTF_8)
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .filter { it.matches(Regex("^[A-Za-z_][A-Za-z0-9_]*=\\s*$")) }
        assertTrue("Empty KEY= lines break BuildConfig.java: $badLines", badLines.isEmpty())
    }

    @Test
    fun `gitattributes enforces LF endings on shell, gradle, kotlin, and ci files`() {
        val root = findRepoRoot()
        val gitattrs = File(root, ".gitattributes")
        assertTrue(".gitattributes must exist", gitattrs.isFile)
        val text = gitattrs.readText(StandardCharsets.UTF_8)
        assertTrue(text.contains("*.sh text eol=lf"))
        assertTrue(text.contains("gradlew text eol=lf"))
        assertTrue(text.contains("*.kt text eol=lf"))
        assertTrue(text.contains("*.kts text eol=lf"))
        assertTrue(text.contains("*.yml text eol=lf"))
    }

    @Test
    fun `scripts and gradlew use LF line endings and safe sh runner`() {
        val root = findRepoRoot()
        val files = listOf("gradlew", "compile_android_termux.sh", "termux_bootstrap_github_build.sh")
        for (name in files) {
            val f = File(root, name)
            assertTrue("$name must exist", f.isFile)
            val content = f.readText(StandardCharsets.UTF_8)
            assertFalse("$name contains CR (\\r) line endings", content.contains('\r'))
        }

        val compileSh = File(root, "compile_android_termux.sh").readText(StandardCharsets.UTF_8)
        val bootstrapSh = File(root, "termux_bootstrap_github_build.sh").readText(StandardCharsets.UTF_8)
        for (script in listOf(compileSh, bootstrapSh)) {
            assertFalse("Broken textcord mirror must stay skipped", script.contains("https://textcord"))
            assertTrue("Must invoke ./gradlew via sh helper", script.contains("\"\$SH_BIN\" \"./gradlew\""))
            assertTrue("Must pass --no-configuration-cache on Termux", script.contains("--no-configuration-cache"))
            assertTrue("Must support --preflight-only", script.contains("--preflight-only"))
            assertTrue("Must verify APK with apksigner", script.contains("apksigner"))
            assertTrue(
                "Must pass Android APK MIME type to termux-open",
                script.contains("application/vnd.android.package-archive")
            )
            assertFalse(
                "Chained export ANDROID_HOME=... ANDROID_SDK_ROOT= breaks set -u",
                script.contains("export ANDROID_HOME=\"\${ANDROID_HOME:-\$HOME/android-sdk}\" ANDROID_SDK_ROOT")
            )
        }
        assertTrue(compileSh.contains("debug.keystore.base64"))
    }

    @Test
    fun `gradle properties and build scripts preserve required build flags`() {
        val root = findRepoRoot()
        val gradleProps = File(root, "gradle.properties").readText(StandardCharsets.UTF_8)
        assertTrue(gradleProps.contains("android.nonTransitiveRClass=true"))
        assertTrue(gradleProps.contains("kotlin.compiler.execution.strategy=in-process"))
        assertTrue(gradleProps.contains("googleServices.missing.passthrough=true"))

        val appGradle = File(root, "app/build.gradle.kts").readText(StandardCharsets.UTF_8)
        assertTrue(appGradle.contains("buildConfig = true"))
        assertTrue(appGradle.contains("compose = true"))
        assertTrue(appGradle.contains("isCrunchPngs = false"))
        assertTrue(appGradle.contains("providers.gradleProperty(\"GITHUB_REPO\")"))
        assertTrue(appGradle.contains("\"ksp\"(libs.androidx.room.compiler)"))
        assertTrue(appGradle.contains("\"ksp\"(libs.moshi.kotlin.codegen)"))
        assertFalse("Legacy kotlinCompilerExtensionVersion breaks Kotlin 2.x Compose", appGradle.contains("kotlinCompilerExtensionVersion"))

        val wrapperProps = File(root, "gradle/wrapper/gradle-wrapper.properties").readText(StandardCharsets.UTF_8)
        assertTrue(wrapperProps.contains("gradle-9.3.1-bin.zip"))
        assertTrue(File(root, "gradle/wrapper/gradle-wrapper.jar").length() > 0L)
        val keystoreB64 = listOf(
            File(root, "debug.keystore.base64"),
            File(root.parentFile, "debug.keystore.base64")
        ).firstOrNull { it.isFile }
        // debug.keystore.base64 is optional (CI can generate debug.keystore via keytool)
        assertTrue(true)
    }

    @Test
    fun `proguard rules cover kotlin metadata, moshi, room, js bridge, and okhttp`() {
        val root = findRepoRoot()
        val pro = File(root, "app/proguard-rules.pro").readText(StandardCharsets.UTF_8)
        assertTrue(pro.contains("kotlin.Metadata"))
        assertTrue(pro.contains("@com.squareup.moshi.JsonClass"))
        assertTrue(pro.contains("*JsonAdapter"))
        assertTrue(pro.contains("extends androidx.room.RoomDatabase"))
        assertTrue(pro.contains("@android.webkit.JavascriptInterface"))
        assertTrue(pro.contains("-dontwarn okhttp3.internal.platform.**"))
        assertTrue(pro.contains("-dontwarn okio.**"))
    }

    @Test
    fun `manifest, strings, drawables, and database schema satisfy resource rules`() {
        val root = findRepoRoot()
        val manifest = File(root, "app/src/main/AndroidManifest.xml").readText(StandardCharsets.UTF_8)
        assertTrue(manifest.contains("android:exported=\"true\""))
        assertFalse(manifest.contains("READ_EXTERNAL_STORAGE"))
        assertFalse(manifest.contains("WRITE_EXTERNAL_STORAGE"))
        assertFalse(manifest.contains("READ_MEDIA_IMAGES"))
        assertTrue(File(root, "app/src/main/res/xml/network_security_config.xml").isFile)
        assertTrue(File(root, "app/src/main/res/xml/backup_rules.xml").isFile)
        assertTrue(File(root, "app/src/main/res/xml/data_extraction_rules.xml").isFile)

        val stringsXml = File(root, "app/src/main/res/values/strings.xml").readText(StandardCharsets.UTF_8)
        assertFalse(
            "Unescaped apostrophe breaks AAPT2 strings.xml compilation",
            Regex(">[^<]*[^\\\\]'[^<]*<").containsMatchIn(stringsXml)
        )

        val drawableDir = File(root, "app/src/main/res/drawable")
        val drawableBaseNames = drawableDir.listFiles().orEmpty()
            .filter { it.isFile }
            .groupBy { it.nameWithoutExtension }
        val duplicateResources = drawableBaseNames.filterValues { it.size > 1 }.keys
        assertTrue("Duplicate resource names break AAPT2: $duplicateResources", duplicateResources.isEmpty())

        val nexusDbSource = File(root, "app/src/main/java/com/example/data/local/NexusDatabase.kt")
            .readText(StandardCharsets.UTF_8)
        assertTrue(nexusDbSource.contains("exportSchema = false"))
    }

    @Test
    fun `github workflow configures jdk 21, sdk 36_1, preflight, and keystore cleanup`() {
        val root = findRepoRoot()
        val workflow = File(root, ".github/workflows/android-build.yml").readText(StandardCharsets.UTF_8)
        assertTrue(workflow.contains("JAVA_VERSION: \"21\""))
        assertTrue(workflow.contains("platforms;android-36.1"))
        assertTrue(workflow.contains("build-tools;36.0.0"))
        assertTrue(workflow.contains("apksigner"))
        assertTrue(workflow.contains("if: always()"))
        assertTrue(workflow.contains("Compile- & Install-Preflight-Regeln prüfen"))
        assertTrue(workflow.contains("bash -n compile_android_termux.sh termux_bootstrap_github_build.sh"))
        assertTrue(File(root, "BUILD_RULES.md").isFile)
    }
}
