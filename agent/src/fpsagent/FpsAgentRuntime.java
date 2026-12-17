package fpsagent;

import java.awt.image.BufferedImage;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayDeque;
import javax.imageio.ImageIO;

/**
 * Ultra-low-overhead runtime hooks called from ASM-patched Minecraft 1.12.2 classes.
 *
 * <p>Hot-path methods (called up to 200,000+ times/sec) operate strictly on
 * primitives and flat arrays with zero object allocation and zero reflection,
 * so C2 JIT inlines them down to a handful of CPU instructions.
 *
 * <p>Reflection/Method handles are only touched on shown frames (60 Hz) or
 * game ticks (20 Hz) for UI/telemetry/automation helpers, keeping this jar
 * completely free of compile-time dependencies on obfuscated Minecraft or LWJGL jars.
 */
public final class FpsAgentRuntime {

    // --- Single shared per-frame clock (Patch 9) ---
    public static long frameNano;
    public static long frameMillis;
    public static boolean inGameLoop;
    public static boolean shownFrame = true;

    private static boolean clockInitialized;
    private static long startNano;
    private static long startSysMillis;
    private static long presentIntervalNs = 16_666_666L; // 60 Hz default
    private static long lastShownNano;

    // --- Periodic refresh flags (Rule #3: even cached constants refresh periodically) ---
    private static final long LIGHTMAP_REFRESH_NS = 1_000_000_000L; // 1 Hz (Patch 5)
    private static final long VIEWPORT_REFRESH_NS =   250_000_000L; // 4 Hz (Patch 6)
    private static final long TEXFILTER_REFRESH_NS = 1_000_000_000L; // 1 Hz (Patch 10)
    private static long lastLightmapNano;
    private static int lastLightmapTexId = -1;
    private static boolean lightmapRefreshDue = true;

    private static long lastViewportNano;
    private static boolean viewportRefreshDue = true;

    // --- Patch 10: State deduplication ---
    private static boolean vpValid;
    private static int vpX, vpY, vpW, vpH;

    private static final int TEX_CACHE_SIZE = 8192;
    private static final byte[] texFilterCache = new byte[TEX_CACHE_SIZE];
    private static long lastTexFilterResetNano;

    // --- Cached Display flags refreshed at 60 Hz (avoids GlobalLock contention on unshown frames) ---
    private static boolean cachedDisplayActive = true;
    private static boolean cachedCloseRequested = false;

    // --- FPS counter & telemetry ---
    private static int cachedFpsValue = -1;
    private static String cachedFpsText = "0 FPS";
    private static long lastLogNano;
    private static long logFrames;
    private static long worldEnteredNano;
    private static boolean inWorldState;
    private static boolean screenshotTaken;
    private static boolean autoWorldAttempted;
    private static boolean worldAutomationApplied;
    private static boolean exitRequested;

    // Summary stats across the in-world session (skipping first 2s warmup)
    private static long statsSumFps;
    private static long statsSamples;
    private static long statsPeakFps;
    private static long statsMinFps = Long.MAX_VALUE;
    private static BufferedWriter logWriter;

    // --- Lazily bound reflective handles (used ONLY at 60 Hz shown frames / 20 Hz ticks) ---
    private static boolean handlesResolved;
    private static boolean handlesFailed;
    private static ClassLoader mcClassLoader;

    // Minecraft (bib) fields & methods
    private static Field fMcWorld;         // bib.f (bsb)
    private static Field fMcPlayer;        // bib.h (bud)
    private static Field fMcFontRenderer;  // bib.k (bip)
    private static Field fMcCurrentScreen; // bib.m (blk)
    private static Field fMcSettings;      // bib.t (bid)
    private static Field fMcDisplayW;      // bib.d (int)
    private static Field fMcDisplayH;      // bib.e (int)
    private static Method mMcGetDebugFps;  // bib.af() -> int
    private static Method mMcShutdown;     // bib.n() -> void
    private static Method mMcLaunchServer; // bib.a(String, String, amx) -> void
    private static Method mMcDisplayGui;   // bib.a(blk) -> void

