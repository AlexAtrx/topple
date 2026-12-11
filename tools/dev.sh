#!/usr/bin/env bash
# dev helper: build, install, launch and drive the app in the pico emulator.
# usage: tools/dev.sh <build|test|install|launch|run|dbg|tap|drag|log|state|flat|shot> [args]
set -euo pipefail

HERE="$(cd "$(dirname "$0")/.." && pwd)"
ENV_FILE="${TOPPLE_ENV:-$HERE/../SpaceProgram/env.sh}"
# shellcheck disable=SC1090
[ -f "$ENV_FILE" ] && source "$ENV_FILE"
PKG=com.toppleroom.app
APK="$HERE/app/build/outputs/apk/debug/app-debug.apk"

cmd="${1:-help}"
[ $# -gt 0 ] && shift

case "$cmd" in
  build)   (cd "$HERE" && ./gradlew --no-daemon -q assembleDebug) ;;
  test)    (cd "$HERE" && ./gradlew --no-daemon -q testDebugUnitTest) ;;
  install) pico-cli app install "$APK" | tail -1 ;;
  launch)
    # grant the room permission up front so no dialog blocks a scripted run
    adb shell pm grant "$PKG" com.picovr.permission.SPATIAL_DATA 2>/dev/null || true
    adb shell am force-stop "$PKG"
    adb logcat -c
    pico-cli app launch "$PKG" >/dev/null
    for _ in $(seq 1 60); do
      if adb logcat -d -s Topple.Stage:I | grep -q "room ready"; then exit 0; fi
      sleep 0.5
    done
    echo "room scan did not settle within 30 s" >&2
    exit 1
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
