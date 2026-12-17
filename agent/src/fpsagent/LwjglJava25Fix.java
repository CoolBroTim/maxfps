package fpsagent;

import java.io.File;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Automatically patches LWJGL 2's liblwjgl64.so on Linux when running on Java 9+ (Java 17/21/25).
 *
 * <p>LWJGL 2.9.4's Linux native (built in 2015) links JAWT_GetAWT against Java 8's
 * versioned symbol {@code libjawt.so@SUNWprivate_1.1}, which OpenJDK removed in Java 11+
 * (exporting unversioned {@code JAWT_GetAWT} with the exact same ABI).
 *
 * <p>Because launchers like Prism Launcher re-extract {@code liblwjgl64.so} into
 * {@code java.library.path} on every launch, running this tiny pure-Java ELF64 fix inside
 * {@code premain()} removes the obsolete {@code SUNWprivate_1.1} version requirement right
 * before {@code org.lwjgl.Sys} calls {@code System.loadLibrary("lwjgl64")} — with zero
 * LD_PRELOAD, zero wrapper scripts, and zero launcher config quirks.
 */
public final class LwjglJava25Fix {

    private static final int SHT_DYNAMIC     = 6;
    private static final int SHT_GNU_VERNEED = 0x6ffffffe;
    private static final int SHT_GNU_VERSYM  = 0x6fffffff;
    private static final long DT_VERNEEDNUM  = 0x6fffffffL;

    private LwjglJava25Fix() {}

    public static void applyIfNeeded() {
        String os = System.getProperty("os.name", "").toLowerCase();
        if (!os.contains("linux")) {
            return;
        }
        if (isJava8()) {
            return;
        }

        String libPath = System.getProperty("java.library.path", "");
        if (libPath.isEmpty()) {
            return;
        }

        String[] dirs = libPath.split(File.pathSeparator);
        for (String dir : dirs) {
            if (dir == null || dir.isEmpty()) continue;
            File so = new File(dir, "liblwjgl64.so");
            if (so.isFile() && so.canRead() && so.canWrite()) {
                try {
                    if (stripJawtSunwPrivateVersion(so)) {
                        System.out.println("[fpsagent] patched " + so.getAbsolutePath() + " for Java 9+ (stripped SUNWprivate_1.1)");
                    }
                } catch (Throwable t) {
                    System.err.println("[fpsagent] Warning: failed to patch " + so.getAbsolutePath() + ": " + t);
                }
            }
        }
    }

    private static boolean isJava8() {
        String spec = System.getProperty("java.specification.version", "");
        return spec.startsWith("1.");
    }

