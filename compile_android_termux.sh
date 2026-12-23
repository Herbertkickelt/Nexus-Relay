#!/data/data/com.termux/files/usr/bin/bash
set -euo pipefail
trap 'echo "[FEHLER] Android-Kompilierung abgebrochen in Zeile $LINENO." >&2' ERR

echo "================================================="
echo " NexusRelay – Automatisierter Termux Android-Build"
echo "================================================="

ORIG_DIR="$PWD"
PREFLIGHT_ONLY=0
REINSTALL_CLEAN=0
APP_ID="com.aistudio.nexusrelay.kvnxmq"

while [ "$#" -gt 0 ]; do
  case "$1" in
    --preflight-only) PREFLIGHT_ONLY=1 ;;
    --reinstall-clean) REINSTALL_CLEAN=1 ;;
    -h|--help)
      echo "Aufruf: bash compile_android_termux.sh [--preflight-only] [--reinstall-clean]"
      exit 0
      ;;
    *)
      echo "[WARN] Unbekannte Option ignoriert: $1"
      ;;
  esac
  shift
done

echo "Startverzeichnis: $ORIG_DIR"

if [ ! -f "settings.gradle.kts" ] || [ ! -f "app/build.gradle.kts" ]; then
  echo "[FEHLER] Kein gültiges Gradle-Android-Projekt im aktuellen Verzeichnis gefunden." >&2
  echo "Bitte zuerst setup_nexusrelay.sh in diesem Ordner ausführen." >&2
  exit 1
fi

export DEBIAN_FRONTEND=noninteractive

install_termux_packages() {
  local pkgs=("$@")
  [ "${#pkgs[@]}" -eq 0 ] && return 0

  if ! command -v apt-get >/dev/null 2>&1 && ! command -v pkg >/dev/null 2>&1; then
    echo "[FEHLER] Fehlende Werkzeuge (${pkgs[*]}) und kein Termux-Paketmanager (pkg/apt-get) verfügbar." >&2
    exit 1
  fi

  local apt_opts=(
    "-y"
    "--no-install-recommends"
    "-o" "Dpkg::Options::=--force-confdef"
    "-o" "Dpkg::Options::=--force-confold"
  )

  echo "Installiere fehlende Termux-Pakete: ${pkgs[*]} ..."

  # 1. Schneller Versuch mit vorhandenem Paket-Index oder regulärem pkg update
  if command -v apt-get >/dev/null 2>&1; then
    if apt-get install "${apt_opts[@]}" "${pkgs[@]}" >/dev/null 2>&1; then
      return 0
    fi
  fi

  if command -v pkg >/dev/null 2>&1; then
    if pkg update -y && pkg install -y "${pkgs[@]}"; then
      return 0
    fi
  fi

  # 2. Automatische Mirror-Rotation bei HTTP 429 / Signatur- oder Verbindungsfehlern
  echo "Hinweis: Standard-Mirror hat geantwortet mit Fehler (z. B. HTTP 429). Wechsle automatisch auf Ausweich-Mirrors..."

  local prefix_dir="${PREFIX:-/data/data/com.termux/files/usr}"
  local sources_file="$prefix_dir/etc/apt/sources.list"
  if [ -f "$sources_file" ] && [ ! -f "${sources_file}.nexus_bak" ]; then
    cp "$sources_file" "${sources_file}.nexus_bak" || true
  fi

  local candidates=(
    "https://packages-cf.termux.dev/apt/termux-main"
    "https://packages.termux.dev/apt/termux-main"
    "https://mirror.fcix.net/termux/termux-main"
    "https://grimler.se/termux/termux-main"
    "https://ftp.fau.de/termux/apt/termux-main"
    "https://plug-mirror.rcac.purdue.edu/termux/termux-main"
    "https://mirrors.tuna.tsinghua.edu.cn/termux/apt/termux-main"
  )

  # Zusätzliche lokale Mirror-Definitionen aus Termux einlesen (fehlerhafte wie textcord überspringen)
  if [ -d "$prefix_dir/etc/termux/mirrors" ]; then
    while IFS= read -r murl; do
      [ -n "$murl" ] || continue
      case "$murl" in
        *textcord*) continue ;;
      esac
      candidates+=("$murl")
    done < <(grep -rhoE "^MAIN=['\"]?https?://[^'\"[:space:]]+" "$prefix_dir/etc/termux/mirrors" 2>/dev/null | sed "s/^MAIN=['\"]\\?//" | head -n 12 || true)
  fi

  local installed=0
  local mirror=""
  for mirror in "${candidates[@]}"; do
    echo "Teste Mirror: $mirror ..."
    mkdir -p "$(dirname "$sources_file")"
    printf 'deb %s stable main\n' "$mirror" > "$sources_file"
    if apt-get update -o Dir::Etc::sourceparts=/dev/null -o Acquire::Retries=2 -y \
      && apt-get install "${apt_opts[@]}" -o Dir::Etc::sourceparts=/dev/null "${pkgs[@]}"; then
      echo "Termux-Pakete erfolgreich über Mirror installiert: $mirror"
      installed=1
      break
    fi
    sleep 1
  done

  if [ "$installed" -ne 1 ]; then
    echo "[FEHLER] Konnte Termux-Pakete (${pkgs[*]}) über keinen Mirror laden." >&2
    echo "Tipp: Bitte 'termux-change-repo' ausführen oder kurz zwischen WLAN/Mobilfunk wechseln und erneut starten." >&2
    return 1
  fi
}

