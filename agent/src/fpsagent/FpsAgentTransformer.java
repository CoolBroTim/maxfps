package fpsagent;

import java.io.IOException;
import java.io.InputStream;
import java.lang.instrument.ClassFileTransformer;
import java.security.ProtectionDomain;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.IntInsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;

/**
 * ASM bytecode transformer implementing all 11 performance patches + Hard Mode
 * HUD/F3/Hand shown-frame throttling for Vanilla Minecraft 1.12.2 (+ OptiFine HD U G5).
 *
 * Obfuscated Minecraft 1.12.2 class mapping:
 *   bib    -> net.minecraft.client.Minecraft
 *   buq    -> net.minecraft.client.renderer.EntityRenderer
 *   cho    -> net.minecraft.client.audio.SoundHandler
 *   bhv    -> net.minecraft.client.renderer.ActiveRenderInfo
 *   bus    -> net.minecraft.client.renderer.GlStateManager
 *   cdf    -> net.minecraft.client.renderer.texture.AbstractTexture
 *   btg    -> net.minecraft.client.particle.ParticleManager
 *   Config -> OptiFine Config
 */
public final class FpsAgentTransformer implements ClassFileTransformer, Opcodes {

    private static final String RUNTIME = "fpsagent/FpsAgentRuntime";

    @Override
    public byte[] transform(ClassLoader loader,
                            String className,
                            Class<?> classBeingRedefined,
                            ProtectionDomain protectionDomain,
                            byte[] classfileBuffer) {
        if (className == null) {
            return null;
        }
        return transformBytes(className, classfileBuffer, loader);
    }

    /**
     * Exposed as package-public so BytecodeVerifyTool can transform and verify
     * classes offline directly from minecraft-1.12.2-client.jar + OptiFine.
     */
    public byte[] transformBytes(String className, byte[] classfileBuffer, ClassLoader loader) {
        if (!isTargetClass(className)) {
            return null;
        }
        try {
            ClassNode cn = new ClassNode();
            ClassReader cr = new ClassReader(classfileBuffer);
            cr.accept(cn, ClassReader.EXPAND_FRAMES);

            boolean modified = false;
            if ("bib".equals(className)) {
                modified = patchMinecraft(cn);
            } else if ("buq".equals(className)) {
                modified = patchEntityRenderer(cn);
            } else if ("cho".equals(className)) {
                modified = patchSoundHandler(cn);
            } else if ("bhv".equals(className)) {
                modified = patchActiveRenderInfo(cn);
            } else if ("bus".equals(className)) {
                modified = patchGlStateManager(cn);
            } else if ("cdf".equals(className)) {
                modified = patchAbstractTexture(cn);
            } else if ("btg".equals(className)) {
                modified = patchParticleManager(cn);
            } else if ("Config".equals(className)) {
                modified = patchOptiFineConfig(cn);
            }

            if (!modified) {
                return null;
            }

            SafeClassWriter cw = new SafeClassWriter(loader);
            cn.accept(cw);
            System.out.println("[fpsagent] patched " + className);
            return cw.toByteArray();
        } catch (Throwable t) {
            System.err.println("[fpsagent] ERROR patching " + className + ": " + t);
            t.printStackTrace(System.err);
            return null;
        }
    }

    public static boolean isTargetClass(String className) {
        return "bib".equals(className)
                || "buq".equals(className)
                || "cho".equals(className)
                || "bhv".equals(className)
                || "bus".equals(className)
                || "cdf".equals(className)
                || "btg".equals(className)
                || "Config".equals(className);
    }

    // =========================================================================
    // 1. bib (net.minecraft.client.Minecraft)
    //    Patches: 1 (decoupler), 3 (noGlErrors), 4 (cleanLoop), 9 (singleClock),
    //             Hard Mode toasts, and 20 TPS automation hook
    // =========================================================================
    private boolean patchMinecraft(ClassNode cn) {
        boolean modified = false;

        for (MethodNode mn : cn.methods) {
            // --- bib.az()V : runGameLoop() ---
            if ("az".equals(mn.name) && "()V".equals(mn.desc)) {
                patchRunGameLoop(mn);
                modified = true;
            }
            // --- bib.i()V : updateDisplay() (Patch 1: Display Decoupler) ---
            else if ("i".equals(mn.name) && "()V".equals(mn.desc) && FpsAgentConfig.decoupler) {
                InsnList pre = new InsnList();
                LabelNode doUpdate = new LabelNode();
                pre.add(new VarInsnNode(ALOAD, 0));
                pre.add(new FieldInsnNode(GETFIELD, "bib", "f", "Lbsb;"));
                pre.add(new JumpInsnNode(IFNULL, doUpdate));
                pre.add(new InsnNode(ICONST_1));
                pre.add(new MethodInsnNode(INVOKESTATIC, RUNTIME, "shouldUpdateDisplay", "(Z)Z", false));
                pre.add(new JumpInsnNode(IFNE, doUpdate));
                pre.add(new InsnNode(RETURN));
                pre.add(doUpdate);
                mn.instructions.insert(pre);
                modified = true;
            }
            // --- bib.a(Ljava/lang/String;)V : checkGLError() (Patch 3: No GL error checks) ---
            else if ("a".equals(mn.name) && "(Ljava/lang/String;)V".equals(mn.desc) && FpsAgentConfig.noGlErrors) {
                replaceWithVoidReturn(mn);
                modified = true;
            }
            // --- bib.I()J : getSystemTime() (Patch 9: Single clock) ---
            else if ("I".equals(mn.name) && "()J".equals(mn.desc) && FpsAgentConfig.singleClock) {
                InsnList pre = new InsnList();
                LabelNode fallback = new LabelNode();
                pre.add(new MethodInsnNode(INVOKESTATIC, RUNTIME, "getFrameMillisOrNeg", "()J", false));
                pre.add(new InsnNode(DUP2));
                pre.add(new InsnNode(LCONST_0));
                pre.add(new InsnNode(LCMP));
                pre.add(new JumpInsnNode(IFLT, fallback));
                pre.add(new InsnNode(LRETURN));
                pre.add(fallback);
                pre.add(new InsnNode(POP2));
                mn.instructions.insert(pre);
                modified = true;
            }
            // --- bib.t()V : runTick() (20 TPS automation hook — zero impact on render loop) ---
            else if ("t".equals(mn.name) && "()V".equals(mn.desc)) {
                AbstractInsnNode insn = mn.instructions.getFirst();
                while (insn != null) {
                    AbstractInsnNode next = insn.getNext();
                    if (insn.getOpcode() == RETURN) {
                        InsnList call = new InsnList();
                        call.add(new VarInsnNode(ALOAD, 0));
                        call.add(new MethodInsnNode(INVOKESTATIC, RUNTIME, "onTick", "(Ljava/lang/Object;)V", false));
                        mn.instructions.insertBefore(insn, call);
                    }
                    insn = next;
                }
                modified = true;
            }
        }
        return modified;
    }

