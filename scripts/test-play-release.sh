#!/usr/bin/env bash
# Checks routing, bundle verification and Play release status. Needs no key,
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
python3 -B scripts/test-play-companions.py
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

# Status queries and publication outcomes use disposable signing data and
# a local curl stub. No requests reach Google, including for OAuth.
mkdir "$tmp/bin"
export ARIA_PLAY_SERVICE_ACCOUNT="$tmp/account.json" PLAY_LOG="$tmp/requests"
export PATH="$tmp/bin:$PATH"
openssl genrsa 2048 2>/dev/null | jq -Rs '{client_email:"test@example.invalid",private_key:.,token_uri:"https://example.invalid/token"}' > "$ARIA_PLAY_SERVICE_ACCOUNT"
cat > "$tmp/bin/curl" <<'SH'
#!/usr/bin/env bash
set -euo pipefail
if [ "$2" = https://example.invalid/token ]; then echo '{"access_token":"fake"}'; exit 0; fi
url=${!#}
echo "$4 $url" >> "$PLAY_LOG"
if [ "$4" = GET ] && [[ "$url" = */tracks/*/releases ]]; then
  # Curl appends --write-out after the body, including on --fail-with-body.
  if [[ " $* " = *" --write-out "* ]]; then
    code=200
    trap 'printf "\n%s" "$code"' EXIT
  fi
fi
case "$4 $url" in
  'GET '*/edits/one/tracks)
    case "${CASE:-}" in
      invalid) echo '{"tracks":[{"track":"wear:production"},{"track":"wear:production"}]}' ;;
      wrong) echo '{"tracks":[{"track":"alpha"}]}' ;;
      unavailable) echo '{"tracks":[{"track":"production"}]}' ;;
      limited|too_many) echo '{"tracks":[{"track":"internal"},{"track":"wear:production"}]}' ;;
      truncated) echo '{"tracks":[{"track":"internal"}]}' ;;
      *) echo '{"tracks":[
        {"track":"wear:production","releases":[{"status":"completed","versionCodes":["42"]}]},
        {"track":"wear:my testers","releases":[{"status":"draft","versionCodes":["47"]}]},
        {"track":"internal"}
      ]}' ;;
    esac ;;
  'GET '*/tracks/wear%3Amy%20testers/releases) echo '{"releases":[]}' ;;
  'GET '*/tracks/wear%3Aproduction/releases)
    echo '{"releases":[
      {"track":"wear:production","releaseName":"New","activeArtifacts":[{"versionCode":"42"}],"releaseLifecycleState":"RELEASE_LIFECYCLE_STATE_NOT_SENT_FOR_REVIEW"},
      {"track":"wear:production","releaseName":"Current","activeArtifacts":[{"versionCode":"31"}],"releaseLifecycleState":"RELEASE_LIFECYCLE_STATE_PUBLISHED"}
    ]}' ;;
  'GET '*/tracks/internal/releases)
    case "${CASE:-}" in
      no_content) code=204 ;;
      blank_ok) : ;;
      invalid_204) code=204; echo '{"releases":[]}' ;;
      interrupted) echo '{"releases":[]}'; exit 18 ;;
      too_many) code=429; echo '{"error":{"code":429}}'; exit 22 ;;
      limited) code=403; echo '{"error":{"code":403,"message":"Quota exceeded"}}'; exit 22 ;;
      truncated) jq -nc '{releases:[range(20) | {track:"internal",releaseLifecycleState:"PUBLISHED",activeArtifacts:[{versionCode:.}]}]}' ;;
      *) echo '{}' ;;
    esac ;;
  'GET '*/tracks/beta/releases)
    echo '{"releases":[
      {"track":"beta","releaseName":"Next","releaseLifecycleState":"RELEASE_LIFECYCLE_STATE_IN_REVIEW"},
      {"track":"beta","releaseName":"Ready","releaseLifecycleState":"RELEASE_LIFECYCLE_STATE_APPROVED_NOT_PUBLISHED"}
    ]}' ;;
  'GET '*/tracks/alpha/releases) echo '{"releases":[{"track":"production"}]}' ;;
  'GET '*/tracks/production/releases) echo '{"error":{"code":429}}'; exit 22 ;;
  'POST '*/edits) echo '{"id":"one"}' ;;
  'POST '*/edits/one/bundles\?uploadType=media) echo '{"versionCode":42}' ;;
  'PUT '*/edits/one/tracks/wear:production) cat >/dev/null; echo '{}' ;;
  'POST '*/edits/one:commit\?changesInReviewBehavior=ERROR_IF_IN_REVIEW)
    case "$CASE" in
      manual|retry_failed) echo 'Changes cannot be sent for review automatically. Please set the query parameter changesNotSentForReview to true.'; exit 22 ;;
      conflict) echo 'There are changes in review.'; exit 22 ;;
      wrong_id) echo '{"id":"other"}' ;;
      success) echo '{"id":"one"}' ;;
    esac ;;
  'POST '*/edits/one:commit\?changesInReviewBehavior=ERROR_IF_IN_REVIEW\&changesNotSentForReview=true)
    if [ "$CASE" = retry_failed ]; then echo 'Save failed'; exit 22; fi
    echo '{"id":"one"}' ;;
  'DELETE '*/edits/one) ;;
  *) echo "unexpected request" >&2; exit 3 ;;
esac
SH
chmod +x "$tmp/bin/curl"

