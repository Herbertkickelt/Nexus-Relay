#!/data/data/com.termux/files/usr/bin/bash
set -euo pipefail

# ==============================================================================
# NexusRelay – Vollautomatisches Termux Setup, GitHub-Sync, Build & APK-Install
# ==============================================================================

DEFAULT_GITHUB_REPO=''
DEFAULT_REPO_NAME='Nexus-Relay'

REPO_INPUT=""
TOKEN_INPUT=""
BRANCH="main"
TARGET_DIR="$HOME/Nexus-Relay"
CONFIG_DIR="$HOME/.config/nexusrelay"
CONFIG_FILE="$CONFIG_DIR/github.env"
NO_APK_COPY=0
NO_INSTALL=0
NO_SAVE_TOKEN=0
SKIP_BUILD=0
BUILD_RELEASE=0
SYNC_SECRETS=0
FAST_APK=0
PREFLIGHT_ONLY=0
REINSTALL_CLEAN=0
APP_ID="com.aistudio.nexusrelay.kvnxmq"
ASKPASS_SCRIPT=""

cleanup_askpass() {
  if [ -n "${ASKPASS_SCRIPT:-}" ] && [ -f "$ASKPASS_SCRIPT" ]; then
    rm -f "$ASKPASS_SCRIPT" || true
  fi
}
trap cleanup_askpass EXIT
trap 'echo "[ERROR] Aborted on line $LINENO." >&2' ERR

print_help() {
  cat <<'HELP_EOF'
Usage:
  bash termux_bootstrap_github_build.sh [OPTIONS]

Options:
  --repo <owner/repo|url>  GitHub repository (auto-detected if omitted)
  --token <pat>            GitHub token (prompted securely if omitted)
  --branch <name>          Git branch to clone/pull (default: main)
  --dir <path>             Native Termux target folder (default: ~/Nexus-Relay)
  --fast-apk               Download latest GitHub Actions APK artifact if available
  --release                Also compile release APK/AAB if upload keystore + passwords exist
  --sync-secrets           Push keystore secrets to GitHub Actions via gh CLI
  --preflight-only         Validate device, JDK, aapt2, SDK, and repo build rules without compiling
  --reinstall-clean        Auto-uninstall old package if adb hits signature mismatch
  --skip-build             Only scan hardware, install dependencies, and sync repo
  --no-save-token          Do not save prompted token in ~/.config/nexusrelay/github.env
  --no-apk-copy            Do not copy built APK to ~/storage/downloads
  --no-install             Do not automatically open/install the built APK
  -h, --help               Show this help message
HELP_EOF
}

while [ "$#" -gt 0 ]; do
  case "$1" in
    --repo)
      shift
      [ "$#" -gt 0 ] && [ -n "$1" ] || { echo "[ERROR] --repo requires a value." >&2; exit 1; }
      REPO_INPUT="$1"
      ;;
    --token)
      shift
      [ "$#" -gt 0 ] && [ -n "$1" ] || { echo "[ERROR] --token requires a value." >&2; exit 1; }
      TOKEN_INPUT="$1"
      ;;
    --branch)
      shift
      [ "$#" -gt 0 ] && [ -n "$1" ] || { echo "[ERROR] --branch requires a value." >&2; exit 1; }
      BRANCH="$1"
      ;;
    --dir)
      shift
      [ "$#" -gt 0 ] && [ -n "$1" ] || { echo "[ERROR] --dir requires a path." >&2; exit 1; }
      TARGET_DIR="$1"
      ;;
    --fast-apk) FAST_APK=1 ;;
    --release) BUILD_RELEASE=1 ;;
    --sync-secrets) SYNC_SECRETS=1 ;;
    --preflight-only) PREFLIGHT_ONLY=1 ;;
    --reinstall-clean) REINSTALL_CLEAN=1 ;;
    --skip-build) SKIP_BUILD=1 ;;
    --no-save-token) NO_SAVE_TOKEN=1 ;;
    --no-apk-copy) NO_APK_COPY=1 ;;
    --no-install) NO_INSTALL=1 ;;
    -h|--help)
      print_help
      exit 0
      ;;
    *)
      echo "[ERROR] Unknown option: $1" >&2
      print_help
      exit 1
      ;;
  esac
  shift
done

