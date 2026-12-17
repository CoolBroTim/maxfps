# MaxFPS — Vanilla Minecraft 1.12.2 + OptiFine HD U G5 + `fpsagent`

A complete remake of everything built in Waitlists's video
**"Breaking the Minecraft FPS record in under 24 hours"** (`https://www.youtube.com/watch?v=jQoeyClVtww`)
so you can run, benchmark, profile, and experiment with every piece yourself.

---

## What's Included

| Component | Path | What it does |
| --- | --- | --- |
| **Ready-to-Use Release** | `releases/fpsagent.jar`, `releases/README.md` | Prebuilt standalone Java agent JAR + standalone user setup guide. |
| **Modrinth Listing Copy** | `MODRINTH.md` | Ready-to-paste Modrinth / CurseForge title, summary, and full Markdown description. |
| **Java Agent (`fpsagent.jar`)** | `agent/src/fpsagent/` -> `build/fpsagent.jar` | Zero-mod-loader `-javaagent` using shaded OW2 ASM 9 to apply all **11 performance patches** + Hard Mode F3/HUD/Hand throttling + zero-cost FPS counter + automatic Java 25 LWJGL 2 ELF fix (`LwjglJava25Fix`) + 2s CSV logger + lossless GL PNG screenshotter + optional hands-free benchmark automation. |
| **Optimized Settings** | `configs/options.txt`, `configs/optionsof.txt` | Exact Vanilla + OptiFine HD U G5 video settings from the video (Render Distance 2, Fast Render, Fast Math, Smooth FPS OFF, Show GL Errors OFF, Render Regions ON, Sky/Stars/SunMoon OFF, Fog ON, all animations/particles OFF). |
| **Void World Generator** | `tools/generate_void_world.py` | Generates the exact `fpsvoid` 1.12.2 Anvil save (`Biome: The Void`, single invisible `minecraft:barrier` block at `(0,0,0)`, player at `(0.5, 1.0, 0.5)` looking straight up `(0.0 / -90.0)`, Creative mode, no mobs, no weather, frozen Day 0 noon). |
| **Standalone OptiFine Extractor** | `tools/extract_optifine.sh` | Uses OptiFine's own `optifine.Patcher` to extract `OptiFine_1.12.2_HD_U_G5_MOD.jar` (jar-mod, **no Forge / no Fabric / no LaunchWrapper**) + unsigned merged client JAR so plain Vanilla 1.12.2 + OptiFine runs directly on **Java 25**. |
| **Java 25 LWJGL 2 Shim** | `tools/jawt_shim.c`, `tools/jawt_shim.map` | Tiny `libjawt.so` shim providing `JAWT_GetAWT@SUNWprivate_1.1` so 2015's LWJGL 2.9.4 loads cleanly on Java 17/21/25 on Linux. |
| **Prism Launcher Setup** | `tools/setup_prism_instance.sh` | One-command creator for a ready-to-play Prism Launcher instance (`MaxFPS-1.12.2`) with Vanilla 1.12.2 + OptiFine jar-mod + Java 25 + `-javaagent:fpsagent.jar` + configs + `fpsvoid`. |
| **Direct CLI Launcher** | `tools/launch_direct.sh` | Zero-launcher CLI runner for interactive testing or automated runs with arbitrary `-Dfpsagent.*` flags. |
| **Automated Benchmark Suite** | `tools/benchmark_suite.py` | Hands-free benchmark runner (no screen recorder overhead) for F1 mode, F3 + hand shown-only, F3 + strict hand every frame, settings comparisons, and per-patch A/B ablation, outputting 2-second CSV logs, PNG screenshots, and a Markdown table. |
| **JFR Profiler Runner** | `tools/profile_jfr.sh` | Profiles a live run with Java 25's built-in JDK Flight Recorder (`Profile -> Find the biggest -> Fix it -> Repeat`). |

---

## Quick Start

### 1. Build Everything
```bash
./build.sh
```
This compiles `build/fpsagent.jar`, builds the Java 25 LWJGL 2 shim (`build/jawt_shim/libjawt.so`), generates `build/fpsvoid/`, extracts `build/OptiFine_1.12.2_HD_U_G5_MOD.jar` (if `OptiFine_1.12.2_HD_U_G5.jar` is found locally), and verifies all 8 patched Minecraft/OptiFine classes with ASM `CheckClassAdapter`.

> If OptiFine wasn't auto-detected, download **OptiFine 1.12.2 HD U G5** and run:
> ```bash
> ./tools/extract_optifine.sh "" /path/to/OptiFine_1.12.2_HD_U_G5.jar
> ```

### 2A. Play in Prism Launcher (Recommended for Interactive Use)
```bash
./tools/setup_prism_instance.sh
```
Then open/refresh Prism Launcher, launch **`MaxFPS-1.12.2`**, enter **`fpsvoid`**, and press **F1** (headline record view) or **F3** (hard mode)!

