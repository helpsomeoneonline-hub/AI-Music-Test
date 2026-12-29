#!/bin/bash
# The whole screen by touch, then real splitting, on an Android 15 emulator.
P=com.byso.musictest; T=com.byso.musicproducer.MusicTest; sleep 10
shots() { adb shell ls /sdcard/Android/data/$P/files/shots 2>/dev/null | tr -d '\r' | while read -r f; do echo "SHOT $f $(adb exec-out cat /sdcard/Android/data/$P/files/shots/$f </dev/null | base64 -w0)"; done; }
for s in window_animation_scale transition_animation_scale animator_duration_scale; do adb shell settings put global $s 0; done
adb install app/build/outputs/apk/debug/app-debug.apk && adb install app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk || exit 1
adb shell pm grant $P android.permission.POST_NOTIFICATIONS
bad=0
for t in aiAnswer everything realSplit; do
  adb shell am force-stop $P; adb shell run-as $P rm -rf files/project.json files/songs
  adb logcat -c; adb shell am instrument -w -e class "$T#$t" $P.test/androidx.test.runner.AndroidJUnitRunner | tee r.txt
  adb logcat -d -s System.out | grep -E "SCENE|SAVED|SPLIT|CAST"
  grep -qF "OK (1 test)" r.txt || { adb logcat -d -b crash | tail -40; bad=1; break; }
done
shots; exit $bad
