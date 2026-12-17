#!/usr/bin/env bash
# Profile Minecraft 1.12.2 + OptiFine HD U G5 + fpsagent.jar using Java's built-in
# JDK Flight Recorder (JFR) at 1ms sampling — reproducing the video's
# "Profile -> Find the biggest -> Fix it -> Repeat" workflow!
#
# Usage:
#   ./tools/profile_jfr.sh [duration_sec] [extra -Dfpsagent.* args...]
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
DURATION="${1:-20}"
shift || true

OUT_DIR="$ROOT_DIR/profiles"
mkdir -p "$OUT_DIR"
STAMP="$(date +%Y%m%d_%H%M%S)"
JFR_FILE="$OUT_DIR/maxfps_${STAMP}.jfr"
CSV_FILE="$OUT_DIR/maxfps_${STAMP}.csv"

PRISM_DIR="${PRISM_DIR:-$HOME/.local/share/PrismLauncher}"
JFR_BIN="$PRISM_DIR/java/java-runtime-epsilon/bin/jfr"
if [[ ! -x "$JFR_BIN" ]]; then
    JFR_BIN="$(which jfr 2>/dev/null || true)"
fi

echo "[profile] Recording JFR profile for ${DURATION}s -> $JFR_FILE"
bash "$ROOT_DIR/tools/launch_direct.sh" \
    "-XX:StartFlightRecording=name=maxfps,settings=profile,filename=$JFR_FILE,dumponexit=true" \
    "-Dfpsagent.autoWorld=fpsvoid" \
    "-Dfpsagent.autoF1=true" \
    "-Dfpsagent.lockLookUp=true" \
    "-Dfpsagent.logFile=$CSV_FILE" \
    "-Dfpsagent.autoExitSec=$DURATION" \
    "$@"

if [[ -n "$JFR_BIN" && -f "$JFR_FILE" ]]; then
    echo ""
    echo "================ JFR HOT JAVA METHODS ================"
    "$JFR_BIN" view --width 120 hot-methods "$JFR_FILE" | head -n 30 || "$JFR_BIN" summary "$JFR_FILE"
    echo ""
    echo "=============== JFR HOT NATIVE METHODS ==============="
    "$JFR_BIN" view --width 120 native-methods "$JFR_FILE" | head -n 30 || true
    echo "======================================================"
    echo "[profile] Full JFR file: $JFR_FILE"
    echo "[profile] Inspect stack traces: $JFR_BIN print --events jdk.NativeMethodSample --stack-depth 10 $JFR_FILE"
fi
