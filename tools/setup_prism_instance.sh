#!/usr/bin/env bash
# Create a turnkey Prism Launcher instance ("MaxFPS-1.12.2") matching the video's exact setup:
#   - Plain Vanilla 1.12.2 + OptiFine HD U G5 as a JAR mod (NO Forge, NO Fabric, NO mod loader!)
#   - Java 25 (auto-detected from PrismLauncher's java-runtime-epsilon)
#   - 8 GB RAM (-Xms4G -Xmx8G) + -javaagent:.../build/fpsagent.jar
#   - Exact optimized options.txt & optionsof.txt
#   - Pre-generated fpsvoid world ready to open immediately
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
BUILD_DIR="$ROOT_DIR/build"
AGENT_JAR="$BUILD_DIR/fpsagent.jar"
OF_MOD_JAR="$BUILD_DIR/OptiFine_1.12.2_HD_U_G5_MOD.jar"

PRISM_DIR="${PRISM_DIR:-$HOME/.local/share/PrismLauncher}"
INSTANCE_NAME="${1:-MaxFPS-1.12.2}"
INST_DIR="$PRISM_DIR/instances/$INSTANCE_NAME"
MC_DIR="$INST_DIR/minecraft"

if [[ ! -f "$AGENT_JAR" || ! -f "$OF_MOD_JAR" ]]; then
    echo "[prism] Running build.sh first to produce fpsagent.jar and OptiFine MOD jar..."
    bash "$ROOT_DIR/build.sh"
fi

if [[ ! -d "$PRISM_DIR/instances" ]]; then
    echo "ERROR: PrismLauncher instances directory not found at $PRISM_DIR/instances" >&2
    exit 1
fi

# Pick Java 25 if installed in PrismLauncher, else system java
JAVA_PATH="$PRISM_DIR/java/java-runtime-epsilon/bin/java"
if [[ ! -x "$JAVA_PATH" ]]; then
    JAVA_PATH="$(which java)"
fi

echo "[prism] Creating Prism Launcher instance: $INST_DIR"
mkdir -p "$INST_DIR/jarmods" "$INST_DIR/patches" "$MC_DIR/saves"

cp "$OF_MOD_JAR" "$INST_DIR/jarmods/OptiFine_1.12.2_HD_U_G5_MOD.jar"
cp "$ROOT_DIR/configs/options.txt" "$MC_DIR/options.txt"
cp "$ROOT_DIR/configs/optionsof.txt" "$MC_DIR/optionsof.txt"

rm -rf "$MC_DIR/saves/fpsvoid"
python3 "$ROOT_DIR/tools/generate_void_world.py" "$MC_DIR/saves/fpsvoid"

cat > "$INST_DIR/patches/custom.jarmod.optifine.json" <<'EOF'
{
    "formatVersion": 1,
    "jarMods": [
        {
            "MMC-displayname": "OptiFine 1.12.2 HD U G5",
            "MMC-filename": "OptiFine_1.12.2_HD_U_G5_MOD.jar",
            "MMC-hint": "local",
            "name": "custom.jarmod:optifine:1.12.2_HD_U_G5"
        }
    ],
    "name": "OptiFine 1.12.2 HD U G5 (Jar Mod - No Loader)",
    "uid": "custom.jarmod.optifine",
    "version": "1.12.2_HD_U_G5"
}
EOF

cat > "$INST_DIR/mmc-pack.json" <<'EOF'
{
    "components": [
        {
            "cachedName": "LWJGL 2",
            "cachedVersion": "2.9.4-nightly-20150209",
            "cachedVolatile": true,
            "dependencyOnly": true,
            "uid": "org.lwjgl",
            "version": "2.9.4-nightly-20150209"
        },
        {
            "cachedName": "Minecraft",
            "cachedRequires": [
                {
                    "suggests": "2.9.4-nightly-20150209",
                    "uid": "org.lwjgl"
                }
            ],
            "cachedVersion": "1.12.2",
            "important": true,
            "uid": "net.minecraft",
            "version": "1.12.2"
        },
        {
            "cachedName": "OptiFine 1.12.2 HD U G5 (Jar Mod - No Loader)",
            "cachedVersion": "1.12.2_HD_U_G5",
            "uid": "custom.jarmod.optifine",
            "version": "1.12.2_HD_U_G5"
        }
    ],
    "formatVersion": 1
}
EOF

JVM_ARGS="--enable-native-access=ALL-UNNAMED --add-opens=java.base/java.lang=ALL-UNNAMED --add-opens=java.base/java.util=ALL-UNNAMED --add-opens=java.base/java.nio=ALL-UNNAMED --add-opens=java.base/sun.nio.ch=ALL-UNNAMED --add-opens=java.desktop/sun.awt=ALL-UNNAMED --add-opens=java.desktop/sun.awt.X11=ALL-UNNAMED -javaagent:$AGENT_JAR"
WRAPPER_SH="$ROOT_DIR/tools/prism_wrapper.sh"
chmod +x "$WRAPPER_SH"

cat > "$INST_DIR/instance.cfg" <<EOF
[General]
AutomaticJava=false
ConfigVersion=1.3
IgnoreJavaCompatibility=true
InstanceType=OneSix
JavaPath=$JAVA_PATH
JvmArgs=$JVM_ARGS
MaxMemAlloc=8192
MinMemAlloc=4096
OverrideCommands=true
OverrideEnv=false
OverrideJavaArgs=true
OverrideJavaLocation=true
OverrideMemory=true
OverrideWindow=true
WrapperCommand=$WRAPPER_SH
MinecraftWinWidth=854
MinecraftWinHeight=480
LaunchMaximized=false
name=$INSTANCE_NAME
notes=Vanilla 1.12.2 + OptiFine HD U G5 (jar mod, no mod loader) + fpsagent (11 FPS patches). Open world 'fpsvoid' and press F1 or F3!
EOF

echo ""
echo "[prism] Instance '$INSTANCE_NAME' created successfully!"
echo "        Restart or refresh Prism Launcher, launch '$INSTANCE_NAME', open 'fpsvoid', and press F1 or F3!"
echo "        To toggle any patch in Prism Launcher, edit Instance -> Settings -> Java -> JVM arguments,"
echo "        e.g. add -Dfpsagent.handShown=false for the strict hand-every-frame mode."
