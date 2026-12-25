#!/usr/bin/env bash
# Starts the server without Sable and Sable Companion. The loader has to refuse, naming Sable.
set -uo pipefail
log="$1"
mkdir -p run && echo 'eula=true' > run/eula.txt
code=0
timeout 600 gradle --no-daemon --stacktrace runServer -PomitSable < /dev/null > "$log" 2>&1 || code=$?
echo "Gradle ended with code $code"
grep -n -i -E 'sable|missing or unsupported|mandatory' "$log" | cut -c1-300 | head -40
if grep -qE 'Done \([0-9.]+s\)!' "$log"; then echo '::error::the server started without Sable'; exit 1; fi
if ! grep -qiE 'Mod ID: .sable.' "$log"; then
  tail -n 80 "$log" | cut -c1-300
  echo '::error::the loader did not name Sable'; exit 1
fi