    private void patchRunGameLoop(MethodNode mn) {
        boolean replacedFirstNano = false;

        AbstractInsnNode insn = mn.instructions.getFirst();
        while (insn != null) {
            AbstractInsnNode next = insn.getNext();

            // 1. Replace first System.nanoTime() with FpsAgentRuntime.beginFrame(this, this.f != null);
            //    replace subsequent System.nanoTime() calls with getFrameNano() if Patch 9 is enabled.
            if (insn.getOpcode() == INVOKESTATIC && insn instanceof MethodInsnNode) {
                MethodInsnNode m = (MethodInsnNode) insn;
                if ("java/lang/System".equals(m.owner) && "nanoTime".equals(m.name) && "()J".equals(m.desc)) {
                    if (!replacedFirstNano) {
                        replacedFirstNano = true;
                        InsnList rep = new InsnList();
                        LabelNode noWorld = new LabelNode();
                        LabelNode afterWorld = new LabelNode();
                        rep.add(new VarInsnNode(ALOAD, 0));
                        rep.add(new VarInsnNode(ALOAD, 0));
                        rep.add(new FieldInsnNode(GETFIELD, "bib", "f", "Lbsb;"));
                        rep.add(new JumpInsnNode(IFNULL, noWorld));
                        rep.add(new InsnNode(ICONST_1));
                        rep.add(new JumpInsnNode(GOTO, afterWorld));
                        rep.add(noWorld);
                        rep.add(new InsnNode(ICONST_0));
                        rep.add(afterWorld);
                        rep.add(new MethodInsnNode(INVOKESTATIC, RUNTIME, "beginFrame", "(Ljava/lang/Object;Z)J", false));
                        mn.instructions.insertBefore(insn, rep);
                        mn.instructions.remove(insn);
                        insn = next;
                        continue;
                    } else if (FpsAgentConfig.singleClock) {
                        m.owner = RUNTIME;
                        m.name = "getFrameNano";
                        m.desc = "()J";
                    }
                }
                // Patch 1: Avoid synchronized GlobalLock on Display.isCloseRequested() on unshown frames
                else if (FpsAgentConfig.decoupler
                        && "org/lwjgl/opengl/Display".equals(m.owner)
                        && "isCloseRequested".equals(m.name)
                        && "()Z".equals(m.desc)) {
                    m.owner = RUNTIME;
                    m.name = "isDisplayCloseRequestedFast";
                    m.desc = "()Z";
                }
                // Patch 4a: Remove Thread.yield() in main loop
                else if (FpsAgentConfig.cleanLoop
                        && "java/lang/Thread".equals(m.owner)
                        && "yield".equals(m.name)
                        && "()V".equals(m.desc)) {
                    mn.instructions.remove(insn);
                    insn = next;
                    continue;
                }
                // Patch 4b: Remove redundant pre-FBO GlStateManager.clear(16640) when in-world
                // (In-world rendering clears inside EntityRenderer.renderWorldPass; keep clear on menus)
                else if (FpsAgentConfig.cleanLoop
                        && "bus".equals(m.owner)
                        && "m".equals(m.name)
                        && "(I)V".equals(m.desc)) {
                    AbstractInsnNode prev = prevRealInsn(insn);
                    if (prev instanceof IntInsnNode && ((IntInsnNode) prev).operand == 16640) {
                        LabelNode skipClear = new LabelNode();
                        InsnList guard = new InsnList();
                        guard.add(new VarInsnNode(ALOAD, 0));
                        guard.add(new FieldInsnNode(GETFIELD, "bib", "f", "Lbsb;"));
                        guard.add(new JumpInsnNode(IFNONNULL, skipClear));
                        mn.instructions.insertBefore(prev, guard);
                        mn.instructions.insert(insn, skipClear);
                    }
                }
            }

            // Patch 4c: Remove leftover Twitch stream indicator block (pushMatrix; o.b(Y.b); popMatrix;)
            if (FpsAgentConfig.cleanLoop
                    && insn.getOpcode() == INVOKEVIRTUAL
                    && insn instanceof MethodInsnNode) {
                MethodInsnNode m = (MethodInsnNode) insn;
                if ("buq".equals(m.owner) && "b".equals(m.name) && "(F)V".equals(m.desc)) {
                    // Check exact 8-instruction pattern:
                    // bus.G(); aload_0; getfield o; aload_0; getfield Y; getfield bih.b; buq.b(F); bus.H();
                    AbstractInsnNode n1 = nextRealInsn(insn);
                    AbstractInsnNode p1 = prevRealInsn(insn); // getfield bih.b
                    AbstractInsnNode p2 = prevRealInsn(p1);   // getfield bib.Y
                    AbstractInsnNode p3 = prevRealInsn(p2);   // aload_0
                    AbstractInsnNode p4 = prevRealInsn(p3);   // getfield bib.o
                    AbstractInsnNode p5 = prevRealInsn(p4);   // aload_0
                    AbstractInsnNode p6 = prevRealInsn(p5);   // bus.G()
                    if (isStaticCall(p6, "bus", "G", "()V")
                            && isStaticCall(n1, "bus", "H", "()V")
                            && p5 instanceof VarInsnNode && p3 instanceof VarInsnNode) {
                        AbstractInsnNode afterBlock = n1.getNext();
                        mn.instructions.remove(p6);
                        mn.instructions.remove(p5);
                        mn.instructions.remove(p4);
                        mn.instructions.remove(p3);
                        mn.instructions.remove(p2);
                        mn.instructions.remove(p1);
                        mn.instructions.remove(insn);
                        mn.instructions.remove(n1);
                        insn = afterBlock;
                        continue;
                    }
                }
                // Hard Mode (hudShown): Skip toast GUI + new ScaledResolution(this) on unshown frames
                else if (FpsAgentConfig.hudShown
                        && "bkc".equals(m.owner) && "a".equals(m.name) && "(Lbit;)V".equals(m.desc)) {
                    // Exact 7-instruction pattern:
                    // aload_0; getfield bib.aU; new bit; dup; aload_0; invokespecial bit.<init>; invokevirtual bkc.a
                    AbstractInsnNode p1 = prevRealInsn(insn); // invokespecial bit.<init>
                    AbstractInsnNode p2 = prevRealInsn(p1);   // aload_0
                    AbstractInsnNode p3 = prevRealInsn(p2);   // dup
                    AbstractInsnNode p4 = prevRealInsn(p3);   // new bit
                    AbstractInsnNode p5 = prevRealInsn(p4);   // getfield bib.aU
                    AbstractInsnNode p6 = prevRealInsn(p5);   // aload_0
                    if (p4 instanceof TypeInsnNode && "bit".equals(((TypeInsnNode) p4).desc)
                            && p5 instanceof FieldInsnNode && "aU".equals(((FieldInsnNode) p5).name)
                            && p6 instanceof VarInsnNode) {
                        LabelNode runToasts = new LabelNode();
                        LabelNode skipToasts = new LabelNode();
                        InsnList guard = new InsnList();
                        guard.add(new VarInsnNode(ALOAD, 0));
                        guard.add(new FieldInsnNode(GETFIELD, "bib", "f", "Lbsb;"));
                        guard.add(new JumpInsnNode(IFNULL, runToasts));
                        guard.add(new InsnNode(ICONST_1));
                        guard.add(new VarInsnNode(ALOAD, 0));
                        guard.add(new FieldInsnNode(GETFIELD, "bib", "m", "Lblk;"));
                        guard.add(new MethodInsnNode(INVOKESTATIC, RUNTIME, "canSkipHud", "(ZLjava/lang/Object;)Z", false));
                        guard.add(new JumpInsnNode(IFNE, skipToasts));
                        guard.add(runToasts);
                        mn.instructions.insertBefore(p6, guard);
                        mn.instructions.insert(insn, skipToasts);
                    }
                }
            }

            // End of frame marker before every RETURN
            if (insn.getOpcode() == RETURN) {
                mn.instructions.insertBefore(insn,
                        new MethodInsnNode(INVOKESTATIC, RUNTIME, "endFrame", "()V", false));
            }

            insn = next;
        }
    }

