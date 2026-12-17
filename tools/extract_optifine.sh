#!/usr/bin/env bash
# Extract OptiFine_1.12.2_HD_U_G5.jar as:
#   1) Standalone jar-mod (OptiFine_1.12.2_HD_U_G5_MOD.jar) for Prism Launcher "Add to Minecraft.jar"
#   2) Merged unsigned client jar (minecraft-1.12.2-optifine-merged.jar) for direct CLI launch on Java 25
#      (stripping Mojang's JAR signature so default-package OptiFine & Vanilla classes share signer info).
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
OUT_MOD_JAR="${3:-$ROOT_DIR/build/OptiFine_1.12.2_HD_U_G5_MOD.jar}"
OUT_MERGED_JAR="${4:-$ROOT_DIR/build/minecraft-1.12.2-optifine-merged.jar}"

find_mc_jar() {
    for candidate in \
        "${1:-}" \
        "$HOME/.local/share/PrismLauncher/libraries/com/mojang/minecraft/1.12.2/minecraft-1.12.2-client.jar" \
        "$HOME/.minecraft/versions/1.12.2/1.12.2.jar"; do
        if [[ -n "$candidate" && -f "$candidate" ]]; then
            echo "$candidate"
            return 0
        fi
    done
    return 1
}

find_of_jar() {
    if [[ -n "${2:-}" && -f "${2:-}" ]]; then
        echo "$2"
        return 0
    fi
    local found
    found="$(find "$ROOT_DIR" "$HOME/.local/share/PrismLauncher" "$HOME/.minecraft" "$HOME/Downloads" \
        -maxdepth 6 -name "OptiFine_1.12.2_HD_U_G5.jar" 2>/dev/null | head -n 1 || true)"
    if [[ -n "$found" && -f "$found" ]]; then
        echo "$found"
        return 0
    fi
    return 1
}

MC_JAR="$(find_mc_jar "${1:-}")" || {
    echo "ERROR: Could not find minecraft-1.12.2-client.jar." >&2
    echo "Usage: $0 [path/to/minecraft-1.12.2-client.jar] [path/to/OptiFine_1.12.2_HD_U_G5.jar] [out_mod.jar] [out_merged.jar]" >&2
    exit 1
}

OF_JAR="$(find_of_jar "${1:-}" "${2:-}")" || {
    echo "ERROR: Could not find OptiFine_1.12.2_HD_U_G5.jar." >&2
    echo "Download OptiFine 1.12.2 HD U G5 from https://optifine.net/downloads and pass its path as arg 2." >&2
    exit 1
}

mkdir -p "$(dirname "$OUT_MOD_JAR")" "$(dirname "$OUT_MERGED_JAR")"
echo "[optifine] Source MC jar    : $MC_JAR"
echo "[optifine] Source OF jar    : $OF_JAR"
echo "[optifine] Output MOD jar   : $OUT_MOD_JAR"
echo "[optifine] Output Merged jar: $OUT_MERGED_JAR"

# 1. Run OptiFine's own Patcher to produce the standalone jar-mod
java -cp "$OF_JAR" optifine.Patcher "$MC_JAR" "$OF_JAR" "$OUT_MOD_JAR" >/dev/null

# 2. Merge vanilla 1.12.2 + OptiFine MOD jar into a single unsigned client JAR (fast via Python zipfile)
python3 - "$MC_JAR" "$OUT_MOD_JAR" "$OUT_MERGED_JAR" <<'PYEOF'
import sys, zipfile

mc_path, of_path, out_path = sys.argv[1:4]
seen = set()

def skip_sig(name: str) -> bool:
    u = name.upper()
    if u.startswith("META-INF/") and (u.endswith(".SF") or u.endswith(".RSA") or u.endswith(".DSA") or u.endswith(".EC")):
        return True
    if u == "META-INF/MANIFEST.MF":
        return True
    return False

with zipfile.ZipFile(out_path, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=1) as zout:
    # Write OptiFine patched classes/assets FIRST so they override vanilla
    with zipfile.ZipFile(of_path, "r") as zof:
        for info in zof.infolist():
            if info.is_dir() or skip_sig(info.filename):
                continue
            seen.add(info.filename)
            zout.writestr(info.filename, zof.read(info.filename))
    # Write remaining vanilla classes/assets
    with zipfile.ZipFile(mc_path, "r") as zmc:
        for info in zmc.infolist():
            if info.is_dir() or skip_sig(info.filename) or info.filename in seen:
                continue
            seen.add(info.filename)
            zout.writestr(info.filename, zmc.read(info.filename))
    zout.writestr("META-INF/MANIFEST.MF", "Manifest-Version: 1.0\nMain-Class: net.minecraft.client.main.Main\n")
PYEOF

echo "[optifine] Extracted MOD jar ($(du -h "$OUT_MOD_JAR" | cut -f1)) and merged unsigned jar ($(du -h "$OUT_MERGED_JAR" | cut -f1))."
