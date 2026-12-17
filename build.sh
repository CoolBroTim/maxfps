#!/usr/bin/env bash
# Build fpsagent.jar (with shaded OW2 ASM 9), generate fpsvoid world,
# extract standalone OptiFine jar-mod (if present), and verify patched bytecode.
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
BUILD_DIR="$ROOT_DIR/build"
CLASSES_DIR="$BUILD_DIR/classes"
SHADE_DIR="$BUILD_DIR/shade"
LIBS_DIR="$BUILD_DIR/libs"
AGENT_JAR="$BUILD_DIR/fpsagent.jar"

mkdir -p "$CLASSES_DIR" "$SHADE_DIR" "$LIBS_DIR"

# --- Locate Java compiler (prefer JDK 17/21/25 with --release 8, fallback to javac 8) ---
JAVAC_BIN="$(which javac)"
JAR_BIN="$(which jar)"
JAVA_BIN="$(which java)"
JAVAC_VER="$("$JAVAC_BIN" -version 2>&1 || true)"

# --- Locate OW2 ASM 9.x jars (PrismLauncher cache first, else Maven Central) ---
ASM_VERSION=""
ASM_JAR=""
ASM_TREE_JAR=""
ASM_UTIL_JAR=""
ASM_ANALYSIS_JAR=""

find_asm() {
    local base="$HOME/.local/share/PrismLauncher/libraries/org/ow2/asm"
    if [[ -d "$base/asm" ]]; then
        local ver
        ver="$(ls "$base/asm" | grep -E '^9\.' | sort -V | tail -n 1 || true)"
        if [[ -n "$ver" && -f "$base/asm/$ver/asm-$ver.jar" && -f "$base/asm-tree/$ver/asm-tree-$ver.jar" ]]; then
            ASM_VERSION="$ver"
            ASM_JAR="$base/asm/$ver/asm-$ver.jar"
            ASM_TREE_JAR="$base/asm-tree/$ver/asm-tree-$ver.jar"
            ASM_UTIL_JAR="$base/asm-util/$ver/asm-util-$ver.jar"
            ASM_ANALYSIS_JAR="$base/asm-analysis/$ver/asm-analysis-$ver.jar"
            return 0
        fi
    fi
    return 1
}

if ! find_asm; then
    ASM_VERSION="9.7.1"
    echo "[build] Downloading OW2 ASM $ASM_VERSION from Maven Central..."
    for mod in asm asm-tree asm-util asm-analysis; do
        local_jar="$LIBS_DIR/$mod-$ASM_VERSION.jar"
        if [[ ! -f "$local_jar" ]]; then
            curl -fsSL "https://repo1.maven.org/maven2/org/ow2/asm/$mod/$ASM_VERSION/$mod-$ASM_VERSION.jar" -o "$local_jar"
        fi
    done
    ASM_JAR="$LIBS_DIR/asm-$ASM_VERSION.jar"
    ASM_TREE_JAR="$LIBS_DIR/asm-tree-$ASM_VERSION.jar"
    ASM_UTIL_JAR="$LIBS_DIR/asm-util-$ASM_VERSION.jar"
    ASM_ANALYSIS_JAR="$LIBS_DIR/asm-analysis-$ASM_VERSION.jar"
fi

echo "[build] Using javac: $JAVAC_VER"
echo "[build] Using OW2 ASM $ASM_VERSION: $ASM_JAR"

