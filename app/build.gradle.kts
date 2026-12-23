import com.google.gms.googleservices.GoogleServicesPlugin.MissingGoogleServicesStrategy
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.GZIPOutputStream

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
  alias(libs.plugins.google.devtools.ksp)
  alias(libs.plugins.secrets)
  alias(libs.plugins.google.services)
}

android {
  namespace = "com.example"
  compileSdk { version = release(36) { minorApiLevel = 1 } }

  defaultConfig {
    applicationId = "com.aistudio.nexusrelay.kvnxmq"
    minSdk = 24
    targetSdk = 36
    versionCode = 1
    versionName = "1.0"

    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    val rawGithubRepo = providers.gradleProperty("GITHUB_REPO")
      .orElse(providers.environmentVariable("GITHUB_REPO"))
      .orElse("")
      .get()
      .replace("\r", "")
      .replace("\n", "")
      .trim()
    val escapedGithubRepo = rawGithubRepo
      .replace("\\", "\\\\")
      .replace("\"", "\\\"")
      .replace("$", "\\$")
    buildConfigField("String", "GITHUB_REPO", "\"$escapedGithubRepo\"")
  }

  // Do not remove or modify these signingConfigs. They are necessary for building, installing,
  // and updating Android apps in AI Studio.
  signingConfigs {
    create("release") {
      val keystorePath = System.getenv("KEYSTORE_PATH") ?: "${rootDir}/my-upload-key.jks"
      storeFile = file(keystorePath)
      storePassword = System.getenv("STORE_PASSWORD")
      keyAlias = "upload"
      keyPassword = System.getenv("KEY_PASSWORD")
    }
    create("debugConfig") {
      storeFile = file("${rootDir}/debug.keystore")
      storePassword = "android"
      keyAlias = "androiddebugkey"
      keyPassword = "android"
    }
  }

  buildTypes {
    release {
      isCrunchPngs = false
      isMinifyEnabled = false
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      // Do not remove or modify this signingConfig assignment. It is necessary for Android apps in
      // AI Studio.
      signingConfig = signingConfigs.getByName("release")
    }
    debug {
      // Do not remove or modify this signingConfig assignment. It is necessary for Android apps in
      // AI Studio.
      signingConfig = signingConfigs.getByName("debugConfig")
    }
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
  }
  buildFeatures {
    compose = true
    buildConfig = true
  }
  testOptions { unitTests { isIncludeAndroidResources = true } }
  dependenciesInfo {
    includeInApk = false
    includeInBundle = true
  }
}

abstract class GenerateTermuxBundlesTask : DefaultTask() {
  @get:InputFiles
  @get:PathSensitive(PathSensitivity.RELATIVE)
  abstract val sourceFiles: ConfigurableFileCollection

  @get:Internal
  abstract val projectRootDir: DirectoryProperty

  @get:OutputDirectory
  abstract val outputDir: DirectoryProperty

  @TaskAction
  fun generate() {
    val root = projectRootDir.get().asFile
    val out = outputDir.get().asFile
    out.mkdirs()

    val mediaExtensions = setOf("jpg", "jpeg", "png", "webp")
    val allSorted = sourceFiles.files
      .filter { it.isFile }
      .sortedBy { it.relativeTo(root).invariantSeparatorsPath }

    val relativePaths = allSorted.map { it.relativeTo(root).invariantSeparatorsPath }.toSet()
    val requiredBundlePaths = listOf(
      "settings.gradle.kts",
      "build.gradle.kts",
      "app/build.gradle.kts",
      "gradle.properties",
      "app/proguard-rules.pro",
      "compile_android_termux.sh",
      "termux_bootstrap_github_build.sh",
      ".github/workflows/android-build.yml",
      ".gitattributes",
      "BUILD_RULES.md"
    )
    val missingRequired = requiredBundlePaths.filterNot { it in relativePaths }
    if (missingRequired.isNotEmpty()) {
      logger.warn("GenerateTermuxBundlesTask: fehlende erwartete Bundle-Dateien: {}", missingRequired.joinToString(", "))
    }

    val coreFiles = allSorted.filterNot { it.extension.lowercase() in mediaExtensions }
    val mediaFiles = allSorted.filter { it.extension.lowercase() in mediaExtensions }

    writeTarGz(root, coreFiles, File(out, "termux_core_bundle.tar.gz"))
    writeTarGz(root, mediaFiles, File(out, "termux_media_bundle.tar.gz"))

    val manifestLines = allSorted.map { it.relativeTo(root).invariantSeparatorsPath }
    File(out, "termux_bundle_manifest.txt").writeText(
      manifestLines.joinToString("\n"),
      StandardCharsets.UTF_8
    )
  }

