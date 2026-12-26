#!/usr/bin/env bash
# What the mod costs a server with many moving bodies: switched off, then switched on with
# Sickos Observability absent, installed but off, and on (sending to a stand-in on this machine only).
set -euo pipefail

observability="$1"
settings=run/defaultconfigs/dynamicfoliage-server.toml
fresh() { rm -rf run/world run/mods run/config; mkdir -p run/defaultconfigs run/mods; rm -f "$settings"; }

fresh; echo 'enabled = false' > "$settings"
tools/ci/run-server.sh load cost-mod-off.log
fresh
tools/ci/run-server.sh load cost-absent.log
fresh; cp "$observability" run/mods/
tools/ci/run-server.sh load cost-off.log
fresh; cp "$observability" run/mods/
python3 tools/ci/local_collector.py cost-names.txt & collector=$!
trap 'kill "$collector"' EXIT
SICKOS_OBSERVABILITY_MODE=LOCAL tools/ci/run-server.sh load cost-on.log

echo '=== metric names that arrived ==='
cat cost-names.txt
python3 - <<'P'
import json, re
print("=== milliseconds a tick, median / 95% / mean of our own work, then of the whole level tick ===")
print("    64 bodies in the open and in leaves, a crowd of 132 bigger ones, and 64 with one wide, thin structure")
runs = {}
for run in ("mod-off", "absent", "off", "on"):
    for line in open(f"cost-{run}.log", encoding="utf-8", errors="replace"):
        found = re.search(r"\[PROBE\] load\.(\w+) (\{.*\})", line)
        if found:
            runs[run, found[1]] = json.loads(found[2])
for (run, part), figures in runs.items():
    own, tick = figures["handler"], figures["levelTick"]
    print(f"{run:8} {part:7} {own['medianMs']:.4f} / {own['p95Ms']:.4f} / {own['meanMs']:.4f}    "
          f"{tick['medianMs']:.3f} / {tick['p95Ms']:.3f} / {tick['meanMs']:.3f}")
print("=== the most work in any tick, from the first one on (work = points + sections, limit 16384; blocksRead, limit 32768) ===")
for (run, part), figures in runs.items():
    if run != "mod-off":
        print(f"{run:8} {part:7} slowest tick {max(figures['settlingMaxMs'], figures['handler']['maxMs']):.3f} ms, "
              f"{figures['slowedATick']} of {figures['bodies']} slowed a tick, {figures['frameChunks']} structure chunks, {figures['most']}")
        if figures["reading"]:
            print(f"{'':16} ticks that read structure blocks, [blocks, all our work in ms]: {figures['reading']}")
        most = figures["most"]
        assert most.get("work", 0) <= 16384 and most.get("blocksRead", 0) <= 32768, "more work than allowed"
for run in ("absent", "off", "on"):
    assert runs[run, "crowd"]["most"]["skipped"] > 0, "the crowd never reached the limit"
    assert runs[run, "crowd"]["slowedATick"] > 60, "the crowd is hardly slowed"
    sparse = runs[run, "sparse"]
    assert sparse["most"]["blocks"] == 1264, "the wide structure isn't known in full"
    assert sparse["slowedATick"] > 63, "somebody was left out beside the wide structure"
# Far above what is expected, and far below a tick's 50 ms: this catches a mistake, not a slow runner.
worst = max(runs[run, part]["handler"]["p95Ms"] for run in ("absent", "off", "on") for part in ("leaves", "crowd", "sparse"))
assert len(runs) == 20, "a run is missing"
assert worst < 10, f"far too slow: {worst} ms"
P
for name in overlap.points bodies.touching scan.time force.time; do
  grep -qx "dynamicfoliage.$name" cost-names.txt || { echo "::error::dynamicfoliage.$name never arrived"; exit 1; }
done