PREFIX_DIR="${PREFIX:-/data/data/com.termux/files/usr}"
export PATH="$PREFIX_DIR/bin:$PATH"

resolve_java_env() {
  if [ -n "${JAVA_HOME:-}" ] && [ -x "$JAVA_HOME/bin/java" ]; then
    export JAVA_HOME
    export PATH="$JAVA_HOME/bin:$PATH"
    return 0
  fi

  local candidates=(
    "$PREFIX_DIR/lib/jvm/java-21-openjdk"
    "$PREFIX_DIR/lib/jvm/java-17-openjdk"
    "$PREFIX_DIR/opt/openjdk-21"
    "$PREFIX_DIR/opt/openjdk-17"
    "$PREFIX_DIR/opt/openjdk"
  )

  local d=""
  for d in "$PREFIX_DIR"/lib/jvm/* /usr/lib/jvm/*; do
    [ -d "$d" ] && candidates+=("$d")
  done

  for d in "${candidates[@]}"; do
    if [ -x "$d/bin/java" ]; then
      export JAVA_HOME="$d"
      export PATH="$JAVA_HOME/bin:$PATH"
      return 0
    fi
  done

  local java_bin=""
  java_bin="$(command -v java 2>/dev/null || true)"
  if [ -n "$java_bin" ]; then
    local resolved=""
    resolved="$(readlink -f "$java_bin" 2>/dev/null || echo "$java_bin")"
    local home_dir=""
    home_dir="$(dirname "$(dirname "$resolved")")"
    if [ -x "$home_dir/bin/java" ]; then
      export JAVA_HOME="$home_dir"
      export PATH="$JAVA_HOME/bin:$PATH"
      return 0
    fi
  fi

  return 1
}

# 1. Benötigte Termux-Basis-Pakete prüfen (JDK 17+, natives ARM64 aapt2, wget/unzip)
resolve_java_env || true

MISSING_PKGS=()
if ! command -v java >/dev/null 2>&1 || ! command -v keytool >/dev/null 2>&1; then
  MISSING_PKGS+=("openjdk-21")
fi
command -v aapt2 >/dev/null 2>&1 || MISSING_PKGS+=("aapt2")
command -v wget >/dev/null 2>&1 || MISSING_PKGS+=("wget")
command -v unzip >/dev/null 2>&1 || MISSING_PKGS+=("unzip")

if [ "${#MISSING_PKGS[@]}" -gt 0 ]; then
  if ! install_termux_packages "${MISSING_PKGS[@]}"; then
    echo "Fallback: versuche Installation mit openjdk-17..."
    FALLBACK_PKGS=()
    for p in "${MISSING_PKGS[@]}"; do
      if [ "$p" = "openjdk-21" ]; then FALLBACK_PKGS+=("openjdk-17"); else FALLBACK_PKGS+=("$p"); fi
    done
    install_termux_packages "${FALLBACK_PKGS[@]}"
  fi
  resolve_java_env || true
fi

if ! resolve_java_env; then
  echo "[FEHLER] Java (JDK 17/21) konnte nicht gefunden oder aktiviert werden." >&2
  echo "Tipp: Bitte 'pkg install openjdk-21' (oder openjdk-17) prüfen und JAVA_HOME setzen." >&2
  exit 1
fi
JAVA_VER_LINE="$(java -version 2>&1 | head -n 1 || true)"
JAVA_MAJOR="$(printf '%s' "$JAVA_VER_LINE" | sed -nE 's/.*version "([0-9]+).*/\1/p')"
if [ -n "$JAVA_MAJOR" ] && [ "$JAVA_MAJOR" -lt 17 ] 2>/dev/null; then
  echo "[FEHLER] Java $JAVA_MAJOR erkannt ($JAVA_VER_LINE), AGP 9.1.1 benötigt mindestens JDK 17 (empfohlen JDK 21)." >&2
  exit 1
fi
echo "Nutze JAVA_HOME: $JAVA_HOME ($JAVA_VER_LINE)"

SH_BIN="$PREFIX_DIR/bin/sh"
[ -x "$SH_BIN" ] || SH_BIN="/bin/sh"

# AAPT2 Funktionsprüfung (ABI, Shared Libs & Daemon-Start prüfen)
export LD_LIBRARY_PATH="$PREFIX_DIR/lib${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}"
AAPT2_REAL="$(command -v aapt2 || true)"
if [ -z "$AAPT2_REAL" ] || ! "$AAPT2_REAL" version >/dev/null 2>&1; then
  echo "Hinweis: aapt2 fehlt oder Shared-Libs veraltet – repariere Termux aapt2 & Laufzeitbibliotheken..."
  install_termux_packages aapt2 libc++ libexpat zlib || true
  if command -v apt-get >/dev/null 2>&1; then
    apt-get -y --with-new-pkgs upgrade >/dev/null 2>&1 || true
  fi
  AAPT2_REAL="$(command -v aapt2 || true)"
fi
if [ -z "$AAPT2_REAL" ] || ! "$AAPT2_REAL" version >/dev/null 2>&1; then
  echo "[FEHLER] Termux aapt2 lässt sich nicht starten ($AAPT2_REAL)." >&2
  "$AAPT2_REAL" version 2>&1 || true
  exit 1
fi
HOST_ARCH="$(uname -m 2>/dev/null || echo unknown)"
if command -v file >/dev/null 2>&1; then
  AAPT2_INFO="$(file -L "$AAPT2_REAL" 2>/dev/null || true)"
  case "$HOST_ARCH" in
    aarch64|arm64)
      if printf '%s' "$AAPT2_INFO" | grep -qiE 'x86-64|x86_64|80386'; then
        echo "[FEHLER] Falsche Architektur für aapt2 auf ARM64: $AAPT2_INFO" >&2
        exit 1
      fi
      ;;
  esac