    // =========================================================================
    // 2. buq (net.minecraft.client.renderer.EntityRenderer)
    //    Patches: 1 (Display.isActive), 4 (stream indicator), 5 (lightmapOnce),
    //             7 (raycastShown), 8 (fpsCounter), 9 (singleClock),
    //             11 (skipEmptyParticles), Hard Mode (hudShown & handShown)
    // =========================================================================
    private boolean patchEntityRenderer(ClassNode cn) {
        boolean modified = false;

        for (MethodNode mn : cn.methods) {
            // --- buq.b(F)V : renderStreamIndicator() (Patch 4: No leftover Twitch indicator) ---
            if ("b".equals(mn.name) && "(F)V".equals(mn.desc) && FpsAgentConfig.cleanLoop) {
                replaceWithVoidReturn(mn);
                modified = true;
            }
            // --- buq.i()V : enableLightmap() (Patch 5: Lightmap texture setup once per second) ---
            else if ("i".equals(mn.name) && "()V".equals(mn.desc) && FpsAgentConfig.lightmapOnce) {
                if (patchEnableLightmap(mn)) {
                    modified = true;
                }
            }
            // --- buq.a(F)V : getMouseOver() (Patch 7: Raycast on shown frames only) ---
            else if ("a".equals(mn.name) && "(F)V".equals(mn.desc) && FpsAgentConfig.raycastShown) {
                InsnList pre = new InsnList();
                LabelNode cont = new LabelNode();
                pre.add(new VarInsnNode(ALOAD, 0));
                pre.add(new FieldInsnNode(GETFIELD, "buq", "h", "Lbib;"));
                pre.add(new FieldInsnNode(GETFIELD, "bib", "s", "Lbhc;"));
                pre.add(new MethodInsnNode(INVOKESTATIC, RUNTIME, "shouldRunRaycast", "(Ljava/lang/Object;)Z", false));
                pre.add(new JumpInsnNode(IFNE, cont));
                pre.add(new InsnNode(RETURN));
                pre.add(cont);
                mn.instructions.insert(pre);
                modified = true;
            }
            // --- buq.a(FJ)V : updateCameraAndRender() ---
            else if ("a".equals(mn.name) && "(FJ)V".equals(mn.desc)) {
                patchUpdateCameraAndRender(mn);
                modified = true;
            }
            // --- buq.a(IFJ)V : renderWorldPass() (Patch 11 particles + Hard Mode hand) ---
            else if ("a".equals(mn.name) && "(IFJ)V".equals(mn.desc)) {
                if (patchRenderWorldPass(mn)) {
                    modified = true;
                }
            }
        }
        return modified;
    }