# Avoid FUSE shared storage paths that break Gradle file locks and chmod
case "$TARGET_DIR" in
  /storage/*|/sdcard/*|"$HOME/storage/"*)
    echo "[WARN] Shared storage ($TARGET_DIR) blocks Gradle locks/chmod."
    TARGET_DIR="$HOME/Nexus-Relay"
    echo "[INFO] Switching build directory to: $TARGET_DIR"
    ;;
esac

PREFIX_DIR="${PREFIX:-/data/data/com.termux/files/usr}"
export PATH="$PREFIX_DIR/bin:$PATH"
export DEBIAN_FRONTEND=noninteractive

echo "============================================================"
echo " 1/5 Hardware & Environment Scan"
echo "============================================================"
ARCH="$(uname -m 2>/dev/null || echo unknown)"
CPU_ABI="$(getprop ro.product.cpu.abi 2>/dev/null || echo unknown)"
ANDROID_REL="$(getprop ro.build.version.release 2>/dev/null || echo unknown)"
ANDROID_SDK="$(getprop ro.build.version.sdk 2>/dev/null || echo unknown)"
DEV_MAKER="$(getprop ro.product.manufacturer 2>/dev/null || echo unknown)"
DEV_MODEL="$(getprop ro.product.model 2>/dev/null || echo unknown)"
CPU_CORES="$(nproc 2>/dev/null || grep -c '^processor' /proc/cpuinfo 2>/dev/null || echo 1)"

MEM_MB=0
MEM_AVAIL_MB=0
if [ -r /proc/meminfo ]; then
  MEM_KB="$(awk '/^MemTotal:/ {print $2; exit}' /proc/meminfo || echo 0)"
  AVAIL_KB="$(awk '/^MemAvailable:/ {print $2; exit}' /proc/meminfo || echo 0)"
  MEM_MB=$((MEM_KB / 1024))
  MEM_AVAIL_MB=$((AVAIL_KB / 1024))
fi

FREE_MB="$(df -k "$HOME" 2>/dev/null | awk 'END {if ($4 ~ /^[0-9]+$/) print int($4/1024); else print 0}' || echo 0)"

if [ "$MEM_MB" -le 4500 ]; then
  SAFE_XMX_MB=1536
elif [ "$MEM_MB" -le 6500 ]; then
  SAFE_XMX_MB=2048
elif [ "$MEM_MB" -le 9000 ]; then
  SAFE_XMX_MB=2560
else
  SAFE_XMX_MB=3072
fi

echo "Device       : $DEV_MAKER $DEV_MODEL"
echo "Android      : $ANDROID_REL (API $ANDROID_SDK)"
echo "Arch / ABI   : $ARCH / $CPU_ABI"
echo "CPU Cores    : $CPU_CORES"
echo "RAM (Total)  : ${MEM_MB} MB (Available: ${MEM_AVAIL_MB} MB)"
echo "Free Storage : ${FREE_MB} MB (in $HOME)"
echo "Gradle Heap  : -Xmx${SAFE_XMX_MB}m"

if [ "$FREE_MB" -gt 0 ] && [ "$FREE_MB" -lt 4096 ]; then
  echo "[WARN] Less than 4 GB free storage (${FREE_MB} MB). JDK + Android SDK + Gradle need ~3.5-4.5 GB."
fi
if [ "$MEM_MB" -gt 0 ] && [ "$MEM_MB" -lt 3500 ]; then
  echo "[WARN] Low RAM (${MEM_MB} MB). Close other apps to avoid Android killing the build (Signal 9)."
fi
if [ "$ANDROID_SDK" != "unknown" ] && [ "$ANDROID_SDK" -ge 31 ] 2>/dev/null; then
  echo "[INFO] Android 12+: Keep Termux foregrounded during build to avoid Phantom Process Killer."
fi
case "$ARCH" in
  aarch64|arm64|x86_64|amd64) ;;
  *) echo "[WARN] Architecture '$ARCH' may need manual aapt2/JDK handling." ;;
esac

echo ""
echo "============================================================"
echo " 2/5 Software Scan & Auto-Install"
echo "============================================================"

install_termux_packages() {
  local pkgs=("$@")
  [ "${#pkgs[@]}" -eq 0 ] && return 0

  if ! command -v apt-get >/dev/null 2>&1 && ! command -v pkg >/dev/null 2>&1; then
    echo "[ERROR] Missing packages (${pkgs[*]}) and no Termux pkg/apt-get found." >&2
    return 1
  fi

  local apt_opts=(
    "-y"
    "--no-install-recommends"
    "-o" "Dpkg::Options::=--force-confdef"
    "-o" "Dpkg::Options::=--force-confold"
  )

  echo "[INFO] Installing: ${pkgs[*]}"
  if command -v apt-get >/dev/null 2>&1 && apt-get install "${apt_opts[@]}" "${pkgs[@]}" >/dev/null 2>&1; then
    return 0
  fi
  if command -v pkg >/dev/null 2>&1 && pkg update -y && pkg install -y "${pkgs[@]}"; then
    return 0
  fi

  echo "[WARN] Default Termux mirror failed. Trying fallback mirrors..."
  local sources_file="$PREFIX_DIR/etc/apt/sources.list"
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
  )
  if [ -d "$PREFIX_DIR/etc/termux/mirrors" ]; then
    while IFS= read -r murl; do
      [ -n "$murl" ] || continue
      case "$murl" in *textcord*) continue ;; esac
      candidates+=("$murl")
    done < <(grep -rhoE "^MAIN=['\"]?https?://[^'\"[:space:]]+" "$PREFIX_DIR/etc/termux/mirrors" 2>/dev/null | sed "s/^MAIN=['\"]\\?//" | head -n 10 || true)
  fi

  local mirror
  for mirror in "${candidates[@]}"; do
    echo "[INFO] Testing mirror: $mirror"
    mkdir -p "$(dirname "$sources_file")"
    printf 'deb %s stable main\n' "$mirror" > "$sources_file"
    if apt-get update -o Dir::Etc::sourceparts=/dev/null -o Acquire::Retries=2 -y \
      && apt-get install "${apt_opts[@]}" -o Dir::Etc::sourceparts=/dev/null "${pkgs[@]}"; then
      echo "[OK] Installed via $mirror"
      return 0
    fi
    sleep 1
  done

  echo "[ERROR] Failed to install packages: ${pkgs[*]}" >&2
  return 1
}

resolve_java_env() {
  local d
  for d in \
    "${JAVA_HOME:-}" \
    "$PREFIX_DIR/lib/jvm/java-21-openjdk" \
    "$PREFIX_DIR/lib/jvm/java-17-openjdk" \
    "$PREFIX_DIR/opt/openjdk-21" \
    "$PREFIX_DIR/opt/openjdk-17" \
    "$PREFIX_DIR/opt/openjdk" \
    "$PREFIX_DIR"/lib/jvm/* \
    /usr/lib/jvm/*; do
    if [ -n "$d" ] && [ -x "$d/bin/java" ]; then
      export JAVA_HOME="$d"
      export PATH="$JAVA_HOME/bin:$PATH"
      return 0
    fi
  done
  local java_bin
  java_bin="$(command -v java 2>/dev/null || true)"
  if [ -n "$java_bin" ]; then
    local resolved home_dir
    resolved="$(readlink -f "$java_bin" 2>/dev/null || echo "$java_bin")"
    home_dir="$(dirname "$(dirname "$resolved")")"
    if [ -x "$home_dir/bin/java" ]; then
      export JAVA_HOME="$home_dir"
      export PATH="$JAVA_HOME/bin:$PATH"
      return 0
    fi
  fi
  return 1
}

MISSING_PKGS=()
check_cmd_pkg() {
  local cmd="$1"
  local pkg="$2"
  if command -v "$cmd" >/dev/null 2>&1; then
    echo "  [OK] $cmd ($(command -v "$cmd"))"
  else
    echo "  [MISSING] $cmd -> will install $pkg"
    MISSING_PKGS+=("$pkg")
  fi
}

check_cmd_pkg git git
check_cmd_pkg curl curl
check_cmd_pkg wget wget
check_cmd_pkg unzip unzip
check_cmd_pkg tar tar
check_cmd_pkg gzip gzip
check_cmd_pkg base64 coreutils
check_cmd_pkg find findutils
check_cmd_pkg aapt2 aapt2
check_cmd_pkg gh gh

resolve_java_env || true
JAVA_NEEDED=0
if ! command -v java >/dev/null 2>&1 || ! command -v keytool >/dev/null 2>&1; then
  echo "  [MISSING] java/keytool -> will install openjdk-21 (fallback: openjdk-17)"
  JAVA_NEEDED=1
else
  echo "  [OK] java ($(java -version 2>&1 | head -n 1))"
fi

if [ "${#MISSING_PKGS[@]}" -gt 0 ]; then
  install_termux_packages "${MISSING_PKGS[@]}" || {
    # Retry without optional gh if mirror lacks gh
    CORE_PKGS=()
    for p in "${MISSING_PKGS[@]}"; do
      [ "$p" = "gh" ] || CORE_PKGS+=("$p")
    done
    [ "${#CORE_PKGS[@]}" -gt 0 ] && install_termux_packages "${CORE_PKGS[@]}"
  }
fi

if [ "$JAVA_NEEDED" -eq 1 ]; then
  install_termux_packages openjdk-21 || install_termux_packages openjdk-17
  resolve_java_env || true
fi

if ! resolve_java_env; then
  echo "[ERROR] Java JDK 17/21 could not be activated." >&2
  exit 1
fi
JAVA_VER_LINE="$(java -version 2>&1 | head -n 1 || true)"
JAVA_MAJOR="$(printf '%s' "$JAVA_VER_LINE" | sed -nE 's/.*version "([0-9]+).*/\1/p')"
if [ -n "$JAVA_MAJOR" ] && [ "$JAVA_MAJOR" -lt 17 ] 2>/dev/null; then
  echo "[ERROR] Java $JAVA_MAJOR detected ($JAVA_VER_LINE), AGP 9.1.1 requires JDK 17+ (JDK 21 recommended)." >&2
  exit 1
