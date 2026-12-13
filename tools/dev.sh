#!/usr/bin/env bash
# dev helper: build, install, launch and drive the app in the pico emulator.
# usage: tools/dev.sh <build|test|install|launch|launch-private|allow-room|run|dbg|tap|drag|gaze|aim|aims|park|press|log|state|flat|shot> [args]
set -euo pipefail

HERE="$(cd "$(dirname "$0")/.." && pwd)"
# optional: a file that puts pico-cli and adb on the PATH
ENV_FILE="${TOPPLE_ENV:-$HERE/../SpaceProgram/env.sh}"
# shellcheck disable=SC1090
[ -f "$ENV_FILE" ] && source "$ENV_FILE"
PKG=com.toppleroom.app
APK="$HERE/app/build/outputs/apk/debug/app-debug.apk"

cmd="${1:-help}"
[ $# -gt 0 ] && shift

in_view() { # true when the tap coordinates x y lie inside the emulator's view
  python3 -c "import sys; sys.exit(0 if all(0.02 < float(v) < 0.98 for v in sys.argv[1:]) else 1)" "$1" "$2"
}

case "$cmd" in
  build)   (cd "$HERE" && ./gradlew --no-daemon -q assembleDebug) ;;
  test)    (cd "$HERE" && ./gradlew --no-daemon -q testDebugUnitTest) ;;
  install) pico-cli app install "$APK" | tail -1 ;;
  launch)
    # grant the room permission up front so no dialog blocks a scripted run
    "$0" allow-room
    adb shell pm grant "$PKG" com.picovr.permission.SPATIAL_DATA 2>/dev/null || true
    adb shell am force-stop "$PKG"
    adb logcat -c
    pico-cli app launch "$PKG" >/dev/null
    for _ in $(seq 1 60); do
      ready="$(adb logcat -d -s Topple.Stage:I | grep "room ready" | tail -1 || true)"
      if [ -n "$ready" ]; then
        # the scan must lie where the headset says the floor is
        python3 -c "import re,sys; m=re.search(r'recognised at ([-0-9.E]+), scanned at ([-0-9.E]+)', sys.argv[1]); sys.exit(0 if m is None or abs(float(m.group(1))-float(m.group(2))) < 0.1 else 1)" "$ready" \
          || echo "warning: the room scan does not line up with the floor: ${ready##*: }" >&2
        exit 0
      fi
      sleep 0.5
    done
    echo "room scan did not settle within 30 s" >&2
    exit 1
    ;;
  launch-private)
    # launches as a player who keeps the room private for good: the permission is refused at
    # once, without a dialog, and the game sets out its own board. undo with allow-room.
    adb shell pm revoke "$PKG" com.picovr.permission.SPATIAL_DATA 2>/dev/null || true
    adb shell pm set-permission-flags "$PKG" com.picovr.permission.SPATIAL_DATA user-set user-fixed
    adb shell am force-stop "$PKG"
    adb logcat -c
    pico-cli app launch "$PKG" >/dev/null
    for _ in $(seq 1 40); do
      if adb logcat -d -s Topple.Stage:I | grep -q "board ready"; then exit 0; fi
      sleep 0.5
    done
    echo "the board did not appear within 20 s" >&2
    exit 1
    ;;
  allow-room) # lets Android ask for the room again, and grants it
    adb shell pm clear-permission-flags "$PKG" com.picovr.permission.SPATIAL_DATA user-set user-fixed 2>/dev/null || true
    adb shell pm grant "$PKG" com.picovr.permission.SPATIAL_DATA 2>/dev/null || true
    ;;
  run)     "$0" build && "$0" install && "$0" launch ;;
  dbg)     # dbg <command> [argument], e.g. dbg spot "0.3,0.6,-0.8"
    if [ $# -ge 2 ]; then
      # the argument is quoted again for the device shell, which would otherwise split on ';'
      adb shell am broadcast -a "$PKG.DEBUG" --es cmd "$1" --es arg "'$2'" >/dev/null
    else
      adb shell am broadcast -a "$PKG.DEBUG" --es cmd "$1" >/dev/null
    fi
    ;;
  tap)     pico-cli emulator input tap --source eye_hand --x "$1" --y "$2" >/dev/null ;;
  drag)    pico-cli emulator input drag "$1" --source eye_hand >/dev/null ;;
  aims)    # prints "name x y" for the text and each button of the panel: where a tap must aim to pinch it.
           # reads only what the app says after asking, and leaves the log alone for the caller
    before="$(adb logcat -d -s Topple.Stage:I | wc -l)"
    "$0" dbg aims; sleep 0.6
    adb logcat -d -s Topple.Stage:I | tail -n +"$((before + 1))" \
      | sed -n -E 's/.*Topple.Stage: aim ([A-Za-z]+)[A-Za-z ]* ([-0-9.E]+) ([-0-9.E]+)$/\1 \2 \3/p' ;;
  aim)     # prints the tap coordinates "x y" that send a pinch to the room point "x,y,z"
    before="$(adb logcat -d -s Topple.Stage:I | wc -l)"
    "$0" dbg aim "$1"; sleep 0.5
    adb logcat -d -s Topple.Stage:I | tail -n +"$((before + 1))" \
      | sed -n -E 's/.*Topple.Stage: aim point ([-0-9.E]+) ([-0-9.E]+)$/\1 \2/p' | tail -1 ;;
  gaze)    # moves the injected gaze to a tap position without pinching anything in the room.
           # needed because the first tap after the gaze changes target repeats the previous press.
    "$0" dbg deaf on; sleep 0.2
    "$0" tap "$1" "$2"; sleep 0.5
    "$0" dbg deaf off; sleep 0.2 ;;
  park)    # rests the injected gaze on the panel's line of text, where a repeated press does nothing
    read -r _ x y <<<"$("$0" aims | grep '^status ')"
    [ -n "$x" ] || { echo "panel not found"; exit 1; }
    in_view "$x" "$y" || { echo "the panel's text is outside the emulator's view"; exit 1; }
    "$0" gaze "$x" "$y" ;;
  press)   # pinches a panel button with a real pinch and says whether the button took it
    "$0" park >/dev/null || true
    for try in 1 2 3; do
      read -r _ x y <<<"$("$0" aims | grep "^$1 ")"
      [ -n "$x" ] || { echo "no button called $1"; exit 1; }
      in_view "$x" "$y" || { echo "  try $try: button $1 is outside the emulator's view"; sleep 1.5; continue; }
      adb logcat -c
      "$0" tap "$x" "$y"; sleep 0.9
      if adb logcat -d -s Topple.Panel:I | grep -q "button $1[A-Za-z ]* pressed"; then
        echo "pressed $1 (try $try)$(adb logcat -d -s Topple.Panel:I | grep -q 'through something real' && echo ' through something real')"
        sleep 0.4
        "$0" park >/dev/null || true # so that a later tap on the room does not press the button again
        exit 0
      fi
      # no parking between tries: a pinch that reported the previous position will be right next time
      echo "  try $try: $(adb logcat -d -s Topple.Stage:I | grep -E 'pinch (for the panel landed|on room)' | tail -1 | sed -E 's/.*Topple\.[A-Za-z]+: //' | cut -c1-150)"
      sleep 0.8
    done
    echo "FAILED to press $1"; exit 1 ;;
  log)     adb logcat -d | grep -E "Topple\.|FATAL EXCEPTION|AndroidRuntime: " | sed -E 's/^[0-9-]+ //; s/ +[0-9]+ +[0-9]+ [IEWD] / /' ;;
  state)   "$0" dbg state; sleep 0.5; adb logcat -d -s Topple.Stage:I | grep "state " | tail -1 | sed -E 's/.*Topple.Stage: //' ;;
  flat)    # prints "centreX centreZ side height" of the largest clear floor square near the player
    "$0" dbg flat; sleep 1.5
    adb logcat -d -s Topple.Stage:I | grep "flat FlatArea" | tail -1 \
      | sed -E 's/.*centreX=([-0-9.E]+), centreZ=([-0-9.E]+), side=([-0-9.E]+), height=([-0-9.E]+).*/\1 \2 \3 \4/'
    ;;
  shot)    pico-cli capture screenshot --spatial --size 1920x1080 --replace --out "$1" | tail -1 ;;
  *)
    sed -n '2,3p' "$0"
    ;;
esac
