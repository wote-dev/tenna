#!/bin/zsh
# Assembles TennaNova.app from the SwiftPM build.
#
# This exists because the machine has the Command Line Tools but not full Xcode.
# UNUserNotificationCenter refuses to work from a bare executable — it needs a real
# bundle with a bundle identifier, and it needs to be signed (ad-hoc is enough locally).
set -euo pipefail

cd "$(dirname "$0")"

CONFIG="${1:-debug}"
APP="build/TennaNova.app"

echo "==> building ($CONFIG)"
swift build -c "$CONFIG"

BIN=".build/$CONFIG/TennaNova"
[[ -f "$BIN" ]] || { echo "no binary at $BIN"; exit 1; }

echo "==> assembling $APP"
rm -rf "$APP"
mkdir -p "$APP/Contents/MacOS" "$APP/Contents/Resources"
cp "$BIN" "$APP/Contents/MacOS/TennaNova"
cp Resources/Info.plist "$APP/Contents/Info.plist"
cp Resources/AppIcon.icns "$APP/Contents/Resources/AppIcon.icns"

# Bundle the Android SDK's universal platform-tools adb. It is used only to maintain
# the local USB reverse tunnel; it does not grant the Android app any privileges.
ADB=""
ADB_VERSION=""
typeset -a CANDIDATES
CANDIDATES=(
  "${ANDROID_SDK_ROOT:-}/platform-tools/adb"
  "${ANDROID_HOME:-}/platform-tools/adb"
  "$HOME/Library/Android/sdk/platform-tools/adb"
  "/opt/homebrew/bin/adb"
  "/usr/local/bin/adb"
)
if (( $+commands[adb] )); then CANDIDATES+=("$commands[adb]"); fi

for CANDIDATE in $CANDIDATES; do
  if [[ -n "$CANDIDATE" && -x "$CANDIDATE" ]]; then
    VERSION="$($CANDIDATE version 2>/dev/null | awk '/Version / { version=$2; sub(/-.*/, "", version); print version; exit }')"
    [[ "$VERSION" == <->.<->.<-> ]] || continue
    if [[ -z "$ADB_VERSION" ]]; then
      ADB="$CANDIDATE"; ADB_VERSION="$VERSION"
    else
      typeset -a PARTS BEST
      PARTS=( ${(s:.:)VERSION} ); BEST=( ${(s:.:)ADB_VERSION} )
      if (( PARTS[1] > BEST[1] ||
            (PARTS[1] == BEST[1] && PARTS[2] > BEST[2]) ||
            (PARTS[1] == BEST[1] && PARTS[2] == BEST[2] && PARTS[3] > BEST[3]) )); then
        ADB="$CANDIDATE"; ADB_VERSION="$VERSION"
      fi
    fi
  fi
done

if [[ -n "$ADB" ]]; then
  mkdir -p "$APP/Contents/Resources/platform-tools"
  cp "$ADB" "$APP/Contents/Resources/platform-tools/adb"
  chmod 755 "$APP/Contents/Resources/platform-tools/adb"
  echo "==> bundled adb $ADB_VERSION from $ADB"
else
  if [[ "$CONFIG" == "release" ]]; then
    echo "release build requires a bundled adb" >&2
    exit 1
  fi
  echo "warning: adb was not found; this debug build will use wireless transports only"
fi

echo "==> signing (ad-hoc)"
codesign --force --deep --sign - \
         --identifier com.tennanova.mac \
         "$APP"

# Notification Center asks Launch Services for the icon of whatever posted a card, and it
# caches that answer per bundle id. Early builds registered com.tennanova.mac before the
# icon existed, which is why mirrored notifications drew a blank tile. Unregister first so
# the stale answer goes away, then re-register the current bundle.
echo "==> registering with Launch Services"
LSREGISTER=/System/Library/Frameworks/CoreServices.framework/Frameworks/LaunchServices.framework/Support/lsregister
"$LSREGISTER" -u "$PWD/$APP" 2>/dev/null || true
"$LSREGISTER" -f "$PWD/$APP" 2>/dev/null || true

# Three separate caches hold the answer, and re-registering clears none of them.
# `usernoted` is Notification Center itself; `iconservicesagent` and `iconservicesd` are
# what it asks for a bundle's icon, and they key on the bundle id, so an icon that changed
# without the id changing keeps resolving to the old picture until they are restarted.
# All three are launchd agents and come straight back.
killall usernoted 2>/dev/null || true
killall iconservicesagent 2>/dev/null || true
killall iconservicesd 2>/dev/null || true

echo
echo "built $PWD/$APP"
echo "run it with:  open $PWD/$APP"
