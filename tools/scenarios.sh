#!/usr/bin/env bash
# scripted runs on a clear patch of floor. each prints the settled line.
# usage: tools/scenarios.sh [corner|hairpin|zigzag|curve|cross|bell|bellmiss|bellmid|challenges|all]
set -euo pipefail
HERE="$(cd "$(dirname "$0")/.." && pwd)"
D="$HERE/tools/dev.sh"
# optional: a file that puts pico-cli and adb on the PATH
ENV_FILE="${TOPPLE_ENV:-$HERE/../SpaceProgram/env.sh}"
# shellcheck disable=SC1090
[ -f "$ENV_FILE" ] && source "$ENV_FILE"

read -r CX CZ SIDE H <<<"$("$D" flat)"
[ -n "${CX:-}" ] || { echo "no clear floor found" >&2; exit 1; }
echo "clear floor: centre ($CX, $CZ) side $SIDE m at height $H"

# pt <dx> <dz> -> "x,y,z" relative to the centre of the clear patch, a bit above the floor
pt() { awk -v cx="$CX" -v cz="$CZ" -v h="$H" -v dx="$1" -v dz="$2" 'BEGIN { printf "%.3f,%.3f,%.3f", cx+dx, h+0.2, cz+dz }'; }

run() { # run <name> ; expects the line to be built already
  sleep 3
  echo "  before go: $("$D" state | cut -c1-120)"
  "$D" dbg go
  for _ in $(seq 1 40); do
    sleep 0.5
    if adb logcat -d -s Topple.World:I | grep -q "settled:"; then break; fi
  done
  echo "  $1: $(adb logcat -d -s Topple.World:I | grep -E "go:|settled:" | tail -2 | sed -E 's/.*Topple.World: //' | tr '\n' ' ')"
}

fresh() { "$D" dbg reset; "$D" dbg freeplay; "$D" dbg clear; sleep 0.5; adb logcat -c; }

spots() { for p in "$@"; do "$D" dbg spot "$p"; sleep 0.4; done; }

corner()  { fresh; spots "$(pt -0.7 -0.6)" "$(pt 0.5 -0.6)" "$(pt 0.5 0.6)"; run corner; }
hairpin() { fresh; spots "$(pt -0.7 -0.3)" "$(pt 0.6 -0.3)" "$(pt -0.6 0.3)"; run hairpin; }
zigzag()  { fresh; spots "$(pt -0.8 -0.6)" "$(pt -0.3 0.5)" "$(pt 0.1 -0.5)" "$(pt 0.5 0.5)" "$(pt 0.8 -0.4)"; run zigzag; }
curve()   {
  fresh
  local pts=""
  for i in $(seq 0 24); do
    pts="$pts$(awk -v i="$i" 'BEGIN { t=i/24; printf "%.3f %.3f", -0.8+1.6*t, 0.45*sin(6.2832*t) }' | { read -r dx dz; pt "$dx" "$dz"; });"
  done
  "$D" dbg curve "${pts%;}"
  run curve
}

# a line that ends at the bell: the last domino must ring it, and the ring must be heard.
# run twice: the second ring used to be silent
bell()    {
  for round in first second; do
    fresh; spots "$(pt -0.6 0.0)" "$(pt 0.4 0.0)"; "$D" dbg bell "$(pt 0.48 0.0)"; run "bell ($round)"
    echo "  bell ($round): $(adb logcat -d -s Topple.World:I | grep -E "bell rang" | sed -E 's/.*Topple.World: //' | tr '\n' ' ' | cut -c1-170)"
  done
}

# a bell away from the line: everything falls and the bell must stay silent
bellmiss() {
  fresh; spots "$(pt -0.6 0.0)" "$(pt 0.4 0.0)"; "$D" dbg bell "$(pt 0.4 0.6)"; run bellmiss
  echo "  bellmiss: rang $(adb logcat -d -s Topple.World:I | grep -c "bell rang") times"
}

# a bell in the middle of the line: the run rings it and may stop there, which is still a win
bellmid() {
  fresh; spots "$(pt -0.6 0.0)" "$(pt 0.6 0.0)"; "$D" dbg bell "$(pt 0.0 0.0)"; run bellmid
  echo "  bellmid: $(adb logcat -d -s Topple.World:I | grep -E "bell rang|stopped at" | sed -E 's/.*Topple.World: //' | tr '\n' ' ' | cut -c1-170)"
}

# every challenge the room offers from where the camera is: a line of dominoes from its start
# to its bell, by its corner where it has one, must ring the bell and leave none standing
# (2 of 3 stars: the third is for a longer run than the shortest)
challenges() {
  "$D" dbg reset; "$D" dbg freeplay; sleep 0.5
  for n in 1 2 3 4 5 6; do
    adb logcat -c
    "$D" dbg challenge; sleep 1
    line="$(adb logcat -d -s Topple.World:I | grep "challenge: " | tail -1)"
    [ -n "$line" ] || { echo "  challenge $n: none offered"; break; }
    title="$(sed -E 's/.*challenge: (.*), start Vec3.*/\1/' <<<"$line")"
    start="$(sed -E 's/.*start Vec3\(x=([-0-9.E]+), y=([-0-9.E]+), z=([-0-9.E]+)\).*/\1,\2,\3/' <<<"$line")"
    bell="$(sed -E 's/.*bell Vec3\(x=([-0-9.E]+), y=([-0-9.E]+), z=([-0-9.E]+)\).*/\1,\2,\3/' <<<"$line")"
    [ "${seen:-}" = "$start $bell" ] && break # the deck has come round again
    [ "$n" = 1 ] && seen="$start $bell"
    via="$(sed -E 's/.*via \[([^]]*)\].*/\1/' <<<"$line")"
    "$D" dbg curve "$start;${via:+$via;}$bell"
    run "challenge $n, $title"
    echo "  challenge $n, $title: $(adb logcat -d -s Topple.World:I | grep -E "bell rang|stopped at|challenge stars" | sed -E 's/.*Topple.World: //' | tr '\n' ' ' | cut -c1-210)"
  done
  "$D" dbg reset; "$D" dbg freeplay
}

# a line that crosses itself. nothing may fall before go; the run may stop at the crossing,
# and then the app must say where
cross()   {
  fresh; spots "$(pt -0.6 -0.3)" "$(pt 0.6 -0.3)" "$(pt 0.0 0.6)" "$(pt 0.0 -0.8)"; run cross
  echo "  cross: $(adb logcat -d -s Topple.World:I | grep "stopped at" | tail -1 | sed -E 's/.*Topple.World: //')"
}

case "${1:-all}" in
  corner|hairpin|zigzag|curve|cross|bell|bellmiss|bellmid|challenges) "$1" ;;
  all) corner; hairpin; zigzag; curve; cross; bell; bellmiss; bellmid; challenges ;;
  *) sed -n '2,3p' "$0" ;;
esac
