#!/usr/bin/env bash
# Synthetic timestamps/lines only test the orchestration predicates, never satisfy actual probe logs.
set -euo pipefail
source "$(dirname "$0")/players-receipts.sh"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
expect_false() {
  if "$@"; then echo "Unexpected true: $*" >&2; exit 1; fi
}
expect_true() {
  if ! "$@"; then echo "Unexpected false: $*" >&2; exit 1; fi
}
server="$tmp/players-on-server.log"
walker="$tmp/players-on-Walker.log"
watcher="$tmp/players-on-Watcher.log"
printf '%s\n' '[05:28:36] [PROBE] players {"count":2}' > "$server"
printf '%s\n' '[05:28:43] [PROBE] client.Walker {"players":2}' > "$walker"
# A measured client alone cannot complete the server gate.
expect_false players_ready_to_stop "$server"
expect_true player_ended_too_early "$server" Walker
printf '%s\n' '[05:28:41] [PROBE] COMPLETE' >> "$server"
# This was the race: COMPLETE and Walker's receipt exist; Watcher's slower clock has not written.
expect_false players_ready_to_stop "$server"
expect_false player_ended_too_early "$server" Walker
expect_true player_ended_too_early "$server" Watcher
printf '%s\n' '[05:28:44] Watcher is connected, still rendering' '[05:28:44] [PROBE] client.Watcher {"players":' > "$watcher"
expect_false players_ready_to_stop "$server"
expect_true player_ended_too_early "$server" Watcher
# Delayed actual receipt releases the gate. A missing receipt never does.
printf '%s\n' '[05:28:45] [PROBE] client.Watcher {"players":2}' >> "$watcher"
expect_true players_ready_to_stop "$server"
expect_false player_ended_too_early "$server" Watcher
# The exact role matters: another Walker record cannot substitute for a Watcher.
printf '%s\n' '[05:28:45] [PROBE] client.Walker {"players":2}' > "$watcher"
expect_false players_ready_to_stop "$server"
expect_true player_ended_too_early "$server" Watcher
echo 'Two-player receipt orchestration: delayed, missing, premature and wrong-role controls passed'
