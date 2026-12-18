#!/usr/bin/env bash
# One command from source to a Google Play testing track:
#   1. ask Play for the next free version code,
#   2. build aria-mobile-core and a signed release bundle with that code,
#   3. upload it to the track (internal by default).
#
# Usage:
#   scripts/play-release.sh [--wear] [--dry-run] [--track internal] [--core ../aria-mobile-core] [--skip-core] [--notes "text"]
#
# --wear builds the Wear OS bundle (:wear:bundleRelease) and uploads it to the
# matching Wear track (wear:internal, wear:alpha, wear:production). The watch
# has no AI features, so AI must be unset. --dry-run prints track, task and aab
# and exits before it needs a key or calls Play or Gradle.
#
# The track follows the tag on HEAD unless --track is given:
#   no release tag        -> internal    (team builds; testers get every cut of main)
#   v1.2.0-beta.3         -> alpha       (closed testing: the beta program)
#   v1.2.0                -> production, saved as a draft to roll out by hand
# A tag also sets versionName (v1.2.0-beta.3 -> 1.2.0-beta.3).
#
# Official phone uploads require ARIA_MOBILE_STORE_TOOLS (see README).
# --skip-core verifies and reuses a prepared store project for these inputs.
# Signing comes from keystore.properties / ARIA_KEYSTORE_* (README "Release
# signing"); if neither is set, ~/.config/aria/play-upload/keystore.properties
# is used. The Play service account is described in scripts/play-upload.sh.

set -euo pipefail
cd "$(dirname "$0")/.."

TRACK=""
CORE_DIR="../aria-mobile-core"
SKIP_CORE=0
NOTES=""
WEAR=0
DRY_RUN=0

while [ $# -gt 0 ]; do
  case "$1" in
    --track) TRACK="$2"; shift 2 ;;
    --core) CORE_DIR="$2"; shift 2 ;;
    --skip-core) SKIP_CORE=1; shift ;;
    --wear) WEAR=1; shift ;;
    --dry-run) DRY_RUN=1; shift ;;
    --notes) NOTES="$2"; shift 2 ;;
    -h|--help) sed -n 2,19p "$0"; exit 0 ;;
    *) echo "play-release: unknown option $1" >&2; exit 2 ;;
  esac
done

if [ "$WEAR" -eq 1 ] && [ -n "${AI:-}" ]; then
  echo "play-release: the watch is built without AI features; unset AI" >&2
  exit 1
fi

VERSION_NAME=$(grep -E '^ariaVersionName=' gradle.properties | cut -d= -f2)
STATUS="completed"
TAG=$(git tag --points-at HEAD | grep -E '^v[0-9]+\.[0-9]+\.[0-9]+(-beta\.[0-9]+)?$' | sort -V | tail -1 || true)
if [ -n "$TAG" ]; then
  VERSION_NAME="${TAG#v}"
  if [ -z "$TRACK" ]; then
    case "$TAG" in
      *-beta.*) TRACK="alpha" ;;
      *) TRACK="production"; STATUS="draft" ;;
    esac
  fi
fi
[ -n "$TRACK" ] || TRACK="internal"
if [ "$WEAR" -eq 1 ]; then
  TASK=":wear:bundleRelease"
  AAB="wear/build/outputs/bundle/release/wear-release.aab"
  TRACK="wear:$TRACK"
else
  TASK=":app:bundleRelease"
  AAB="app/build/outputs/bundle/release/app-release.aab"
fi
if [ "$DRY_RUN" -eq 1 ]; then
  echo "track=$TRACK"
  echo "task=$TASK"
  echo "aab=$AAB"
  exit 0
fi

SOURCE="$PWD"
SHA=$(git rev-parse --short HEAD)
SUBJECT=$(git log -1 --format=%s)
if [ "$WEAR" -eq 0 ] && [ "${ARIA_PLAY_PACKAGE:-com.solutions5060.aria}" = com.solutions5060.aria ]; then
  TOOLS="${ARIA_MOBILE_STORE_TOOLS:-}"
  if [[ "$TOOLS" != /* || ! -f "$TOOLS/mobile_package.py" || ! -f "$TOOLS/mobile_verify.py" ]]; then
    echo "play-release: set ARIA_MOBILE_STORE_TOOLS to the trusted store scripts directory. The standard project omits AI Voice." >&2
    exit 1
  fi
  args=(android --core "$CORE_DIR" --app "$PWD")
  if [ "$SKIP_CORE" -eq 1 ]; then
    args+=(--reuse)
  fi
  python3 "$TOOLS/mobile_package.py" "${args[@]}"
  cd "$TOOLS/../target/mobile-package/aria-android"
  # Preserve paths relative to the source checkout without copying secrets.
  case "${ARIA_KEYSTORE_FILE:-}" in
    ""|/*) ;;
    *) export ARIA_KEYSTORE_FILE="$SOURCE/$ARIA_KEYSTORE_FILE" ;;
  esac
  SKIP_CORE=1
fi

# Signing: fall back to the per-user upload key outside the repo.
USER_PROPS="$HOME/.config/aria/play-upload/keystore.properties"
if [ -f "$SOURCE/keystore.properties" ]; then
  USER_PROPS="$SOURCE/keystore.properties"
fi
if [ -z "${ARIA_KEYSTORE_FILE:-}" ] && [ ! -f keystore.properties ] && [ -f "$USER_PROPS" ]; then
  prop() { grep -E "^$1=" "$USER_PROPS" | head -1 | cut -d= -f2-; }
  store=$(prop storeFile)
  case "$store" in /*) ;; *) store="$(dirname "$USER_PROPS")/$store" ;; esac
  export ARIA_KEYSTORE_FILE="$store"
  ARIA_KEYSTORE_PASSWORD="$(prop storePassword)"; export ARIA_KEYSTORE_PASSWORD
  ARIA_KEY_ALIAS="$(prop keyAlias)"; export ARIA_KEY_ALIAS
  ARIA_KEY_PASSWORD="$(prop keyPassword)"; export ARIA_KEY_PASSWORD
fi
if [ -z "${ARIA_KEYSTORE_FILE:-}" ] && [ ! -f keystore.properties ]; then
  echo "play-release: no upload key (keystore.properties, ARIA_KEYSTORE_* or $USER_PROPS)" >&2
  exit 1
fi

VERSION_CODE=$("$SOURCE/scripts/play-upload.sh" --next-version-code)
echo "play-release: building $VERSION_NAME ($VERSION_CODE) from $SHA for the $TRACK track (${TAG:-no release tag})"

if [ "$SKIP_CORE" -eq 0 ]; then
  RUST_DIR="$CORE_DIR" ./build-rust.sh release
fi

./gradlew --quiet clean "$TASK" -PariaVersionCode="$VERSION_CODE" -PariaVersionName="$VERSION_NAME"
[ -f "$AAB" ] || { echo "play-release: no bundle at $AAB" >&2; exit 1; }
jarsigner -verify "$AAB" 2>&1 | grep "jar verified" >/dev/null || { echo "play-release: $AAB is not signed" >&2; exit 1; }

[ -n "$NOTES" ] || NOTES="Build $VERSION_NAME ($VERSION_CODE) from $SHA: $SUBJECT"
"$SOURCE/scripts/play-upload.sh" --track "$TRACK" --status "$STATUS" --name "$VERSION_NAME ($VERSION_CODE)" --notes "$NOTES" "$AAB"