    // GameSettings (bid) fields
    private static Field fOptHideGui;      // bid.av (boolean)
    private static Field fOptShowDebug;    // bid.ax (boolean)

    // Entity (vg) rotation fields
    private static Field fEntityYaw;       // vg.v (float)
    private static Field fEntityPitch;     // vg.w (float)
    private static Field fEntityPrevYaw;   // vg.x (float)
    private static Field fEntityPrevPitch; // vg.y (float)

    // EntityRenderer (buq) & FontRenderer (bip)
    private static Method mSetupOverlay;   // buq.j() -> void
    private static Method mDrawStringShad; // bip.a(String, float, float, int) -> int

    // GlStateManager (bus)
    private static Method mGlPushMatrix;   // bus.G()
    private static Method mGlPopMatrix;    // bus.H()
    private static Method mGlScale;        // bus.b(float, float, float)
    private static Method mGlColor;        // bus.c(float, float, float, float)
    private static Method mGlEnableBlend;  // bus.m()
    private static Method mGlEnableAlpha;  // bus.e()
    private static Method mGlEnableTex2D;  // bus.y()

    // LWJGL Display / Sys / GL11
    private static Method mDisplayProcessMessages;
    private static Method mDisplayIsActive;
    private static Method mDisplayIsCloseRequested;
    private static Method mSysGetTime;
    private static Method mSysGetTimerResolution;
    private static Method mGlReadPixels;

    private FpsAgentRuntime() {}

    public static void init() {
        presentIntervalNs = Math.max(1L, 1_000_000_000L / Math.max(1, FpsAgentConfig.presentHz));
        if (FpsAgentConfig.logFile != null && !FpsAgentConfig.logFile.isEmpty()) {
            try {
                File f = new File(FpsAgentConfig.logFile);
                File parent = f.getParentFile();
                if (parent != null && !parent.exists()) {
                    parent.mkdirs();
                }
                logWriter = new BufferedWriter(new FileWriter(f, false));
                logWriter.write("# fpsagent FPS log\n");
                logWriter.write("# config: " + FpsAgentConfig.summary() + "\n");
                logWriter.write("elapsed_sec,fps,mc_debug_fps,in_world\n");
                logWriter.flush();
            } catch (IOException e) {
                System.err.println("[fpsagent] Failed to open logFile " + FpsAgentConfig.logFile + ": " + e);
            }
        }
    }

    // =========================================================================
    // Frame Lifecycle & Patch 9 (Single Clock)
    // =========================================================================