  private fun writeTarGz(root: File, files: List<File>, destFile: File) {
    GZIPOutputStream(BufferedOutputStream(FileOutputStream(destFile))).use { gzip ->
      for (file in files) {
        val relPath = file.relativeTo(root).invariantSeparatorsPath
        val relPathBytes = relPath.toByteArray(StandardCharsets.UTF_8)
        if (relPathBytes.size > 100) {
          val paxPayload = buildPaxPathRecord(relPath)
          val paxName = "PaxHeaders.0/" + file.name.take(64)
          val paxHeader = buildTarHeader(
            path = paxName,
            size = paxPayload.size.toLong(),
            typeFlag = 'x'.code.toByte()
          )
          gzip.write(paxHeader)
          gzip.write(paxPayload)
          val paxRem = paxPayload.size % 512
          if (paxRem != 0) {
            gzip.write(ByteArray(512 - paxRem))
          }
        }
        val bytes = file.readBytes()
        val header = buildTarHeader(relPath, bytes.size.toLong(), typeFlag = '0'.code.toByte())
        gzip.write(header)
        gzip.write(bytes)
        val remainder = bytes.size % 512
        if (remainder != 0) {
          gzip.write(ByteArray(512 - remainder))
        }
      }
      // Two 512-byte zero blocks denote end of TAR archive
      gzip.write(ByteArray(1024))
    }
  }

  private fun buildPaxPathRecord(path: String): ByteArray {
    val body = " path=$path\n"
    var totalLen = body.toByteArray(StandardCharsets.UTF_8).size + 2
    while (true) {
      val candidate = "$totalLen$body"
      val actualLen = candidate.toByteArray(StandardCharsets.UTF_8).size
      if (actualLen == totalLen) {
        return candidate.toByteArray(StandardCharsets.UTF_8)
      }
      totalLen = actualLen
    }
  }

  private fun buildTarHeader(path: String, size: Long, typeFlag: Byte): ByteArray {
    val header = ByteArray(512)
    val pathBytes = path.toByteArray(StandardCharsets.UTF_8)
    if (pathBytes.size <= 100) {
      System.arraycopy(pathBytes, 0, header, 0, pathBytes.size)
    } else {
      val split = path.lastIndexOf('/')
      val prefix = if (split > 0) path.substring(0, split) else ""
      val name = if (split > 0) path.substring(split + 1) else path.takeLast(100)
      val nameBytes = name.toByteArray(StandardCharsets.UTF_8)
      val prefixBytes = prefix.toByteArray(StandardCharsets.UTF_8)
      System.arraycopy(nameBytes, 0, header, 0, minOf(nameBytes.size, 100))
      System.arraycopy(prefixBytes, 0, header, 345, minOf(prefixBytes.size, 155))
    }
    writeAsciiField(header, 100, 8, "0000644\u0000")
    writeAsciiField(header, 108, 8, "0000000\u0000")
    writeAsciiField(header, 116, 8, "0000000\u0000")
    writeAsciiField(header, 124, 12, size.toString(8).padStart(11, '0') + "\u0000")
    writeAsciiField(header, 136, 12, "00000000000\u0000")
    for (i in 148 until 156) header[i] = ' '.code.toByte()
    header[156] = typeFlag
    writeAsciiField(header, 257, 6, "ustar\u0000")
    writeAsciiField(header, 263, 2, "00")

    var checksum = 0
    for (b in header) {
      checksum += (b.toInt() and 0xFF)
    }
    writeAsciiField(header, 148, 8, checksum.toString(8).padStart(6, '0') + "\u0000 ")
    return header
  }

