#!/usr/bin/env bash
# Launch plain Vanilla Minecraft 1.12.2 + extracted OptiFine HD U G5 + fpsagent.jar
# directly on Java 25 (zero mod loader, zero launcher overhead).
#
# Examples:
#   ./tools/launch_direct.sh
#   ./tools/launch_direct.sh -Dfpsagent.autoWorld=fpsvoid -Dfpsagent.autoF1=true -Dfpsagent.lockLookUp=true
#   ./tools/launch_direct.sh -Dfpsagent.handShown=false -Dfpsagent.autoF3=true
#   ./tools/launch_direct.sh -Dfpsagent.all=false   # Vanilla baseline (all 11 patches OFF)
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
BUILD_DIR="$ROOT_DIR/build"
AGENT_JAR="$BUILD_DIR/fpsagent.jar"
MERGED_JAR="$BUILD_DIR/minecraft-1.12.2-optifine-merged.jar"
GAME_DIR="${MAXFPS_GAME_DIR:-$BUILD_DIR/game_dir}"
NATIVES_DIR="$BUILD_DIR/natives"

PRISM_DIR="${PRISM_DIR:-$HOME/.local/share/PrismLauncher}"
PRISM_LIBS="$PRISM_DIR/libraries"
PRISM_META="$PRISM_DIR/meta/net.minecraft/1.12.2.json"
PRISM_ASSETS="$PRISM_DIR/assets"

# Build automatically if fpsagent.jar or merged jar is missing
if [[ ! -f "$AGENT_JAR" || ! -f "$MERGED_JAR" ]]; then
    echo "[launch] Missing build artifacts; running build.sh first..."
    bash "$ROOT_DIR/build.sh"
fi

# Pick Java 25 (PrismLauncher's java-runtime-epsilon) if present, else system java
JAVA_BIN="${MAXFPS_JAVA:-}"
if [[ -z "$JAVA_BIN" ]]; then
    if [[ -x "$PRISM_DIR/java/java-runtime-epsilon/bin/java" ]]; then
        JAVA_BIN="$PRISM_DIR/java/java-runtime-epsilon/bin/java"
    elif [[ -x "/usr/lib/jvm/java-25-openjdk/bin/java" ]]; then
        JAVA_BIN="/usr/lib/jvm/java-25-openjdk/bin/java"
    elif [[ -x "/usr/lib/jvm/java-21-openjdk/bin/java" ]]; then
        JAVA_BIN="/usr/lib/jvm/java-21-openjdk/bin/java"
    else
        JAVA_BIN="$(which java)"
    fi
fi

# Extract LWJGL 2 Linux natives once
if [[ ! -f "$NATIVES_DIR/liblwjgl64.so" ]]; then
    mkdir -p "$NATIVES_DIR"
    NATIVES_JAR="$PRISM_LIBS/org/lwjgl/lwjgl/lwjgl-platform/2.9.4-nightly-20150209/lwjgl-platform-2.9.4-nightly-20150209-natives-linux.jar"
    if [[ ! -f "$NATIVES_JAR" ]]; then
        echo "ERROR: Could not find LWJGL 2 Linux natives jar at $NATIVES_JAR" >&2
        exit 1
    fi
    (cd "$NATIVES_DIR" && jar xf "$NATIVES_JAR" && rm -rf META-INF)
    # Also extract jinput Linux natives if present
    JINPUT_NATIVES="$PRISM_LIBS/net/java/jinput/jinput-platform/2.0.5/jinput-platform-2.0.5-natives-linux.jar"
    if [[ -f "$JINPUT_NATIVES" ]]; then
        (cd "$NATIVES_DIR" && jar xf "$JINPUT_NATIVES" && rm -rf META-INF)
    fi
fi

# Initialize isolated game_dir with optimized configs & fpsvoid save (without clobbering existing unless requested)
mkdir -p "$GAME_DIR/saves"
if [[ ! -f "$GAME_DIR/options.txt" || "${MAXFPS_RESET_CONFIGS:-0}" == "1" ]]; then
    cp "$ROOT_DIR/configs/options.txt" "$GAME_DIR/options.txt"
fi
if [[ ! -f "$GAME_DIR/optionsof.txt" || "${MAXFPS_RESET_CONFIGS:-0}" == "1" ]]; then
    cp "$ROOT_DIR/configs/optionsof.txt" "$GAME_DIR/optionsof.txt"
