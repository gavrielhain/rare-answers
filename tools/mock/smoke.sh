#!/bin/bash
# Runs on the CI emulator: installs the release APK, grants the permissions with adb, opens the mock
# game in Chrome and takes screenshots of what the bubble shows.
set -x
APK=$1
PKG=com.rareanswers.app
OUT=shots; mkdir -p $OUT
shot() { adb exec-out screencap -p > "$OUT/$1.png"; }
ln -sfn ../../app/src/test/resources/screens tools/mock/screens
python3 -m http.server 8000 --directory tools/mock >/dev/null 2>&1 &
adb root; sleep 3; adb wait-for-device
# The slow CI machine makes system apps time out; their error dialogs would cover the browser.
adb shell settings put global hide_error_dialogs 1
adb shell am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS >/dev/null
adb shell input keyevent 3; sleep 20
adb install -r "$APK"
adb shell am start -W -n $PKG/.MainActivity; sleep 4; shot 01-first-launch
adb shell am force-stop $PKG; sleep 8 # The system turns off services of a stopped app a little later.
U=$(adb shell stat -c %u /data/data/$PKG | tr -d '\r')
cat > settings.xml <<X
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map><boolean name="agreed" value="true" /><string name="browser">com.android.chrome</string><string name="site">10.0.2.2</string><int name="rarity" value="5" /></map>
X
adb shell mkdir -p /data/data/$PKG/shared_prefs
adb push settings.xml /data/data/$PKG/shared_prefs/settings.xml
adb shell chown -R $U:$U /data/data/$PKG/shared_prefs
adb shell restorecon -R /data/data/$PKG
adb shell appops set $PKG SYSTEM_ALERT_WINDOW allow
adb shell settings put secure enabled_accessibility_services $PKG/$PKG.live.LiveService
adb shell settings put secure accessibility_enabled 1
for i in 1 2 3 4 5 6; do
  sleep 4
  adb shell dumpsys accessibility | grep -q "Bound services:{Service" && break
  adb shell settings put secure enabled_accessibility_services $PKG/$PKG.live.LiveService
  adb shell settings put secure accessibility_enabled 1
done
adb shell am start -W -n $PKG/.MainActivity; sleep 4; shot 02-ready
adb shell 'echo "chrome --disable-fre --no-default-browser-check --no-first-run --disable-features=NotificationPermissionVariant" > /data/local/tmp/chrome-command-line'
adb shell am set-debug-app --persistent com.android.chrome
adb shell pm grant com.android.chrome android.permission.POST_NOTIFICATIONS
open() { adb shell am start -a android.intent.action.VIEW -d "'http://10.0.2.2:8000/game.html?$1'" com.android.chrome; }
adb shell settings put secure show_ime_with_hard_keyboard 1
adb logcat -d -s RareAnswers:* | tee $OUT/start.txt
adb logcat -c
open "period=15"; sleep 25; shot 03-chrome
adb shell cmd statusbar add-tile $PKG/.live.BubbleTile; sleep 5
# A click on a tile that is not connected yet gets lost, so check that the service really listens.
bubble_on() { adb shell dumpsys accessibility | grep "Bound services" | grep -q TYPE_WINDOW_CONTENT_CHANGED; }
for i in 1 2 3 4; do
  adb shell cmd statusbar click-tile $PKG/.live.BubbleTile; sleep 6
  bubble_on && break
done
if ! bubble_on; then
  echo "NOTE: the tile did not turn the bubble on, trying the button in the app"
  adb shell am start -W -n $PKG/.MainActivity; sleep 5
  S=$(adb shell wm size | grep -oE '[0-9]+x[0-9]+' | tail -1)
  adb shell input tap $((${S%x*}*76/100)) $((${S#*x}*21/100)); sleep 5; shot 04a-app-button
  open "period=15"; sleep 9
fi
bubble_on || { echo "The bubble did not turn on"; FAILED=1; }
shot 04-bubble-on
sleep 9; shot 05-next-question
S=$(adb shell wm size | grep -oE '[0-9]+x[0-9]+' | tail -1); W=${S%x*}; H=${S#*x}
# Open the keyboard by touching the answer box (its place on the mock page).
adb shell input tap $((W*55/100)) $((H*${INPUT_Y:-37}/100)); 
for i in $(seq 12); do sleep 2; adb shell dumpsys input_method | grep -q "mInputShown=true" && break; done
adb shell dumpsys input_method | grep -E "mInputShown|mCurMethodId|mShowImeWithHardKeyboard" | head -5
sleep 4; shot 06-keyboard; sleep 8; shot 06b-keyboard-later
adb shell input text "ga"; sleep 3; shot 06c-typing
adb shell input keyevent 4; sleep 1
open "image=1&period=12"; sleep 9; shot 07-image-question; sleep 7; shot 08-image-next; sleep 5; shot 09-image-later
open "split=1&period=15"; sleep 9; shot 10-letters; sleep 8; shot 11-letters-typing; sleep 4; shot 12-letters-next
pixels() { adb shell am start -a android.intent.action.VIEW -d "'http://10.0.2.2:8000/pixels.html?$1'" com.android.chrome; }
pixels "period=11&list=09-handjet,06-secular18,16-rubik12,02-rubikpixels"
sleep 9; shot 13-pixels; sleep 11; shot 14-pixels; sleep 11; shot 15-pixels; sleep 11; shot 16-pixels
adb logcat -d -s RareAnswers:* AndroidRuntime:E Tesseract:* | tee $OUT/log.txt
adb shell dumpsys accessibility > $OUT/accessibility.txt; adb shell dumpsys window windows > $OUT/windows.txt
ls -l $OUT
exit ${FAILED:-0}