    private boolean patchEnableLightmap(MethodNode mn) {
        // Wrap from SIPUSH 5890 (GL_TEXTURE) through the 4th bus.b(III)V (glTexParameteri)
        AbstractInsnNode startNode = null;
        AbstractInsnNode lastTexParam = null;
        int texParamCount = 0;

        for (AbstractInsnNode insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (startNode == null && insn.getOpcode() == SIPUSH && ((IntInsnNode) insn).operand == 5890) {
                startNode = insn;
            }
            if (startNode != null && isStaticCall(insn, "bus", "b", "(III)V")) {
                texParamCount++;
                lastTexParam = insn;
            }
        }

        if (startNode != null && lastTexParam != null && texParamCount >= 4) {
            LabelNode skipSetup = new LabelNode();
            InsnList guard = new InsnList();
            guard.add(new VarInsnNode(ALOAD, 0));
            guard.add(new FieldInsnNode(GETFIELD, "buq", "H", "Lcdg;"));
            guard.add(new MethodInsnNode(INVOKEVIRTUAL, "cdg", "b", "()I", false));
            guard.add(new MethodInsnNode(INVOKESTATIC, RUNTIME, "shouldSetupLightmap", "(I)Z", false));
            guard.add(new JumpInsnNode(IFEQ, skipSetup));
            mn.instructions.insertBefore(startNode, guard);
            mn.instructions.insert(lastTexParam, skipSetup);
            return true;
        }
        return false;
    }