expect_error 'usage:' scripts/play-upload.sh --release-status --track internal "$tmp/valid.aab"
expect_error 'usage:' scripts/play-upload.sh --release-status
expect_error 'usage:' scripts/play-upload.sh --release-status --track ../other
expect_error 'usage:' scripts/play-upload.sh --release-status --track --next-version-code
out=$(scripts/play-upload.sh --release-status --track wear:production)
grep -q $'wear:production\tNew\t42\tNOT_SENT_FOR_REVIEW\tOpen Publishing overview' <<<"$out"
grep -q $'wear:production\tCurrent\t31\tPUBLISHED$' <<<"$out"
out=$(scripts/play-upload.sh --release-status --track internal)
grep -q 'No releases listed for internal' <<<"$out"
out=$(scripts/play-upload.sh --track beta --release-status)
grep -q $'beta\tNext\t\tIN_REVIEW$' <<<"$out"
grep -q 'APPROVED_NOT_PUBLISHED.*Publication is pending' <<<"$out"
expect_error 'unexpected release track' scripts/play-upload.sh --release-status --track alpha
expect_error 'could not read release status' scripts/play-upload.sh --release-status --track production
[ "$(wc -l < "$PLAY_LOG")" -eq 5 ]
if grep -qv '^GET .*/tracks/.*/releases$' "$PLAY_LOG"; then exit 1; fi

# Play returns 204 for tracks that have no release summaries. An empty
# 200 or a failed download is inconclusive, even with a plausible body.
out=$(CASE=no_content scripts/play-upload.sh --release-status --track internal)
grep -q 'No releases listed for internal' <<<"$out"
out=$(CASE=no_content scripts/play-upload.sh --audit-version 99)
grep -q $'internal\t-\t-$' <<<"$out"
for failure in blank_ok invalid_204 interrupted; do
  CASE="$failure" expect_error 'could not read release status' scripts/play-upload.sh --release-status --track internal
  CASE="$failure" expect_error 'incomplete release summary' scripts/play-upload.sh --audit-version 99
done

# The audit follows all form factors and custom test tracks. A draft,
# rejected submission or older published release must all be visible.
: > "$PLAY_LOG"
expect_error 'usage:' scripts/play-upload.sh --audit-version 47 "$tmp/valid.aab"
expect_error 'usage:' scripts/play-upload.sh --audit-version -1
expect_error 'usage:' scripts/play-upload.sh --audit-version 0
expect_error 'usage:' scripts/play-upload.sh --audit-version 47 --next-version-code
expect_error 'usage:' scripts/play-upload.sh --audit-version
[ ! -s "$PLAY_LOG" ]
out=$(scripts/play-upload.sh --audit-version 99)
grep -q $'wear:production\tcompleted=42\tNOT_SENT_FOR_REVIEW=42 PUBLISHED=31$' <<<"$out"
grep -q $'wear:my testers\tdraft=47\t-$' <<<"$out"
grep -q $'internal\t-\t-$' <<<"$out"
grep -q 'version 99 was absent' <<<"$out"
for code in 31 42 47; do
  rc=0
  out=$(scripts/play-upload.sh --audit-version "$code" 2>&1) || rc=$?
  [ "$rc" -eq 3 ]
  grep -q "version $code is still listed" <<<"$out"
done
CASE=invalid expect_error 'incomplete track inventory' scripts/play-upload.sh --audit-version 47
CASE=wrong expect_error 'incomplete release summary' scripts/play-upload.sh --audit-version 47
CASE=unavailable expect_error 'incomplete release summary' scripts/play-upload.sh --audit-version 47
CASE=truncated expect_error 'incomplete release summary' scripts/play-upload.sh --audit-version 47
CASE=limited expect_error 'API quota reached' scripts/play-upload.sh --audit-version 47
CASE=too_many expect_error 'API quota reached' scripts/play-upload.sh --audit-version 47
[ "$(grep -c '^GET .*/tracks/wear%3Aproduction/releases$' "$PLAY_LOG")" -eq 4 ]
[ "$(grep -c '^POST .*/edits$' "$PLAY_LOG")" -eq 10 ]
[ "$(grep -c '^DELETE .*/edits/one$' "$PLAY_LOG")" -eq 10 ]
if grep -E 'PUT |:commit|/bundles' "$PLAY_LOG"; then exit 1; fi
: > "$PLAY_LOG"

upload=(scripts/play-upload.sh --track wear:production "$tmp/valid.aab")
out=$(CASE=manual "${upload[@]}")
grep -q 'Not sent for review' <<<"$out"
grep -q 'saved versionCode 42' <<<"$out"
grep -q 'changesInReviewBehavior=ERROR_IF_IN_REVIEW&changesNotSentForReview=true' "$PLAY_LOG"
out=$(CASE=success "${upload[@]}")
grep -q -- '--release-status --track wear:production' <<<"$out"
if grep -q 'Not sent for review' <<<"$out"; then exit 1; fi
CASE=wrong_id expect_error 'could not verify commit response' "${upload[@]}"
: > "$PLAY_LOG"
CASE=conflict expect_error 'changes in review' "${upload[@]}"
[ "$(grep -c ':commit?' "$PLAY_LOG")" -eq 1 ]
if out=$(CASE=retry_failed "${upload[@]}" 2>&1) || [[ "$out" == *"saved versionCode"* ]]; then
  echo "failed retry must not report success" >&2
  exit 1
fi
grep -q 'Save failed' <<<"$out"
echo "store checks passed"
