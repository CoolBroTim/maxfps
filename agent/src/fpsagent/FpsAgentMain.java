package fpsagent;

import java.lang.instrument.Instrumentation;

/**
 * Java Agent entry point (-javaagent:fpsagent.jar).
 *
 * Runs right before Minecraft's Main class loads and registers an ASM bytecode
 * transformer to apply the 11 performance patches directly to Vanilla 1.12.2
 * (+ OptiFine HD U G5) with zero mod loader overhead.
 */
public final class FpsAgentMain {

    private FpsAgentMain() {}

    public static void premain(String agentArgs, Instrumentation inst) {
        FpsAgentConfig.load(agentArgs);
        FpsAgentRuntime.init();
        LwjglJava25Fix.applyIfNeeded();

        int count = FpsAgentConfig.enabledCorePatchCount();
        System.out.println("[fpsagent] premain: " + count + " patches loaded");
        if (FpsAgentConfig.verbose) {
            System.out.println("[fpsagent] config: " + FpsAgentConfig.summary());
        }
        if (FpsAgentConfig.noSwap) {
            System.out.println("[fpsagent] WARNING: noSwap=true is enabled (screen swap disabled; NOT counted per rules)");
        }

        Runtime.getRuntime().addShutdownHook(new Thread(new Runnable() {
            @Override
            public void run() {
                FpsAgentRuntime.onShutdown();
            }
        }, "fpsagent-shutdown"));

        inst.addTransformer(new FpsAgentTransformer(), false);
    }
}
