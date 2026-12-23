#!/usr/bin/env bash
# Upload a signed Android App Bundle to a Google Play track with the Play
# Developer API. Uses bash, curl, jq, openssl and Python 3. The service account's
# OAuth token is minted here from its JSON key.
#
# Usage:
#   scripts/play-upload.sh [--track internal] [--status completed|draft] [--notes "text"] [--name "1.0.0 (2)"] path/to/app.aab
#   scripts/play-upload.sh --next-version-code
#   scripts/play-upload.sh --release-status --track production
#   scripts/play-upload.sh --audit-version 47   # inspect all tracks in a discarded edit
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
# Query status before any upload handling. A status check can never open an
# edit, even if a bundle or upload options are accidentally supplied.
if [ "$#" -eq 3 ] && [ "$1" = --track ] && [ "$3" = --release-status ]; then
  set -- --release-status --track "$2"
fi
if [ "${1:-}" = --audit-version ]; then
  if [ "$#" -ne 2 ] || ! [[ "$2" =~ ^[1-9][0-9]{0,9}$ ]] || [ "$2" -gt 2100000000 ]; then
    echo "usage: scripts/play-upload.sh --audit-version VERSION_CODE" >&2
    exit 2
  fi
  AUDIT_CODE="$2"
  shift 2
  MODE="audit"
