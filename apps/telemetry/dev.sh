#!/bin/bash
# Быстрый цикл: тесты + сборка без lint, установка на телефон только при успехе
cd "$(dirname "$0")" || exit 1
rm -f app/build/outputs/apk/release/app-release.apk
./build.sh testReleaseUnitTest assembleRelease > build/dev.log 2>&1; rc=$?
grep -vE "^w:|^$" build/dev.log | cut -c1-260 | head -30
[ $rc = 0 ] || { echo "BUILD FAILED rc=$rc"; exit 1; }
grep -ho '<testsuite name="[^"]*" tests="[0-9]*" skipped="[0-9]*" failures="[0-9]*" errors="[0-9]*"' app/build/test-results/testReleaseUnitTest/*.xml
ADB=${ADB:-adb}; command -v "$ADB" >/dev/null || ADB="$LOCALAPPDATA/Android/Sdk/platform-tools/adb.exe"
# установка убивает приложение: не обрывать идущую запись или накопление точки
if "$ADB" shell dumpsys activity services de.telemetry | grep -q isForeground=true; then echo "ЗАПИСЬ ИДЁТ: не ставлю"; exit 2; fi
"$ADB" install -r app/build/outputs/apk/release/app-release.apk
