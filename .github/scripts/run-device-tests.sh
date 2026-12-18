#!/usr/bin/env bash
set -euo pipefail

release_id=io.github.homura251.webshortcuts
debug_id="$release_id.debug"

# Capture before emulator-runner shuts the device down, including when a test fails.
collect_screenshots() {
    mkdir -p device-screenshots
    adb pull "/sdcard/Android/data/$debug_id/files/screenshots/." device-screenshots/ || true
    adb logcat -d -v threadtime 'BookmarkWindow:D' '*:S' > device-screenshots/bookmark-windows.log || true
    adb shell am clear-debug-app || true
    adb shell rm -f /data/local/tmp/chrome-command-line || true
}
trap collect_screenshots EXIT

# Exercise the real Chrome CCT controls without the emulator's first-run onboarding.
adb root
adb wait-for-device
adb shell am set-debug-app --persistent com.android.chrome
# The bundled M124 predates complete field-trial rollout; enable the native implementation for CI.
adb shell 'echo "chrome --disable-fre --no-first-run --no-default-browser-check --enable-features=CCTMinimized --disable-low-end-device-mode" > /data/local/tmp/chrome-command-line'
adb shell am force-stop com.android.chrome
adb shell appops set com.android.chrome PICTURE_IN_PICTURE allow

# Cached flags take effect in the next Chrome process. Wait for native startup to persist
# the enabled value on this disposable, rootable google_apis emulator before restarting it.
adb shell am start -W -a android.intent.action.VIEW -d about:blank -n com.android.chrome/com.google.android.apps.chrome.Main
chrome_ready=false
for attempt in {1..60}; do
    if adb shell 'grep -l '\''CCTMinimized" value="true"'\'' /data/user/0/com.android.chrome/shared_prefs/*.xml' 2>/dev/null | grep -q .; then
        chrome_ready=true
        break
    fi
    sleep 1
done
if [[ "$chrome_ready" != true ]]; then
    echo 'Chrome did not initialize its native minimization feature cache' >&2
    exit 1
fi
adb shell am force-stop com.android.chrome

# Capture the actual device configuration alongside the desktop and PiP screenshots.
adb shell getprop ro.build.version.release
adb shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME
adb shell dumpsys package com.android.chrome | grep 'versionName='
adb shell setprop log.tag.BookmarkWindow DEBUG

# UTP otherwise uninstalls the app (and its external files) before the EXIT trap can pull them.
./gradlew --no-daemon --max-workers=2 -Pkotlin.compiler.execution.strategy=in-process \
    -Pandroid.testInstrumentationRunnerArguments.testLauncherPins=true \
    -Pandroid.injected.androidTest.leaveApksInstalledAfterRun=true :app:connectedDebugAndroidTest

# Exercise the shrunk APK with the same debug key after instrumentation has finished.
adb install -r "$RUNNER_TEMP/r8-debug.apk"
adb install "$RUNNER_TEMP/install-test.apk"
for package in "$debug_id" "$release_id"; do
    adb shell pm path "$package" | grep '^package:'
    adb shell cmd package resolve-activity --brief -a android.intent.action.MAIN \
        -c android.intent.category.LAUNCHER -p "$package" | grep -F "$package/"
done
adb shell am start -W -S -n "$debug_id/$release_id.MainActivity" | grep 'Status: ok'
adb shell dumpsys activity activities | grep -E 'topResumedActivity|mResumedActivity' | grep -F "$debug_id/"
echo "Verified side-by-side installation of $debug_id and $release_id"