elif [ "${1:-}" = --release-status ]; then
  if [ "$#" -ne 3 ] || [ "$2" != --track ] || [ -z "$3" ] || [[ "$3" == */* || "$3" == -* || "$3" == . || "$3" == .. ]]; then
    echo "usage: scripts/play-upload.sh --release-status --track TRACK" >&2
    exit 2
  fi
  TRACK="$3"
  shift 3
  MODE="read"
else
  MODE="upload"
fi

while [ $# -gt 0 ]; do
  case "$1" in
    --track) TRACK="$2"; shift 2 ;;
    --status) STATUS="$2"; shift 2 ;;
    --notes) NOTES="$2"; shift 2 ;;
    --name) NAME="$2"; shift 2 ;;
    --next-version-code) MODE="next"; shift ;;
    -h|--help) sed -n 2,20p "$0"; exit 0 ;;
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
[ -n "$TOKEN" ] || { echo "play-upload: could not get an access token" >&2; exit 1; }

api() { # method url [curl args...]
  local method="$1" url="$2"; shift 2
  curl -sS --fail-with-body -X "$method" -H "Authorization: Bearer $TOKEN" "$@" "$url"
}

# Empty Play tracks can return HTTP 204 instead of a JSON object. Require a
# complete transfer and an explicit status before reporting an empty track.
release_summary() {
  local data body status result=0
  data=$(api GET "$API/tracks/$1/releases" --write-out $'\n%{http_code}') || result=$?
  [[ "$data" = *$'\n'* ]] || return 1
  status="${data##*$'\n'}"
  body="${data%$'\n'*}"
  if [ "$result" -ne 0 ]; then
    # Keep the API error for the audit's quota check.
    printf '%s' "$body"
    return "$result"
  fi
  case "$status" in
    204) [ -z "$body" ] && printf '{}' ;;
    200) [[ "$body" =~ [^[:space:]] ]] && printf '%s' "$body" ;;
    *) return 1 ;;
  esac
}

if [ "$MODE" = read ]; then
  # Edits show rollout configuration. Release summaries describe review and
  # publication and can include an older live version beside a pending one.
  track_path=$(jq -nr --arg track "$TRACK" '$track | @uri')
  response=$(release_summary "$track_path") || {
    echo "play-upload: could not read release status for $TRACK" >&2
    exit 1
  }
  jq -er --arg track "$TRACK" '
    if type != "object" or has("error") or ((.releases // []) | type) != "array" then
      error("invalid release summary")
    elif (.releases | length) == 0 then
      "No releases listed for \($track)."
    else
      .releases[] |
      if .track != $track then error("unexpected release track") else . end |
      (.releaseLifecycleState // "UNSPECIFIED" | ltrimstr("RELEASE_LIFECYCLE_STATE_")) as $state |
      [ .track, .releaseName, ([.activeArtifacts[]?.versionCode] | join(",")), $state,
        (if $state == "NOT_SENT_FOR_REVIEW" then "Open Publishing overview and send changes for review."
         elif $state == "APPROVED_NOT_PUBLISHED" then "Approved. Publication is pending."
         else empty end)
      ] | @tsv
    end' <<<"$response"
  exit 0
fi

EDIT=$(api POST "$API/edits" -H 'Content-Type: application/json' -d '{}' | jq -r .id)
cleanup() { [ -n "${EDIT:-}" ] && api DELETE "$API/edits/$EDIT" >/dev/null 2>&1 || true; }
trap cleanup EXIT

if [ "$MODE" = audit ]; then
  # List every existing track, including custom tests. End the edit before
  # requesting release summaries, which use the publication API outside edits.
  tracks=$(api GET "$API/edits/$EDIT/tracks" | jq -ce '
    .tracks | select(type == "array" and length > 0) |
    select(all(.[];
      (.track | type == "string" and length > 0 and (test("[[:cntrl:]/]") | not) and . != "." and . != "..") and
      ((.releases // []) | type == "array") and
      all(.releases[]?; (.status | type == "string" and test("^[a-zA-Z]+$")) and
          ((.versionCodes // []) | type == "array") and
          all(.versionCodes[]?; tostring | test("^[0-9]+$"))))) |
    select(length == (map(.track) | unique | length)) | sort_by(.track)') || {
    echo "play-upload: incomplete track inventory" >&2
    exit 1
  }
  api DELETE "$API/edits/$EDIT" >/dev/null
  EDIT=""
  found=0
  incomplete=0
  quota=0
  while IFS= read -r row; do
    track=$(jq -r .track <<<"$row")
    path=$(jq -r '.track | @uri' <<<"$row")
    configured=$(jq -r '[.releases[]? | "\(.status)=\([.versionCodes[]?] | join(","))"] | join(" ")' <<<"$row")
    if jq -e --arg code "$AUDIT_CODE" 'any(.releases[]?.versionCodes[]?; tostring == $code)' <<<"$row" >/dev/null; then
      found=1
    fi
    # A completed rollout may have been rejected. Conversely an earlier
    # version can still be published beside the configured replacement.
    if [ "$quota" -eq 1 ] || ! response=$(release_summary "$path"); then
      # Avoid spending time and additional requests on a known quota failure.
      if jq -e '(.error.code == 429) or ((.error.message // "") | test("quota|rate limit"; "i"))' <<<"${response:-}" >/dev/null 2>&1; then
        quota=1
      fi
      printf '%s\t%s\tUNKNOWN\n' "$track" "${configured:--}"
      incomplete=1
      continue
    fi
    # The endpoint returns at most 20 releases. A full page may hide a match.
    if ! published=$(jq -ce --arg track "$track" '
      select(type == "object" and (has("error") | not)) |
      (.releases // []) | select(type == "array" and length < 20) |
      select(all(.[]; .track == $track and
        (.releaseLifecycleState | type == "string" and test("^[A-Z_]+$") and (endswith("UNSPECIFIED") | not)) and
        ((.activeArtifacts // []) | type == "array") and
        all(.activeArtifacts[]?; .versionCode | tostring | test("^[0-9]+$"))))' <<<"$response"); then
      printf '%s\t%s\tUNKNOWN\n' "$track" "${configured:--}"
      incomplete=1
      continue
    fi
    if jq -e --arg code "$AUDIT_CODE" 'any(.[].activeArtifacts[]?; (.versionCode | tostring) == $code)' <<<"$published" >/dev/null; then
      found=1
    fi
    states=$(jq -r '[.[] | "\(.releaseLifecycleState | ltrimstr("RELEASE_LIFECYCLE_STATE_"))=\([.activeArtifacts[]?.versionCode] | join(","))"] | join(" ")' <<<"$published")
    printf '%s\t%s\t%s\n' "$track" "${configured:--}" "${states:--}"
  done < <(jq -c '.[]' <<<"$tracks")
  if [ "$quota" -eq 1 ]; then
    echo "play-upload: Google Play API quota reached. Retry after it resets." >&2
  fi
  if [ "$incomplete" -eq 1 ]; then
    echo "play-upload: incomplete release summary. Check the affected tracks in Play Console." >&2
    exit 1
  fi
  if [ "$found" -eq 1 ]; then
    echo "play-upload: version $AUDIT_CODE is still listed on at least one track." >&2
    exit 3
  fi
  echo "play-upload: version $AUDIT_CODE was absent from all checked tracks."
  exit 0
fi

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
next_step=""
if out=$(commit 2>&1); then
  :
elif grep -qi 'draft app' <<<"$out"; then
  # A first release may need to be saved as a draft.
  set_track draft
  out=$(commit)
  STATUS=draft
elif grep -Fq 'Changes cannot be sent for review automatically' <<<"$out" &&
     grep -Fq 'changesNotSentForReview to true' <<<"$out"; then
  # Play requires explicit submission after a rejection. Keep the same
  # review protection on the retry. Report success only after it returns.
  if ! out=$(commit '&changesNotSentForReview=true' 2>&1); then
    echo "$out" >&2
    exit 1
  fi
  next_step="Not sent for review. In Play Console, open Publishing overview and select Send changes for review."
else
  echo "$out" >&2
  exit 1
fi
if ! jq -e --arg id "$EDIT" '.id == $id' <<<"$out" >/dev/null; then
  echo "play-upload: could not verify commit response. Check Play Console before retrying." >&2
  exit 1
fi
EDIT=""   # committed; nothing to clean up
echo "play-upload: saved versionCode $VC on $TRACK"
if [ "$STATUS" = draft ]; then
  echo "play-upload: draft saved. Complete the rollout in Play Console."
elif [ -n "$next_step" ]; then
  echo "play-upload: $next_step"
fi
echo "play-upload: check review and publication with scripts/play-upload.sh --release-status --track $TRACK"