    private void patchUpdateCameraAndRender(MethodNode mn) {
        boolean injectedHudSkip = false;
        boolean injectedGuiPrepSkip = false;
        boolean injectedAfterGui = false;

        AbstractInsnNode insn = mn.instructions.getFirst();
        while (insn != null) {
            AbstractInsnNode next = insn.getNext();

            // Patch 9: Single clock (replace System.nanoTime() inside updateCameraAndRender)
            if (FpsAgentConfig.singleClock && isStaticCall(insn, "java/lang/System", "nanoTime", "()J")) {
                MethodInsnNode m = (MethodInsnNode) insn;
                m.owner = RUNTIME;
                m.name = "getFrameNano";
                m.desc = "()J";
            }

            // Patch 1: Avoid synchronized GlobalLock on Display.isActive() on unshown frames
            if (FpsAgentConfig.decoupler && isStaticCall(insn, "org/lwjgl/opengl/Display", "isActive", "()Z")) {
                MethodInsnNode m = (MethodInsnNode) insn;
                m.owner = RUNTIME;
                m.name = "isDisplayActiveFast";
                m.desc = "()Z";
            }

            // Hard Mode (hudShown): Skip `new bit(this.h)` + Mouse.getX/Y when !shownFrame && in-world && screen==null
            if (FpsAgentConfig.hudShown && !injectedGuiPrepSkip
                    && insn.getOpcode() == NEW && insn instanceof TypeInsnNode
                    && "bit".equals(((TypeInsnNode) insn).desc)) {
                // Locate the 5 stores in order: ASTORE scaledRes, ISTORE w, ISTORE h, ISTORE mx, ISTORE my
                int[] slots = findGuiPrepSlots(insn);
                if (slots != null) {
                    AbstractInsnNode lastStore = findLastStoreNode(insn, slots[4]);
                    if (lastStore != null) {
                        injectedGuiPrepSkip = true;
                        LabelNode doPrep = new LabelNode();
                        LabelNode afterPrep = new LabelNode();
                        InsnList guard = new InsnList();
                        guard.add(new VarInsnNode(ALOAD, 0));
                        guard.add(new FieldInsnNode(GETFIELD, "buq", "h", "Lbib;"));
                        guard.add(new FieldInsnNode(GETFIELD, "bib", "f", "Lbsb;"));
                        guard.add(new JumpInsnNode(IFNULL, doPrep));
                        guard.add(new InsnNode(ICONST_1));
                        guard.add(new VarInsnNode(ALOAD, 0));
                        guard.add(new FieldInsnNode(GETFIELD, "buq", "h", "Lbib;"));
                        guard.add(new FieldInsnNode(GETFIELD, "bib", "m", "Lblk;"));
                        guard.add(new MethodInsnNode(INVOKESTATIC, RUNTIME, "canSkipHud", "(ZLjava/lang/Object;)Z", false));
                        guard.add(new JumpInsnNode(IFEQ, doPrep));
                        // Initialize slots cleanly for verifier before jumping past prep
                        guard.add(new InsnNode(ACONST_NULL));
                        guard.add(new VarInsnNode(ASTORE, slots[0]));
                        guard.add(new InsnNode(ICONST_0));
                        guard.add(new VarInsnNode(ISTORE, slots[1]));
                        guard.add(new InsnNode(ICONST_0));
                        guard.add(new VarInsnNode(ISTORE, slots[2]));
                        guard.add(new InsnNode(ICONST_0));
                        guard.add(new VarInsnNode(ISTORE, slots[3]));
                        guard.add(new InsnNode(ICONST_0));
                        guard.add(new VarInsnNode(ISTORE, slots[4]));
                        guard.add(new JumpInsnNode(GOTO, afterPrep));
                        guard.add(doPrep);
                        mn.instructions.insertBefore(insn, guard);
                        mn.instructions.insert(lastStore, afterPrep);
                    }
                }
            }

            // Hard Mode (hudShown): Skip HUD + F3 overlay (biq.a(F), setupOverlayRendering, etc.) on unshown frames
            // Match: getfield bid.av:Z; ifeq L_draw; aload_0; getfield h; getfield bib.m:Lblk; ifnull L_after_hud
            if (FpsAgentConfig.hudShown && !injectedHudSkip
                    && insn.getOpcode() == GETFIELD && insn instanceof FieldInsnNode
                    && "bid".equals(((FieldInsnNode) insn).owner)
                    && "av".equals(((FieldInsnNode) insn).name)) {
                AbstractInsnNode n1 = nextRealInsn(insn); // ifeq L_draw
                AbstractInsnNode n2 = nextRealInsn(n1);   // aload_0
                AbstractInsnNode n3 = nextRealInsn(n2);   // getfield buq.h
                AbstractInsnNode n4 = nextRealInsn(n3);   // getfield bib.m
                AbstractInsnNode n5 = nextRealInsn(n4);   // ifnull L_after_hud
                if (n1 instanceof JumpInsnNode && n1.getOpcode() == IFEQ
                        && n4 instanceof FieldInsnNode && "m".equals(((FieldInsnNode) n4).name)
                        && n5 instanceof JumpInsnNode && n5.getOpcode() == IFNULL) {
                    LabelNode drawHudLabel = ((JumpInsnNode) n1).label;
                    LabelNode afterHud = ((JumpInsnNode) n5).label;
                    InsnList guard = new InsnList();
                    guard.add(new InsnNode(ICONST_1));
                    guard.add(new VarInsnNode(ALOAD, 0));
                    guard.add(new FieldInsnNode(GETFIELD, "buq", "h", "Lbib;"));
                    guard.add(new FieldInsnNode(GETFIELD, "bib", "m", "Lblk;"));
                    guard.add(new MethodInsnNode(INVOKESTATIC, RUNTIME, "canSkipHud", "(ZLjava/lang/Object;)Z", false));
                    guard.add(new JumpInsnNode(IFNE, afterHud));
                    // Insert right AFTER drawHudLabel (offset 728) so BOTH the `hideGUI==false` branch
                    // AND fallthrough hit the shown-frame guard!
                    mn.instructions.insert(drawHudLabel, guard);
                    injectedHudSkip = true;
                }
            }

            // Patch 8 (FPS counter on shown frames) & screenshot hook: right before OptiFine's frameFinish()
            if (!injectedAfterGui
                    && insn.getOpcode() == INVOKESPECIAL && insn instanceof MethodInsnNode
                    && "buq".equals(((MethodInsnNode) insn).owner)
                    && "frameFinish".equals(((MethodInsnNode) insn).name)
                    && "()V".equals(((MethodInsnNode) insn).desc)) {
                AbstractInsnNode aload0 = prevRealInsn(insn);
                AbstractInsnNode anchor = (aload0 instanceof VarInsnNode && ((VarInsnNode) aload0).var == 0)
                        ? aload0 : insn;
                InsnList call = new InsnList();
                call.add(new VarInsnNode(ALOAD, 0));
                call.add(new FieldInsnNode(GETFIELD, "buq", "h", "Lbib;"));
                call.add(new VarInsnNode(ALOAD, 0));
                call.add(new MethodInsnNode(INVOKESTATIC, RUNTIME, "onAfterRenderGui",
                        "(Ljava/lang/Object;Ljava/lang/Object;)V", false));
                mn.instructions.insertBefore(anchor, call);
                injectedAfterGui = true;
            }

            insn = next;
        }

        // Plain Vanilla fallback (no OptiFine frameFinish): inject before RETURN
        if (!injectedAfterGui) {
            AbstractInsnNode cur = mn.instructions.getFirst();
            while (cur != null) {
                AbstractInsnNode nxt = cur.getNext();
                if (cur.getOpcode() == RETURN) {
                    InsnList call = new InsnList();
                    call.add(new VarInsnNode(ALOAD, 0));
                    call.add(new FieldInsnNode(GETFIELD, "buq", "h", "Lbib;"));
                    call.add(new VarInsnNode(ALOAD, 0));
                    call.add(new MethodInsnNode(INVOKESTATIC, RUNTIME, "onAfterRenderGui",
                            "(Ljava/lang/Object;Ljava/lang/Object;)V", false));
                    mn.instructions.insertBefore(cur, call);
                }
                cur = nxt;
            }
        }
    }

    private int[] findGuiPrepSlots(AbstractInsnNode newBitInsn) {
        int[] slots = new int[5];
        int found = 0;
        AbstractInsnNode cur = newBitInsn.getNext();
        int steps = 0;
        while (cur != null && steps < 60 && found < 5) {
            if (found == 0 && cur.getOpcode() == ASTORE && cur instanceof VarInsnNode) {
                slots[found++] = ((VarInsnNode) cur).var;
            } else if (found > 0 && cur.getOpcode() == ISTORE && cur instanceof VarInsnNode) {
                slots[found++] = ((VarInsnNode) cur).var;
            }
            cur = cur.getNext();
            steps++;
        }
        return found == 5 ? slots : null;
    }

    private AbstractInsnNode findLastStoreNode(AbstractInsnNode newBitInsn, int targetSlot) {
        AbstractInsnNode cur = newBitInsn.getNext();
        int steps = 0;
        while (cur != null && steps < 60) {
            if (cur.getOpcode() == ISTORE && cur instanceof VarInsnNode
                    && ((VarInsnNode) cur).var == targetSlot) {
                return cur;
            }
            cur = cur.getNext();
            steps++;
        }
        return null;
    }