    /**
     * Called once at the very beginning of Minecraft.runGameLoop (bib.az()).
     * Returns the frame start nanoTime (replacing the original System.nanoTime() at offset 0).
     */
    public static long beginFrame(Object mc, boolean hasWorld) {
        long now = System.nanoTime();
        frameNano = now;
        inGameLoop = true;

        if (!clockInitialized) {
            ensureHandles(mc);
            startNano = now;
            startSysMillis = readRealSystemMillis();
            lastShownNano = now - presentIntervalNs;
            lastLightmapNano = now - LIGHTMAP_REFRESH_NS;
            lastViewportNano = now - VIEWPORT_REFRESH_NS;
            lastTexFilterResetNano = now;
            lastLogNano = now;
            clockInitialized = true;
        }
        frameMillis = startSysMillis + (now - startNano) / 1_000_000L;

        // Track world entry transitions for benchmark timer / automation
        if (hasWorld && !inWorldState) {
            inWorldState = true;
            worldEnteredNano = now;
            lastLogNano = now;
            logFrames = 0L;
            screenshotTaken = false;
            worldAutomationApplied = false;
            // Reset caches cleanly on world entry
            lightmapRefreshDue = true;
            viewportRefreshDue = true;
            vpValid = false;
            clearTexFilterCache();
        } else if (!hasWorld && inWorldState) {
            inWorldState = false;
            worldAutomationApplied = false;
        }

        // Determine if this frame is a "shown frame" (Patch 1: Display Decoupler)
        if (!FpsAgentConfig.decoupler || !hasWorld) {
            shownFrame = true;
            lastShownNano = now;
        } else {
            long checkNow = FpsAgentConfig.singleClock ? now : System.nanoTime();
            if (checkNow - lastShownNano >= presentIntervalNs) {
                shownFrame = true;
                // Keep cadence phase-locked without drifting backward on spikes
                long next = lastShownNano + presentIntervalNs;
                lastShownNano = (checkNow - next > presentIntervalNs) ? checkNow : next;
            } else {
                shownFrame = false;
            }
        }

        // Periodic cache refresh triggers (using the single shared clock when Patch 9 is enabled)
        if (FpsAgentConfig.singleClock) {
            if (now - lastLightmapNano >= LIGHTMAP_REFRESH_NS) {
                lightmapRefreshDue = true;
            }
            if (now - lastViewportNano >= VIEWPORT_REFRESH_NS) {
                viewportRefreshDue = true;
            }
            if (now - lastTexFilterResetNano >= TEXFILTER_REFRESH_NS) {
                lastTexFilterResetNano = now;
                clearTexFilterCache();
            }
        } else {
            if (System.nanoTime() - lastLightmapNano >= LIGHTMAP_REFRESH_NS) {
                lightmapRefreshDue = true;
            }
            if (System.nanoTime() - lastViewportNano >= VIEWPORT_REFRESH_NS) {
                viewportRefreshDue = true;
            }
            if (System.nanoTime() - lastTexFilterResetNano >= TEXFILTER_REFRESH_NS) {
                lastTexFilterResetNano = System.nanoTime();
                clearTexFilterCache();
            }
        }

        // Refresh Display.isActive / isCloseRequested on shown frames only
        if (shownFrame && handlesResolved) {
            refreshDisplayFlags();
        }

        // 2-second FPS telemetry logging
        if (logWriter != null || FpsAgentConfig.autoExitSec > 0.0) {
            logFrames++;
            long logNow = FpsAgentConfig.singleClock ? now : System.nanoTime();
            long intervalNs = FpsAgentConfig.logIntervalMs * 1_000_000L;
            long delta = logNow - lastLogNano;
            if (delta >= intervalNs) {
                double secs = delta / 1_000_000_000.0;
                long measuredFps = Math.round(logFrames / secs);
                int mcDebugFps = readMcDebugFps();
                double elapsedWorldSec = hasWorld ? (logNow - worldEnteredNano) / 1_000_000_000.0 : 0.0;
                if (hasWorld && elapsedWorldSec >= 2.0) {
                    statsSumFps += measuredFps;
                    statsSamples++;
                    if (measuredFps > statsPeakFps) statsPeakFps = measuredFps;
                    if (measuredFps < statsMinFps) statsMinFps = measuredFps;
                }
                if (logWriter != null) {
                    try {
                        logWriter.write(String.format("%.2f,%d,%d,%b\n",
                                elapsedWorldSec, measuredFps, mcDebugFps, hasWorld));
                        logWriter.flush();
                    } catch (IOException ignored) {
                    }
                }
                lastLogNano = logNow;
                logFrames = 0L;
            }
        }

        return now;
    }

    public static void endFrame() {
        inGameLoop = false;
    }

    /**
     * Replacement for System.nanoTime() inside the main loop when Patch 9 is enabled.
     */
    public static long getFrameNano() {
        return inGameLoop ? frameNano : System.nanoTime();
    }

    /**
     * Replacement for Minecraft.getSystemTime() (bib.I()) when Patch 9 is enabled.
     * Returns -1L outside the main loop so the caller falls back to original Sys.getTime().
     */
    public static long getFrameMillisOrNeg() {
        return (inGameLoop && clockInitialized) ? frameMillis : -1L;
    }

    // =========================================================================
    // Patch 1: Display Decoupler & Display flag cache
    // =========================================================================