# --- Compile fpsagent sources to Java 8 bytecode (compatible with Java 8 through Java 25+) ---
rm -rf "$CLASSES_DIR"/* "$SHADE_DIR"/*
CP="$ASM_JAR:$ASM_TREE_JAR:$ASM_UTIL_JAR:$ASM_ANALYSIS_JAR"

if echo "$JAVAC_VER" | grep -qE '1\.8\.'; then
    "$JAVAC_BIN" -source 8 -target 8 -cp "$CP" -d "$CLASSES_DIR" "$ROOT_DIR"/agent/src/fpsagent/*.java
else
    "$JAVAC_BIN" --release 8 -cp "$CP" -d "$CLASSES_DIR" "$ROOT_DIR"/agent/src/fpsagent/*.java
fi

# --- Assemble self-contained shaded fpsagent.jar ---
(
    cd "$SHADE_DIR"
    "$JAR_BIN" xf "$ASM_JAR"
    "$JAR_BIN" xf "$ASM_TREE_JAR"
    rm -rf META-INF module-info.class
)
cp -r "$CLASSES_DIR"/* "$SHADE_DIR"/
rm -f "$SHADE_DIR/fpsagent/BytecodeVerifyTool.class"

cat > "$BUILD_DIR/MANIFEST.MF" <<'EOF'
Manifest-Version: 1.0
Premain-Class: fpsagent.FpsAgentMain
Can-Redefine-Classes: false
Can-Retransform-Classes: false
EOF

"$JAR_BIN" cfm "$AGENT_JAR" "$BUILD_DIR/MANIFEST.MF" -C "$SHADE_DIR" .
mkdir -p "$ROOT_DIR/releases"
cp "$AGENT_JAR" "$ROOT_DIR/releases/fpsagent.jar"
echo "[build] Built $AGENT_JAR ($(du -h "$AGENT_JAR" | cut -f1)) and updated releases/fpsagent.jar"

# --- Build tiny libjawt.so Java 17/21/25 compatibility shim for LWJGL 2 (if gcc is present) ---
if command -v gcc >/dev/null 2>&1; then
    mkdir -p "$BUILD_DIR/jawt_shim"
    gcc -shared -fPIC -O2 \
        -Wl,-soname,libjawt.so \
        -Wl,--version-script="$ROOT_DIR/tools/jawt_shim.map" \
        -o "$BUILD_DIR/jawt_shim/libjawt.so" \
        "$ROOT_DIR/tools/jawt_shim.c" -ldl
    echo "[build] Built Java 25 LWJGL2 shim: $BUILD_DIR/jawt_shim/libjawt.so"
fi

# --- Generate void world ---
python3 "$ROOT_DIR/tools/generate_void_world.py" "$BUILD_DIR/fpsvoid"

# --- Extract standalone OptiFine jar-mod & merged unsigned client jar if available ---
OF_MOD_JAR="$BUILD_DIR/OptiFine_1.12.2_HD_U_G5_MOD.jar"
MERGED_JAR="$BUILD_DIR/minecraft-1.12.2-optifine-merged.jar"
if bash "$ROOT_DIR/tools/extract_optifine.sh" "" "" "$OF_MOD_JAR" "$MERGED_JAR" 2>/dev/null; then
    :
else
    echo "[build] Note: OptiFine_1.12.2_HD_U_G5.jar not auto-detected; run tools/extract_optifine.sh manually when ready."
fi

# --- Offline bytecode verification against real Minecraft 1.12.2 + OptiFine classes ---
PRISM_META="$HOME/.local/share/PrismLauncher/meta/net.minecraft/1.12.2.json"
PRISM_LIBS="$HOME/.local/share/PrismLauncher/libraries"
if [[ -f "$MERGED_JAR" && -f "$PRISM_META" ]]; then
    echo "[build] Running ASM CheckClassAdapter verification against real 1.12.2 + OptiFine classes..."
    VERIFY_JARS=("$MERGED_JAR")
    while IFS= read -r libjar; do
        [[ -f "$libjar" ]] && VERIFY_JARS+=("$libjar")
    done < <(python3 - "$PRISM_META" "$PRISM_LIBS" <<'PYEOF'
import json, os, sys
meta_path, libs_dir = sys.argv[1:3]
d = json.load(open(meta_path))
for lib in d.get("libraries", []):
    name = lib.get("name", "")
    parts = name.split(":")
    if len(parts) < 3:
        continue
    g, a, v = parts[0].replace(".", "/"), parts[1], parts[2]
    p = os.path.join(libs_dir, g, a, v, f"{a}-{v}.jar")
    if os.path.exists(p):
        print(p)
PYEOF
    )
    # Also include LWJGL 2 jar
    LWJGL2_META="$HOME/.local/share/PrismLauncher/meta/org.lwjgl/2.9.4-nightly-20150209.json"
    for lj in \
        "$PRISM_LIBS/org/lwjgl/lwjgl/lwjgl/2.9.4-nightly-20150209/lwjgl-2.9.4-nightly-20150209.jar" \
        "$PRISM_LIBS/org/lwjgl/lwjgl/lwjgl_util/2.9.4-nightly-20150209/lwjgl_util-2.9.4-nightly-20150209.jar"; do
        [[ -f "$lj" ]] && VERIFY_JARS+=("$lj")
    done
    "$JAVA_BIN" -cp "$CLASSES_DIR:$CP" fpsagent.BytecodeVerifyTool "${VERIFY_JARS[@]}"
else
    echo "[build] Skipping offline Minecraft 1.12.2 verification (merged jar or Prism metadata not found locally)."
fi

echo "[build] Done!"