    private boolean patchRenderWorldPass(MethodNode mn) {
        boolean modified = false;
        boolean patchedParticles = false;
        boolean patchedHand = false;

        AbstractInsnNode insn = mn.instructions.getFirst();
        while (insn != null) {
            AbstractInsnNode next = insn.getNext();

            // Patch 11: Skip particle lightmap + setup block when all 8 particle deques are empty
            // Match: aload_0; getfield buq.X:Z; ifne L_after_particles; aload_0; invokevirtual buq.i()V
            if (FpsAgentConfig.skipEmptyParticles && !patchedParticles
                    && insn.getOpcode() == GETFIELD && insn instanceof FieldInsnNode
                    && "buq".equals(((FieldInsnNode) insn).owner)
                    && "X".equals(((FieldInsnNode) insn).name)) {
                AbstractInsnNode n1 = nextRealInsn(insn); // ifne L_after_particles
                AbstractInsnNode n2 = nextRealInsn(n1);   // aload_0
                AbstractInsnNode n3 = nextRealInsn(n2);   // invokevirtual buq.i()V
                if (n1 instanceof JumpInsnNode && n1.getOpcode() == IFNE
                        && n3 instanceof MethodInsnNode
                        && "buq".equals(((MethodInsnNode) n3).owner)
                        && "i".equals(((MethodInsnNode) n3).name)
                        && "()V".equals(((MethodInsnNode) n3).desc)) {
                    LabelNode afterParticles = ((JumpInsnNode) n1).label;
                    InsnList guard = new InsnList();
                    guard.add(new VarInsnNode(ALOAD, 0));
                    guard.add(new FieldInsnNode(GETFIELD, "buq", "h", "Lbib;"));
                    guard.add(new FieldInsnNode(GETFIELD, "bib", "j", "Lbtg;"));
                    guard.add(new FieldInsnNode(GETFIELD, "btg", "c", "[[Ljava/util/ArrayDeque;"));
                    guard.add(new MethodInsnNode(INVOKESTATIC, RUNTIME, "areAllParticlesEmpty",
                            "([[Ljava/util/ArrayDeque;)Z", false));
                    guard.add(new JumpInsnNode(IFNE, afterParticles));
                    mn.instructions.insert(n1, guard);
                    patchedParticles = true;
                    modified = true;
                }
            }

            // Hard Mode: Gate first-person hand layer (including its GL_DEPTH_BUFFER_BIT clear)
            // Match: aload_0; getfield buq.C:Z; ifeq L_after_hand
            if ((FpsAgentConfig.handShown || FpsAgentConfig.cleanLoop) && !patchedHand
                    && insn.getOpcode() == GETFIELD && insn instanceof FieldInsnNode
                    && "buq".equals(((FieldInsnNode) insn).owner)
                    && "C".equals(((FieldInsnNode) insn).name)) {
                AbstractInsnNode n1 = nextRealInsn(insn); // ifeq L_after_hand
                if (n1 instanceof JumpInsnNode && n1.getOpcode() == IFEQ) {
                    LabelNode afterHand = ((JumpInsnNode) n1).label;
                    InsnList guard = new InsnList();
                    guard.add(new VarInsnNode(ALOAD, 0));
                    guard.add(new FieldInsnNode(GETFIELD, "buq", "h", "Lbib;"));
                    guard.add(new FieldInsnNode(GETFIELD, "bib", "t", "Lbid;"));
                    guard.add(new FieldInsnNode(GETFIELD, "bid", "av", "Z"));
                    guard.add(new MethodInsnNode(INVOKESTATIC, RUNTIME, "shouldRenderHand", "(Z)Z", false));
                    guard.add(new JumpInsnNode(IFEQ, afterHand));
                    mn.instructions.insert(n1, guard);
                    patchedHand = true;
                    modified = true;
                }
            }

            insn = next;
        }
        return modified;
    }

    // =========================================================================
    // 3. cho (net.minecraft.client.audio.SoundHandler) — Patch 2 (sound)
    // =========================================================================
    private boolean patchSoundHandler(ClassNode cn) {
        if (!FpsAgentConfig.sound) return false;
        for (MethodNode mn : cn.methods) {
            if ("a".equals(mn.name) && "(Laed;F)V".equals(mn.desc)) {
                InsnList pre = new InsnList();
                LabelNode cont = new LabelNode();
                pre.add(new MethodInsnNode(INVOKESTATIC, RUNTIME, "isShownFrame", "()Z", false));
                pre.add(new JumpInsnNode(IFNE, cont));
                pre.add(new InsnNode(RETURN));
                pre.add(cont);
                mn.instructions.insert(pre);
                return true;
            }
        }
        return false;
    }

    // =========================================================================
    // 4. bhv (net.minecraft.client.renderer.ActiveRenderInfo) — Patch 6 (viewportCache)
    // =========================================================================
    private boolean patchActiveRenderInfo(ClassNode cn) {
        if (!FpsAgentConfig.viewportCache) return false;
        for (MethodNode mn : cn.methods) {
            if ("a".equals(mn.name) && "(Laed;Z)V".equals(mn.desc)) {
                for (AbstractInsnNode insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                    if (insn.getOpcode() == SIPUSH && ((IntInsnNode) insn).operand == 2978) {
                        AbstractInsnNode n1 = nextRealInsn(insn); // getstatic bhv.a
                        AbstractInsnNode n2 = nextRealInsn(n1);   // invokestatic bus.a(ILjava/nio/IntBuffer;)V
                        if (n1 instanceof FieldInsnNode
                                && isStaticCall(n2, "bus", "a", "(ILjava/nio/IntBuffer;)V")) {
                            LabelNode skipQuery = new LabelNode();
                            InsnList guard = new InsnList();
                            guard.add(new MethodInsnNode(INVOKESTATIC, RUNTIME, "shouldQueryViewport", "()Z", false));
                            guard.add(new JumpInsnNode(IFEQ, skipQuery));
                            mn.instructions.insertBefore(insn, guard);
                            mn.instructions.insert(n2, skipQuery);
                            return true;
                        }
                    }
                }
            }
        }
        return false;
    }

