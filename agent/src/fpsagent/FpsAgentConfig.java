package fpsagent;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Configuration for all 11 performance patches, Hard Mode (F3/HUD/Hand)
 * toggles, telemetry logging, and automated benchmark controls.
 *
 * <p>Every setting can be passed either via agent arguments:
 * {@code -javaagent:fpsagent.jar=decoupler=true,handShown=false,logFile=fps.log}
 * or via JVM system properties:
 * {@code -Dfpsagent.decoupler=true -Dfpsagent.handShown=false}
 * (system properties take precedence when both are provided).
 */
public final class FpsAgentConfig {

    // --- The 11 core performance patches from the video ---
    /** Patch 1: Decouple Display.update() to presentHz (default 60 Hz). */
    public static boolean decoupler = true;
    /** Target monitor present rate in Hz when decoupler is enabled. */
    public static int presentHz = 60;

    /** Patch 2: Update OpenAL sound listener only on shown frames. */
    public static boolean sound = true;

    /** Patch 3: Skip glGetError() / checkGLError() driver stalls. */
    public static boolean noGlErrors = true;

    /** Patch 4: Remove Thread.yield(), redundant pre-FBO clear, and leftover Twitch stream indicator. */
    public static boolean cleanLoop = true;

    /** Patch 5: Send constant lightmap texture matrix & glTexParameteri settings once per second. */
    public static boolean lightmapOnce = true;

    /** Patch 6: Cache GPU GL_VIEWPORT query in ActiveRenderInfo, refreshing 4 times/sec (250 ms). */
    public static boolean viewportCache = true;

    /** Patch 7: Run EntityRenderer.getMouseOver (crosshair block/entity raycast) on shown frames only. */
    public static boolean raycastShown = true;

    /** Patch 8: Draw lightweight custom FPS counter on shown frames only (zero cost on unshown frames). */
    public static boolean fpsCounter = true;

    /** Patch 9: Read System.nanoTime() once per frame and share across the agent, loop, and getSystemTime(). */
    public static boolean singleClock = true;

    /** Patch 10: Deduplicate block texture filter (setBlurMipmapDirect) & glViewport calls. */
    public static boolean dedupState = true;

    /** Patch 11: Skip particle setup and rendering when zero particles exist. */
    public static boolean skipEmptyParticles = true;

    // --- Hard Mode (F3 open, HUD & first-person hand) ---
    /** Draw 2D HUD, hotbar, F3 debug overlay, and toasts on shown frames only (when no GUI screen is open). */
    public static boolean hudShown = true;

    /**
     * Draw the first-person hand layer on shown frames only.
     * Set to false for the "strict version" shown in the video (~95k FPS vs ~198k FPS with F3 open).
     */
    public static boolean handShown = true;

    // --- Uncounted / experimental option mentioned in "Ethics and conclusions" ---
    /**
     * Skip Display.swapBuffers() completely (keeps processMessages alive at 60 Hz).
     * Explicitly OFF by default and NOT counted as a legitimate run, matching the video's rules.
     */
    public static boolean noSwap = false;

    // --- Telemetry & automated benchmarking (zero external screen-recorder overhead) ---
    /** Path to write FPS log entries (empty = disabled). */
    public static String logFile = "";
    /** Logging interval in milliseconds (default 2000 ms = every 2 seconds, matching the video). */
    public static long logIntervalMs = 2000L;

    /** Optional PNG screenshot path captured automatically on a shown frame after screenshotDelaySec. */
    public static String screenshotPath = "";
    /** Seconds after entering a world before capturing screenshotPath. */
    public static double screenshotDelaySec = 10.0;

    /** Optional automatic clean shutdown after N seconds in-world (0 = disabled). */
    public static double autoExitSec = 0.0;

    /** Optional singleplayer world folder name to automatically open from the main menu (e.g. "fpsvoid"). */
    public static String autoWorld = "";

    /** Optional initial HUD/debug toggles when entering a world (for automated runs). */
    public static boolean autoF1 = false;
    public static boolean autoF3 = false;
    /** Lock player look straight up (yaw=0, pitch=-90) on world entry for automated runs without mouse look. */
    public static boolean lockLookUp = false;

    /** Verbose patch diagnostics. */
    public static boolean verbose = false;

    private FpsAgentConfig() {}

