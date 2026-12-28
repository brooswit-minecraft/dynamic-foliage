#!/usr/bin/env bash
# One server and two real clients on this machine. Needs a screen, so run it under xvfb-run.
#   tools/ci/players.sh <on|absent>
set -uo pipefail
mode="$1"
source "$(dirname "$0")/players-receipts.sh"
bash "$(dirname "$0")/test-players-receipts.sh" || exit 1
extra=()
[ "$mode" = absent ] && extra=(-PomitFoliage)
gradle --no-daemon probeClasses prepareClientWalkerRun prepareClientWatcherRun || exit 1

tools/ci/run-server.sh players "players-$mode-server.log" "${extra[@]}" & server=$!
for ((s = 0; s < 300; s++)); do
  grep -qF '[PROBE] READY' "players-$mode-server.log" 2>/dev/null && break
  kill -0 "$server" 2>/dev/null || break
  sleep 1
done
clients=()
player_names=(Walker Watcher)
for player in "${player_names[@]}"; do
  mkdir -p "run-$player/config"
  printf '%s\n' onboardAccessibility:false skipMultiplayerWarning:true pauseOnLostFocus:false tutorialStep:none \
    narrator:0 renderDistance:4 simulationDistance:5 maxFps:30 graphicsMode:0 soundCategory_master:0.0 > "run-$player/options.txt"
  echo 'earlyWindowControl = false' > "run-$player/config/fml.toml"
  # Each client unpacks the same graphics libraries when it starts, so each needs a temporary folder of its own.
  mkdir -p "run-$player/tmp"
  JAVA_TOOL_OPTIONS="-Djava.io.tmpdir=$PWD/run-$player/tmp" \
    gradle --no-daemon "runClient$player" "${extra[@]}" < /dev/null > "players-$mode-$player.log" 2>&1 & clients+=($!)
done
code=0
# A client that is gone before the server has finished never comes back: tell run-server.sh, which waits for this line.
while kill -0 "$server" 2>/dev/null; do
  for index in "${!clients[@]}"; do
    client="${clients[$index]}"
    player="${player_names[$index]}"
    if ! kill -0 "$client" 2>/dev/null && player_ended_too_early "players-$mode-server.log" "$player"; then
      echo "[PROBE] FAILED $player ended too early or without its receipt" >> "players-$mode-server.log"
    fi
  done
  sleep 2
done
wait "$server" || code=$?
for ((s = 0; s < 20; s++)); do sleep 1; done
kill "${clients[@]}" 2>/dev/null
if [ "$code" -ne 0 ]; then
  for player in Walker Watcher; do
    echo "--- $player"
    grep -nE -A 12 '(ERROR|FATAL)\]|error:|What went wrong' "players-$mode-$player.log" | head -n 80 | cut -c1-300
    tail -n 25 "players-$mode-$player.log" | cut -c1-300
    head -n 60 "run-$player"/crash-reports/*.txt 2>/dev/null | cut -c1-300
  done
  exit 1
fi
grep -hE 'moved (wrongly|too quickly)' "players-$mode-server.log" | cut -c1-200
python3 - "$mode" <<'P'
import json, re, sys
mode = sys.argv[1]
seen = {}
for part in ("server", "Walker", "Watcher"):
    for line in open(f"players-{mode}-{part}.log", encoding="utf-8", errors="replace"):
        found = re.search(r"\[PROBE\] (\S+) (\{.*\})", line)
        if found:
            seen[found[1]] = json.loads(found[2])
            print(found[1], found[2])
missing = {"players", "client.Walker", "client.Watcher"} - seen.keys()
assert not missing, f"missing required probe receipts: {sorted(missing)}"
server, walker, watcher = seen["players"], seen["client.Walker"], seen["client.Watcher"]
assert server["count"] == 2 and walker["players"] == 2 and watcher["players"] == 2, "both players have to be there"
passes = mode == "on"
# Through the leaves and up to the stone at x = 16, or stopped by the leaves at x = 6.
wall = 15.7 if passes else 5.7
for view in (server["furthestX"], server["endX"], walker["walkerFurthestX"], walker["walkerEndX"], watcher["walkerEndX"]):
    assert wall - 0.2 < view < wall + 0.05, f"the walker got to {view}"
# The game smooths how others move, with or without this mod: on a slow machine an onlooker's picture of somebody
# still walking can run a little ahead and come back (5.833 at most so far). The block's face is at wall + 0.3, and the
# middle of the walker has to stay short of it.
assert wall - 0.2 < watcher["walkerFurthestX"] < wall + 0.3, f"the onlooker saw the walker at {watcher['walkerFurthestX']}"
assert walker["leavesSolid"] != passes and watcher["leavesSolid"] != passes, "a client sees the leaves differently"
assert walker["pulledBack"] == 0, "the server pulled the walker back"
P
