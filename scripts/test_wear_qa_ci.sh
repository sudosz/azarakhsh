#!/usr/bin/env bash
set -euo pipefail
# Run only against a fresh disposable Wear emulator created by the CI job.
serial=emulator-5554
pkg=io.github.sudosz.azarakhsh.qa
runner="$pkg.test/androidx.test.runner.AndroidJUnitRunner"
base=io.github.sudosz.azarakhsh.wear
out="$GITHUB_WORKSPACE/wear-qa-artifact/runtime"
mkdir -p "$out/screenshots-unreviewed"
ADB=(adb -s "$serial")
"${ADB[@]}" shell getprop ro.build.characteristics | grep -w watch
"${ADB[@]}" shell pm list features | grep -F android.hardware.type.watch
"${ADB[@]}" shell getprop ro.build.version.sdk | grep -x 34
"${ADB[@]}" shell wm size | tee "$out/display.txt"
"${ADB[@]}" shell wm density | tee -a "$out/display.txt"
"${ADB[@]}" install -t wear/build/outputs/apk/qa/wear-qa.apk
"${ADB[@]}" install -t wear/build/outputs/apk/androidTest/qa/wear-qa-androidTest.apk
"${ADB[@]}" shell pm list instrumentation | grep -F "$runner"
"${ADB[@]}" shell input keyevent KEYCODE_WAKEUP
"${ADB[@]}" shell wm dismiss-keyguard
printf 'test\tstatus\n' > "$out/results.tsv"
failed=0
run_test() {
  local name="$1" spec="$2" budget="$3" status rc
  # Each instrumented method starts with a fresh isolated package process; keep APKs installed.
  "${ADB[@]}" shell am force-stop "$pkg" || true
  "${ADB[@]}" shell am force-stop "$pkg.test" || true
  "${ADB[@]}" shell wm size reset || true
  "${ADB[@]}" shell wm density reset || true
  "${ADB[@]}" shell settings put system font_scale 1.0 || true
  "${ADB[@]}" shell input keyevent KEYCODE_WAKEUP || true
  set +e
  timeout --signal=TERM --kill-after=10s "${budget}s" "${ADB[@]}" shell am instrument -w -r -e class "$base.$spec" "$runner" > "$out/$name.txt" 2>&1
  rc=$?
  set -e
  if [[ "$rc" == 124 || "$rc" == 137 ]]; then
    status=timeout
  elif [[ "$rc" != 0 ]] || grep -Eq 'FAILURES!!!|INSTRUMENTATION_FAILED|INSTRUMENTATION_ABORTED|INSTRUMENTATION_STATUS_CODE: -[12]|shortMsg=|Process crashed' "$out/$name.txt"; then
    status=fail
  elif grep -Eq 'INSTRUMENTATION_STATUS_CODE: -[34]' "$out/$name.txt"; then
    status=skipped
  elif grep -Eq 'OK \(1 test\)' "$out/$name.txt" && grep -Eq 'INSTRUMENTATION_CODE: -1' "$out/$name.txt"; then
    status=pass
  else
    status=unverified
  fi
  printf '%s\t%s\n' "$name" "$status" | tee -a "$out/results.tsv"
  # Collect only test fixture screenshots from the exact synthetic .qa package path.
  # Screenshots are unreviewed until inspected for real app content, not system/ANR overlays.
  mkdir -p "$out/screenshots-unreviewed/$name"
  if "${ADB[@]}" shell test -d "/sdcard/Android/data/$pkg/files/qa-screenshots"; then
    "${ADB[@]}" pull "/sdcard/Android/data/$pkg/files/qa-screenshots/." "$out/screenshots-unreviewed/$name/" || true
    "${ADB[@]}" shell rm -f "/sdcard/Android/data/$pkg/files/qa-screenshots/"'*.png' || true
  fi
  if [[ "$status" != pass ]]; then failed=1; fi
  # Force-stop timed-out tests before starting the next independent method.
  "${ADB[@]}" shell am force-stop "$pkg" || true
  "${ADB[@]}" shell am force-stop "$pkg.test" || true
}
run_test fa-main130 WearMainActivityQaTest#realMainActivityPersian130Percent192dpStaleAndAlerts 180
run_test en-main WearMainActivityQaTest#realMainActivityControlsAndAlertsRowWorkOnEn192dp 180
run_test en-countdown WearMainActivityQaTest#emptyDataLayerDoesNotOverrideSampleAndCountdownTicksLive 180
run_test tile-model AzarakhshTileServiceQaTest#tileServiceBuildsValidTimelinesAndResourcesFromTestCache 120
run_test tile-en AzarakhshTileServiceQaTest#tileUiClientRendersRealTileServiceOnEn192dp 120
run_test tile-fa130 AzarakhshTileServiceQaTest#tileUiClientRendersRealTileServiceOnFa130Percent192dp 120
run_test snooze WearNotificationSnoozeQaTest#reminderNotificationSnoozeActionAndReplayChecksPassForAllLocales 180
run_test main-tr-large WearMainActivityQaTest#realMainActivityLargeRound227dpIfSupported 180
run_test tile-tr-large AzarakhshTileServiceQaTest#tileUiClientRendersRealTileServiceOnTr130Percent227dpIfSupported 120
run_test matrix WearMainActivityQaTest#wearScreenMatrixCoversLocalesFontScalesViewportsAndStates 600
cat "$out/results.tsv"
exit "$failed"
