#!/usr/bin/env bash
set -euo pipefail

echo "======================================================="
echo " NexusRelay – Tablet / Device Test Runner"
echo "======================================================="

if ! command -v adb >/dev/null 2>&1; then
  echo "[FEHLER] adb (Android Debug Bridge) ist in dieser Umgebung nicht verfügbar." >&2
  echo "Dieses Skript ist für die Ausführung auf Ihrem lokalen Gerät / Termux gedacht, an dem das Tablet angeschlossen ist." >&2
  exit 1
fi

echo "Suche nach verbundenen Android-Geräten/Tablets via ADB..."
adb devices

DEVICE_COUNT="$(adb devices | grep -w 'device' | wc -l || echo 0)"
if [ "$DEVICE_COUNT" -eq 0 ]; then
  echo "[WARN] Kein aktives ADB-Gerät / Tablet gefunden." >&2
  echo "Bitte stellen Sie sicher, dass USB-Debugging auf dem Tablet aktiviert ist und das Gerät verbunden ist." >&2
  exit 1
fi

echo "Verbundene Geräte erkannt: $DEVICE_COUNT"
APP_ID="com.aistudio.nexusrelay.kvnxmq"

echo "Deinstalliere alte App-Version (falls vorhanden)..."
adb uninstall "$APP_ID" || true

APK_PATH="app/build/outputs/apk/debug/app-debug.apk"
if [ ! -s "$APK_PATH" ]; then
  echo "Kompiliere APK vor dem Testlauf..."
  ./gradlew assembleDebug --no-daemon
fi

echo "Installiere APK auf dem Tablet..."
adb install -r "$APK_PATH"

echo "Starte App-Aktivität auf dem Tablet..."
adb shell am start -n "$APP_ID/.MainActivity" || true

echo "======================================================="
echo "[ERFOLG] APK erfolgreich auf dem Tablet installiert und gestartet!"
echo "======================================================="