    // =========================================================================
    // 5. bus (net.minecraft.client.renderer.GlStateManager)
    //    Patch 3 (noGlErrors: bus.L) & Patch 10 (dedupState: bus.b(IIII) glViewport)
    // =========================================================================
    private boolean patchGlStateManager(ClassNode cn) {
        boolean modified = false;
        for (MethodNode mn : cn.methods) {
            // Patch 3: glGetError() -> return 0
            if ("L".equals(mn.name) && "()I".equals(mn.desc) && FpsAgentConfig.noGlErrors) {
                mn.instructions.clear();
                mn.tryCatchBlocks.clear();
                mn.localVariables = null;
                mn.instructions.add(new InsnNode(ICONST_0));
                mn.instructions.add(new InsnNode(IRETURN));
                modified = true;
            }
            // Patch 10: viewport(x, y, width, height) -> only call GL11.glViewport when values change
            else if ("b".equals(mn.name) && "(IIII)V".equals(mn.desc) && FpsAgentConfig.dedupState) {
                InsnList pre = new InsnList();
                LabelNode doVp = new LabelNode();
                pre.add(new VarInsnNode(ILOAD, 0));
                pre.add(new VarInsnNode(ILOAD, 1));
                pre.add(new VarInsnNode(ILOAD, 2));
                pre.add(new VarInsnNode(ILOAD, 3));
                pre.add(new MethodInsnNode(INVOKESTATIC, RUNTIME, "shouldSetViewport", "(IIII)Z", false));
                pre.add(new JumpInsnNode(IFNE, doVp));
                pre.add(new InsnNode(RETURN));
                pre.add(doVp);
                mn.instructions.insert(pre);
                modified = true;
            }
        }
        return modified;
    }

    // =========================================================================
    // 6. cdf (net.minecraft.client.renderer.texture.AbstractTexture)
    //    Patch 10 (dedupState: skip redundant setBlurMipmapDirect glTexParameteri)
    // =========================================================================
    private boolean patchAbstractTexture(ClassNode cn) {
        if (!FpsAgentConfig.dedupState) return false;
        boolean modified = false;
        for (MethodNode mn : cn.methods) {
            // cdf.a(ZZ)V : setBlurMipmapDirect(boolean blurIn, boolean mipmapIn)
            if ("a".equals(mn.name) && "(ZZ)V".equals(mn.desc)) {
                InsnList pre = new InsnList();
                LabelNode doSet = new LabelNode();
                pre.add(new VarInsnNode(ALOAD, 0));
                pre.add(new VarInsnNode(ILOAD, 1));
                pre.add(new FieldInsnNode(PUTFIELD, "cdf", "b", "Z"));
                pre.add(new VarInsnNode(ALOAD, 0));
                pre.add(new VarInsnNode(ILOAD, 2));
                pre.add(new FieldInsnNode(PUTFIELD, "cdf", "c", "Z"));
                pre.add(new VarInsnNode(ALOAD, 0));
                pre.add(new MethodInsnNode(INVOKEVIRTUAL, "cdf", "b", "()I", false));
                pre.add(new VarInsnNode(ILOAD, 1));
                pre.add(new VarInsnNode(ILOAD, 2));
                pre.add(new MethodInsnNode(INVOKESTATIC, RUNTIME, "isTexFilterUnchanged", "(IZZ)Z", false));
                pre.add(new JumpInsnNode(IFEQ, doSet));
                pre.add(new InsnNode(RETURN));
                pre.add(doSet);
                mn.instructions.insert(pre);
                modified = true;
            }
            // cdf.c()V : deleteGlTexture() -> invalidate cached filter for freed GL texture ID
            else if ("c".equals(mn.name) && "()V".equals(mn.desc)) {
                InsnList pre = new InsnList();
                pre.add(new VarInsnNode(ALOAD, 0));
                pre.add(new FieldInsnNode(GETFIELD, "cdf", "a", "I"));
                pre.add(new MethodInsnNode(INVOKESTATIC, RUNTIME, "invalidateTexFilter", "(I)V", false));
                mn.instructions.insert(pre);
                modified = true;
            }
        }
        return modified;
    }

