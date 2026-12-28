#!/usr/bin/env bash
# Snow on leaves in a world from before this mod, already played with Layered Blocks. That turns old snow into its own
# kind of layers, which ask the block below for its solid shape. Foliage no longer has one.
#   tools/ci/snow.sh <the jar of Layered Blocks>
# Four starts of one world: without both mods, with Layered Blocks alone, then twice with both. Deletes run/world first.
set -euo pipefail
layered="$1"
rm -rf run/world run/mods run/config run/defaultconfigs
tools/ci/run-server.sh snow-made snow-made.log -PomitFoliage
mkdir -p run/mods
cp "$layered" run/mods/
tools/ci/run-server.sh snow-converted snow-converted.log -PomitFoliage
tools/ci/run-server.sh snow-changed snow-changed.log
tools/ci/run-server.sh snow-restarted snow-restarted.log
python3 - <<'P'
import json, re, sys
seen = {}
for start in ("made", "converted", "changed", "restarted"):
    for line in open(f"snow-{start}.log", encoding="utf-8", errors="replace"):
        found = re.search(r"\[PROBE\] snow\.(\w+) (\{.*\})", line)
        if found:
            seen[found[1]] = json.loads(found[2])
places = seen["made"]
assert len(places) == 96 and sum("_leaves/" in place for place in places) == 80, "a place is missing"
failures = 0
for when in ("made", "converted", "opened", "changed", "restarted"):
    assert seen[when].keys() == places.keys(), f"{when}: not the same places"
    for touch in ("nothing", "below", "above", "unsupported"):
        for leaves in (True, False):
            here = {place: kind for place, kind in seen[when].items() if f"/{touch}/" in place and ("_leaves/" in place) == leaves}
            # Snow whose block below is gone has to go: that shows that these layers do look at what is below them.
            expected = "snow" if when == "made" else "gone" if touch == "unsupported" and when in ("changed", "restarted") else "converted"
            wrong = {place: kind for place, kind in here.items() if kind != expected}
            print(f"{'FAIL' if wrong else 'ok  '} {when:9} touched: {touch:11} on {'leaves      ' if leaves else 'log or stone'} "
                  f"{len(here) - len(wrong)} of {len(here)} {expected}{f', such as {dict(list(wrong.items())[:2])}' if wrong else ''}")
            failures += len(wrong)
if failures:
    sys.exit(f"::error::snow in {failures} places is not as it should be")
P
