#!/usr/bin/env bash
# Upload a signed Android App Bundle to a Google Play track with the Play
# Developer API. Uses bash, curl, jq, openssl and Python 3. The service account's
# OAuth token is minted here from its JSON key.
#
# Usage:
#   scripts/play-upload.sh [--track internal] [--status completed|draft] [--notes "text"] [--name "1.0.0 (2)"] path/to/app.aab
#   scripts/play-upload.sh --next-version-code
#
# Environment:
#   ARIA_MOBILE_STORE_TOOLS   trusted store scripts directory for official
#                             phone uploads (requires Python 3.12 or later)
#   ARIA_PLAY_SERVICE_ACCOUNT  service-account JSON key
#                              (default ~/.config/aria/play-upload/service-account.json)
#   ARIA_PLAY_PACKAGE          application id (default com.solutions5060.aria)
#
# The service account must be invited in Play Console (Users and permissions)
# with release rights for this app. The key file never leaves this machine and
# is never printed.

set -euo pipefail

PACKAGE="${ARIA_PLAY_PACKAGE:-com.solutions5060.aria}"
KEY_FILE="${ARIA_PLAY_SERVICE_ACCOUNT:-$HOME/.config/aria/play-upload/service-account.json}"
API="https://androidpublisher.googleapis.com/androidpublisher/v3/applications/$PACKAGE"
UPLOAD_API="https://androidpublisher.googleapis.com/upload/androidpublisher/v3/applications/$PACKAGE"

TRACK="internal"
STATUS="completed"
NOTES=""
NAME=""
AAB=""
MODE="upload"

while [ $# -gt 0 ]; do
  case "$1" in
    --track) TRACK="$2"; shift 2 ;;
    --status) STATUS="$2"; shift 2 ;;
    --notes) NOTES="$2"; shift 2 ;;
    --name) NAME="$2"; shift 2 ;;
    --next-version-code) MODE="next"; shift ;;
    -h|--help) sed -n 2,18p "$0"; exit 0 ;;
    -*) echo "play-upload: unknown option $1" >&2; exit 2 ;;
    *) AAB="$1"; shift ;;
  esac
done

