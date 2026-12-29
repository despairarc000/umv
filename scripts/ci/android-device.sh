#!/usr/bin/env bash
set -euo pipefail

# In a sourced test, fake ADB and child process are supplied; no device is touched.
wait_for_android() {
  local child="$1" serial="$2" log="$3" budget="$4" start=$SECONDS ready
  while (( SECONDS - start < budget )); do
    if ! kill -0 "$child" 2>/dev/null; then
      printf 'Emulator exited before becoming ready. Startup diagnostics:\n' >&2
      tail -n 100 "$log" >&2
      return 1
    fi
    ready=$(timeout 5 adb -s "$serial" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r' || true)
    [[ "$ready" != 1 ]] || return 0
    sleep 2
  done
  printf 'Emulator failed to boot within %ss; adb state and startup diagnostics:\n' "$budget" >&2
  adb devices -l >&2 || true
  tail -n 100 "$log" >&2
  return 1
}

if [[ "${BASH_SOURCE[0]}" != "$0" ]]; then return 0; fi
# The app/test packages and the one AVD below are disposable only on this GitHub-hosted job.
[[ "${GITHUB_ACTIONS:-}" == true && "${RUNNER_ENVIRONMENT:-}" == github-hosted && -n "${RUNNER_TEMP:-}" ]] ||
  { echo 'Device suite is restricted to the disposable GitHub-hosted runner.' >&2; exit 2; }
: "${ANDROID_HOME:?Missing Android SDK}"
python3 scripts/verify-fixture-apk.py app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk "$ANDROID_HOME/build-tools/35.0.0/dexdump"
emu="$ANDROID_HOME/emulator/emulator"
image='system-images;android-35;default;x86_64'
export ANDROID_AVD_HOME="$RUNNER_TEMP/umv-device-avds"
serial=emulator-5554
log="$RUNNER_TEMP/umv-emulator.log"
mkdir -p "$ANDROID_AVD_HOME"
test -c /dev/kvm
if ! test -w /dev/kvm; then sudo setfacl -m "u:$(id -un):rw" /dev/kvm; fi
test -r /dev/kvm && test -w /dev/kvm
sdkmanager emulator "$image"
# The app/picker tests do not depend on Google Play services. Use the lighter official AOSP image.
avdmanager create avd -n umv-ci -k "$image" --device pixel_2 </dev/null
"$emu" -list-avds | grep -Fx umv-ci
"$emu" -accel-check
df -h "$ANDROID_AVD_HOME" "$ANDROID_HOME"
python3 - "$ANDROID_AVD_HOME/umv-ci.avd/config.ini" <<'PY'
from pathlib import Path
import sys
p = Path(sys.argv[1])
overrides = {"disk.dataPartition.size": "2147483648", "hw.lcd.width": "720",
             "hw.lcd.height": "1280", "hw.lcd.density": "320"}
base = [s for s in p.read_text().splitlines() if s.partition("=")[0].strip() not in overrides]
p.write_text("\n".join(base + [f"{k}={v}" for k, v in overrides.items()]) + "\n")
PY
adb start-server
# '-gpu software' lets the installed emulator select a supported headless renderer.
"$emu" -avd umv-ci -port 5554 -no-window -no-audio -no-boot-anim -no-snapshot -gpu software \
  -memory 2048 -cores 2 -accel on -camera-back none -camera-front none >"$log" 2>&1 &
child=$!
trap 'adb -s "$serial" emu kill >/dev/null 2>&1 || true; kill "$child" 2>/dev/null || true' EXIT
wait_for_android "$child" "$serial" "$log" 300
adb -s "$serial" shell input keyevent 82
for scale in window_animation_scale transition_animation_scale animator_duration_scale; do
  adb -s "$serial" shell settings put global "$scale" 0
done
gradle_outcome=0
gradle --no-daemon -Pandroid.testInstrumentationRunnerArguments.umvDisposable=true :app:connectedDebugAndroidTest || gradle_outcome=$?
# Always expose which named gates actually ran, without turning a Gradle/provider failure green.
python3 scripts/verify-device-results.py app/build/outputs/androidTest-results
exit "$gradle_outcome"