fi
if [[ ! -d "$GAME_DIR/saves/fpsvoid" || "${MAXFPS_RESET_WORLD:-0}" == "1" ]]; then
    rm -rf "$GAME_DIR/saves/fpsvoid"
    python3 "$ROOT_DIR/tools/generate_void_world.py" "$GAME_DIR/saves/fpsvoid" >/dev/null
fi

# Build exact 1.12.2 classpath from PrismLauncher metadata
CLASSPATH="$(python3 - "$PRISM_META" "$PRISM_LIBS" "$MERGED_JAR" <<'PYEOF'
import json, os, sys
meta_path, libs_dir, merged_jar = sys.argv[1:4]
entries = [merged_jar]
d = json.load(open(meta_path))
for lib in d.get("libraries", []):
    name = lib.get("name", "")
    parts = name.split(":")
    if len(parts) < 3:
        continue
    # Skip OSX/Windows-only rules
    rules = lib.get("rules")
    if rules:
        allowed = False
        for r in rules:
            os_req = r.get("os", {}).get("name")
            if r.get("action") == "allow":
                if os_req is None or os_req == "linux":
                    allowed = True
            elif r.get("action") == "disallow":
                if os_req == "linux":
                    allowed = False
        if not allowed:
            continue
    g, a, v = parts[0].replace(".", "/"), parts[1], parts[2]
    p = os.path.join(libs_dir, g, a, v, f"{a}-{v}.jar")
    if os.path.exists(p):
        entries.append(p)

# LWJGL 2 jars
for rel in [
    "org/lwjgl/lwjgl/lwjgl/2.9.4-nightly-20150209/lwjgl-2.9.4-nightly-20150209.jar",
    "org/lwjgl/lwjgl/lwjgl_util/2.9.4-nightly-20150209/lwjgl_util-2.9.4-nightly-20150209.jar",
]:
    p = os.path.join(libs_dir, rel)
    if os.path.exists(p):
        entries.append(p)

print(":".join(entries))
PYEOF
)"

# Java 9+ module opens & LWJGL2 libjawt shim for Java 17/21/25 compatibility
EXTRA_JVM_FLAGS=()
JAVA_VER_STR="$("$JAVA_BIN" -version 2>&1 | head -n 1)"
if ! echo "$JAVA_VER_STR" | grep -qE '"1\.8\.'; then
    EXTRA_JVM_FLAGS+=(
        "--enable-native-access=ALL-UNNAMED"
        "--add-opens=java.base/java.lang=ALL-UNNAMED"
        "--add-opens=java.base/java.util=ALL-UNNAMED"
        "--add-opens=java.base/java.nio=ALL-UNNAMED"
        "--add-opens=java.base/sun.nio.ch=ALL-UNNAMED"
        "--add-opens=java.desktop/sun.awt=ALL-UNNAMED"
        "--add-opens=java.desktop/sun.awt.X11=ALL-UNNAMED"
    )
    SHIM_SO="$BUILD_DIR/jawt_shim/libjawt.so"
    REAL_JAWT="$(cd "$(dirname "$JAVA_BIN")/.." && pwd)/lib/libjawt.so"
    if [[ -f "$SHIM_SO" ]]; then
        export LD_PRELOAD="${SHIM_SO}${LD_PRELOAD:+:$LD_PRELOAD}"
        export MAXFPS_REAL_LIBJAWT="$REAL_JAWT"
    fi
fi

# Disable NVIDIA driver VSync override via env just in case
export __GL_SYNC_TO_VBLANK=0

echo "[launch] Java    : $JAVA_BIN ($JAVA_VER_STR)"
echo "[launch] GameDir : $GAME_DIR"
echo "[launch] Agent   : $AGENT_JAR"
if [[ $# -gt 0 ]]; then
    echo "[launch] Extra   : $*"
fi

cd "$GAME_DIR"
exec "$JAVA_BIN" \
    -Xms4G -Xmx8G \
    -Djava.library.path="$NATIVES_DIR" \
    -Dorg.lwjgl.opengl.Window.undecorated=false \
    "${EXTRA_JVM_FLAGS[@]}" \
    "-javaagent:$AGENT_JAR" \
    "$@" \
    -cp "$CLASSPATH" \
    net.minecraft.client.main.Main \
    --username "${MAXFPS_USERNAME:-MaxFPSBench}" \
    --version 1.12.2 \
    --gameDir "$GAME_DIR" \
    --assetsDir "$PRISM_ASSETS" \
    --assetIndex 1.12 \
    --uuid 00000000-0000-0000-0000-000000000000 \
    --accessToken 0 \
    --userType legacy \
    --versionType vanilla \
    --width 854 \
    --height 480