fi
echo "[OK] JAVA_HOME=$JAVA_HOME ($JAVA_VER_LINE)"

SH_BIN="$PREFIX_DIR/bin/sh"
[ -x "$SH_BIN" ] || SH_BIN="/bin/sh"

# AAPT2 pre-flight verification (ABI + Shared Libs + Daemon smoke test)
export LD_LIBRARY_PATH="$PREFIX_DIR/lib${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}"
AAPT2_REAL="$(command -v aapt2 || true)"
if [ -z "$AAPT2_REAL" ] || ! "$AAPT2_REAL" version >/dev/null 2>&1; then
  echo "[INFO] Repairing Termux aapt2 and runtime libraries..."
  install_termux_packages aapt2 libc++ libexpat zlib || true
  if command -v apt-get >/dev/null 2>&1; then
    apt-get -y --with-new-pkgs upgrade >/dev/null 2>&1 || true
  fi
  AAPT2_REAL="$(command -v aapt2 || true)"
fi
if [ -z "$AAPT2_REAL" ] || ! "$AAPT2_REAL" version >/dev/null 2>&1; then
  echo "[ERROR] Termux aapt2 failed to start ($AAPT2_REAL):" >&2
  "$AAPT2_REAL" version 2>&1 || true
  exit 1
fi
if command -v file >/dev/null 2>&1; then
  AAPT2_INFO="$(file -L "$AAPT2_REAL" 2>/dev/null || true)"
  case "$ARCH" in
    aarch64|arm64)
      if printf '%s' "$AAPT2_INFO" | grep -qiE 'x86-64|x86_64|80386'; then
        echo "[ERROR] Wrong ABI for aapt2 on ARM64: $AAPT2_INFO" >&2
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
echo "[OK] aapt2 verified: $("$AAPT2_WRAPPER" version 2>&1 | head -n 1)"
if command -v timeout >/dev/null 2>&1; then
  printf 'quit\n' | timeout 4 "$AAPT2_WRAPPER" daemon >/dev/null 2>&1 || true