    /**
     * Returns true if Minecraft.updateDisplay() (bib.i()) should call Display.update()
     * on this frame.
     *
     * <p>When noSwap=true (uncounted mode), returns false so Display.update() is skipped,
     * but invokes Display.processMessages() on shown frames so input and close work.
     */
    public static boolean shouldUpdateDisplay(boolean hasWorld) {
        if (!inGameLoop || !hasWorld) {
            return true;
        }
        if (!shownFrame) {
            return false;
        }
        if (FpsAgentConfig.noSwap) {
            invokeProcessMessages();
            return false;
        }
        return true;
    }

    public static boolean isDisplayActiveFast() {
        if (!inGameLoop || shownFrame || !handlesResolved) {
            refreshDisplayFlags();
        }
        return cachedDisplayActive;
    }

    public static boolean isDisplayCloseRequestedFast() {
        if (!inGameLoop || shownFrame || !handlesResolved) {
            refreshDisplayFlags();
        }
        return cachedCloseRequested;
    }

    // =========================================================================
    // Patch 2 (Sound), Patch 7 (Raycast), Hard Mode (HUD / Hand)
    // =========================================================================

    public static boolean isShownFrame() {
        return !inGameLoop || shownFrame;
    }

    /**
     * Patch 7: Run EntityRenderer.getMouseOver on shown frames only,
     * always running if objectMouseOver (bib.s) is currently null.
     */
    public static boolean shouldRunRaycast(Object currentObjectMouseOver) {
        return !inGameLoop || shownFrame || currentObjectMouseOver == null;
    }

    /**
     * Hard Mode HUD / F3 throttling: returns true if we can skip ScaledResolution
     * allocation, Mouse.getX/Y, and the 2D HUD/F3/toast overlay on this frame.
     */
    public static boolean canSkipHud(boolean hasWorld, Object currentScreen) {
        return FpsAgentConfig.hudShown && inGameLoop && !shownFrame && hasWorld && currentScreen == null;
    }

    /**
     * Hard Mode Hand throttling: returns true if the first-person hand layer
     * (including its glClear(GL_DEPTH_BUFFER_BIT)) should render on this frame.
     */
    public static boolean shouldRenderHand(boolean hideGui) {
        // When F1 (hideGui) is active, vanilla never draws the hand anyway; skip the wasted depth clear & matrix work.
        if (hideGui) {
            return false;
        }
        if (!FpsAgentConfig.handShown) {
            return true; // Strict version: hand drawn on every single frame
        }
        return !inGameLoop || shownFrame;
    }

    // =========================================================================
    // Patch 5: Lighting setup once per second
    // =========================================================================

    public static boolean shouldSetupLightmap(int lightmapTexId) {
        if (lightmapRefreshDue || lightmapTexId != lastLightmapTexId) {
            lastLightmapTexId = lightmapTexId;
            lightmapRefreshDue = false;
            lastLightmapNano = FpsAgentConfig.singleClock ? frameNano : System.nanoTime();
            return true;
        }
        return false;
    }

    // =========================================================================
    // Patch 6: Window size (GL_VIEWPORT) remembered (4 Hz + on resize)
    // =========================================================================

    public static boolean shouldQueryViewport() {
        if (viewportRefreshDue) {
            viewportRefreshDue = false;
            lastViewportNano = FpsAgentConfig.singleClock ? frameNano : System.nanoTime();
            return true;
        }
        return false;
    }

    // =========================================================================
    // Patch 10: Only sending changes (glViewport & texture filter dedup)
    // =========================================================================

    public static boolean shouldSetViewport(int x, int y, int width, int height) {
        if (vpValid && x == vpX && y == vpY && width == vpW && height == vpH) {
            return false;
        }
        vpValid = true;
        vpX = x;
        vpY = y;
        vpW = width;
        vpH = height;
        // Immediately invalidate Patch 6's cached GL_VIEWPORT so ActiveRenderInfo picks up the resize
        viewportRefreshDue = true;
        return true;
    }

