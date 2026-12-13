#!/usr/bin/env bash
# checks the first minute with real pinches, as a new player meets it: the first challenge deals
# itself with a trail of dots to the bell, a pinch beside the bell builds the line, Go rings it,
# and the panel says what to do at every step. then the same for a player who keeps the room
# private, on the board the game brings instead. relaunches the app; leaves the room allowed.
# usage: tools/intro-check.sh [room|board|all]
set -uo pipefail
cd "$(dirname "$0")/.."
# optional: a file that puts pico-cli and adb on the PATH
ENV_FILE="${TOPPLE_ENV:-../SpaceProgram/env.sh}"
# shellcheck disable=SC1090
[ -f "$ENV_FILE" ] && source "$ENV_FILE"
D=tools/dev.sh
PLAN="$(mktemp -d)/plan.json"
failed=0
trap 'pico-cli capture camera reset --format plain >/dev/null 2>&1; $D allow-room >/dev/null 2>&1' EXIT

expect() { # what, text, pattern
  if grep -q -E "$3" <<<"$2"; then echo "  ok    $1"; else echo "  FAIL  $1: got '$(tail -1 <<<"$2" | cut -c1-170)'"; failed=1; fi
}
stage() { adb logcat -d -s Topple.Stage:I | sed -E 's/.*Topple.Stage: //'; }
world() { adb logcat -d -s Topple.World:I | sed -E 's/.*Topple.World: //'; }
status() { stage | grep "^status: " | tail -1; }

wait_for() { # pattern in the app's log, seconds
  for _ in $(seq 1 $(( $2 * 2 ))); do
    adb logcat -d | grep -q -E "$1" && return 0
    sleep 0.5
  done
  return 1
}

first_minute() { # how the panel names the ground: "the floor", "the board"
  local ground="$1"
  wait_for "intro: challenge 1" 10 || { echo "  FAIL  no challenge dealt itself"; failed=1; return; }
  sleep 1
  expect "the first challenge deals itself" "$(stage)" "intro: challenge 1, along $ground"
  expect "a trail of dots shows where the dominoes go" "$(world)" "guide trail of [0-9]+ dots"
  expect "the panel says to pinch beside the bell" "$(status)" "Pinch $ground right beside the gold bell"

  # turned well away, the panel says which way to look; turned back, it says what to do again
  echo '{"version":1,"sourceText":"intro check","steps":[{"kind":"in-place","horizontalDegrees":80,"verticalDegrees":0,"durationMs":400}]}' > "$PLAN"
  pico-cli capture camera move --intent-json "@$PLAN" --format plain >/dev/null 2>&1; sleep 1.5
  expect "turned away, the panel says where to look" "$(status)" "Look .*to your left to find the green spot and the gold bell"
  pico-cli capture camera reset --format plain >/dev/null 2>&1; sleep 2
  expect "turned back, it says what to do again" "$(status)" "Pinch $ground right beside the gold bell"

  # a real pinch on the ground just short of the bell, on the way from the start
  local line target x y
  line="$(world | grep 'challenge: ' | tail -1)"
  target="$(python3 -I - "$line" <<'PY'
import re, sys, math
m = re.search(r'start Vec3\(x=([-0-9.E]+), y=([-0-9.E]+), z=([-0-9.E]+)\).*bell Vec3\(x=([-0-9.E]+), y=([-0-9.E]+), z=([-0-9.E]+)\)', sys.argv[1])
sx, sy, sz, bx, by, bz = map(float, m.groups())
d = math.hypot(bx - sx, bz - sz)
print(f"{bx - (bx - sx) / d * 0.06},{by + 0.02},{bz - (bz - sz) / d * 0.06}")
PY
)"
  read -r x y <<<"$($D aim "$target")"
  [ -n "${x:-}" ] || { echo "  FAIL  cannot aim at $target"; failed=1; return; }
  $D gaze "$x" "$y"
  adb logcat -c
  $D tap "$x" "$y"; sleep 1.5
  expect "a pinch beside the bell builds the line" "$(world)" "spot 2 at"
  expect "the trail goes once there are dominoes" "$(world)" "guide trail hidden"
  expect "the line reaches the bell, so Go is lit" "$(stage)" "beckoning: Go"
  expect "the panel says to press Go" "$(status)" "press Go and watch them fall"

  adb logcat -c
  expect "Go can be pinched" "$($D press Go)" "pressed Go"
  wait_for "challenge stars" 10
  expect "the run rings the bell" "$(world)" "bell rang after"
  expect "with two stars or more" "$(world)" "challenge stars: [23] of 3"
  sleep 0.5
  expect "the panel says well done" "$(status)" "You did it: [0-9]+ dominoes"
  expect "Next challenge is lit" "$(stage)" "beckoning: Challenge"

  adb logcat -c
  expect "Next challenge can be pinched" "$($D press Challenge)" "pressed Challenge"
  sleep 1.5
  expect "the next challenge is dealt" "$(world)" "challenge: "
  expect "and is no longer coached" "$(status)" "Challenge 2: |to find the green spot"
}

room() {
  echo "a new player who lets the game see the room"
  $D launch >/dev/null || { echo "  FAIL  the room scan did not settle"; failed=1; return; }
  first_minute "the floor"
}

board() {
  echo "a new player who keeps the room private"
  $D launch-private >/dev/null || { echo "  FAIL  the board did not appear"; failed=1; return; }
  expect "the room is kept private" "$(stage)" "room kept private"
  first_minute "the board"
  expect "My room is offered" "$($D aims)" "^My "
  out="$(adb logcat -c; $D press My; sleep 1; $D dbg status; sleep 0.5; stage)"
  expect "and says how to allow it when Android will not ask again" "$out" "Android will not ask again"
}

case "${1:-all}" in
  room) room ;;
  board) board ;;
  all) room; board ;;
  *) sed -n '2,7p' "$0"; exit 1 ;;
esac
$D launch >/dev/null 2>&1 || true # back to an ordinary start with the room allowed
[ "$failed" = 0 ] && echo "intro check passed" || { echo "intro check FAILED"; exit 1; }