# Enforce this at the upload boundary too. Direct uploads must pass before
# reading the service account, opening a Play edit, or sending any bytes.
if [ "$MODE" = upload ]; then
  [ -f "$AAB" ] && [[ "$AAB" == *.aab ]] || { echo "play-upload: give the path of a signed .aab" >&2; exit 2; }
  if [ "$PACKAGE" = com.solutions5060.aria ] && [[ "$TRACK" == wear:* ]]; then
    python3 "$(dirname "$0")/verify-wear-bundle.py" "$AAB"
  elif [ "$PACKAGE" = com.solutions5060.aria ]; then
    TOOLS="${ARIA_MOBILE_STORE_TOOLS:-}"
    if [[ "$TOOLS" != /* || ! -f "$TOOLS/mobile_verify.py" ]]; then
      echo "play-upload: set ARIA_MOBILE_STORE_TOOLS to verify the phone bundle before upload" >&2
      exit 1
    fi
    python3 "$TOOLS/mobile_verify.py" "$AAB"
  fi
fi

for tool in curl jq openssl; do
  command -v "$tool" >/dev/null || { echo "play-upload: $tool is required" >&2; exit 1; }
done
[ -f "$KEY_FILE" ] || {
  echo "play-upload: no service-account key at $KEY_FILE (set ARIA_PLAY_SERVICE_ACCOUNT)" >&2
  exit 1
}

b64url() { openssl base64 -A | tr '+/' '-_' | tr -d '='; }

access_token() {
  local email token_uri now header claims unsigned sig keytmp
  email=$(jq -r .client_email "$KEY_FILE")
  token_uri=$(jq -r '.token_uri // "https://oauth2.googleapis.com/token"' "$KEY_FILE")
  now=$(date +%s)
  header=$(printf '{"alg":"RS256","typ":"JWT"}' | b64url)
  claims=$(jq -cn --arg iss "$email" --arg aud "$token_uri" --argjson iat "$now" \
    '{iss:$iss, scope:"https://www.googleapis.com/auth/androidpublisher", aud:$aud, iat:$iat, exp:($iat+3000)}' | b64url)
  unsigned="$header.$claims"
  keytmp=$(mktemp)
  chmod 600 "$keytmp"
  jq -r .private_key "$KEY_FILE" > "$keytmp"
  sig=$(printf '%s' "$unsigned" | openssl dgst -sha256 -sign "$keytmp" | b64url)
  rm -f "$keytmp"
  curl -sS "$token_uri" \
    --data-urlencode grant_type=urn:ietf:params:oauth:grant-type:jwt-bearer \
    --data-urlencode "assertion=$unsigned.$sig"
}

TOKEN_RESPONSE=$(access_token || true)
TOKEN=$(jq -r '.access_token // empty' <<<"$TOKEN_RESPONSE" 2>/dev/null || true)
[ -n "$TOKEN" ] || { echo "play-upload: could not get an access token: $TOKEN_RESPONSE" >&2; exit 1; }

api() { # method url [curl args...]
  local method="$1" url="$2"; shift 2
  curl -sS --fail-with-body -X "$method" -H "Authorization: Bearer $TOKEN" "$@" "$url"
}

EDIT=$(api POST "$API/edits" -H 'Content-Type: application/json' -d '{}' | jq -r .id)
cleanup() { [ -n "${EDIT:-}" ] && api DELETE "$API/edits/$EDIT" >/dev/null 2>&1 || true; }
trap cleanup EXIT

if [ "$MODE" = "next" ]; then
  # Highest version code Play has seen, on any track or as an uploaded bundle.
  max=$( { api GET "$API/edits/$EDIT/tracks" | jq -r '.tracks[]?.releases[]?.versionCodes[]?';
           api GET "$API/edits/$EDIT/bundles" | jq -r '.bundles[]?.versionCode'; } | sort -n | tail -1)
  echo $(( ${max:-0} + 1 ))
  exit 0
fi

echo "play-upload: uploading $(basename "$AAB") to $PACKAGE ..."
VC=$(api POST "$UPLOAD_API/edits/$EDIT/bundles?uploadType=media" \
  -H 'Content-Type: application/octet-stream' --data-binary @"$AAB" | jq -r .versionCode)
[ -n "$VC" ] && [ "$VC" != "null" ] || { echo "play-upload: upload returned no version code" >&2; exit 1; }
echo "play-upload: bundle accepted as versionCode $VC"

[ -n "$NAME" ] || NAME="$VC"
[ -n "$NOTES" ] || NOTES="Build $NAME."

set_track() { # status
  jq -cn --arg track "$TRACK" --arg name "$NAME" --arg vc "$VC" --arg notes "$NOTES" --arg status "$1" \
    '{track:$track, releases:[{name:$name, versionCodes:[$vc], status:$status,
      releaseNotes:[{language:"en-US", text:$notes}]}]}' |
    api PUT "$API/edits/$EDIT/tracks/$TRACK" -H 'Content-Type: application/json' -d @- >/dev/null
}

# Preserve an existing submission when a new change conflicts with review.
commit() { api POST "$API/edits/$EDIT:commit?changesInReviewBehavior=ERROR_IF_IN_REVIEW${1:-}"; }

set_track "$STATUS"
if out=$(commit 2>&1); then
  :
elif grep -q -i 'draft app' <<<"$out"; then
  # An app that has never been published only accepts draft releases; the
  # draft then needs one "Roll out" click in Play Console.
  echo "play-upload: Play only accepts a draft release until the app's first review; saving as draft"
  set_track draft
  out=$(commit)
elif grep -q 'changesNotSentForReview' <<<"$out"; then
  # After a rejection (or with managed publishing) Play will not send an
  # API edit for review; it saves it and the review is sent from Play
  # Console (Publishing overview > Send changes for review).
  echo "play-upload: Play will not send this for review automatically; saved it, send it for review in Play Console"
  out=$(commit '&changesNotSentForReview=true')
else
  echo "$out" >&2
  exit 1
fi
EDIT=""   # committed; nothing to clean up
echo "play-upload: versionCode $VC is on the $TRACK track ($(jq -r '.id // "committed"' <<<"$out"))"
