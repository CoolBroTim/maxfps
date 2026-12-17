# `fpsagent.jar` — MaxFPS Java Agent for Minecraft 1.12.2

Drop-in Java agent (`-javaagent:fpsagent.jar`) that applies **11 surgical bytecode performance patches** directly to **plain Vanilla Minecraft 1.12.2 (+ OptiFine HD U G5)** with **no Forge, no Fabric, and no mod loader**.

Every patch can be switched ON or OFF individually via JVM flags for clean A/B benchmarking.

---

## Requirements

- **Minecraft**: Vanilla `1.12.2`
- **OptiFine**: `OptiFine 1.12.2 HD U G5` installed as a **jar mod** (no Forge / Fabric / LaunchWrapper)
- **Java**: Java 8, 17, 21, or **Java 25** (recommended for best JIT throughput)
  - On Linux with Java 11–25, `fpsagent.jar` **automatically patches** LWJGL 2's `liblwjgl64.so` (`SUNWprivate_1.1`) in `premain()` so Minecraft 1.12.2 runs out of the box on Java 25 without `LD_PRELOAD` or wrapper scripts.

---

## Quick Setup (Prism Launcher — Recommended)

### Step 1: Create a Plain Vanilla 1.12.2 + OptiFine Jar-Mod Instance (No Mod Loader)
1. Create a new **Vanilla 1.12.2** instance in Prism Launcher (do **not** install Forge or Fabric).
2. Download **OptiFine 1.12.2 HD U G5** from [optifine.net](https://optifine.net/downloads).
3. Extract OptiFine into a standalone jar mod:
   - Run the OptiFine installer JAR and click **Extract** (saves `OptiFine_1.12.2_HD_U_G5_MOD.jar`), **or** run:
     ```bash
     java -cp OptiFine_1.12.2_HD_U_G5.jar optifine.Patcher /path/to/minecraft-1.12.2-client.jar OptiFine_1.12.2_HD_U_G5.jar OptiFine_1.12.2_HD_U_G5_MOD.jar
     ```
4. In Prism Launcher: **Edit Instance → Version → Add to Minecraft.jar** → select `OptiFine_1.12.2_HD_U_G5_MOD.jar`.

### Step 2: Configure Java & Add `fpsagent.jar`
1. Go to **Edit Instance → Settings → Java**:
   - **Java installation**: Select **Java 25** (check *Skip Java compatibility checks* if prompted).
   - **Memory**: Minimum `4096 MB`, Maximum `8192 MB`.
   - **JVM arguments** (replace `/path/to/fpsagent.jar` with where you saved `fpsagent.jar`):

   **On Java 17 / 21 / 25:**
   ```text
   --enable-native-access=ALL-UNNAMED --add-opens=java.base/java.lang=ALL-UNNAMED --add-opens=java.base/java.util=ALL-UNNAMED --add-opens=java.base/java.nio=ALL-UNNAMED --add-opens=java.base/sun.nio.ch=ALL-UNNAMED --add-opens=java.desktop/sun.awt=ALL-UNNAMED --add-opens=java.desktop/sun.awt.X11=ALL-UNNAMED -javaagent:/path/to/fpsagent.jar
   ```

   **On Java 8:**
   ```text
   -javaagent:/path/to/fpsagent.jar
   ```

2. *(Linux + NVIDIA)* Optional: set environment variable `__GL_SYNC_TO_VBLANK=0` to ensure your driver does not force VSync.

### Step 3: Apply the Max-FPS Video Settings
Either copy `configs/options.txt` and `configs/optionsof.txt` from this repository into your instance's `minecraft/` folder, or set these manually in-game:

| Menu | Setting | Value |
| --- | --- | --- |
| Video Settings | Render Distance | `2` |
| Video Settings | Graphics | `Fast` |
| Video Settings | Smooth Lighting | `OFF` |
| Video Settings | Max Framerate | `Unlimited` |
| Video Settings | Use VSync | `OFF` |
| Video Settings | Use VBOs | `ON` |
| Video Settings → Details | **Sky** | **`OFF`** *(huge FPS jump with OptiFine!)* |
| Video Settings → Details | **Stars** | **`OFF`** |
| Video Settings → Details | **Sun & Moon** | **`OFF`** |
| Video Settings → Details | Clouds | `OFF` |
| Video Settings → Details | Fog | `Fast` *(stays ON)* |
| Video Settings → Performance | Fast Render | `ON` |
| Video Settings → Performance | Fast Math | `ON` |
| Video Settings → Performance | Render Regions | `ON` |
| Video Settings → Performance | Smooth FPS | `OFF` *(actually slows FPS down)* |
| Video Settings → Animations | All Animations & Particles | `OFF` / `Minimal` |
| Video Settings → Other | Lagometer | `OFF` |
| Video Settings → Other | Show GL Errors | `OFF` |

### Step 4: Use an Empty Void World
Create a Superflat void world (preset `3;minecraft:air;127;`, Creative mode, cheats ON), stand on a single invisible barrier block (`/setblock 0 0 0 barrier`), disable mobs/weather/daylight:
```text
/gamerule doMobSpawning false
/gamerule doWeatherCycle false
/gamerule doDaylightCycle false
/time set 6000
/weather clear 1000000
/tp @p 0.5 1 0.5 0 -90
```
*(Or generate it instantly with `python3 tools/generate_void_world.py <minecraft_dir>/saves/fpsvoid`.)*

Then press **F1** (for the headline FPS counter view) or **F3** (for Hard Mode with full debug overlay)!

---

## Toggling Patches & Options

Pass any flag as `-Dfpsagent.<key>=<value>` in JVM arguments, or comma-separated in `-javaagent:/path/to/fpsagent.jar=key=val,key=val`:

### The 11 Core Patches (all `true` by default)
| # | Flag | What it does |
| ---: | --- | --- |
| 1 | `decoupler` (`presentHz=60`) | Renders the full 3D world every frame, but only calls `Display.update()` at 60 Hz. |
| 2 | `sound` | Updates OpenAL sound listener position on shown frames (60 Hz). |
| 3 | `noGlErrors` | Skips per-frame `glGetError()` / `checkGLError()` driver stalls. |
| 4 | `cleanLoop` | Removes `Thread.yield()`, redundant in-world pre-FBO `glClear(16640)`, and leftover Twitch stream indicator. |
| 5 | `lightmapOnce` | Sends constant lightmap texture matrix & `glTexParameteri` settings once per second. |
| 6 | `viewportCache` | Caches `glGetInteger(GL_VIEWPORT)` in `ActiveRenderInfo`, refreshing 4×/sec (or on resize). |
| 7 | `raycastShown` | Runs crosshair raycast (`getMouseOver`) on shown frames only. |
| 8 | `fpsCounter` | Draws white shadowed Minecraft-font FPS counter on shown frames only (scaled up on F1, hidden when F3 is open). |
| 9 | `singleClock` | Reads `System.nanoTime()` once per frame and shares it across all patches, the game loop, and `Minecraft.getSystemTime()`. |
| 10 | `dedupState` | Only sends `setBlurMipmapDirect` (`glTexParameteri`) and `glViewport` when values actually change. |
| 11 | `skipEmptyParticles` | Skips particle setup & lightmap toggling when zero particles exist. |

### Hard Mode & Benchmarking Flags
| Flag | Default | Description |
| --- | --- | --- |
| `hudShown` | `true` | Draw 2D HUD, hotbar, F3 screen, and toasts on shown frames only (3D world still renders every frame). |
| `handShown` | `true` | Draw first-person hand on shown frames only. Set `false` for the **strict** F3 mode (hand drawn every frame). |
| `all` | `true` | Set `all=false` to disable all 11 patches at once for baseline testing. |
| `logFile` | `""` | Path to write CSV FPS logs (`logIntervalMs=2000` = every 2 seconds). |
| `screenshotPath` | `""` | Auto-save a lossless PNG screenshot after `screenshotDelaySec` seconds in-world. |
| `autoWorld` | `""` | Auto-open a singleplayer world folder (e.g. `fpsvoid`) from the title screen. |
| `autoF1` / `autoF3` | `false` | Automatically toggle F1 or F3 upon entering a world. |
| `lockLookUp` | `false` | Lock player camera straight up (`yaw=0, pitch=-90`) for headless/automated runs. |
| `autoExitSec` | `0` | Cleanly shut down after N seconds in-world. |
| `noSwap` | `false` | **Uncounted/debug only.** Skips `Display.swapBuffers()` completely (off by default). |

### Examples
```text
# Strict F3 mode (hand rendered on every single frame)
-javaagent:/path/to/fpsagent.jar=handShown=false

# Vanilla baseline comparison (all 11 patches OFF, still logs FPS every 2s)
-javaagent:/path/to/fpsagent.jar=all=false,logFile=baseline.csv

# Test without Patch 9 (single clock)
-javaagent:/path/to/fpsagent.jar=singleClock=false
```

---

## Fairness Rules Followed by Default
1. **The whole 3D world renders every single frame** (terrain, fog, entities, all of it).
2. **Only screen-only work waits for shown frames** (buffer swap, OpenAL listener, HUD/F3, crosshair raycast, and optionally the 2D-layer hand).
3. **Only constant state is cached**, and cached GL state refreshes periodically (1–4 Hz).
4. **Visually identical** to Vanilla 1.12.2 + OptiFine.

---

## Credits
- Inspired by Waitlists's video *"Breaking the Minecraft FPS record in under 24 hours"* and MCBYT's original display-decoupler concept.