fi
command -v termux-wake-lock >/dev/null 2>&1 && termux-wake-lock || true

if ! command -v adb >/dev/null 2>&1; then
  echo "  [OPTIONAL] Installing android-tools..."
  install_termux_packages android-tools || echo "[WARN] Optional android-tools skipped."
fi

if [ "$NO_APK_COPY" -ne 1 ] && [ ! -d "$HOME/storage/downloads" ] && command -v termux-setup-storage >/dev/null 2>&1; then
  if [ -t 0 ]; then
    echo "[INFO] Setting up Termux storage link..."
    termux-setup-storage || true
    sleep 1
  fi
fi

download_file() {
  local url="$1"
  local dest="$2"
  if command -v curl >/dev/null 2>&1 && curl -fsSL --retry 3 --connect-timeout 20 -o "$dest" "$url"; then
    return 0
  fi
  if command -v wget >/dev/null 2>&1 && wget -q --tries=3 --timeout=30 -O "$dest" "$url"; then
    return 0
  fi
  echo "[ERROR] Download failed: $url" >&2
  return 1
}

echo ""
echo "============================================================"
echo " 3/5 Android SDK Scan & Auto-Install"
echo "============================================================"
export ANDROID_HOME="${ANDROID_HOME:-$HOME/android-sdk}"
export ANDROID_SDK_ROOT="$ANDROID_HOME"
export PATH="$PATH:$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/platform-tools"

SDKMANAGER="$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager"
if [ ! -x "$SDKMANAGER" ]; then
  echo "[INFO] Downloading Android Command-Line Tools..."
  mkdir -p "$ANDROID_HOME/cmdline-tools"
  TMP_ZIP="$(mktemp -t cmdlinetools_XXXXXX.zip)"
  download_file "https://dl.google.com/android/repository/commandlinetools-linux-11076708_latest.zip" "$TMP_ZIP"
  TMP_EXTRACT="$(mktemp -d)"
  unzip -q "$TMP_ZIP" -d "$TMP_EXTRACT"
  rm -rf "$ANDROID_HOME/cmdline-tools/latest"
  mv "$TMP_EXTRACT/cmdline-tools" "$ANDROID_HOME/cmdline-tools/latest"
  rm -rf "$TMP_ZIP" "$TMP_EXTRACT"
fi

yes | "$SDKMANAGER" --sdk_root="$ANDROID_HOME" --licenses >/dev/null 2>&1 || true

REQUIRED_SDK=()
[ -d "$ANDROID_HOME/platform-tools" ] || REQUIRED_SDK+=("platform-tools")
[ -d "$ANDROID_HOME/platforms/android-36" ] || REQUIRED_SDK+=("platforms;android-36")
[ -d "$ANDROID_HOME/platforms/android-36.1" ] || REQUIRED_SDK+=("platforms;android-36.1")
[ -d "$ANDROID_HOME/build-tools/36.0.0" ] || REQUIRED_SDK+=("build-tools;36.0.0")

if [ "${#REQUIRED_SDK[@]}" -gt 0 ]; then
  echo "[INFO] Installing Android SDK packages: ${REQUIRED_SDK[*]}"
  "$SDKMANAGER" --sdk_root="$ANDROID_HOME" "${REQUIRED_SDK[@]}"
else
  echo "[OK] Required Android SDK components already installed."
fi

echo ""
echo "============================================================"
echo " 4/5 Auto-Detect & Download GitHub Repository"
echo "============================================================"

read_dotenv_var() {
  local key="$1"
  local file
  for file in "$PWD/.env" "$TARGET_DIR/.env" "$CONFIG_FILE" "$HOME/.env"; do
    if [ -r "$file" ]; then
      local val
      val="$(grep -E "^${key}=" "$file" | tail -n 1 | cut -d'=' -f2- | tr -d '\r' || true)"
      val="${val#\"}"
      val="${val%\"}"
      val="${val#\'}"
      val="${val%\'}"
      if [ -n "$val" ]; then
        case "$val" in
          MY_*|YOUR_*) ;;
          *) printf '%s' "$val"; return 0 ;;
        esac
      fi
    fi
  done
  return 1
}

EFFECTIVE_TOKEN="${TOKEN_INPUT:-${GITHUB_TOKEN:-$(read_dotenv_var GITHUB_TOKEN || true)}}"
if [ -z "$EFFECTIVE_TOKEN" ] && command -v gh >/dev/null 2>&1; then
  EFFECTIVE_TOKEN="$(gh auth token 2>/dev/null || true)"
fi

TOKEN_PROMPTED=0
if [ -z "$EFFECTIVE_TOKEN" ] && [ -t 0 ]; then
  read -rs -p "GitHub Token einfügen (versteckt; Enter überspringt für öffentliches Repo): " EFFECTIVE_TOKEN
  echo ""
  TOKEN_PROMPTED=1
fi

# Authenticate gh CLI automatically if a token was supplied
if [ -n "$EFFECTIVE_TOKEN" ] && command -v gh >/dev/null 2>&1; then
  if ! gh auth status >/dev/null 2>&1; then
    printf '%s\n' "$EFFECTIVE_TOKEN" | gh auth login --with-token >/dev/null 2>&1 || true
  fi
fi

if [ -z "$REPO_INPUT" ]; then
  REPO_INPUT="${GITHUB_REPO:-$(read_dotenv_var GITHUB_REPO || true)}"
