#!/usr/bin/env bash
# checks with real pinches that the control panel can be pressed wherever the player is.
# the app must be running (tools/dev.sh run). moves the emulator camera and puts it back.
# usage: tools/panel-check.sh [here|bell|turned|moved|hidden|all]
set -uo pipefail
cd "$(dirname "$0")/.."
# shellcheck disable=SC1090
source "${TOPPLE_ENV:-../SpaceProgram/env.sh}"
D=tools/dev.sh
PLAN="$(mktemp -d)/plan.json"
failed=0
trap 'pico-cli capture camera reset --format plain >/dev/null 2>&1; $D dbg panel >/dev/null 2>&1; $D dbg clear >/dev/null 2>&1' EXIT

sight() { adb logcat -c; $D dbg sight; sleep 0.6; adb logcat -d -s Topple.Stage:I | sed -n -E 's/.*sight: //p' | tail -1; }
world() { adb logcat -d -s Topple.World:I | tail -1 | sed -E 's/.*Topple.World: //'; }
panel_log() { adb logcat -d -s Topple.Panel:I | sed -n -E 's/.*Topple.Panel: //p'; }

expect() { # what, text, pattern
  if grep -q -E "$3" <<<"$2"; then echo "  ok    $1"; else echo "  FAIL  $1: got '$(tail -1 <<<"$2" | cut -c1-140)'"; failed=1; fi
}

line() { # a short line of dominoes on a clear patch of floor
  read -r cx cz _ h <<<"$($D flat)"
  $D dbg clear; sleep 0.3
  $D dbg spot "$(python3 -c "print(f'{$cx-0.5},{$h+0.05},{$cz}')")"; sleep 0.4
  $D dbg spot "$(python3 -c "print(f'{$cx+0.3},{$h+0.05},{$cz}')")"; sleep 0.6
}

camera() { # one camera step, as json
  echo "{\"version\":1,\"sourceText\":\"panel check\",\"steps\":[$1]}" > "$PLAN"
  pico-cli capture camera move --intent-json "@$PLAN" --format plain >/dev/null 2>&1
  sleep 2.5 # the panel waits a moment before it follows the player
}

buttons() { # presses all four buttons and checks what each one did
  expect "the panel is in view with nothing real in front of it" "$(sight)" "reachable=true hidden=0.00 inView=true"
  line
  expect "pinch on Undo takes back a spot" "$($D press Undo; $D state)" "state EMPTY"
  line
  expect "pinch on Go starts the run" "$($D press Go; sleep 3; world)" "settled: [0-9]+ of [0-9]+ fell"
  expect "pinch on Reset stands them up again" "$($D press Reset; $D state)" "state READY: all [0-9]+ standing as placed"
  expect "pinch on Go runs it again" "$($D press Go; sleep 3; world)" "settled: [0-9]+ of [0-9]+ fell"
  expect "pinch on Clear right after a run removes everything" "$($D press Clear; $D state)" "state EMPTY"
}

bell() { # the Bell button, then a pinch on a flat spot in view, must stand the bell there
  echo "placing the bell by hand"
  $D dbg clear; sleep 0.3
  adb logcat -c; $D dbg look; sleep 0.6
  spot="$(adb logcat -d -s Topple.Stage:I | sed -n -E 's/.*look Vec3\(x=([-0-9.E]+), y=([-0-9.E]+), z=([-0-9.E]+)\).*/\1,\2,\3/p' | tail -1)"
  [ -n "$spot" ] || { echo "  FAIL  no flat spot in view to stand the bell on (look at the floor or a table)"; failed=1; return; }
  $D press Bell >/dev/null
  read -r x y <<<"$($D aim "$spot")"
  $D gaze "$x" "$y"
  adb logcat -c
  $D tap "$x" "$y"; sleep 0.9
  expect "pinch on Bell, then on the floor, stands the bell there" "$(adb logcat -d -s Topple.World:I)" "bell at"
  $D park >/dev/null
  $D dbg clear
}

here() { echo "from where the camera is now"; buttons; }

turned() {
  echo "after turning a quarter turn to the right"
  adb logcat -c
  camera '{"kind":"in-place","horizontalDegrees":90,"verticalDegrees":0,"durationMs":600}'
  expect "the panel followed the player" "$(panel_log)" "the player had left it behind"
  buttons
  pico-cli capture camera reset --format plain >/dev/null 2>&1; sleep 2.5
}

moved() {
  echo "after walking 1.2 m to the right and 0.8 m forward"
  camera '{"kind":"move","direction":"right","distanceMeters":1.2},{"kind":"move","direction":"forward","distanceMeters":0.8}'
  buttons
  pico-cli capture camera reset --format plain >/dev/null 2>&1; sleep 2.5
}

hidden() {
  echo "with the panel pushed behind the nearest wall or furniture"
  adb logcat -c
  $D dbg hide loose; sleep 1.5
  expect "left alone, it comes back out by itself" "$(panel_log)" "something real was in front of it"
  expect "and can be reached again" "$(sight)" "reachable=true"
  $D dbg hide; sleep 0.5
  expect "held there, none of it can be reached" "$(sight)" "hidden=1.00"
  line
  out="$($D press Clear; world; $D state)"
  expect "a pinch aimed at it is not taken for a domino spot" "$out" "try 1: pinch for the panel landed on"
  expect "that pinch brings the panel back, and Clear then works" "$out" "state EMPTY"
}

case "${1:-all}" in
  here) here ;;
  turned) turned ;;
  moved) moved ;;
  hidden) hidden ;;
  bell) bell ;;
  all) here; bell; turned; moved; hidden ;;
  *) sed -n '2,4p' "$0"; exit 1 ;;
esac
[ "$failed" = 0 ] && echo "panel check passed" || { echo "panel check FAILED"; exit 1; }