    /**
     * Returns true if the texture filter for glTexId is ALREADY set to (blur, mipmap),
     * meaning glBindTexture + 2x glTexParameteri can be skipped.
     */
    public static boolean isTexFilterUnchanged(int glTexId, boolean blur, boolean mipmap) {
        if (glTexId < 0 || glTexId >= TEX_CACHE_SIZE) {
            return false;
        }
        byte encoded = (byte) (1 | (blur ? 2 : 0) | (mipmap ? 4 : 0));
        if (texFilterCache[glTexId] == encoded) {
            return true;
        }
        texFilterCache[glTexId] = encoded;
        return false;
    }

    public static void invalidateTexFilter(int glTexId) {
        if (glTexId >= 0 && glTexId < TEX_CACHE_SIZE) {
            texFilterCache[glTexId] = 0;
        }
    }

    private static void clearTexFilterCache() {
        for (int i = 0; i < TEX_CACHE_SIZE; i++) {
            texFilterCache[i] = 0;
        }
    }

    // =========================================================================
    // Patch 11: Skip particle setup when zero particles exist
    // =========================================================================

    public static boolean areRegularParticlesEmpty(ArrayDeque<?>[][] c) {
        return c[0][0].isEmpty() && c[0][1].isEmpty()
            && c[1][0].isEmpty() && c[1][1].isEmpty()
            && c[2][0].isEmpty() && c[2][1].isEmpty();
    }

    public static boolean areLitParticlesEmpty(ArrayDeque<?>[][] c) {
        return c[3][0].isEmpty() && c[3][1].isEmpty();
    }

    public static boolean areAllParticlesEmpty(ArrayDeque<?>[][] c) {
        return c[0][0].isEmpty() && c[0][1].isEmpty()
            && c[1][0].isEmpty() && c[1][1].isEmpty()
            && c[2][0].isEmpty() && c[2][1].isEmpty()
            && c[3][0].isEmpty() && c[3][1].isEmpty();
    }

    // =========================================================================
    // Patch 8: Shown-frame FPS counter & zero-overhead PNG screenshot capture
    // =========================================================================

    /**
     * Called at the end of EntityRenderer.updateCameraAndRender (buq.a(FJ)),
     * right before frameFinish(). On unshown frames this returns immediately
     * in a single boolean check (~0.2 ns).
     */
    public static void onAfterRenderGui(Object mc, Object entityRenderer) {
        if (inGameLoop && !shownFrame) {
            return;
        }
        if (!handlesResolved) {
            ensureHandles(mc);
            if (!handlesResolved) return;
        }

        if (FpsAgentConfig.fpsCounter) {
            drawFpsCounter(mc, entityRenderer);
        }

        // Capture one-shot lossless PNG screenshot from the backbuffer right before Display.update()
        if (inWorldState && !screenshotTaken
                && FpsAgentConfig.screenshotPath != null
                && !FpsAgentConfig.screenshotPath.isEmpty()) {
            double elapsedSec = (frameNano - worldEnteredNano) / 1_000_000_000.0;
            if (elapsedSec >= FpsAgentConfig.screenshotDelaySec) {
                screenshotTaken = true;
                captureScreenshot(mc, FpsAgentConfig.screenshotPath);
            }
        }
    }

    private static void drawFpsCounter(Object mc, Object entityRenderer) {
        try {
            Object settings = fMcSettings.get(mc);
            Object world = fMcWorld.get(mc);
            Object screen = fMcCurrentScreen.get(mc);
            Object fontRenderer = fMcFontRenderer.get(mc);
            if (settings == null || fontRenderer == null) return;

            boolean hideGui = fOptHideGui.getBoolean(settings);
            boolean showDebug = fOptShowDebug.getBoolean(settings);

            // Hide custom counter when F3 debug screen is open in-world (no collision with F3 FPS line)
            if (world != null && screen == null && showDebug) {
                return;
            }

            int fps = ((Integer) mMcGetDebugFps.invoke(null)).intValue();
            if (fps != cachedFpsValue) {
                cachedFpsValue = fps;
                cachedFpsText = fps + " FPS";
            }

            // Ensure 2D overlay projection is active (especially needed when F1 hides HUD)
            mSetupOverlay.invoke(entityRenderer);

            float scale = (world != null && screen == null && hideGui) ? 2.5F : 1.0F;
            mGlPushMatrix.invoke(null);
            if (scale != 1.0F) {
                mGlScale.invoke(null, scale, scale, 1.0F);
            }
            mGlEnableBlend.invoke(null);
            mGlEnableAlpha.invoke(null);
            mGlEnableTex2D.invoke(null);
            mGlColor.invoke(null, 1.0F, 1.0F, 1.0F, 1.0F);
            float pos = (scale > 1.0F) ? 2.0F : 4.0F;
            mDrawStringShad.invoke(fontRenderer, cachedFpsText, pos, pos, 0xFFFFFF);
            mGlPopMatrix.invoke(null);
        } catch (Throwable ignored) {
        }
    }