fi
if [ -z "$REPO_INPUT" ] && [ -n "$DEFAULT_GITHUB_REPO" ]; then
  REPO_INPUT="$DEFAULT_GITHUB_REPO"
fi
if [ -z "$REPO_INPUT" ] && [ -d "$TARGET_DIR/.git" ]; then
  REPO_INPUT="$(git -C "$TARGET_DIR" remote get-url origin 2>/dev/null || true)"
fi
if [ -z "$REPO_INPUT" ] && [ -d "$PWD/.git" ]; then
  REPO_INPUT="$(git -C "$PWD" remote get-url origin 2>/dev/null || true)"
fi
if [ -z "$REPO_INPUT" ] && command -v gh >/dev/null 2>&1; then
  REPO_INPUT="$(gh repo list --limit 30 --json nameWithOwner -q '.[].nameWithOwner' 2>/dev/null | grep -iE 'nexus[-_]?relay' | head -n 1 || true)"
fi
if [ -z "$REPO_INPUT" ] && [ -n "$EFFECTIVE_TOKEN" ] && command -v curl >/dev/null 2>&1; then
  REPO_INPUT="$(curl -fsSL -H "Authorization: Bearer $EFFECTIVE_TOKEN" -H "Accept: application/vnd.github+json" "https://api.github.com/user/repos?per_page=100&sort=updated" 2>/dev/null | grep -oE '"full_name"[[:space:]]*:[[:space:]]*"[^"]+"' | cut -d'"' -f4 | grep -iE 'nexus[-_]?relay' | head -n 1 || true)"
  if [ -z "$REPO_INPUT" ]; then
    GH_LOGIN="$(curl -fsSL -H "Authorization: Bearer $EFFECTIVE_TOKEN" -H "Accept: application/vnd.github+json" "https://api.github.com/user" 2>/dev/null | grep -oE '"login"[[:space:]]*:[[:space:]]*"[^"]+"' | head -n 1 | cut -d'"' -f4 || true)"
    if [ -n "$GH_LOGIN" ]; then
      REPO_INPUT="${GH_LOGIN}/${DEFAULT_REPO_NAME}"
    fi
  fi
fi

# Fallback: if offline/no GitHub repo found yet, check if All-in-One bundle exists locally in Downloads
if [ -z "$REPO_INPUT" ] && [ -f "$HOME/storage/downloads/nexusrelay_all_in_one.sh" ]; then
  echo "[INFO] Nutze lokales All-in-One-Paket: $HOME/storage/downloads/nexusrelay_all_in_one.sh"
  mkdir -p "$TARGET_DIR"
  EXTRA_FLAGS=()
  [ "$NO_APK_COPY" -eq 1 ] && EXTRA_FLAGS+=("--no-apk-copy")
  [ "$NO_INSTALL" -eq 1 ] && EXTRA_FLAGS+=("--no-install")
  bash "$HOME/storage/downloads/nexusrelay_all_in_one.sh" --target "$TARGET_DIR" "${EXTRA_FLAGS[@]}"
  exit 0
fi

if [ -z "$REPO_INPUT" ]; then
  if [ -t 0 ]; then
    read -r -p "GitHub-Benutzername (für ${DEFAULT_REPO_NAME}) oder owner/repo eingeben: " REPO_INPUT
  fi
fi

if [ -z "$REPO_INPUT" ]; then
  echo "[ERROR] No GitHub repository found. Enter your token or GitHub username." >&2
  exit 1
fi

