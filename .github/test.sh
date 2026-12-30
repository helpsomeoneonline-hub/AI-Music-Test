#!/bin/bash
# The whole screen by touch, then real splitting, on an Android 15 emulator.
P=com.byso.musictest; T=com.byso.musicproducer.MusicTest; sleep 10
shots() { adb shell ls /sdcard/Android/data/$P/files/shots 2>/dev/null | tr -d '\r' | while read -r f; do echo "SHOT $f $(adb exec-out cat /sdcard/Android/data/$P/files/shots/$f </dev/null | base64 -w0)"; done; }
for s in window_animation_scale transition_animation_scale animator_duration_scale; do adb shell settings put global $s 0; done
adb shell settings put global hide_error_dialogs 1; adb shell am force-stop com.google.android.apps.nexuslauncher
adb install app/build/outputs/apk/debug/app-debug.apk && adb install app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk || exit 1
adb shell pm grant $P android.permission.POST_NOTIFICATIONS
bad=0
for t in aiAnswer everything realSplit; do
  adb shell am force-stop $P; adb shell run-as $P rm -rf files/project.json files/songs
  adb logcat -c; adb shell am instrument -w -e class "$T#$t" $P.test/androidx.test.runner.AndroidJUnitRunner | tee r.txt
  adb logcat -d -s System.out | grep -E "SCENE|SAVED|SPLIT|CAST"
  grep -qF "OK (1 test)" r.txt || { adb logcat -d -b crash | tail -40; bad=1; }
done
# Opened normally, with the music the last test made: the picture, the scroll and real playback.
adb shell am force-stop $P; adb shell am start -W -n $P/com.byso.musicproducer.ui.MainActivity; sleep 8
cap() { echo "SHOT $1 $(adb exec-out screencap -p | base64 -w0)"; }
tap() { adb shell uiautomator dump /sdcard/u.xml >/dev/null; adb exec-out cat /sdcard/u.xml > u.xml; AT=$(python3 -c "
import re,sys
m=re.search(r'content-desc=\"'+sys.argv[1]+r'\"[^>]*bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"',open('u.xml').read())
print((int(m[1])+int(m[3]))//2,(int(m[2])+int(m[4]))//2)" "$1"); adb shell input tap $AT; }
cap 30-open.png; tap Play; sleep 7; cap 31-playing.png; sleep 10; cap 33-again.png
# Android can't read the screen while it moves, so pause where Play was.
adb shell input tap $AT; sleep 2; adb shell uiautomator dump /sdcard/u.xml >/dev/null; adb exec-out cat /sdcard/u.xml > u.xml; grep -oE 'text="0:[0-9]+ / 0:[0-9]+"' u.xml | tee clock.txt
# Past the end it must be near the start again, and now paused.
grep -qE '"0:0[1-9]' clock.txt && grep -q 'content-desc="Play"' u.xml || { echo "Playback did not go round"; bad=1; }
adb logcat -d -b all | grep -E "ANR in $P" && bad=1
adb shell input swipe 500 1700 500 700 300; sleep 1; cap 32-scrolled.png
shots; exit $bad
