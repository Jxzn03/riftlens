#!/usr/bin/env bash
# Starts RiftLens from source (Linux/macOS).
# Usage:
#   ./riftlens-build.sh                 # build if needed and launch
#   ./riftlens-build.sh --rebuild       # rebuild dist/league-tool-modern.jar
#   ./riftlens-build.sh --no-launch     # only build
#   ./riftlens-build.sh --no-browser    # don't auto-open a browser
#   ./riftlens-build.sh --headless      # open URL in a headless browser (screenshot)
#
# Notes:
# - Requires a JDK >= 21 for the Maven build.
# - You can pin a JDK for this project without changing your global environment:
#     export RIFTLENS_JAVA_HOME=/path/to/jdk-21
# - Headless screenshot output path can be overridden via RIFTLENS_HEADLESS_OUT (default: /tmp/opencode/riftlens-headless.png)

set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")"

JAR="dist/league-tool-modern.jar"
REBUILD=0
NOLAUNCH=0
NOBROWSER=0
HEADLESS=0
APP_ARGS=()

for arg in "$@"; do
  case "$arg" in
    --rebuild) REBUILD=1 ;;
    --no-launch) NOLAUNCH=1 ;;
    --no-browser) NOBROWSER=1 ;;
    --headless) HEADLESS=1 ;;
    *) APP_ARGS+=("$arg") ;;
  esac
done

# Priority: RIFTLENS_JAVA_HOME > JAVA_HOME > derived-from-javac > PATH(java)
if [[ -n "${RIFTLENS_JAVA_HOME:-}" ]]; then
  export JAVA_HOME="$RIFTLENS_JAVA_HOME"
elif [[ -z "${JAVA_HOME:-}" ]]; then
  # If the user's PATH has a JDK javac, prefer that JDK for Maven/runtime.
  if command -v javac >/dev/null 2>&1; then
    javac_path="$(readlink -f "$(command -v javac)")"
    if [[ -n "$javac_path" ]]; then
      derived_java_home="$(cd "$(dirname "$javac_path")/.." && pwd)"
      if [[ -x "$derived_java_home/bin/java" && -x "$derived_java_home/bin/javac" ]]; then
        export JAVA_HOME="$derived_java_home"
      fi
    fi
  fi
fi

JAVA_BIN="java"
if [[ -n "${JAVA_HOME:-}" && -x "$JAVA_HOME/bin/java" ]]; then
  JAVA_BIN="$JAVA_HOME/bin/java"
fi

echo "[riftlens-build] java (runtime): $JAVA_BIN" >&2
"$JAVA_BIN" -version 2>&1 | head -n 1 | sed 's/^/[riftlens-build] /' >&2

mvn_java_version="$((./mvnw -v 2>/dev/null || true) | grep -E '^Java version:' | head -n 1)"
if [[ -n "$mvn_java_version" ]]; then
  echo "[riftlens-build] mvnw: $mvn_java_version" >&2
else
  echo "[riftlens-build] mvnw: (konnte Java-Version nicht ermitteln)" >&2
fi