case "$REPO_INPUT" in
  https://github.com/*)
    REPO_URL="${REPO_INPUT%.git}.git"
    REPO_SLUG="$(echo "$REPO_INPUT" | sed -E 's#^https://github\.com/([^/]+/[^/]+?)(\.git)?/?$#\1#')"
    ;;
  git@github.com:*)
    REPO_SLUG="$(echo "$REPO_INPUT" | sed -E 's#^git@github\.com:([^/]+/[^/]+?)(\.git)?$#\1#')"
    REPO_URL="https://github.com/${REPO_SLUG}.git"
    ;;
  http://*|file://*|javascript:*)
    echo "[ERROR] Unsafe repository URL scheme. Use https://github.com/<owner>/<repo> or <owner>/<repo>." >&2
    exit 1
    ;;
  */*)
    REPO_SLUG="${REPO_INPUT%.git}"
    REPO_URL="https://github.com/${REPO_SLUG}.git"
    ;;
  *)
    if [ "$REPO_INPUT" = "$DEFAULT_REPO_NAME" ]; then
      echo "[ERROR] Bitte GitHub-Benutzernamen (z. B. benutzername/${DEFAULT_REPO_NAME}) angeben." >&2
      exit 1
    fi
    REPO_SLUG="${REPO_INPUT}/${DEFAULT_REPO_NAME}"
    REPO_URL="https://github.com/${REPO_SLUG}.git"
    ;;
esac

# Cache detected repository slug (and token unless --no-save-token) locally for 0-prompt future runs
mkdir -p "$CONFIG_DIR"
chmod 700 "$CONFIG_DIR"
{
  printf 'GITHUB_REPO=%s\n' "$REPO_SLUG"
  if [ -n "$EFFECTIVE_TOKEN" ] && [ "$NO_SAVE_TOKEN" -ne 1 ]; then
    SAVE_TOK="j"
    if [ "$TOKEN_PROMPTED" -eq 1 ] && [ -t 0 ]; then
      read -r -p "Token lokal in $CONFIG_FILE (chmod 600) für vollautomatische künftige Läufe merken? [J/n]: " SAVE_TOK
      SAVE_TOK="${SAVE_TOK:-j}"
    fi
    case "$SAVE_TOK" in
      j|J|y|Y|yes|YES) printf 'GITHUB_TOKEN=%s\n' "$EFFECTIVE_TOKEN" ;;
    esac
  fi
} > "$CONFIG_FILE"
chmod 600 "$CONFIG_FILE"

echo "Repository : $REPO_SLUG (branch: $BRANCH)"
echo "Target Dir : $TARGET_DIR"

# Optional fast mode: grab prebuilt APK directly from latest green GitHub Actions run
if [ "$FAST_APK" -eq 1 ] && command -v gh >/dev/null 2>&1; then
  DL_DIR="$HOME/storage/downloads"
  [ -d "$DL_DIR" ] || DL_DIR="$HOME"
  RUN_ID="$(gh run list --repo "$REPO_SLUG" --status success --limit 1 --json databaseId -q '.[0].databaseId' 2>/dev/null || true)"
  if [ -n "$RUN_ID" ]; then
    TMP_ART_DIR="$(mktemp -d)"
    if gh run download "$RUN_ID" --repo "$REPO_SLUG" -n "NexusRelay-debug-apk" -D "$TMP_ART_DIR" 2>/dev/null; then
      FOUND_APK="$(find "$TMP_ART_DIR" -name '*.apk' -type f | head -n 1 || true)"
      if [ -n "$FOUND_APK" ] && [ -s "$FOUND_APK" ]; then
        cp "$FOUND_APK" "$DL_DIR/NexusRelay-debug.apk"
        rm -rf "$TMP_ART_DIR"
        echo "[SUCCESS] GitHub Actions APK geladen: $DL_DIR/NexusRelay-debug.apk"
        if [ "$NO_INSTALL" -ne 1 ]; then
          if command -v adb >/dev/null 2>&1 && adb get-state 2>/dev/null | grep -q '^device$'; then
            adb install -r "$DL_DIR/NexusRelay-debug.apk" || true
          elif command -v termux-open >/dev/null 2>&1; then
            if ! termux-open --content-type application/vnd.android.package-archive "$DL_DIR/NexusRelay-debug.apk" 2>/dev/null; then
              termux-open "$DL_DIR/NexusRelay-debug.apk" || true
            fi
          fi
        fi
        exit 0
      fi
    fi
    rm -rf "$TMP_ART_DIR"
  fi
  echo "[INFO] Kein fertiges GitHub-Artefakt gefunden – kompiliere direkt in Termux..."
fi

if [ -n "$EFFECTIVE_TOKEN" ]; then
  ASKPASS_SCRIPT="$(mktemp -t gh_askpass_XXXXXX.sh)"
  cat <<ASKPASS_EOF > "$ASKPASS_SCRIPT"
#!${SH_BIN}
case "\$1" in
  *Username*|*username*) printf '%s\n' "x-access-token" ;;
  *) printf '%s\n' "\${NEXUS_GH_TOKEN_ENV:-}" ;;
esac
ASKPASS_EOF
  chmod 700 "$ASKPASS_SCRIPT"
  export GIT_ASKPASS="$ASKPASS_SCRIPT"
  export GIT_TERMINAL_PROMPT=0
  export NEXUS_GH_TOKEN_ENV="$EFFECTIVE_TOKEN"
  echo "[INFO] Using authenticated GitHub access via temporary GIT_ASKPASS."
fi

if [ -d "$TARGET_DIR/.git" ]; then
  echo "[INFO] Updating existing clone..."
  git -C "$TARGET_DIR" fetch --all --prune
  git -C "$TARGET_DIR" checkout "$BRANCH"
  git -C "$TARGET_DIR" pull --ff-only origin "$BRANCH"
else
  if ! git clone --depth 1 --branch "$BRANCH" "$REPO_URL" "$TARGET_DIR"; then
    echo "[WARN] git clone failed. Attempting archive fallback..."
    TMP_REPO_ZIP="$(mktemp -t repo_XXXXXX.zip)"
    ZIP_URL="https://github.com/${REPO_SLUG}/archive/refs/heads/${BRANCH}.zip"
    ZIP_OK=0
    if [ -n "$EFFECTIVE_TOKEN" ] && command -v curl >/dev/null 2>&1; then
      API_ZIP_URL="https://api.github.com/repos/${REPO_SLUG}/zipball/${BRANCH}"
      if curl -fsSL --retry 3 -H "Authorization: Bearer $EFFECTIVE_TOKEN" -H "Accept: application/vnd.github+json" -o "$TMP_REPO_ZIP" "$API_ZIP_URL"; then
        ZIP_OK=1
      fi
    elif download_file "$ZIP_URL" "$TMP_REPO_ZIP"; then
      ZIP_OK=1
    fi

    if [ "$ZIP_OK" -eq 1 ]; then
      TMP_REPO_DIR="$(mktemp -d)"
      unzip -q "$TMP_REPO_ZIP" -d "$TMP_REPO_DIR"
      FIRST_DIR="$(find "$TMP_REPO_DIR" -mindepth 1 -maxdepth 1 -type d | head -n 1)"
      rm -rf "$TARGET_DIR"
      mv "$FIRST_DIR" "$TARGET_DIR"
      rm -rf "$TMP_REPO_ZIP" "$TMP_REPO_DIR"
      echo "[OK] Extracted repository from ZIP archive."
    else
      echo "[ERROR] Could not download repo. Check repository name or GITHUB_TOKEN." >&2
      exit 1
    fi
  fi
fi

cleanup_askpass
unset NEXUS_GH_TOKEN_ENV GIT_ASKPASS || true

cd "$TARGET_DIR"
if [ ! -f "settings.gradle.kts" ] || [ ! -f "app/build.gradle.kts" ]; then
  echo "[ERROR] Cloned folder does not contain an Android Gradle project (missing settings.gradle.kts / app/build.gradle.kts)." >&2
  exit 1
fi

if [ "$SKIP_BUILD" -eq 1 ]; then
  echo "[DONE] Hardware scan, installs, and repo sync completed (--skip-build)."
  exit 0
fi

echo ""
echo "============================================================"
echo " 5/5 Configure, Sync & Compile APK"
echo "============================================================"

# Defensive CRLF cleanup (Rule E41)
for lf_file in gradlew compile_android_termux.sh termux_bootstrap_github_build.sh .env .env.example; do
  if [ -f "$lf_file" ] && grep -q $'\r' "$lf_file" 2>/dev/null; then
    tr -d '\r' < "$lf_file" > "${lf_file}.tmp_lf" && mv "${lf_file}.tmp_lf" "$lf_file"
  fi
done

echo "sdk.dir=$ANDROID_HOME" > local.properties
if [ ! -f ".env" ] && [ -f ".env.example" ]; then
  cp .env.example .env
fi
for envfile in .env.example .env; do
  if [ -f "$envfile" ] && grep -qE '^[A-Za-z_][A-Za-z0-9_]*=[[:space:]]*$' "$envfile"; then
    echo "[ERROR] Empty uncommented variable (KEY=) found in $envfile – breaks BuildConfig compilation." >&2
    exit 1
  fi
done

# Remove orphaned Gradle lock files only when no Gradle process is running (Rule A8)
if ! pgrep -f 'GradleDaemon|GradleWrapperMain' >/dev/null 2>&1; then
  find .gradle "$HOME/.gradle/caches" -maxdepth 4 -name '*.lock' -type f -delete 2>/dev/null || true
fi

if [ ! -s "debug.keystore" ]; then
  if [ -f "debug.keystore.base64" ] && [ -s "debug.keystore.base64" ]; then
    tr -d '[:space:]' < debug.keystore.base64 | base64 -d > debug.keystore
    chmod 600 debug.keystore
    echo "[OK] Restored debug.keystore from debug.keystore.base64"
  else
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
    echo "[OK] Generated fresh debug.keystore"
  fi
fi

if [ "$SYNC_SECRETS" -eq 1 ]; then
  if command -v gh >/dev/null 2>&1; then
    echo "[INFO] Syncing DEBUG_KEYSTORE_BASE64 secret to GitHub Actions ($REPO_SLUG)..."
    base64 < debug.keystore | tr -d '\n' | gh secret set DEBUG_KEYSTORE_BASE64 --repo "$REPO_SLUG" || true
    if [ -f "my-upload-key.jks" ] && [ -n "${STORE_PASSWORD:-}" ] && [ -n "${KEY_PASSWORD:-}" ]; then
      base64 < my-upload-key.jks | tr -d '\n' | gh secret set KEYSTORE_BASE64 --repo "$REPO_SLUG"
      printf '%s' "$STORE_PASSWORD" | gh secret set STORE_PASSWORD --repo "$REPO_SLUG"
      printf '%s' "$KEY_PASSWORD" | gh secret set KEY_PASSWORD --repo "$REPO_SLUG"
      echo "[OK] Release keystore secrets synced to $REPO_SLUG."
    fi
  else
    echo "[WARN] --sync-secrets requested, but gh CLI is not available/authenticated."
  fi
fi

GRADLE_VERSION_REQ="9.3.1"
GRADLE_RUNNER=()
if [ -f "./gradlew" ] && [ -s "gradle/wrapper/gradle-wrapper.jar" ]; then
  chmod +x ./gradlew || true
  GRADLE_RUNNER=("$SH_BIN" "./gradlew")
elif command -v gradle >/dev/null 2>&1; then
  SYS_VER="$(gradle --version 2>/dev/null | awk '/^Gradle /{print $2; exit}' || true)"
  SYS_MAJOR="${SYS_VER%%.*}"
  if [ -n "$SYS_MAJOR" ] && [ "$SYS_MAJOR" -ge 9 ] 2>/dev/null; then
    GRADLE_RUNNER=("gradle")
  fi
fi

if [ "${#GRADLE_RUNNER[@]}" -eq 0 ]; then
  GRADLE_DIR="$HOME/.nexusrelay_tools/gradle-$GRADLE_VERSION_REQ"
  if [ ! -x "$GRADLE_DIR/bin/gradle" ]; then
    echo "[INFO] Downloading Gradle $GRADLE_VERSION_REQ..."
    mkdir -p "$HOME/.nexusrelay_tools"
    TMP_G="$(mktemp -t gradle_XXXXXX.zip)"
    download_file "https://services.gradle.org/distributions/gradle-${GRADLE_VERSION_REQ}-bin.zip" "$TMP_G"
    unzip -q "$TMP_G" -d "$HOME/.nexusrelay_tools"
    rm -f "$TMP_G"
    chmod +x "$GRADLE_DIR/bin/gradle"
  fi
  GRADLE_RUNNER=("$GRADLE_DIR/bin/gradle")
fi

if [ "$PREFLIGHT_ONLY" -eq 1 ]; then
  echo "[OK] Termux Compile- & Install-Preflight passed (Java $JAVA_MAJOR, SDK 36.1, aapt2, ${GRADLE_RUNNER[*]})."
  exit 0
fi

GRADLE_TASKS=(":app:assembleDebug")
if [ "$BUILD_RELEASE" -eq 1 ] && [ -f "${KEYSTORE_PATH:-$PWD/my-upload-key.jks}" ] && [ -n "${STORE_PASSWORD:-}" ] && [ -n "${KEY_PASSWORD:-}" ]; then
  GRADLE_TASKS+=(":app:assembleRelease" ":app:bundleRelease")
fi

GRADLE_FLAGS=(
  "${GRADLE_TASKS[@]}"
  "--no-daemon"
  "--no-configuration-cache"
  "--max-workers=2"
  "--stacktrace"
  "-Dorg.gradle.jvmargs=-Xmx${SAFE_XMX_MB}m -Dfile.encoding=UTF-8"
  "-Dorg.gradle.workers.max=2"
  "-Dkotlin.compiler.execution.strategy=in-process"
)

AAPT2_BIN="${AAPT2_WRAPPER:-$(command -v aapt2 || true)}"
if [ -n "$AAPT2_BIN" ]; then
  GRADLE_FLAGS+=("-Pandroid.aapt2FromMavenOverride=$AAPT2_BIN")
  echo "[OK] Using native Termux aapt2: $AAPT2_BIN"
fi

export GITHUB_REPO="$REPO_SLUG"
echo "[INFO] Running: ${GRADLE_RUNNER[*]} ${GRADLE_FLAGS[*]}"
"${GRADLE_RUNNER[@]}" "${GRADLE_FLAGS[@]}"

APK_PATH="app/build/outputs/apk/debug/app-debug.apk"
if [ ! -s "$APK_PATH" ]; then
  echo "[ERROR] Build finished, but APK not found at: $APK_PATH" >&2
  exit 1
fi

APKSIGNER_BIN="$ANDROID_HOME/build-tools/36.0.0/apksigner"
if [ -x "$APKSIGNER_BIN" ]; then
  "$APKSIGNER_BIN" verify --print-certs "$APK_PATH" || {
    echo "[ERROR] APK signature verification failed – Android PackageInstaller will reject unsigned/corrupt APK." >&2
    exit 1
  }
fi

APK_SIZE="$(du -h "$APK_PATH" | cut -f1)"
APK_SHA="$(sha256sum "$APK_PATH" 2>/dev/null | awk '{print $1}' || echo unavailable)"

echo ""
echo "============================================================"
echo "[SUCCESS] APK compiled and signed!"
echo "Path   : $PWD/$APK_PATH"
echo "Size   : $APK_SIZE"
echo "SHA256 : $APK_SHA"

FINAL_APK="$PWD/$APK_PATH"
if [ "$NO_APK_COPY" -ne 1 ]; then
  if [ ! -d "$HOME/storage/downloads" ] && [ -t 0 ] && command -v termux-setup-storage >/dev/null 2>&1; then
    termux-setup-storage || true
    sleep 1
  fi
  if [ -d "$HOME/storage/downloads" ]; then
    if cp "$APK_PATH" "$HOME/storage/downloads/NexusRelay-debug.apk" 2>/dev/null; then
      FINAL_APK="$HOME/storage/downloads/NexusRelay-debug.apk"
      echo "Copied : $FINAL_APK"
    fi
  fi
fi

if [ "$NO_INSTALL" -ne 1 ]; then
  if command -v adb >/dev/null 2>&1 && adb get-state 2>/dev/null | grep -q '^device$'; then
    echo "[INFO] Installing APK via adb..."
    ADB_OUT="$(adb install -r "$APK_PATH" 2>&1 || true)"
    printf '%s\n' "$ADB_OUT"
    if printf '%s' "$ADB_OUT" | grep -qE 'INSTALL_FAILED_UPDATE_INCOMPATIBLE|INSTALL_FAILED_VERSION_DOWNGRADE'; then
      echo "[WARN] Signature mismatch against already-installed $APP_ID!"
      if [ "$REINSTALL_CLEAN" -eq 1 ]; then
        echo "[INFO] Uninstalling existing package and reinstalling (--reinstall-clean)..."
        adb uninstall "$APP_ID" || true
        adb install "$APK_PATH"
      elif [ -t 0 ]; then
        read -r -p "Uninstall existing $APP_ID and reinstall cleanly? [J/n]: " UNINST_ANS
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
    echo "[INFO] Launching Android APK installer..."
    if ! termux-open --content-type application/vnd.android.package-archive "$FINAL_APK" 2>/dev/null; then
      termux-open "$FINAL_APK" || true
    fi
  fi
fi

echo ""
echo "Manual install command:"
echo "  termux-open --content-type application/vnd.android.package-archive \"$FINAL_APK\""
echo "If Android shows 'App not installed':"
echo "  1) Enable Settings -> Apps -> Termux -> Install unknown apps"
echo "  2) If upgrading from an older keystore signature, uninstall old NexusRelay first"
echo "  3) Or open Downloads/NexusRelay-debug.apk directly in your Android Files app"
echo "Crash diagnostics (after connecting Wireless Debugging / adb):"
echo "  adb logcat -d -s AndroidRuntime:E *:F | tail -n 80"
echo "============================================================"
