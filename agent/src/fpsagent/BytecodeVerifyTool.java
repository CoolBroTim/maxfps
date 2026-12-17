package fpsagent;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.ArrayList;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.util.CheckClassAdapter;

/**
 * Offline verifier that transforms all 8 target classes directly from
 * Minecraft 1.12.2 + extracted OptiFine HD U G5 JARs and runs ASM's
 * CheckClassAdapter bytecode & StackMapTable verifier on every patched class.
 */
public final class BytecodeVerifyTool {

    private static final String[] TARGETS = {
            "bib", "buq", "cho", "bhv", "bus", "cdf", "btg", "Config"
    };

    public static void main(String[] args) throws Exception {
        if (args.length < 1) {
            System.err.println("Usage: BytecodeVerifyTool <jar1> [jar2 ...]");
            System.exit(1);
        }

        List<URL> urls = new ArrayList<URL>();
        List<JarFile> jars = new ArrayList<JarFile>();
        for (String path : args) {
            File f = new File(path);
            if (f.exists()) {
                urls.add(f.toURI().toURL());
                jars.add(new JarFile(f));
            }
        }

        URLClassLoader verifyLoader = new URLClassLoader(
                urls.toArray(new URL[0]),
                BytecodeVerifyTool.class.getClassLoader());

        FpsAgentConfig.load("");
        FpsAgentTransformer transformer = new FpsAgentTransformer();

        int verified = 0;
        int failed = 0;

        for (String target : TARGETS) {
            byte[] original = findClassBytes(jars, target + ".class");
            if (original == null) {
                System.out.println("[verify] SKIP " + target + " (not present in provided JARs)");
                continue;
            }

            byte[] patched = transformer.transformBytes(target, original, verifyLoader);
            if (patched == null) {
                System.err.println("[verify] FAIL " + target + ": transformer returned null!");
                failed++;
                continue;
            }

            StringWriter sw = new StringWriter();
            PrintWriter pw = new PrintWriter(sw);
            try {
                ClassReader cr = new ClassReader(patched);
                CheckClassAdapter.verify(cr, verifyLoader, false, pw);
                String report = sw.toString();
                if (report.contains("AnalyzerException") || report.contains("Error at instruction")) {
                    System.err.println("[verify] FAIL " + target + ":\n" + report);
                    failed++;
                } else {
                    System.out.println("[verify] OK   " + target + " (" + original.length + " -> " + patched.length + " bytes)");
                    verified++;
                }
            } catch (Throwable t) {
                System.err.println("[verify] FAIL " + target + ": " + t);
                t.printStackTrace(System.err);
                failed++;
            }
        }

        for (JarFile jf : jars) {
            jf.close();
        }
        verifyLoader.close();

        System.out.println("[verify] Summary: " + verified + " verified, " + failed + " failed.");
        if (failed > 0 || verified == 0) {
            System.exit(1);
        }
    }

    private static byte[] findClassBytes(List<JarFile> jars, String entryName) throws Exception {
        for (JarFile jf : jars) {
            JarEntry entry = jf.getJarEntry(entryName);
            if (entry != null) {
                InputStream is = jf.getInputStream(entry);
                try {
                    ByteArrayOutputStream baos = new ByteArrayOutputStream();
                    byte[] buf = new byte[8192];
                    int r;
                    while ((r = is.read(buf)) != -1) {
                        baos.write(buf, 0, r);
                    }
                    return baos.toByteArray();
                } finally {
                    is.close();
                }
            }
        }
        return null;
    }
}
