#!/usr/bin/env bash
# Checks the --wear and --dry-run options of play-release.sh. Needs no key,
# no network and no Gradle. Every run names its track, so a release tag on
# HEAD cannot change the expected output.
set -euo pipefail
cd "$(dirname "$0")/.."

out=$(scripts/play-release.sh --wear --dry-run --track internal)
grep -q '^track=wear:internal$' <<<"$out"
grep -q '^task=:wear:bundleRelease$' <<<"$out"
grep -q '^aab=wear/build/outputs/bundle/release/wear-release.aab$' <<<"$out"
out=$(scripts/play-release.sh --dry-run --track internal)
grep -q '^track=internal$' <<<"$out"
grep -q '^task=:app:bundleRelease$' <<<"$out"
if err=$(AI=1 scripts/play-release.sh --wear --dry-run --track internal 2>&1); then
  echo "AI must be refused"
  exit 1
fi
if [ "$err" != "play-release: the watch is built without AI features; unset AI" ]; then
  echo "unexpected AI refusal: $err"
  exit 1
fi
echo ok