    // =========================================================================
    // 7. btg (net.minecraft.client.particle.ParticleManager)
    //    Patch 11 (skipEmptyParticles)
    // =========================================================================
    private boolean patchParticleManager(ClassNode cn) {
        if (!FpsAgentConfig.skipEmptyParticles) return false;
        boolean modified = false;

        // Expose fxLayers (field c: ArrayDeque[][]) as public so buq can check it in 1 field read
        for (FieldNode fn : cn.fields) {
            if ("c".equals(fn.name) && "[[Ljava/util/ArrayDeque;".equals(fn.desc)) {
                fn.access = (fn.access & ~(ACC_PRIVATE | ACC_PROTECTED)) | ACC_PUBLIC;
                modified = true;
            }
        }

        for (MethodNode mn : cn.methods) {
            // btg.a(Lvg;F)V : renderParticles
            if ("a".equals(mn.name) && "(Lvg;F)V".equals(mn.desc)) {
                InsnList pre = new InsnList();
                LabelNode cont = new LabelNode();
                pre.add(new VarInsnNode(ALOAD, 0));
                pre.add(new FieldInsnNode(GETFIELD, "btg", "c", "[[Ljava/util/ArrayDeque;"));
                pre.add(new MethodInsnNode(INVOKESTATIC, RUNTIME, "areRegularParticlesEmpty",
                        "([[Ljava/util/ArrayDeque;)Z", false));
                pre.add(new JumpInsnNode(IFEQ, cont));
                pre.add(new InsnNode(RETURN));
                pre.add(cont);
                mn.instructions.insert(pre);
                modified = true;
            }
            // btg.b(Lvg;F)V : renderLitParticles
            else if ("b".equals(mn.name) && "(Lvg;F)V".equals(mn.desc)) {
                InsnList pre = new InsnList();
                LabelNode cont = new LabelNode();
                pre.add(new VarInsnNode(ALOAD, 0));
                pre.add(new FieldInsnNode(GETFIELD, "btg", "c", "[[Ljava/util/ArrayDeque;"));
                pre.add(new MethodInsnNode(INVOKESTATIC, RUNTIME, "areLitParticlesEmpty",
                        "([[Ljava/util/ArrayDeque;)Z", false));
                pre.add(new JumpInsnNode(IFEQ, cont));
                pre.add(new InsnNode(RETURN));
                pre.add(cont);
                mn.instructions.insert(pre);
                modified = true;
            }
        }
        return modified;
    }

    // =========================================================================
    // 8. Config (OptiFine) — Patch 3 (noGlErrors)
    // =========================================================================
    private boolean patchOptiFineConfig(ClassNode cn) {
        if (!FpsAgentConfig.noGlErrors) return false;
        for (MethodNode mn : cn.methods) {
            if ("checkGlError".equals(mn.name) && "(Ljava/lang/String;)V".equals(mn.desc)) {
                replaceWithVoidReturn(mn);
                return true;
            }
        }
        return false;
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    private static void replaceWithVoidReturn(MethodNode mn) {
        mn.instructions.clear();
        mn.tryCatchBlocks.clear();
        mn.localVariables = null;
        mn.instructions.add(new InsnNode(RETURN));
    }

    private static boolean isStaticCall(AbstractInsnNode node, String owner, String name, String desc) {
        if (node == null || node.getOpcode() != INVOKESTATIC || !(node instanceof MethodInsnNode)) {
            return false;
        }
        MethodInsnNode m = (MethodInsnNode) node;
        return owner.equals(m.owner) && name.equals(m.name) && desc.equals(m.desc);
    }

    private static AbstractInsnNode nextRealInsn(AbstractInsnNode node) {
        if (node == null) return null;
        AbstractInsnNode cur = node.getNext();
        while (cur != null && cur.getOpcode() == -1) {
            cur = cur.getNext();
        }
        return cur;
    }

    private static AbstractInsnNode prevRealInsn(AbstractInsnNode node) {
        if (node == null) return null;
        AbstractInsnNode cur = node.getPrevious();
        while (cur != null && cur.getOpcode() == -1) {
            cur = cur.getPrevious();
        }
        return cur;
    }

    /**
     * ClassWriter that computes Java 8-25 StackMapTable frames by inspecting .class
     * resources directly without triggering Class.forName() circular class loading.
     */
    private static final class SafeClassWriter extends ClassWriter {
        private final ClassLoader loader;
        private final Map<String, ClassInfo> infoCache = new HashMap<String, ClassInfo>();

        SafeClassWriter(ClassLoader loader) {
            super(ClassWriter.COMPUTE_MAXS | ClassWriter.COMPUTE_FRAMES);
            this.loader = (loader != null) ? loader : ClassLoader.getSystemClassLoader();
        }

        @Override
        protected String getCommonSuperClass(String type1, String type2) {
            if ("java/lang/Object".equals(type1) || "java/lang/Object".equals(type2)) {
                return "java/lang/Object";
            }
            if (type1.equals(type2)) {
                return type1;
            }
            ClassInfo info1 = readInfo(type1);
            ClassInfo info2 = readInfo(type2);
            if (info1 == null || info2 == null) {
                return "java/lang/Object";
            }
            if (info1.isInterface || info2.isInterface) {
                return "java/lang/Object";
            }

            Set<String> ancestors1 = new HashSet<String>();
            String cur = type1;
            while (cur != null) {
                ancestors1.add(cur);
                ClassInfo ci = readInfo(cur);
                cur = (ci != null) ? ci.superName : null;
            }

            cur = type2;
            while (cur != null) {
                if (ancestors1.contains(cur)) {
                    return cur;
                }
                ClassInfo ci = readInfo(cur);
                cur = (ci != null) ? ci.superName : null;
            }
            return "java/lang/Object";
        }

        private ClassInfo readInfo(String internalName) {
            if (infoCache.containsKey(internalName)) {
                return infoCache.get(internalName);
            }
            ClassInfo info = null;
            InputStream is = null;
            try {
                String res = internalName + ".class";
                is = loader.getResourceAsStream(res);
                if (is == null) {
                    is = ClassLoader.getSystemResourceAsStream(res);
                }
                if (is != null) {
                    ClassReader cr = new ClassReader(is);
                    info = new ClassInfo(cr.getSuperName(), (cr.getAccess() & ACC_INTERFACE) != 0);
                }
            } catch (IOException ignored) {
            } finally {
                if (is != null) {
                    try { is.close(); } catch (IOException ignored) {}
                }
            }
            infoCache.put(internalName, info);
            return info;
        }

        private static final class ClassInfo {
            final String superName;
            final boolean isInterface;

            ClassInfo(String superName, boolean isInterface) {
                this.superName = superName;
                this.isInterface = isInterface;
            }
        }
    }
}
