#!/bin/bash
# Runs inside the emulator. Prints what the screen says before and after tapping Play. $1 = package name.
PKG=$1
adb install -r /tmp/app.apk >/dev/null || exit 1
adb push /tmp/clip.mp4 /sdcard/Movies/clip.mp4 >/dev/null
adb shell pm grant $PKG android.permission.READ_MEDIA_VIDEO
adb shell pm grant $PKG android.permission.READ_MEDIA_AUDIO
adb logcat -c
dump() { adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; adb shell cat /sdcard/ui.xml; }
screen() { dump | grep -o 'text="[^"]\+"\|content-desc="[^"]\+"' | tr '\n' ' '; echo; }
# Taps the first node whose text matches the regex (case-insensitive); prints whether it found one.
tap_text() {
  local xy
  xy=$(dump | grep -io "text=\"$1\"[^>]*bounds=\"\[[0-9]*,[0-9]*\]\[[0-9]*,[0-9]*\]\"" | head -1 | grep -o '\[[0-9]*,[0-9]*\]\[[0-9]*,[0-9]*\]' | sed 's/\]\[/,/; s/[][]//g' | tr ',' ' ' | awk '{print int(($1+$3)/2), int(($2+$4)/2)}')
  if [ -n "$xy" ]; then echo "tap '$1' at $xy"; adb shell input tap $xy; return 0; fi
  echo "no '$1' on screen"; return 1
}
share() { adb shell am start -W -a android.intent.action.SEND -t video/mp4 -n $PKG/dev.itedit.app.MainActivity --eu android.intent.extra.STREAM file:///sdcard/Movies/clip.mp4 >/dev/null; }
share; sleep 12
echo "== first screen"; screen
# First run asks for a projects folder.
if screen | grep -q "USE THIS FOLDER"; then
  tap_text "Documents"; sleep 2
  tap_text "USE THIS FOLDER"; sleep 2
  tap_text "ALLOW"; sleep 4
  echo "== after folder"; screen
  share; sleep 10
fi
for i in 1 2 3 4; do
  echo "== screen $i"; screen
  tap_text "\(Import\|Add\|New project\|Create\|OK\|Start\|Continue\)[^\"]*" || break
  sleep 8
done
echo "== editor?"; screen
# Play for 3 s and report the clock, so each step shows whether the picture clock still runs.
play_check() {
  echo "-- $1"; tap_text "▶"; sleep 3; screen | grep -o 'text="[0-9]:[0-9.]* / [0-9:.]*"\|text="❚❚"\|text="Play is stuck[^"]*"\|text="TAP[^"]*"\|text="Preview[^"]*"'
  tap_text "❚❚" >/dev/null; sleep 1
}
sleep 4
echo "== after stress"; screen | grep -o 'text="Preview[^"]*"\|text="Play is stuck[^"]\{0,100\}'
play_check "baseline"
adb shell touch /sdcard/Download/stress; sleep 4
play_check "after stress"
play_check "after stress again"
echo "== logcat"
adb logcat -d | grep -i "$PKG\|androidx.media3\|MediaCodec\|AndroidRuntime\|FATAL" | grep -v "AppsFilter\|AiAiEcho\|Carrier\|ImsResolver" | tail -50
