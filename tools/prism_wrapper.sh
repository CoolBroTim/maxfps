#!/usr/bin/env bash
# Zero-overhead Prism Launcher wrapper command for running Minecraft 1.12.2 (LWJGL 2)
# on Java 17/21/25 via our tiny libjawt.so@SUNWprivate_1.1 shim, with VSync disabled.
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SHIM_SO="$ROOT_DIR/build/jawt_shim/libjawt.so"
JAVA_BIN="${1:-}"

if [[ -n "$JAVA_BIN" && -f "$SHIM_SO" ]]; then
    JAVA_HOME_DIR="$(cd "$(dirname "$JAVA_BIN")/.." && pwd)"
    # Java 9+ places libjawt.so directly under $JAVA_HOME/lib/ (Java 8 uses jre/lib/amd64/)
    if [[ -f "$JAVA_HOME_DIR/lib/libjawt.so" ]]; then
        export LD_PRELOAD="${SHIM_SO}${LD_PRELOAD:+:$LD_PRELOAD}"
        export MAXFPS_REAL_LIBJAWT="$JAVA_HOME_DIR/lib/libjawt.so"
    fi
fi

export __GL_SYNC_TO_VBLANK=0
exec "$@"