### 2B. Launch Directly from Terminal (Zero Launcher Overhead)
```bash
# Interactive
./tools/launch_direct.sh

# Auto-join fpsvoid, look straight up, toggle F1
./tools/launch_direct.sh -Dfpsagent.autoWorld=fpsvoid -Dfpsagent.autoF1=true -Dfpsagent.lockLookUp=true

# Hard Mode: F3 open, hand drawn on shown frames only
./tools/launch_direct.sh -Dfpsagent.autoWorld=fpsvoid -Dfpsagent.autoF3=true -Dfpsagent.lockLookUp=true

# Hard Mode (Strict version): F3 open, hand drawn every single frame
./tools/launch_direct.sh -Dfpsagent.autoWorld=fpsvoid -Dfpsagent.autoF3=true -Dfpsagent.handShown=false -Dfpsagent.lockLookUp=true
```

### 3. Run the Automated Benchmark Suite
```bash
# Headline comparison (F1 all-11, F3 hand-shown, F3 hand-strict, baseline all-OFF)
./tools/benchmark_suite.py --mode quick --duration 16

# Settings comparison (OptiFine defaults vs Sky ON vs Sky OFF)
./tools/benchmark_suite.py --mode settings --duration 16

# Per-patch A/B ablation (disables each of the 11 patches one by one)
./tools/benchmark_suite.py --mode ablation --duration 16
```
Results (2-second CSV logs, PNG screenshots, and `summary.md`) are saved under `benchmarks/<timestamp>_<mode>/`.

### 4. Profile Your Own Run (JFR)
```bash
./tools/profile_jfr.sh 20
```
Prints the top hot methods and writes a `.jfr` recording under `profiles/` that you can inspect with `jfr view hot-methods` or JDK Mission Control.

---

## All 11 Patches & Toggles

Every patch can be switched ON or OFF individually via `-Dfpsagent.<flag>=true|false` (or `-javaagent:fpsagent.jar=flag=val,flag=val`):

| # | Flag (default) | Target Class(es) | What it does |
| ---: | --- | --- | --- |
| 1 | `decoupler` (`true`), `presentHz` (`60`) | `bib` (`Minecraft`), `buq` | Decouples `Display.update()` to 60 Hz; renders full 3D world on all frames, presents 60 shown frames/sec. |
| 2 | `sound` (`true`) | `cho` (`SoundHandler`) | Updates OpenAL listener position on shown frames (60 Hz) instead of every frame. |
| 3 | `noGlErrors` (`true`) | `bib`, `bus`, `Config` | Disables per-frame `glGetError()` / `checkGLError()` driver stalls. |
| 4 | `cleanLoop` (`true`) | `bib`, `buq` | Removes `Thread.yield()`, redundant in-world pre-FBO `glClear(16640)`, and leftover Twitch stream indicator (`buq.b(F)`). |
| 5 | `lightmapOnce` (`true`) | `buq` (`EntityRenderer.enableLightmap`) | Sends constant lightmap texture matrix & `glTexParameteri` settings once per second (1 Hz refresh) instead of multiple times per frame. |
| 6 | `viewportCache` (`true`) | `bhv` (`ActiveRenderInfo`) | Caches `glGetInteger(GL_VIEWPORT)` and refreshes 4 times/sec (250 ms) or immediately on resize. |
| 7 | `raycastShown` (`true`) | `buq` (`EntityRenderer.getMouseOver`) | Runs crosshair block/entity raycast on shown frames only. |
| 8 | `fpsCounter` (`true`) | `buq` (`EntityRenderer`) | Draws white shadowed Minecraft-font FPS counter on shown frames only (2.5x scale on F1, 1x otherwise, hidden when F3 is open). |
| 9 | `singleClock` (`true`) | `bib`, `buq` | Reads `System.nanoTime()` once per frame and shares `frameNano` & `frameMillis` across the agent, main loop, and `Minecraft.getSystemTime()`. |
| 10 | `dedupState` (`true`) | `cdf` (`AbstractTexture`), `bus` (`GlStateManager`) | Only sends `glTexParameteri` (`setBlurMipmapDirect`, 1 Hz refresh) and `glViewport` when values actually change. |
| 11 | `skipEmptyParticles` (`true`) | `btg` (`ParticleManager`), `buq` | Skips particle setup, `Vec3d`/`BlockPos` allocations, and particle lightmap toggle when zero particles exist. |

### Hard Mode & Telemetry Switches
- `hudShown` (`true`): Draw 2D HUD, hotbar, F3 debug overlay, and toasts on shown frames only (full 3D world still renders every frame).
- `handShown` (`true`): Draw the first-person hand layer on shown frames only. Set `-Dfpsagent.handShown=false` for the video's **strict version**.
- `all` (`true`): Shorthand to turn all patches OFF (`-Dfpsagent.all=false`) for vanilla baseline testing.
- `logFile` (`""`), `logIntervalMs` (`2000`): Write CSV FPS telemetry every N milliseconds.
- `screenshotPath` (`""`), `screenshotDelaySec` (`10.0`): Save a lossless OpenGL PNG screenshot on a shown frame.
- `autoWorld` (`""`), `autoF1` (`false`), `autoF3` (`false`), `lockLookUp` (`false`), `autoExitSec` (`0`): Hands-free automated benchmark controls.
- `noSwap` (`false` — **uncounted**): Skips `Display.swapBuffers()` while keeping `Display.processMessages()` alive at 60 Hz. Disabled by default and excluded from legitimate runs, matching the video's rules.