    /**
     * Strips the {@code libjawt.so} / {@code SUNWprivate_1.1} ELF64 symbol version
     * requirement from {@code liblwjgl64.so} in-place so {@code JAWT_GetAWT} resolves
     * cleanly against modern OpenJDK's unversioned {@code libjawt.so}.
     */
    static boolean stripJawtSunwPrivateVersion(File soFile) throws Exception {
        byte[] data;
        RandomAccessFile raf = new RandomAccessFile(soFile, "rw");
        try {
            long len = raf.length();
            if (len < 64 || len > 16 * 1024 * 1024) {
                return false;
            }
            data = new byte[(int) len];
            raf.readFully(data);

            // Verify ELF64 little-endian magic
            if (data[0] != 0x7f || data[1] != 'E' || data[2] != 'L' || data[3] != 'F'
                    || data[4] != 2 || data[5] != 1) {
                return false;
            }

            ByteBuffer buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
            long eShoff = buf.getLong(40);
            int eShentsize = buf.getShort(58) & 0xFFFF;
            int eShnum = buf.getShort(60) & 0xFFFF;
            if (eShoff <= 0 || eShentsize < 64 || eShnum == 0) {
                return false;
            }

            int verneedIdx = -1;
            int versymIdx = -1;
            int dynamicIdx = -1;

            for (int i = 0; i < eShnum; i++) {
                int shBase = (int) (eShoff + (long) i * eShentsize);
                int shType = buf.getInt(shBase + 4);
                if (shType == SHT_GNU_VERNEED) verneedIdx = i;
                else if (shType == SHT_GNU_VERSYM) versymIdx = i;
                else if (shType == SHT_DYNAMIC) dynamicIdx = i;
            }

            if (verneedIdx < 0 || versymIdx < 0 || dynamicIdx < 0) {
                return false;
            }

            int vnSh = (int) (eShoff + (long) verneedIdx * eShentsize);
            int vnOff = (int) buf.getLong(vnSh + 24);
            int vnSize = (int) buf.getLong(vnSh + 32);
            int dynstrIdx = buf.getInt(vnSh + 40); // sh_link -> .dynstr
            int vnCount = buf.getInt(vnSh + 44);   // sh_info -> verneed entry count

            int dsSh = (int) (eShoff + (long) dynstrIdx * eShentsize);
            int dsOff = (int) buf.getLong(dsSh + 24);

            int vsSh = (int) (eShoff + (long) versymIdx * eShentsize);
            int vsOff = (int) buf.getLong(vsSh + 24);
            int vsSize = (int) buf.getLong(vsSh + 32);

            int dynSh = (int) (eShoff + (long) dynamicIdx * eShentsize);
            int dynOff = (int) buf.getLong(dynSh + 24);
            int dynSize = (int) buf.getLong(dynSh + 32);

            // Walk Elf64_Verneed chain looking for File == "libjawt.so"
            int targetEntryRel = -1;
            int prevEntryRel = -1;
            int targetVnNext = 0;
            int targetVerId = -1;
            int entryRel = 0;

            for (int idx = 0; idx < vnCount; idx++) {
                int pos = vnOff + entryRel;
                int vnCnt = buf.getShort(pos + 2) & 0xFFFF;
                int vnFileStr = buf.getInt(pos + 4);
                int vnAux = buf.getInt(pos + 8);
                int vnNext = buf.getInt(pos + 12);

                String fileName = readCString(data, dsOff + vnFileStr);
                if ("libjawt.so".equals(fileName) && vnCnt == 1) {
                    int auxPos = pos + vnAux;
                    int vnaOther = buf.getShort(auxPos + 6) & 0xFFFF;
                    int vnaNameStr = buf.getInt(auxPos + 8);
                    String verName = readCString(data, dsOff + vnaNameStr);
                    if ("SUNWprivate_1.1".equals(verName)) {
                        targetEntryRel = entryRel;
                        targetVnNext = vnNext;
                        targetVerId = vnaOther & 0x7fff;
                        break;
                    }
                }

                if (vnNext == 0) break;
                prevEntryRel = entryRel;
                entryRel += vnNext;
            }

            if (targetEntryRel < 0 || targetVerId < 2) {
                return false; // Already patched or doesn't require SUNWprivate_1.1
            }

            // 1. In .gnu.version, rewrite all references to targetVerId -> 1 (VER_NDX_GLOBAL = unversioned)
            for (int off = 0; off + 2 <= vsSize; off += 2) {
                int symVer = buf.getShort(vsOff + off) & 0xFFFF;
                if ((symVer & 0x7fff) == targetVerId) {
                    buf.putShort(vsOff + off, (short) 1);
                }
            }

            // 2. Unlink the libjawt.so Verneed entry cleanly from .gnu.version_r
            if (prevEntryRel < 0) {
                // First entry: shift remaining Verneed bytes forward so DT_VERNEED stays at vnOff
                if (targetVnNext > 0 && targetVnNext < vnSize) {
                    int rem = vnSize - targetVnNext;
                    System.arraycopy(data, vnOff + targetVnNext, data, vnOff, rem);
                    for (int i = vnOff + rem; i < vnOff + vnSize; i++) {
                        data[i] = 0;
                    }
                } else {
                    for (int i = vnOff; i < vnOff + vnSize; i++) {
                        data[i] = 0;
                    }
                }
            } else {
                // Non-first entry: link previous entry directly past target entry
                int prevPos = vnOff + prevEntryRel;
                int newNext = (targetVnNext == 0) ? 0 : (buf.getInt(prevPos + 12) + targetVnNext);
                buf.putInt(prevPos + 12, newNext);
            }

            // 3. Decrement sh_info on .gnu.version_r and DT_VERNEEDNUM in .dynamic
            int newVnCount = Math.max(0, vnCount - 1);
            buf.putInt(vnSh + 44, newVnCount);

            for (int off = 0; off + 16 <= dynSize; off += 16) {
                long tag = buf.getLong(dynOff + off);
                if (tag == DT_VERNEEDNUM) {
                    buf.putLong(dynOff + off + 8, newVnCount);
                    break;
                }
                if (tag == 0L) break;
            }

            // Write patched ELF back to disk
            raf.seek(0);
            raf.write(data);
            return true;
        } finally {
            raf.close();
        }
    }

    private static String readCString(byte[] data, int offset) {
        if (offset < 0 || offset >= data.length) return "";
        int end = offset;
        while (end < data.length && data[end] != 0) {
            end++;
        }
        return new String(data, offset, end - offset);
    }
}
