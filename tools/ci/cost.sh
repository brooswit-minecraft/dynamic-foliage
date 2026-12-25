#!/usr/bin/env bash
# What the mod costs a server with 64 moving bodies: switched off, then switched on with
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
print("=== milliseconds a tick, 64 bodies: median / 95% / mean of our own work, then of the whole level tick ===")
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
# Far above what is expected, and far below a tick's 50 ms: this catches a mistake, not a slow runner.
worst = max(runs[run, "leaves"]["handler"]["p95Ms"] for run in ("absent", "off", "on"))
assert len(runs) == 12, "a run is missing"
assert worst < 10, f"far too slow: {worst} ms"
P
for name in overlap.points bodies.touching scan.time force.time; do
  grep -qx "dynamicfoliage.$name" cost-names.txt || { echo "::error::dynamicfoliage.$name never arrived"; exit 1; }
done
