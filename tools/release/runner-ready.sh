#!/usr/bin/env bash
# Is everything here that a release build uses? CI on main runs this on the same machine as a release, and a release asks
# for that step to be green, so a missing program shows before there is a tag that can't be used again.
# Needs GH_TOKEN, the job's own token. It only reads.
set -uo pipefail

missing=()
for program in bash base64 cat cmp curl diff find git gh grep java python3 sed sha256sum tar unzip; do
  command -v "$program" > /dev/null || missing+=("$program")
done
if [ "${#missing[@]}" -gt 0 ]; then
  echo "::error::not installed on ${RUNNER_NAME:-this machine}: ${missing[*]}"
  exit 1
fi

bad=0
refuse() { echo "::error::$1"; bad=1; }

python3 -c 'import sys, tomllib' || refuse "python3 has to be 3.11 or newer, this is $(python3 -V 2>&1)"
java -version || refuse 'java does not start'
gh --version || refuse 'gh does not start'

# The machine must hold no GitHub login of its own: only the job's token, which ends with the job.
if env -u GH_TOKEN -u GITHUB_TOKEN gh auth token > /dev/null 2>&1; then
  refuse 'gh has a saved login on this machine; a build may only have the token of its own job'
fi

# The first thing the release check does with it: ask GitHub about this repository.
answer="$(gh api "repos/$GITHUB_REPOSITORY" --jq .id)" || refuse 'gh can not ask GitHub with the token of this job'
[ "$answer" = "$GITHUB_REPOSITORY_ID" ] || refuse "gh answers for repository '$answer', not $GITHUB_REPOSITORY_ID"

[ "$bad" = 0 ] && echo RELEASE_RUNNER_READY
exit "$bad"
