#!/usr/bin/env bash
set -euo pipefail

echo "======================================================="
echo " NexusRelay – Automated Diagnostics & Auto-Fix Script"
echo "======================================================="

WORK_DIR="$PWD"
echo "Working directory: $WORK_DIR"

# 1. Check and restore debug.keystore if missing or empty
if [ ! -s "debug.keystore" ]; then
  if [ -s "debug.keystore.base64" ] && command -v base64 >/dev/null 2>&1; then
    echo "Restoring debug.keystore from debug.keystore.base64..."
    tr -d '[:space:]' < debug.keystore.base64 | base64 -d > debug.keystore
    chmod 600 debug.keystore
  else
    echo "Generating new debug.keystore..."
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

# 2. Check and clean stale Gradle locks
if ! pgrep -f 'GradleDaemon|GradleWrapperMain' >/dev/null 2>&1; then
  find .gradle "$HOME/.gradle/caches" -maxdepth 4 -name '*.lock' -type f -delete 2>/dev/null || true
  echo "Cleaned stale Gradle lock files."
fi

# 3. Ensure local.properties points to SDK
if [ -n "${ANDROID_HOME:-}" ]; then
  echo "sdk.dir=$ANDROID_HOME" > local.properties
elif [ -d "/opt/android/sdk" ]; then
  echo "sdk.dir=/opt/android/sdk" > local.properties
  export ANDROID_HOME="/opt/android/sdk"
fi

# 4. Run gradle clean test and build check
if [ -x "./gradlew" ]; then
  echo "Running Gradle unit tests and compilation check..."
  ./gradlew :app:testDebugUnitTest :app:assembleDebug --no-daemon
else
  echo "Gradle wrapper not executable or missing."
  exit 1
fi

echo "======================================================="
echo "[SUCCESS] All diagnostic checks passed and APK built successfully!"
echo "APK location: app/build/outputs/apk/debug/app-debug.apk"
echo "======================================================="