    private static void captureScreenshot(Object mc, final String path) {
        try {
            final int w = fMcDisplayW.getInt(mc);
            final int h = fMcDisplayH.getInt(mc);
            if (w <= 0 || h <= 0) return;

            final ByteBuffer buf = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder());
            // GL_RGBA = 0x1908, GL_UNSIGNED_BYTE = 0x1401 (fast readback on GL thread)
            mGlReadPixels.invoke(null, 0, 0, w, h, 0x1908, 0x1401, buf);

            // Encode & write PNG off the render thread so frame pacing is never stalled
            Thread writer = new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
                        int[] pixels = new int[w * h];
                        for (int y = 0; y < h; y++) {
                            int srcRow = (h - 1 - y) * w * 4;
                            int dstRow = y * w;
                            for (int x = 0; x < w; x++) {
                                int idx = srcRow + x * 4;
                                int r = buf.get(idx) & 0xFF;
                                int g = buf.get(idx + 1) & 0xFF;
                                int b = buf.get(idx + 2) & 0xFF;
                                pixels[dstRow + x] = 0xFF000000 | (r << 16) | (g << 8) | b;
                            }
                        }
                        img.setRGB(0, 0, w, h, pixels, 0, w);

                        File out = new File(path);
                        File parent = out.getParentFile();
                        if (parent != null && !parent.exists()) {
                            parent.mkdirs();
                        }
                        ImageIO.write(img, "png", out);
                        System.out.println("[fpsagent] Saved screenshot: " + out.getAbsolutePath() + " (" + w + "x" + h + ")");
                    } catch (Throwable t) {
                        System.err.println("[fpsagent] Screenshot write failed: " + t);
                    }
                }
            }, "fpsagent-screenshot");
            writer.setDaemon(false); // ensure PNG finishes flushing before JVM exits
            writer.start();
        } catch (Throwable t) {
            System.err.println("[fpsagent] Screenshot capture failed: " + t);
        }
    }

    // =========================================================================
    // Automated Benchmark Tick Hook (20 TPS — zero cost on render loop!)
    // =========================================================================

    /**
     * Called once per game tick (20 Hz) at the end of Minecraft.runTick (bib.t()).
     * Handles optional hands-free benchmark automation: autoWorld, autoF1, autoF3,
     * lockLookUp (yaw=0, pitch=-90), and autoExitSec.
     */
    public static void onTick(Object mc) {
        if (FpsAgentConfig.autoWorld.isEmpty()
                && !FpsAgentConfig.autoF1
                && !FpsAgentConfig.autoF3
                && !FpsAgentConfig.lockLookUp
                && FpsAgentConfig.autoExitSec <= 0.0) {
            return;
        }
        if (!handlesResolved) {
            ensureHandles(mc);
            if (!handlesResolved) return;
        }
        try {
            Object world = fMcWorld.get(mc);
            Object screen = fMcCurrentScreen.get(mc);

            // Auto-join singleplayer world from the title screen
            if (world == null && !autoWorldAttempted && !FpsAgentConfig.autoWorld.isEmpty() && screen != null) {
                String clsName = screen.getClass().getName();
                // blr = GuiMainMenu
                if ("blr".equals(clsName) || clsName.endsWith("GuiMainMenu")) {
                    autoWorldAttempted = true;
                    System.out.println("[fpsagent] Auto-launching world: " + FpsAgentConfig.autoWorld);
                    mMcLaunchServer.invoke(mc, FpsAgentConfig.autoWorld, FpsAgentConfig.autoWorld, null);
                    return;
                }
            }

            // In-world automation
            if (world != null) {
                // Keep automated benchmark runs unpaused if the desktop WM unfocuses the window
                if (FpsAgentConfig.autoExitSec > 0.0 && screen != null) {
                    String sName = screen.getClass().getName();
                    if ("blg".equals(sName) || sName.endsWith("GuiIngameMenu")) {
                        mMcDisplayGui.invoke(mc, (Object) null);
                    }
                }

                if (!worldAutomationApplied) {
                    Object settings = fMcSettings.get(mc);
                    if (settings != null) {
                        if (FpsAgentConfig.autoF1) {
                            fOptHideGui.setBoolean(settings, true);
                        }
                        if (FpsAgentConfig.autoF3) {
                            fOptShowDebug.setBoolean(settings, true);
                        }
                    }
                    worldAutomationApplied = true;
                }

                if (FpsAgentConfig.lockLookUp) {
                    Object player = fMcPlayer.get(mc);
                    if (player != null) {
                        fEntityYaw.setFloat(player, 0.0F);
                        fEntityPitch.setFloat(player, -90.0F);
                        fEntityPrevYaw.setFloat(player, 0.0F);
                        fEntityPrevPitch.setFloat(player, -90.0F);
                    }
                }

                if (!exitRequested && FpsAgentConfig.autoExitSec > 0.0 && inWorldState && worldEnteredNano > 0L) {
                    double elapsedSec = (System.nanoTime() - worldEnteredNano) / 1_000_000_000.0;
                    boolean screenshotPending = !screenshotTaken
                            && FpsAgentConfig.screenshotPath != null
                            && !FpsAgentConfig.screenshotPath.isEmpty()
                            && FpsAgentConfig.screenshotDelaySec <= FpsAgentConfig.autoExitSec + 2.0;
                    if (elapsedSec >= FpsAgentConfig.autoExitSec && !screenshotPending) {
                        exitRequested = true;
                        System.out.println("[fpsagent] autoExitSec reached (" + String.format("%.1f", elapsedSec) + "s); shutting down cleanly.");
                        mMcShutdown.invoke(mc);
                    }
                }
            }
        } catch (Throwable t) {
            System.err.println("[fpsagent] onTick automation error: " + t);
        }
    }

    public static void onShutdown() {
        if (statsSamples > 0) {
            long avg = Math.round((double) statsSumFps / statsSamples);
            String summary = String.format(
                    "[fpsagent] Session FPS summary (post-warmup, %d samples): avg=%d peak=%d min=%d",
                    statsSamples, avg, statsPeakFps, statsMinFps == Long.MAX_VALUE ? 0 : statsMinFps);
            System.out.println(summary);
            if (logWriter != null) {
                try {
                    logWriter.write("# " + summary + "\n");
                    logWriter.flush();
                } catch (IOException ignored) {
                }
            }
        }
        if (logWriter != null) {
            try {
                logWriter.close();
            } catch (IOException ignored) {
            }
            logWriter = null;
        }
    }

    // =========================================================================
    // Lazy Reflective Binding (runs ONCE at startup)
    // =========================================================================

    private static void ensureHandles(Object mc) {
        if (handlesResolved || handlesFailed || mc == null) return;
        try {
            Class<?> mcClass = mc.getClass();
            mcClassLoader = mcClass.getClassLoader();

            fMcWorld = mcClass.getField("f");
            fMcPlayer = mcClass.getField("h");
            fMcFontRenderer = mcClass.getField("k");
            fMcCurrentScreen = mcClass.getField("m");
            fMcSettings = mcClass.getField("t");
            fMcDisplayW = mcClass.getField("d");
            fMcDisplayH = mcClass.getField("e");
            mMcGetDebugFps = mcClass.getMethod("af");
            mMcShutdown = mcClass.getMethod("n");

            Class<?> amxClass = Class.forName("amx", false, mcClassLoader);
            mMcLaunchServer = mcClass.getMethod("a", String.class, String.class, amxClass);

            Class<?> blkClass = Class.forName("blk", false, mcClassLoader);
            mMcDisplayGui = mcClass.getMethod("a", blkClass);

            Class<?> bidClass = Class.forName("bid", false, mcClassLoader);
            fOptHideGui = bidClass.getField("av");
            fOptShowDebug = bidClass.getField("ax");

            Class<?> vgClass = Class.forName("vg", false, mcClassLoader);
            fEntityYaw = vgClass.getField("v");
            fEntityPitch = vgClass.getField("w");
            fEntityPrevYaw = vgClass.getField("x");
            fEntityPrevPitch = vgClass.getField("y");

            Class<?> buqClass = Class.forName("buq", false, mcClassLoader);
            mSetupOverlay = buqClass.getMethod("j");

            Class<?> bipClass = Class.forName("bip", false, mcClassLoader);
            mDrawStringShad = bipClass.getMethod("a", String.class, float.class, float.class, int.class);

            Class<?> busClass = Class.forName("bus", false, mcClassLoader);
            mGlPushMatrix = busClass.getMethod("G");
            mGlPopMatrix = busClass.getMethod("H");
            mGlScale = busClass.getMethod("b", float.class, float.class, float.class);
            mGlColor = busClass.getMethod("c", float.class, float.class, float.class, float.class);
            mGlEnableBlend = busClass.getMethod("m");
            mGlEnableAlpha = busClass.getMethod("e");
            mGlEnableTex2D = busClass.getMethod("y");

            Class<?> displayClass = Class.forName("org.lwjgl.opengl.Display", false, mcClassLoader);
            mDisplayProcessMessages = displayClass.getMethod("processMessages");
            mDisplayIsActive = displayClass.getMethod("isActive");
            mDisplayIsCloseRequested = displayClass.getMethod("isCloseRequested");

            Class<?> sysClass = Class.forName("org.lwjgl.Sys", false, mcClassLoader);
            mSysGetTime = sysClass.getMethod("getTime");
            mSysGetTimerResolution = sysClass.getMethod("getTimerResolution");

            Class<?> gl11Class = Class.forName("org.lwjgl.opengl.GL11", false, mcClassLoader);
            mGlReadPixels = gl11Class.getMethod("glReadPixels",
                    int.class, int.class, int.class, int.class, int.class, int.class, ByteBuffer.class);

            handlesResolved = true;
        } catch (Throwable t) {
            handlesFailed = true;
            System.err.println("[fpsagent] Warning: failed to bind reflective handles: " + t);
        }
    }

    private static long readRealSystemMillis() {
        try {
            if (mSysGetTime != null && mSysGetTimerResolution != null) {
                long t = ((Long) mSysGetTime.invoke(null)).longValue();
                long res = ((Long) mSysGetTimerResolution.invoke(null)).longValue();
                return (t * 1000L) / res;
            }
        } catch (Throwable ignored) {
        }
        return System.currentTimeMillis();
    }

    private static int readMcDebugFps() {
        try {
            if (mMcGetDebugFps != null) {
                return ((Integer) mMcGetDebugFps.invoke(null)).intValue();
            }
        } catch (Throwable ignored) {
        }
        return 0;
    }

    private static void refreshDisplayFlags() {
        try {
            cachedDisplayActive = ((Boolean) mDisplayIsActive.invoke(null)).booleanValue();
            cachedCloseRequested = ((Boolean) mDisplayIsCloseRequested.invoke(null)).booleanValue();
        } catch (Throwable ignored) {
        }
    }

    private static void invokeProcessMessages() {
        try {
            if (mDisplayProcessMessages != null) {
                mDisplayProcessMessages.invoke(null);
            }
        } catch (Throwable ignored) {
        }
    }
}