open_browser() {
  local url="$1"

  if [[ "$NOBROWSER" -eq 1 ]]; then
    return 0
  fi

  # Headless mode: try playwright/chromium or chromium --headless
  if [[ "$HEADLESS" -eq 1 ]]; then
    local out="${RIFTLENS_HEADLESS_OUT:-/tmp/opencode/riftlens-headless.png}"
    if command -v playwright >/dev/null 2>&1; then
      (playwright open --timeout 10000 --device "Desktop Chrome" "$url" >/dev/null 2>&1 &)
      return 0
    fi
    if command -v chromium >/dev/null 2>&1; then
      (nohup chromium --headless=new --disable-gpu --hide-scrollbars --window-size=1366,900 --screenshot="$out" "$url" >/dev/null 2>&1 &)
      echo "[riftlens-build] Headless Screenshot: $out" >&2
      return 0
    fi
    if command -v google-chrome >/dev/null 2>&1; then
      (nohup google-chrome --headless=new --disable-gpu --hide-scrollbars --window-size=1366,900 --screenshot="$out" "$url" >/dev/null 2>&1 &)
      echo "[riftlens-build] Headless Screenshot: $out" >&2
      return 0
    fi
    # Fall back to normal flow if headless not available
  fi

  # Prefer explicit BROWSER if set.
  if [[ -n "${BROWSER:-}" ]]; then
    # shellcheck disable=SC2086
    (nohup $BROWSER "$url" >/dev/null 2>&1 &) || true
    return 0
  fi

  # Prefer Chromium/Chrome over Firefox.
  if command -v chromium >/dev/null 2>&1; then
    echo "[riftlens-build] opening in: chromium" >&2
    (nohup chromium --app="$url" >/dev/null 2>&1 &) || true
    return 0
  fi
  if command -v google-chrome >/dev/null 2>&1; then
    echo "[riftlens-build] opening in: google-chrome" >&2
    (nohup google-chrome --app="$url" >/dev/null 2>&1 &) || true
    return 0
  fi
  if command -v chromium-browser >/dev/null 2>&1; then
    echo "[riftlens-build] opening in: chromium-browser" >&2
    (nohup chromium-browser --app="$url" >/dev/null 2>&1 &) || true
    return 0
  fi

  # Fallback to Firefox.
  if command -v firefox >/dev/null 2>&1; then
    echo "[riftlens-build] opening in: firefox" >&2
    (nohup firefox --new-window "$url" >/dev/null 2>&1 &) || true
    return 0
  fi

  # Last resort: xdg-open
  if command -v xdg-open >/dev/null 2>&1; then
    echo "[riftlens-build] opening via: xdg-open" >&2
    (nohup xdg-open "$url" >/dev/null 2>&1 &) || true
    return 0
  fi

  return 1
}

if [[ "$REBUILD" -eq 1 || ! -f "$JAR" ]]; then
  echo "Baue die moderne Oberfläche ..." >&2

  # Hard check: Maven must run on Java 21+.
  mvn_java_version="$((./mvnw -v 2>/dev/null || true) | grep -E '^Java version:' | head -n 1)"
  if [[ -z "$mvn_java_version" ]]; then
    echo "ERROR: Konnte die Java-Version von Maven nicht ermitteln (./mvnw -v)." >&2
    echo "Tipp: Setze RIFTLENS_JAVA_HOME (oder JAVA_HOME) auf ein JDK >= 21." >&2
    exit 2
  fi
  if ! echo "$mvn_java_version" | grep -Eq 'Java version: (2[1-9]|[3-9][0-9])\.'; then
    echo "ERROR: Maven läuft nicht mit einem JDK >= 21." >&2
    echo "$mvn_java_version" >&2
    echo "Tipp: Setze RIFTLENS_JAVA_HOME (oder JAVA_HOME) auf ein JDK 21." >&2
    echo "Beispiel: export RIFTLENS_JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64" >&2
    exit 2
  fi

  ./mvnw -q -Pmodern -DskipTests package
  echo "Build fertig: $JAR" >&2
fi

if [[ "$NOLAUNCH" -eq 1 ]]; then
  exit 0
fi

# Run without the built-in AppWindow and open a real browser ourselves.
# This avoids issues with snap-based chromium and makes Linux dev/testing reliable.
LAUNCH_ARGS=("--no-window")
LAUNCH_ARGS+=("${APP_ARGS[@]}")

# Start the app and read its output. Once the URL line appears, auto-open a browser.
opened=0

coproc APPPROC { "$JAVA_BIN" -XX:+UseSerialGC -XX:TieredStopAtLevel=1 -Xms16m \
  -XX:MinHeapFreeRatio=10 -XX:MaxHeapFreeRatio=30 \
  -jar "$JAR" "${LAUNCH_ARGS[@]}" 2>&1; }
app_pid=$!

# Forward output and watch for the entry URL.
while IFS= read -r line <&"${APPPROC[0]}"; do
  printf '%s\n' "$line"
  if [[ $opened -eq 0 && "$line" == RiftLens:\ http* ]]; then
    url="${line#RiftLens: }"
    url="${url%% *}"
    open_browser "$url" || true
    opened=1
  fi
done

wait "$app_pid"
exit $?
