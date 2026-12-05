#!/usr/bin/env bash
# Checks the --wear and --dry-run options of play-release.sh. Needs no key,
# no network and no Gradle.
set -euo pipefail
cd "$(dirname "$0")/.."

out=$(scripts/play-release.sh --wear --dry-run)
grep -q '^track=wear:internal$' <<<"$out"
grep -q '^task=:wear:bundleRelease$' <<<"$out"
grep -q '^aab=wear/build/outputs/bundle/release/wear-release.aab$' <<<"$out"
out=$(scripts/play-release.sh --dry-run)
grep -q '^task=:app:bundleRelease$' <<<"$out"
if AI=1 scripts/play-release.sh --wear --dry-run 2>/dev/null; then
  echo "AI must be refused"
  exit 1
fi
echo ok
