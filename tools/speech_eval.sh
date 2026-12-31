#!/usr/bin/env bash
# Runs TinyASR inside the app on a phone or emulator with real clips, then scores it.
#   tools/speech_eval.sh <folder with <language>-<n>.wav and refs.tsv (name<TAB>words)>
# Needs both debug apks built: ./gradlew assembleDebug assembleDebugAndroidTest
set -euo pipefail
cd "$(dirname "$0")/.."; clips=$1; app=org.navgurukul.awaaz; out=${OUT:-app/build/speech-eval}; mkdir -p "$out"
adb install -r -g app/build/outputs/apk/debug/app-debug.apk >/dev/null
adb install -r -g app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk >/dev/null
COPYFILE_DISABLE=1 tar --no-xattrs -C "$clips" -cf - $(cd "$clips" && ls | grep '\.wav$') | adb shell "run-as $app sh -c 'mkdir -p files/eval && tar -C files/eval -xf -'"
adb logcat -c; adb logcat -G 4M || true
adb shell am instrument -w -e class $app.SpeechEngineTest${TEST:+#$TEST} $app.test/androidx.test.runner.AndroidJUnitRunner | tee "$out/result.txt"
adb logcat -d -s SpeechEval:I -v raw | grep '^{' > "$out/log.jsonl"
python3 tools/speech_score.py "$clips/refs.tsv" "$out/log.jsonl"
! grep -q 'FAILURES\|crashed' "$out/result.txt"