  private fun writeAsciiField(buf: ByteArray, offset: Int, length: Int, value: String) {
    val bytes = value.toByteArray(StandardCharsets.US_ASCII)
    System.arraycopy(bytes, 0, buf, offset, minOf(bytes.size, length))
  }
}

val generateTermuxBundles = tasks.register<GenerateTermuxBundlesTask>("generateTermuxBundles") {
  projectRootDir.set(rootProject.layout.projectDirectory)
  outputDir.set(layout.buildDirectory.dir("generated/termux_assets"))
  sourceFiles.from(
    rootProject.layout.projectDirectory.files(
      "build.gradle.kts",
      "settings.gradle.kts",
      "gradle.properties",
      ".env.example",
      ".gitignore",
      ".gitattributes",
      "BUILD_RULES.md",
      "metadata.json",
      "compile_android_termux.sh",
      "termux_bootstrap_github_build.sh",
      ".github/workflows/android-build.yml",
      "gradle/libs.versions.toml",
      "gradle/wrapper/gradle-wrapper.properties",
      "app/build.gradle.kts",
      "app/proguard-rules.pro",
      "app/.gitignore"
    ),
    fileTree("src") {
      exclude("**/build/**", "**/.gradle/**")
    }
  )
}

androidComponents {
  onVariants { variant ->
    variant.sources.assets?.addGeneratedSourceDirectory(
      generateTermuxBundles,
      GenerateTermuxBundlesTask::outputDir
    )
  }
}

// Configure the Secrets Gradle Plugin to use .env and .env.example files
// to match the convention used in Web projects.
secrets {
  propertiesFileName = ".env"
  defaultPropertiesFileName = ".env.example"
  ignoreList.add("FIREBASE_APPCHECK_DEBUG_TOKEN")
}

googleServices { missingGoogleServicesStrategy = MissingGoogleServicesStrategy.WARN }

// Some unused dependencies are commented out below instead of being removed.
// This makes it easy to add them back in the future if needed.
dependencies {
  implementation(platform(libs.androidx.compose.bom))
  // implementation(platform(libs.firebase.bom))
  // implementation(libs.accompanist.permissions)
  implementation(libs.androidx.activity.compose)
  implementation(libs.androidx.biometric)
  // implementation(libs.androidx.camera.camera2)
  // implementation(libs.androidx.camera.core)
  // implementation(libs.androidx.camera.lifecycle)
  // implementation(libs.androidx.camera.view)
  implementation(libs.androidx.compose.material.icons.core)
  implementation(libs.androidx.compose.material.icons.extended)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.graphics)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.datastore.preferences)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  implementation(libs.androidx.navigation.compose)
  implementation(libs.androidx.room.ktx)
  implementation(libs.androidx.room.runtime)
  implementation(libs.androidx.webkit)
  // implementation(libs.coil.compose)
  // implementation(libs.converter.moshi)
  // implementation(libs.firebase.ai)
  // Uncomment to use Firestore:
  // implementation(libs.firebase.firestore)

  // Uncomment ALL FOUR of the following dependencies together to use Firebase Auth and Google
  // Sign-In via Credential Manager:
  // implementation(libs.firebase.auth)
  // implementation(libs.androidx.credentials)
  // implementation(libs.androidx.credentials.play.services)
  // implementation(libs.googleid)
  // implementation(libs.firebase.appcheck.recaptcha)
  // implementation(libs.firebase.appcheck.debug)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.coroutines.core)
  implementation(libs.logging.interceptor)
  implementation(libs.moshi.kotlin)
  implementation(libs.okhttp)
  // implementation(libs.play.services.location)
  // implementation(libs.retrofit)
  testImplementation(libs.androidx.compose.ui.test.junit4)
  testImplementation(libs.androidx.core)
  testImplementation(libs.androidx.junit)
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.robolectric)
  androidTestImplementation(platform(libs.androidx.compose.bom))
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  androidTestImplementation(libs.androidx.espresso.core)
  androidTestImplementation(libs.androidx.junit)
  androidTestImplementation(libs.androidx.runner)
  debugImplementation(libs.androidx.compose.ui.test.manifest)
  debugImplementation(libs.androidx.compose.ui.tooling)
  "ksp"(libs.androidx.room.compiler)
  "ksp"(libs.moshi.kotlin.codegen)
}
