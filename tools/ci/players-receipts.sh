#!/usr/bin/env bash
# The server and each client have independent tick/render clocks. A completed server walk is
# not permission to disconnect its observers before both have written their measured receipts.
player_receipt_present() {
  local server_log="$1" player="$2"
  grep -qE '\[PROBE\] client\.'"$player"' \{.*\}' "${server_log%-server.log}-$player.log" 2>/dev/null
}

players_ready_to_stop() {
  local server_log="$1"
  grep -qF '[PROBE] COMPLETE' "$server_log" 2>/dev/null &&
    player_receipt_present "$server_log" Walker &&
    player_receipt_present "$server_log" Watcher
}

# Called only after the client process has ended. Keep the existing server-completion condition
# and also require this participant's own measured receipt, even after server completion.
player_ended_too_early() {
  local server_log="$1" player="$2"
  ! grep -qF '[PROBE] COMPLETE' "$server_log" 2>/dev/null ||
    ! player_receipt_present "$server_log" "$player"
}
