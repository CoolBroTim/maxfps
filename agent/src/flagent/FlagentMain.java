package flagent;

import java.lang.instrument.Instrumentation;

/**
 * Java Agent entry point (-javaagent:flagent.jar).
 *
 * Runs right before Minecraft's Main class loads and registers an ASM bytecode
 * transformer to apply the 11 performance patches directly to Vanilla 1.12.2
 * (+ OptiFine HD U G5) with zero mod loader overhead.
 */
public final class FlagentMain {

    private FlagentMain() {}

    public static void premain(String agentArgs, Instrumentation inst) {
        FlagentConfig.load(agentArgs);
        FlagentRuntime.init();
        LwjglJava25Fix.applyIfNeeded();

        int count = FlagentConfig.enabledCorePatchCount();
        System.out.println("[flagent] premain: " + count + " patches loaded");
        if (FlagentConfig.verbose) {
            System.out.println("[flagent] config: " + FlagentConfig.summary());
        }
        if (FlagentConfig.noSwap) {
            System.out.println("[flagent] WARNING: noSwap=true is enabled (screen swap disabled; NOT counted per rules)");
        }

        Runtime.getRuntime().addShutdownHook(new Thread(new Runnable() {
            @Override
            public void run() {
                FlagentRuntime.onShutdown();
            }
        }, "flagent-shutdown"));

        inst.addTransformer(new FlagentTransformer(), false);
    }
}
