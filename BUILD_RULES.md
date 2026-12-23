# NexusRelay Build, Compile & Install Guardrails (50 Rules)

## A. Gradle, AGP & Secrets (A1–A10)
- **A1**: Never leave uncommented empty `KEY=` lines in `.env` or `.env.example` (`Secrets Gradle Plugin` generates invalid `= ;` Java code).
- **A2**: Always escape `\`, `"`, `\r`, `\n`, and `$` before emitting `buildConfigField("String", ...)`.
- **A3**: Read dynamic build env/properties via `providers.gradleProperty` / `providers.environmentVariable`, and pass `--no-configuration-cache` in Termux.
- **A4**: Scale `-Xmx` dynamically from `/proc/meminfo` (`1536m`–`3072m`) and pass `--no-daemon` in CI/Termux.
- **A5**: Pin `kotlin.compiler.execution.strategy=in-process` to prevent Kotlin compile daemon socket errors.
- **A6**: Keep all Maven/Google repositories centralized in `settings.gradle.kts` (`FAIL_ON_PROJECT_REPOS`).
- **A7**: Pin Gradle `9.3.1` in `gradle-wrapper.properties` with automated download fallback if `gradle-wrapper.jar` is missing.
- **A8**: Remove orphaned Gradle `.lock` files before Termux builds only when no Gradle process is running.
- **A9**: Verify required project/CI/script files exist in `GenerateTermuxBundlesTask`.
- **A10**: Emit/parse PAX (`typeFlag = 'x'`) TAR headers for archive paths > 100 bytes.

## B. Kotlin, Compose, KSP, Room & Moshi (B11–B20)
- **B11**: Keep `agp`, `kotlin`, `ksp`, and `room` versions locked together in `gradle/libs.versions.toml`.
- **B12**: Declare `exportSchema = false` on `@Database(NexusDatabase)` (or configure `room.schemaLocation`).
- **B13**: Keep all `@Entity`, `@Dao`, and `Migration(1->2, 2->3)` schemas synchronized and tested.
- **B14**: Annotate Moshi JSON DTOs with `@JsonClass(generateAdapter = true)` alongside runtime map/reflection adapters.
- **B15**: Reference Version Catalog keys in `build.gradle.kts` using dot notation (`libs.androidx.core.ktx`), never hyphens.
- **B16**: Keep `sourceCompatibility` and `targetCompatibility` aligned (`JavaVersion.VERSION_11`).
- **B17**: Use `alias(libs.plugins.kotlin.compose)` + `compose-bom` on Kotlin 2.x; never set `kotlinCompilerExtensionVersion`.
- **B18**: Keep `buildFeatures { compose = true; buildConfig = true }` enabled in `app/build.gradle.kts`.
- **B19**: Run `:app:testDebugUnitTest` (Robolectric `sdk = [36]`) on **JDK 21** (`DefaultSdkProvider` rejects JDK 17).
- **B20**: Wire Room and Moshi compilers exclusively via `"ksp"(...)`.

## C. AAPT2, Resources, XML & Manifest (C21–C30)
- **C21**: Never execute x86_64 Maven `aapt2` on ARM64 Termux; preflight native `aapt2`, ELF ABI, and daemon start, and pass `-Pandroid.aapt2FromMavenOverride`.
- **C22**: Auto-repair Termux `aapt2`, `libc++`, `libexpat`, and `zlib` when `aapt2 version` fails.
- **C23**: Cap `--max-workers=2` and hold `termux-wake-lock` to survive Android 12+ Phantom Process Killer.
- **C24**: Prevent duplicate resource base names (`foo.jpg` + `foo.xml`) in `res/drawable/`.
- **C25**: Keep adaptive launcher XMLs in `mipmap-anydpi-v26/` with valid `ic_launcher_background`/`foreground`.
- **C26**: Escape XML apostrophes (`\'`), `&` (`&amp;`), and unformatted `%` in `strings.xml`.
- **C27**: Keep `isCrunchPngs = false` in `release` and match media extensions to real binary formats.
- **C28**: Set explicit `android:exported` on launcher/intent-filter components and verify all `@xml/*` references exist.
- **C29**: Install both `platforms;android-36` and `platforms;android-36.1` plus `build-tools;36.0.0`.
- **C30**: With `android.nonTransitiveRClass=true`, always import `com.example.R`.

## D. R8/ProGuard, Release, Signing & Policy (D31–D40)
- **D31**: Include `-dontwarn` rules for optional JVM platform classes in `OkHttp`/`Okio`/Conscrypt/OpenJSSE.
- **D32**: Keep `@kotlin.Metadata`, Moshi `@JsonClass` `*JsonAdapter` constructors, `@FromJson`, and `@ToJson`.
- **D33**: Keep Room `@Database`/`@Entity`/`@Dao` generated classes and constructors in `proguard-rules.pro`.
- **D34**: Keep `JavascriptInterface` attributes and `@android.webkit.JavascriptInterface` methods on JS bridges.
- **D35**: Keep `androidx.biometric.**` and `@androidx.annotation.Keep` members under R8.
- **D36**: Gate Release APK/AAB tasks on valid `my-upload-key.jks` + `STORE_PASSWORD` + `KEY_PASSWORD` (`alias=upload`); shred temp keystores in `if: always()`.
- **D37**: Ensure `debug.keystore` exists (secret -> `debug.keystore.base64` -> `keytool`) prior to debug builds in CI and Termux, and verify built APKs with `apksigner verify`.
- **D38**: Never add prohibited storage permissions (`READ_EXTERNAL_STORAGE`, `WRITE_EXTERNAL_STORAGE`, `READ_MEDIA_*`); use SAF/Photo Picker.
- **D39**: Annotate justified WebView `SetJavaScriptEnabled` usages and run `:app:lintDebug` in CI.
- **D40**: Keep `local.properties` untracked in `.gitignore`; generate `sdk.dir` dynamically in Termux only.

## E. Termux ARM64, Shell & CI Environment (E41–E50)
- **E41**: Enforce LF line endings via `.gitattributes` and strip `\r` on `.sh`/`gradlew` before execution.
- **E42**: Never chain `export A=... B="$A"` on one line under `set -u`.
- **E43**: Parse free storage cleanly with `df -k "$HOME" | awk 'END {if ($4 ~ /^[0-9]+$/) print int($4/1024); else print 0}'`.
- **E44**: Relocate builds off FUSE shared storage (`/sdcard`, `/storage`, `~/storage/*`) to native Termux `$HOME`.
- **E45**: Execute `./gradlew` via `sh ./gradlew` in Termux because `/bin/sh` is often absent on Android, and launch Android installer with `termux-open --content-type application/vnd.android.package-archive` plus `--reinstall-clean` on signature mismatch.
- **E46**: Resolve wrapper shebangs dynamically using `${PREFIX_DIR}/bin/sh` rather than hardcoded `/data/data/com.termux/...` paths.
- **E47**: Rotate healthy Termux APT mirrors and skip broken `textcord` mirrors with `DEBIAN_FRONTEND=noninteractive`.
- **E48**: Validate Java major version (`>= 17`), free storage, and `aapt2` ABI/daemon before starting Gradle (`--preflight-only`).
- **E49**: Keep `googleServices.missing.passthrough=true` and `MissingGoogleServicesStrategy.WARN` for zero-Firebase builds.
- **E50**: Enforce automated preflight checks in `.github/workflows/android-build.yml` and `CompileGuardrailsTest.kt`.
