# Modrinth / CurseForge Project Listing Copy

> Ready-to-paste metadata and description for publishing **MaxFPS (`fpsagent`)** on Modrinth, GitHub Releases, etc.

---

## Project Metadata

- **Name**: `MaxFPS (fpsagent)`
- **Slug**: `maxfps-fpsagent`
- **Summary** *(148 chars — fits Modrinth's 200-char limit)*:
  `Zero-mod-loader Java agent for Vanilla 1.12.2 (+ OptiFine HD U G5) with 11 toggleable ASM bytecode patches to push extreme FPS with F1 or F3 open.`
- **Categories**: `Optimization`, `Utility`
- **Environment**: `Client-side only`
- **Minecraft Version**: `1.12.2`
- **License**: `MIT`
- **Source / Issues URL**: `https://github.com/CoolBroTim/maxfps`

---

## Full Description (Markdown — Copy Below This Line)

# MaxFPS (`fpsagent`) — 11 Bytecode Performance Patches for Vanilla 1.12.2

**MaxFPS (`fpsagent.jar`)** is a lightweight, **zero-mod-loader Java agent** (`-javaagent:fpsagent.jar`) built for pushing maximum framerate in **plain Vanilla Minecraft 1.12.2 + OptiFine HD U G5** — with **no Forge, no Fabric, and no LaunchWrapper overhead**.

Inspired by Waitlists's *"Breaking the Minecraft FPS record in under 24 hours"* and MCBYT's display-decoupler method, `fpsagent` patches obfuscated 1.12.2 classes in memory at startup using shaded OW2 ASM 9, keeps the full 3D world rendering on every single frame, and lets you switch every single patch ON or OFF individually for A/B testing.

> **Important:** `fpsagent.jar` is a **Java Agent** (not a Forge/Fabric mod). Do **not** drop it in `mods/` — pass it via `-javaagent:/path/to/fpsagent.jar` in your launcher's JVM arguments!

---

## The 11 Performance Patches

Every patch is individually toggleable via `-Dfpsagent.<name>=true|false` or `-javaagent:fpsagent.jar=key=val,...`:

1. **Display Decoupler (`decoupler`, `presentHz=60`)** — Renders the full 3D world as fast as possible while calling `Display.update()` at 60 Hz so buffer swaps don't choke frame times.
2. **Sound Listener on Shown Frames (`sound`)** — Updates OpenAL listener position (`SoundHandler.setListener`) at 60 Hz instead of 200,000 times/sec.
3. **No GL Error Checks (`noGlErrors`)** — Eliminates per-frame `glGetError()` / `checkGLError()` driver stalls across Vanilla, `GlStateManager`, and OptiFine.
4. **Cleaner Main Loop (`cleanLoop`)** — Removes `Thread.yield()`, the redundant in-world pre-FBO `glClear(16640)`, and the leftover dead Twitch stream indicator (`EntityRenderer.renderStreamIndicator`).
5. **Lightmap Setup Once per Second (`lightmapOnce`)** — Stops resending the identical lightmap `GL_TEXTURE` matrix and 4× `glTexParameteri` calls multiple times per frame; refreshes once every second.
6. **Window Size Remembered (`viewportCache`)** — Caches `ActiveRenderInfo`'s synchronous GPU `glGetInteger(GL_VIEWPORT)` query, refreshing 4 times/sec (250 ms) or immediately on resize.
7. **Crosshair Raycast on Shown Frames (`raycastShown`)** — Runs `EntityRenderer.getMouseOver()` on shown frames (60 Hz — 3× faster than Minecraft's 20 TPS tick loop).
8. **Zero-Cost FPS Counter (`fpsCounter`)** — Renders a crisp white shadowed Minecraft-font FPS counter on shown frames only (scaled up when F1 hides the HUD, automatically hidden when F3 is open).
9. **Single Shared Clock (`singleClock`)** — Calls `System.nanoTime()` **once** per frame and shares `frameNano` / `frameMillis` across all patches, the main loop, and `Minecraft.getSystemTime()`.
10. **Only Send State Changes (`dedupState`)** — Deduplicates redundant block texture filter (`AbstractTexture.setBlurMipmapDirect`, with 1 Hz refresh) and `GlStateManager.viewport` calls.
11. **Skip Empty Particle Setup (`skipEmptyParticles`)** — Skips `ParticleManager` setup (`Vec3d`/`BlockPos` allocations, trig, GL blend/alpha state) and the particle lightmap toggle in `EntityRenderer.renderWorldPass` when zero particles exist.

### Hard Mode (F3 Debug Screen Open, No F1)
- **HUD & F3 on Shown Frames (`hudShown=true`)**: Draws the hotbar, crosshair, toasts, and the entire F3 debug overlay on the 60 shown frames/sec while still rendering the full 3D world every frame.
- **First-Person Hand Toggle (`handShown=true|false`)**: Draws the hand layer on shown frames by default, or pass `-Dfpsagent.handShown=false` for the **strict** version (hand rendered every single frame).

### Built-in Java 25 Support on Linux
Minecraft 1.12.2's LWJGL 2 native (`liblwjgl64.so`) normally crashes on Java 11–25 on Linux due to Java 8's removed `libjawt.so@SUNWprivate_1.1` symbol version. `fpsagent.jar` automatically strips that obsolete ELF version tag in `premain()` right before LWJGL loads — so plain Vanilla 1.12.2 + OptiFine runs cleanly on **Java 25** with zero `LD_PRELOAD` or wrapper hacks.

---

## Fairness Rules (Enforced by Default)

- **The whole 3D world renders every frame** — terrain, fog, entities, all of it.
- **Only screen-only work waits for shown frames** — display swap, OpenAL listener, 2D HUD/F3, crosshair raycast, and (optionally) the hand layer.
- **Only constant state is cached** — and even cached GL settings refresh periodically (1–4 Hz).
- **Looks 100% identical to Vanilla.**

*(An optional `noSwap=true` debug flag exists for comparing against "no-blit / invisible screen" runs; it is **OFF by default** and never counted.)*

---

## Installation (Prism Launcher)

1. Create a **Vanilla 1.12.2** instance (no Forge, no Fabric).
2. Extract **OptiFine 1.12.2 HD U G5** (click **Extract** in the OptiFine installer to produce `OptiFine_1.12.2_HD_U_G5_MOD.jar`), then go to **Edit Instance → Version → Add to Minecraft.jar** and select it.
3. In **Edit Instance → Settings → Java**:
   - Choose **Java 25** (enable *Skip Java compatibility checks*) and set **4096–8192 MB** RAM.
   - Add to **JVM Arguments**:
     ```text
     --enable-native-access=ALL-UNNAMED --add-opens=java.base/java.lang=ALL-UNNAMED --add-opens=java.base/java.util=ALL-UNNAMED --add-opens=java.base/java.nio=ALL-UNNAMED --add-opens=java.base/sun.nio.ch=ALL-UNNAMED --add-opens=java.desktop/sun.awt=ALL-UNNAMED --add-opens=java.desktop/sun.awt.X11=ALL-UNNAMED -javaagent:/path/to/fpsagent.jar
     ```
     *(On Java 8, only `-javaagent:/path/to/fpsagent.jar` is needed.)*
4. Recommended OptiFine settings: **Render Distance 2**, **Graphics Fast**, **Smooth Lighting OFF**, **VSync OFF**, **Max Framerate Unlimited**, **VBOs ON**, **Fast Render ON**, **Fast Math ON**, **Render Regions ON**, **Smooth FPS OFF**, **Show GL Errors OFF**, **Sky / Stars / Sun & Moon OFF**, **Fog Fast (ON)**, all animations & particles **OFF**.

---

## Built-in Benchmarking & Telemetry

Record runs with zero external screen-recorder CPU overhead:
```text
-Dfpsagent.logFile=/path/to/fps.csv
-Dfpsagent.logIntervalMs=2000
-Dfpsagent.screenshotPath=/path/to/final.png
-Dfpsagent.screenshotDelaySec=15
-Dfpsagent.handShown=false   # strict F3 hand-every-frame mode
-Dfpsagent.all=false         # disable all 11 patches for baseline comparison
```

The GitHub repository also includes the **void world generator** (`fpsvoid`), **pre-tuned `options.txt`/`optionsof.txt`**, **Prism Launcher auto-setup script**, **A/B patch ablation benchmark suite**, and **Java 25 JFR profiler runner**.

---

## Credits

- **Waitlists** — *"Breaking the Minecraft FPS record in under 24 hours"* (the 11-patch architecture, rules, and methodology)
- **MCBYT** — Original Minecraft FPS record challenge & display-decoupler idea
