#!/usr/bin/env bash
# checks with real pinches that the control panel can be pressed wherever the player is.
# the app must be running (tools/dev.sh run). moves the emulator camera and puts it back.
# usage: tools/panel-check.sh [here|bell|challenge|still|turned|moved|steppedback|through|all]
set -uo pipefail
cd "$(dirname "$0")/.."
# optional: a file that puts pico-cli and adb on the PATH
ENV_FILE="${TOPPLE_ENV:-../SpaceProgram/env.sh}"
# shellcheck disable=SC1090
[ -f "$ENV_FILE" ] && source "$ENV_FILE"
D=tools/dev.sh
PLAN="$(mktemp -d)/plan.json"
failed=0
trap 'pico-cli capture camera reset --format plain >/dev/null 2>&1; $D dbg panel >/dev/null 2>&1; $D dbg deaf off >/dev/null 2>&1; $D dbg clear >/dev/null 2>&1' EXIT

sight() { adb logcat -c; $D dbg sight; sleep 0.6; adb logcat -d -s Topple.Stage:I | sed -n -E 's/.*sight: //p' | tail -1; }
world() { adb logcat -d -s Topple.World:I | tail -1 | sed -E 's/.*Topple.World: //'; }
panel_log() { adb logcat -d -s Topple.Panel:I | sed -n -E 's/.*Topple.Panel: //p'; }

where() { sed -n -E 's/.* at (Vec3\([^)]*\)).*/\1/p' <<<"$1"; } # the panel's place, out of a sight line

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
  sleep 1 # the panel glides after the player; give it a moment to arrive
}

buttons() { # presses all four buttons and checks what each one did
  expect "the panel is in view with nothing real in front of it" "$(sight)" "reachable=true hidden=0.00 inView=true"
  line
  expect "pinch on Undo takes back a spot" "$($D press Undo; $D state)" "state EMPTY"
  line
  expect "pinch on Go starts the run" "$($D press Go; sleep 3; world)" "settled: [0-9]+ of [0-9]+ fell"
  expect "pinch on Reset stands them up again" "$($D press Reset; $D state)" "state READY.*all [0-9]+ standing as placed"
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

challenge() { # the Challenge button sets one up, Next challenge another, Free play ends it
  echo "starting and leaving a challenge by hand"
  $D dbg reset; $D dbg freeplay; sleep 0.4
  first="$({ $D press Challenge; $D state; } | tr '\n' ' ')"
  expect "pinch on Challenge sets up a challenge" "$first" "pressed Challenge.*challenge "
  expect "its start and bell cannot be cleared away" "$($D dbg clear; sleep 0.5; $D state)" ", challenge "
  second="$({ $D press Challenge; $D state; } | tr '\n' ' ')"
  expect "pinch on it again deals another" "$([ "${second##*, challenge }" != "${first##*, challenge }" ] && echo different || echo "same: $second")" "different"
  expect "pinch on Free play ends it" "$({ $D press Free; $D state; } | tr '\n' ' ')" "pressed Free.*free play"
}

here() { echo "from where the camera is now"; buttons; }

turned() {
  echo "a second after turning a quarter turn to the right"
  before="$(sight)"
  camera '{"kind":"in-place","horizontalDegrees":90,"verticalDegrees":0,"durationMs":400}'
  after="$(sight)"
  expect "the panel came along" "$([ "$(where "$before")" != "$(where "$after")" ] && echo moved || echo "stayed: $after")" "moved"
  buttons
  pico-cli capture camera reset --format plain >/dev/null 2>&1; sleep 1.5
}

moved() {
  echo "after walking 1.2 m to the right and 0.8 m forward"
  camera '{"kind":"move","direction":"right","distanceMeters":1.2},{"kind":"move","direction":"forward","distanceMeters":0.8}'
  buttons
  pico-cli capture camera reset --format plain >/dev/null 2>&1; sleep 1.5
}

steppedback() {
  echo "after stepping 2.5 m back (zooming out)"
  camera '{"kind":"move","direction":"back","distanceMeters":2.5}'
  now="$(sight)"
  metres="$(sed -n -E 's/^panel ([0-9.]+) m away.*/\1/p' <<<"$now")"
  expect "the panel came along and is no farther than 1.15 m" "$(python3 -c "print('near' if float('${metres:-9}') <= 1.16 else 'far: $metres m')")" "near"
  buttons
  pico-cli capture camera reset --format plain >/dev/null 2>&1; sleep 1.5
}

still() {
  echo "while only glancing around (8 degrees)"
  before="$(sight)"
  camera '{"kind":"in-place","horizontalDegrees":8,"verticalDegrees":0,"durationMs":300}'
  after="$(sight)"
  expect "the panel stays exactly where it is" "$([ "$(where "$before")" = "$(where "$after")" ] && echo still || echo "moved: $(where "$before") -> $(where "$after")")" "still"
  pico-cli capture camera reset --format plain >/dev/null 2>&1; sleep 1.5
}

through() {
  echo "with the panel held far out, behind whatever is in that direction"
  line
  $D dbg panel 8; sleep 0.5
  now="$(sight)"
  if ! grep -q "hidden=1.00" <<<"$now"; then
    echo "  skip  nothing real hides the panel from here ($now)"
    $D dbg panel
    return
  fi
  out="$($D press Clear; $D state)"
  expect "a pinch aimed at it lands on the wall, and still presses the button" "$out" "pressed Clear .*through something real"
  expect "the line is gone, and no domino was put on the wall" "$out" "state EMPTY"
  $D dbg panel; sleep 1.5
  expect "let go, it comes back in front of everything" "$(sight)" "reachable=true hidden=0.00 inView=true"
}

# the app now opens in its first challenge; these checks build their own lines in free play
$D dbg freeplay >/dev/null; sleep 0.4

case "${1:-all}" in
  here) here ;;
  turned) turned ;;
  moved) moved ;;
  through) through ;;
  bell) bell ;;
  steppedback) steppedback ;;
  challenge) challenge ;;
  still) still ;;
  all) here; bell; challenge; still; turned; moved; steppedback; through ;;
  *) sed -n '2,4p' "$0"; exit 1 ;;
esac
[ "$failed" = 0 ] && echo "panel check passed" || { echo "panel check FAILED"; exit 1; }
