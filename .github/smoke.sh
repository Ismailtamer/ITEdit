adb install -r smoke.apk || exit 1
adb logcat -c
adb shell am start -W -n dev.itedit.app/.MainActivity
sleep 30
adb shell pidof dev.itedit.app || { echo "APP NOT RUNNING"; adb logcat -b crash -d; adb logcat -d | tail -80; exit 1; }
adb logcat -b crash -d | tee crash.txt
if grep -q "FATAL" crash.txt; then echo "CRASH"; exit 1; fi
echo "App started and is still running after 30 s"
