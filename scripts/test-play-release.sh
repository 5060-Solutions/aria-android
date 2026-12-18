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

# Exercise the real scripts with disposable paths. A missing service account
# stops accepted fixtures before OAuth, even when run on a signing machine.
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
export HOME="$tmp" ARIA_PLAY_PACKAGE=com.solutions5060.aria
export ARIA_PLAY_SERVICE_ACCOUNT="$tmp/missing" ARIA_MOBILE_STORE_TOOLS=""
touch "$tmp/phone.aab"
expect_error() {
  local expected="$1" out
  shift
  if out=$("$@" 2>&1) || [[ "$out" != *"$expected"* ]]; then
    echo "expected $expected, got $out" >&2
    exit 1
  fi
}
expect_error ARIA_MOBILE_STORE_TOOLS scripts/play-release.sh --track internal
expect_error ARIA_MOBILE_STORE_TOOLS scripts/play-release.sh --skip-core
expect_error ARIA_MOBILE_STORE_TOOLS scripts/play-upload.sh "$tmp/phone.aab"

export ARIA_MOBILE_STORE_TOOLS="$tmp/store tools"
mkdir "$ARIA_MOBILE_STORE_TOOLS"
cat > "$ARIA_MOBILE_STORE_TOOLS/mobile_package.py" <<'PY'
import os, sys
assert sys.argv[1:6] == ["android", "--core", "../aria-mobile-core", "--app", os.getcwd()]
sys.exit("reuse requested" if sys.argv[6:] == ["--reuse"] else "fresh requested")
PY
cat > "$ARIA_MOBILE_STORE_TOOLS/mobile_verify.py" <<'PY'
import sys
assert sys.argv[1].endswith("phone.aab")
sys.exit("rejected phone bundle")
PY
expect_error 'fresh requested' scripts/play-release.sh --track internal
expect_error 'reuse requested' scripts/play-release.sh --skip-core
for track in internal alpha production; do
  expect_error 'rejected phone bundle' scripts/play-upload.sh --track "$track" "$tmp/phone.aab"
done
expect_error 'no service-account key' scripts/play-upload.sh --next-version-code
# Exercise the watch upload path without credentials. A signed shell can
# still launch the setup UI when the native calling library is absent.
python3 - "$tmp" <<'PY'
from pathlib import Path
import sys
from zipfile import ZipFile

def core(bits, machine):
    return (b"\x7fELF" + bytes([bits, 1]) + bytes(10) + bytes([3, 0, machine, 0])
            + b"uniffi_aria_mobile_core_fn_constructor_ariamobileengine_new\0")

arm = core(1, 40)
arm64 = core(2, 183)
for case, a, b in [("valid", arm, arm64), ("no-arm", None, arm64), ("no-arm64", arm, None),
                   ("wrong-abi", arm, arm), ("empty", arm, b""), ("other-lib", arm, arm64[:24]),
                   ("handset", arm, arm64)]:
    with ZipFile(Path(sys.argv[1]) / (case + ".aab"), "w") as bundle:
        bundle.writestr("base/manifest/AndroidManifest.xml", b"" if case == "handset" else b"android.hardware.type.watch")
        for abi, lib in [("armeabi-v7a", a), ("arm64-v8a", b)]:
            if lib is not None:
                bundle.writestr(f"base/lib/{abi}/libaria_mobile_core.so", lib)
PY
for track in wear:internal wear:alpha wear:production; do
  for bad in phone no-arm no-arm64 wrong-abi empty other-lib handset; do
    expect_error 'invalid watch bundle' scripts/play-upload.sh --track "$track" "$tmp/$bad.aab"
  done
  expect_error 'no service-account key' scripts/play-upload.sh --track "$track" "$tmp/valid.aab"
done
ARIA_PLAY_PACKAGE=com.example.app expect_error 'no service-account key' scripts/play-upload.sh "$tmp/phone.aab"
echo "store checks passed"