    public static void load(String agentArgs) {
        Map<String, String> parsed = new LinkedHashMap<String, String>();
        if (agentArgs != null && !agentArgs.trim().isEmpty()) {
            String[] parts = agentArgs.split("[,;]");
            for (String part : parts) {
                String trimmed = part.trim();
                if (trimmed.isEmpty()) continue;
                int eq = trimmed.indexOf('=');
                if (eq > 0) {
                    parsed.put(trimmed.substring(0, eq).trim(), trimmed.substring(eq + 1).trim());
                } else {
                    parsed.put(trimmed, "true");
                }
            }
        }

        // Support shorthand "all=false" to easily test vanilla baseline or single-patch isolation
        boolean defaultPatchEnabled = getBool(parsed, "all", true);

        decoupler = getBool(parsed, "decoupler", defaultPatchEnabled);
        presentHz = Math.max(1, getInt(parsed, "presentHz", 60));
        sound = getBool(parsed, "sound", defaultPatchEnabled);
        noGlErrors = getBool(parsed, "noGlErrors", defaultPatchEnabled);
        cleanLoop = getBool(parsed, "cleanLoop", defaultPatchEnabled);
        lightmapOnce = getBool(parsed, "lightmapOnce", defaultPatchEnabled);
        viewportCache = getBool(parsed, "viewportCache", defaultPatchEnabled);
        raycastShown = getBool(parsed, "raycastShown", defaultPatchEnabled);
        fpsCounter = getBool(parsed, "fpsCounter", defaultPatchEnabled);
        singleClock = getBool(parsed, "singleClock", defaultPatchEnabled);
        dedupState = getBool(parsed, "dedupState", defaultPatchEnabled);
        skipEmptyParticles = getBool(parsed, "skipEmptyParticles", defaultPatchEnabled);

        hudShown = getBool(parsed, "hudShown", defaultPatchEnabled);
        handShown = getBool(parsed, "handShown", defaultPatchEnabled);
        noSwap = getBool(parsed, "noSwap", false);

        logFile = getString(parsed, "logFile", "");
        logIntervalMs = Math.max(100L, getLong(parsed, "logIntervalMs", 2000L));
        screenshotPath = getString(parsed, "screenshotPath", "");
        screenshotDelaySec = Math.max(0.0, getDouble(parsed, "screenshotDelaySec", 10.0));
        autoExitSec = Math.max(0.0, getDouble(parsed, "autoExitSec", 0.0));
        autoWorld = getString(parsed, "autoWorld", "");
        autoF1 = getBool(parsed, "autoF1", false);
        autoF3 = getBool(parsed, "autoF3", false);
        lockLookUp = getBool(parsed, "lockLookUp", false);
        verbose = getBool(parsed, "verbose", false);
    }

    public static int enabledCorePatchCount() {
        int n = 0;
        if (decoupler) n++;
        if (sound) n++;
        if (noGlErrors) n++;
        if (cleanLoop) n++;
        if (lightmapOnce) n++;
        if (viewportCache) n++;
        if (raycastShown) n++;
        if (fpsCounter) n++;
        if (singleClock) n++;
        if (dedupState) n++;
        if (skipEmptyParticles) n++;
        return n;
    }

    public static String summary() {
        return "decoupler=" + decoupler + "(" + presentHz + "Hz)"
                + " sound=" + sound
                + " noGlErrors=" + noGlErrors
                + " cleanLoop=" + cleanLoop
                + " lightmapOnce=" + lightmapOnce
                + " viewportCache=" + viewportCache
                + " raycastShown=" + raycastShown
                + " fpsCounter=" + fpsCounter
                + " singleClock=" + singleClock
                + " dedupState=" + dedupState
                + " skipEmptyParticles=" + skipEmptyParticles
                + " | hudShown=" + hudShown
                + " handShown=" + handShown
                + (noSwap ? " NO_SWAP=true(UNCOUNTED)" : "");
    }

    private static String resolve(Map<String, String> args, String key) {
        String sys = System.getProperty("fpsagent." + key);
        if (sys != null) return sys.trim();
        return args.get(key);
    }

    private static boolean getBool(Map<String, String> args, String key, boolean def) {
        String v = resolve(args, key);
        if (v == null || v.isEmpty()) return def;
        return "true".equalsIgnoreCase(v) || "1".equals(v) || "yes".equalsIgnoreCase(v) || "on".equalsIgnoreCase(v);
    }

    private static int getInt(Map<String, String> args, String key, int def) {
        String v = resolve(args, key);
        if (v == null || v.isEmpty()) return def;
        try {
            return Integer.parseInt(v);
        } catch (NumberFormatException e) {
            return def;
        }
    }

    private static long getLong(Map<String, String> args, String key, long def) {
        String v = resolve(args, key);
        if (v == null || v.isEmpty()) return def;
        try {
            return Long.parseLong(v);
        } catch (NumberFormatException e) {
            return def;
        }
    }

    private static double getDouble(Map<String, String> args, String key, double def) {
        String v = resolve(args, key);
        if (v == null || v.isEmpty()) return def;
        try {
            return Double.parseDouble(v);
        } catch (NumberFormatException e) {
            return def;
        }
    }

    private static String getString(Map<String, String> args, String key, String def) {
        String v = resolve(args, key);
        return v != null ? v : def;
    }
}