fi
mkdir -p "$HOME/.nexusrelay_tools"
AAPT2_WRAPPER="$HOME/.nexusrelay_tools/aapt2_termux_wrapper.sh"
cat <<AAPT_WRAP_EOF > "$AAPT2_WRAPPER"
#!${SH_BIN}
export LD_LIBRARY_PATH="$PREFIX_DIR/lib\${LD_LIBRARY_PATH:+:\$LD_LIBRARY_PATH}"
exec "$AAPT2_REAL" "\$@"
AAPT_WRAP_EOF
chmod +x "$AAPT2_WRAPPER"
"$AAPT2_WRAPPER" version
if command -v timeout >/dev/null 2>&1; then
  printf 'quit\n' | timeout 4 "$AAPT2_WRAPPER" daemon >/dev/null 2>&1 || true
fi
command -v termux-wake-lock >/dev/null 2>&1 && termux-wake-lock || true

# 2. Shared-Storage (/sdcard, /storage, ~/storage/downloads) umgehen, da FUSE File-Locks & chmod blockiert
WORK_DIR="$ORIG_DIR"
USE_NATIVE_MIRROR=0
case "$ORIG_DIR" in
  /storage/*|/sdcard/*|"$HOME/storage/"*)
    USE_NATIVE_MIRROR=1
    ;;
esac

if [ "$USE_NATIVE_MIRROR" -eq 1 ]; then
  WORK_DIR="$HOME/nexusrelay-build"
  echo "Shared-Storage erkannt ($ORIG_DIR) – synchronisiere in natives Build-Verzeichnis: $WORK_DIR"
  mkdir -p "$WORK_DIR"
  tar -cf - \
    --exclude='./build' \
    --exclude='./app/build' \
    --exclude='./.gradle' \
    --exclude='./.nexusrelay_backup_*' \
    --exclude='./NexusRelay-debug.apk' \
    -C "$ORIG_DIR" . | tar -xf - -C "$WORK_DIR"
  cd "$WORK_DIR"
  echo "Arbeitsverzeichnis für Build: $PWD"
fi

# 3. Android SDK (cmdline-tools, API 36 Plattform & Build-Tools 36.0.0) einrichten
export ANDROID_HOME="${ANDROID_HOME:-$HOME/android-sdk}"
export ANDROID_SDK_ROOT="$ANDROID_HOME"
export PATH="$PATH:$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/platform-tools"

download_file() {
  local url="$1"
  local dest="$2"
  if command -v wget >/dev/null 2>&1; then
    if wget -q --tries=3 --timeout=30 -O "$dest" "$url"; then
      return 0
    fi
  fi
  if command -v curl >/dev/null 2>&1; then
    curl -fsSL --retry 3 --connect-timeout 20 -o "$dest" "$url"
    return $?
  fi
  echo "[FEHLER] Download fehlgeschlagen (weder wget noch curl erfolgreich): $url" >&2
  return 1
}

SDKMANAGER="$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager"
if [ ! -x "$SDKMANAGER" ]; then
  echo "Lade Android Command-Line Tools nach $ANDROID_HOME ..."
  mkdir -p "$ANDROID_HOME/cmdline-tools"
  TMP_ZIP="$(mktemp -t cmdlinetools_XXXXXX.zip)"
  CMDLINE_URL="https://dl.google.com/android/repository/commandlinetools-linux-11076708_latest.zip"
  download_file "$CMDLINE_URL" "$TMP_ZIP"
  TMP_EXTRACT="$(mktemp -d)"
  unzip -q "$TMP_ZIP" -d "$TMP_EXTRACT"
  rm -rf "$ANDROID_HOME/cmdline-tools/latest"
  mv "$TMP_EXTRACT/cmdline-tools" "$ANDROID_HOME/cmdline-tools/latest"
  rm -rf "$TMP_ZIP" "$TMP_EXTRACT"
fi

echo "Prüfe Android SDK Lizenzen und Zielplattformen (API 36 / 36.1)..."
yes | "$SDKMANAGER" --sdk_root="$ANDROID_HOME" --licenses >/dev/null 2>&1 || true

REQUIRED_SDK_PKGS=()
[ -d "$ANDROID_HOME/platforms/android-36" ] || REQUIRED_SDK_PKGS+=("platforms;android-36")
[ -d "$ANDROID_HOME/platforms/android-36.1" ] || REQUIRED_SDK_PKGS+=("platforms;android-36.1")
[ -d "$ANDROID_HOME/build-tools/36.0.0" ] || REQUIRED_SDK_PKGS+=("build-tools;36.0.0")
[ -d "$ANDROID_HOME/platform-tools" ] || REQUIRED_SDK_PKGS+=("platform-tools")

if [ "${#REQUIRED_SDK_PKGS[@]}" -gt 0 ]; then
  echo "Installiere SDK-Komponenten: ${REQUIRED_SDK_PKGS[*]} ..."
  "$SDKMANAGER" --sdk_root="$ANDROID_HOME" "${REQUIRED_SDK_PKGS[@]}"
fi

# Speicherplatz-Vorprüfung (Android df Zeilenumbruch-sicher)
FREE_MB="$(df -k "$PWD" 2>/dev/null | awk 'END {if ($4 ~ /^[0-9]+$/) print int($4/1024); else print 0}' || echo 0)"
if [ "$FREE_MB" -gt 0 ] && [ "$FREE_MB" -lt 2048 ]; then
  echo "[WARN] Wenig freier Speicherplatz (${FREE_MB} MB). Für Android SDK + Gradle werden >= 2048 MB empfohlen."
fi

# Defensives CRLF-Bereinigen & Preflight-Prüfung (.env darf keine leeren unkommentierten KEY= Zeilen haben)
for lf_file in gradlew compile_android_termux.sh termux_bootstrap_github_build.sh .env .env.example; do
  if [ -f "$lf_file" ] && grep -q $'\r' "$lf_file" 2>/dev/null; then
    tr -d '\r' < "$lf_file" > "${lf_file}.tmp_lf" && mv "${lf_file}.tmp_lf" "$lf_file"
  fi
done

# 4. Exakte Gradle-Version (9.3.1 für AGP 9.1.1) bereitstellen
GRADLE_VERSION_REQ="9.3.1"
GRADLE_RUNNER=()

if [ -f "./gradlew" ] && [ -s "gradle/wrapper/gradle-wrapper.jar" ]; then
  chmod +x ./gradlew || true
  GRADLE_RUNNER=("$SH_BIN" "./gradlew")
elif command -v gradle >/dev/null 2>&1; then
  SYS_GRADLE_VER="$(gradle --version 2>/dev/null | awk '/^Gradle /{print $2; exit}' || true)"
  SYS_MAJOR="${SYS_GRADLE_VER%%.*}"
  if [ -n "$SYS_MAJOR" ] && [ "$SYS_MAJOR" -ge 9 ] 2>/dev/null; then
    GRADLE_RUNNER=("gradle")
  fi
fi

if [ "${#GRADLE_RUNNER[@]}" -eq 0 ]; then
  GRADLE_DIR="$HOME/.nexusrelay_tools/gradle-$GRADLE_VERSION_REQ"
  if [ ! -x "$GRADLE_DIR/bin/gradle" ]; then
    echo "Lade Gradle $GRADLE_VERSION_REQ nach $GRADLE_DIR ..."
    mkdir -p "$HOME/.nexusrelay_tools"
    TMP_GZIP="$(mktemp -t gradle_XXXXXX.zip)"
    download_file "https://services.gradle.org/distributions/gradle-${GRADLE_VERSION_REQ}-bin.zip" "$TMP_GZIP"
    unzip -q "$TMP_GZIP" -d "$HOME/.nexusrelay_tools"
    rm -f "$TMP_GZIP"
    chmod +x "$GRADLE_DIR/bin/gradle"
  fi
  GRADLE_RUNNER=("$GRADLE_DIR/bin/gradle")
fi

# Verwaiste Gradle-Lockfiles nur entfernen, wenn kein aktiver Gradle-Prozess läuft
if ! pgrep -f 'GradleDaemon|GradleWrapperMain' >/dev/null 2>&1; then
  find .gradle "$HOME/.gradle/caches" -maxdepth 4 -name '*.lock' -type f -delete 2>/dev/null || true
fi

# 5. Projekt-Konfiguration (local.properties & .env)
echo "sdk.dir=$ANDROID_HOME" > local.properties
echo "local.properties -> sdk.dir=$ANDROID_HOME"

if [ ! -f ".env" ] && [ -f ".env.example" ]; then
  cp .env.example .env
  echo ".env aus .env.example initialisiert."
fi
for envfile in .env.example .env; do
  if [ -f "$envfile" ] && grep -qE '^[A-Za-z_][A-Za-z0-9_]*=[[:space:]]*$' "$envfile"; then
    echo "[FEHLER] Leere unkommentierte Variable (KEY=) in $envfile erkannt – bricht Secrets-BuildConfig!" >&2
    exit 1
  fi
done

# 6. Debug-Keystore für APK-Signatur (debug.keystore.base64 -> keytool)
if [ ! -s "debug.keystore" ]; then
  if [ -s "debug.keystore.base64" ] && command -v base64 >/dev/null 2>&1; then
    tr -d '[:space:]' < debug.keystore.base64 | base64 -d > debug.keystore
    chmod 600 debug.keystore
    echo "debug.keystore aus debug.keystore.base64 wiederhergestellt (signaturkompatibel mit CI)."
  else
    echo "Erstelle debug.keystore für die APK-Signierung..."
    keytool -genkeypair -v \
      -keystore debug.keystore \
      -storepass android \
      -alias androiddebugkey \
      -keypass android \
      -keyalg RSA \
      -keysize 2048 \
      -validity 10000 \
      -dname "CN=Android Debug,O=Android,C=US"
    chmod 600 debug.keystore
  fi
fi

if [ "$PREFLIGHT_ONLY" -eq 1 ]; then
  echo "[OK] Termux Compile- & Install-Preflight bestanden (Java $JAVA_MAJOR, SDK 36.1, aapt2, ${GRADLE_RUNNER[*]})."
  exit 0
fi

# 7. Natives Termux-aapt2 einbinden (verhindert x86_64 Exec-Format-Error auf ARM64)
AAPT2_BIN="${AAPT2_WRAPPER:-$(command -v aapt2 || true)}"
GRADLE_FLAGS=(
  "assembleDebug"
  "--no-daemon"
  "--no-configuration-cache"
  "--max-workers=2"
  "--stacktrace"
)
if [ -n "$AAPT2_BIN" ]; then
  echo "Nutze natives ARM64 aapt2: $AAPT2_BIN"
  GRADLE_FLAGS+=("-Pandroid.aapt2FromMavenOverride=$AAPT2_BIN")
fi

# Speicher-Schutz: -Xmx dynamisch an Geräte-RAM anpassen (verhindert OOM / Exit 137 in Termux)
SAFE_XMX_MB=2048
if [ -r /proc/meminfo ]; then
  MEM_KB="$(awk '/^MemTotal:/ {print $2; exit}' /proc/meminfo || true)"
  if [ -n "$MEM_KB" ] && [ "$MEM_KB" -gt 0 ] 2>/dev/null; then
    MEM_MB=$((MEM_KB / 1024))
    if [ "$MEM_MB" -le 4500 ]; then
      SAFE_XMX_MB=1536
    elif [ "$MEM_MB" -le 6500 ]; then
      SAFE_XMX_MB=2048
    elif [ "$MEM_MB" -le 9000 ]; then
      SAFE_XMX_MB=2560
    else
      SAFE_XMX_MB=3072
    fi
    echo "Erkannter RAM: ${MEM_MB} MB -> Gradle Heap-Limit: -Xmx${SAFE_XMX_MB}m"
  fi
fi
GRADLE_FLAGS+=(
  "-Dorg.gradle.jvmargs=-Xmx${SAFE_XMX_MB}m -Dfile.encoding=UTF-8"
  "-Dorg.gradle.workers.max=2"
  "-Dkotlin.compiler.execution.strategy=in-process"
)

# 8. Kompilierung starten
echo "Starte Gradle-Build (${GRADLE_RUNNER[*]} ${GRADLE_FLAGS[*]})..."
"${GRADLE_RUNNER[@]}" "${GRADLE_FLAGS[@]}"

APK_PATH="app/build/outputs/apk/debug/app-debug.apk"
if [ ! -s "$APK_PATH" ]; then
  echo "[FEHLER] Build beendet, aber APK nicht gefunden unter: $APK_PATH" >&2
  exit 1
fi

# APK-Signaturprüfung (Android 11+ erfordert gültige v2/v3 Signatur)
APKSIGNER_BIN="$ANDROID_HOME/build-tools/36.0.0/apksigner"
if [ -x "$APKSIGNER_BIN" ]; then
  "$APKSIGNER_BIN" verify --print-certs "$APK_PATH" || {
    echo "[FEHLER] APK-Signatur ungültig – Installation auf Android würde blockiert." >&2
    exit 1
  }
else
  keytool -printcert -jarfile "$APK_PATH" >/dev/null 2>&1 || true
fi

APK_SIZE="$(du -h "$APK_PATH" | cut -f1)"
echo "================================================="
echo "[ERFOLG] APK erfolgreich kompiliert & signiert!"
echo "Build-Pfad: $PWD/$APK_PATH"
echo "Größe:      $APK_SIZE"
if command -v sha256sum >/dev/null 2>&1; then
  echo "SHA256:     $(sha256sum "$APK_PATH" | awk '{print $1}')"
fi

if [ "$USE_NATIVE_MIRROR" -eq 1 ]; then
  if cp "$APK_PATH" "$ORIG_DIR/NexusRelay-debug.apk" 2>/dev/null; then
    echo "APK kopiert nach: $ORIG_DIR/NexusRelay-debug.apk"
  fi
fi

if [ "${NEXUS_NO_APK_COPY:-0}" -ne 1 ]; then
  if [ ! -d "$HOME/storage/downloads" ] && [ -t 0 ] && command -v termux-setup-storage >/dev/null 2>&1; then
    termux-setup-storage || true
    sleep 1
  fi
  if [ -d "$HOME/storage/downloads" ]; then
    if cp "$APK_PATH" "$HOME/storage/downloads/NexusRelay-debug.apk" 2>/dev/null; then
      echo "Kopie im Download-Ordner: $HOME/storage/downloads/NexusRelay-debug.apk"
    fi
  fi
fi
FINAL_APK_HINT="$ORIG_DIR/NexusRelay-debug.apk"
[ -f "$FINAL_APK_HINT" ] || FINAL_APK_HINT="$PWD/$APK_PATH"
if [ "${NEXUS_NO_APK_COPY:-0}" -ne 1 ] && [ -f "$HOME/storage/downloads/NexusRelay-debug.apk" ]; then
  FINAL_APK_HINT="$HOME/storage/downloads/NexusRelay-debug.apk"
fi

if [ "${NEXUS_NO_INSTALL:-0}" -ne 1 ]; then
  if command -v adb >/dev/null 2>&1 && adb get-state 2>/dev/null | grep -q '^device$'; then
    echo "Installiere APK automatisch über adb..."
    ADB_OUT="$(adb install -r "$APK_PATH" 2>&1 || true)"
    printf '%s\n' "$ADB_OUT"
    if printf '%s' "$ADB_OUT" | grep -qE 'INSTALL_FAILED_UPDATE_INCOMPATIBLE|INSTALL_FAILED_VERSION_DOWNGRADE'; then
      echo "[WARN] Signatur-Konflikt mit bereits installiertem $APP_ID erkannt!"
      if [ "$REINSTALL_CLEAN" -eq 1 ]; then
        echo "Deinstalliere alte Version und installiere neu (--reinstall-clean)..."
        adb uninstall "$APP_ID" || true
        adb install "$APK_PATH"
      elif [ -t 0 ]; then
        read -r -p "Altes $APP_ID deinstallieren und sauber neu installieren? [J/n]: " UNINST_ANS
        UNINST_ANS="${UNINST_ANS:-j}"
        case "$UNINST_ANS" in
          j|J|y|Y|yes|YES)
            adb uninstall "$APP_ID" || true
            adb install "$APK_PATH"
            ;;
        esac
      fi
    fi
  elif command -v termux-open >/dev/null 2>&1; then
    echo "Starte Android-Paketinstallation über termux-open..."
    if ! termux-open --content-type application/vnd.android.package-archive "$FINAL_APK_HINT" 2>/dev/null; then
      termux-open "$FINAL_APK_HINT" || true
    fi
  fi
fi

echo "Installieren über Dateimanager oder: termux-open --content-type application/vnd.android.package-archive \"$FINAL_APK_HINT\""
echo "Falls 'App nicht installiert' erscheint:"
echo "  1) Android Einstellungen -> Apps -> Termux -> Unbekannte Apps installieren = AN"
echo "  2) Bei Signaturkonflikt zuerst bestehende NexusRelay-App deinstallieren"
echo "  3) Alternativ im Android-Dateimanager unter Downloads 'NexusRelay-debug.apk' antippen"
echo "================================================="
