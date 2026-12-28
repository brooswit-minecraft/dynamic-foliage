#!/usr/bin/env bash
# Starts the headless test server with one group of in-game checks, waits for them, and stops it.
#   tools/ci/run-server.sh <group> <log> [more Gradle arguments]
# Leaves the measured lines in <log>. Fails if the checks or the server itself broke down.
set -uo pipefail

group="$1"
log="$2"
shift 2
limit=1200
source "$(dirname "$0")/players-receipts.sh"

mkdir -p run
echo 'eula=true' > run/eula.txt
cat > run/server.properties <<'P'
level-type=minecraft\:flat
generate-structures=false
spawn-monsters=false
spawn-animals=true
spawn-npcs=false
difficulty=normal
online-mode=false
server-ip=127.0.0.1
view-distance=4
simulation-distance=4
max-tick-time=120000
P

rm -f server.stdin
mkfifo server.stdin
exec 3<> server.stdin
gradle --no-daemon runServer -PprobeGroup="$group" "$@" <&3 > "$log" 2>&1 &
pid=$!
result='the server ended too early'
for ((s = 0; s < limit; s += 2)); do
  # For the two-player group a failure can arrive AFTER server COMPLETE while waiting for a client.
  if [ "$group" = players ] && grep -qF '[PROBE] FAILED' "$log"; then result='the checks broke down'; break; fi
  if grep -qF '[PROBE] COMPLETE' "$log"; then
    if [ "$group" != players ] || players_ready_to_stop "$log"; then result=complete; break; fi
  fi
  if grep -qF '[PROBE] FAILED' "$log"; then result='the checks broke down'; break; fi
  if grep -qE '/FATAL\]|Mixin[A-Za-z]*(Error|Exception)' "$log"; then result='the server crashed'; break; fi
  kill -0 "$pid" 2>/dev/null || break
  sleep 2
done
if [ "$s" -ge "$limit" ]; then
  result='the checks never finished'
  if [ "$group" = players ] && grep -qF '[PROBE] COMPLETE' "$log"; then
    result='the server finished but client receipts never arrived'
  fi
fi
printf 'stop\n' >&3
exec 3>&-
code=0
( sleep 90; kill "$pid" 2>/dev/null ) &
watch=$!
wait "$pid" || code=$?
kill "$watch" 2>/dev/null
rm -f server.stdin

if [ "$result" = complete ] && [ "$code" -ne 0 ]; then result="Gradle ended with code $code"; fi
if [ "$result" = complete ] && ! grep -qF 'All dimensions are saved' "$log"; then result='the server never closed cleanly'; fi
echo "=== $group: $result ==="
if [ "$result" != complete ]; then
  echo '--- the first errors'
  grep -nE -A 25 '(ERROR|FATAL)\]|Exception|error:' "$log" | head -n 160 | cut -c1-400
  echo '--- the end'
  tail -n 60 "$log" | cut -c1-400
  echo '--- measured so far'
  grep -E '\[PROBE(-NOTE)?\]' "$log" | cut -c1-400 | tail -n 60
  echo "::error::$group: $result"
  exit 1
fi
grep -E '\[PROBE(-NOTE)?\]' "$log" | grep -vE ' (lane|structure)\.' | cut -c1-600
