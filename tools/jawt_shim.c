#define _GNU_SOURCE
#include <dlfcn.h>
#include <stdio.h>
#include <stdlib.h>

/*
 * Tiny compatibility shim allowing Minecraft 1.12.2's LWJGL 2 (liblwjgl64.so,
 * built in 2015 against Java 8's libjawt.so@SUNWprivate_1.1) to load cleanly
 * on modern Java 17/21/25 where OpenJDK exports unversioned JAWT_GetAWT.
 */
typedef unsigned char (*jawt_get_awt_fn)(void *env, void *awt);

unsigned char JAWT_GetAWT(void *env, void *awt) {
    static jawt_get_awt_fn real_fn = NULL;
    if (!real_fn) {
        real_fn = (jawt_get_awt_fn)dlsym(RTLD_NEXT, "JAWT_GetAWT");
        if (!real_fn) {
            const char *real_path = getenv("MAXFPS_REAL_LIBJAWT");
            if (real_path && *real_path) {
                void *h = dlopen(real_path, RTLD_LAZY | RTLD_LOCAL);
                if (h) {
                    real_fn = (jawt_get_awt_fn)dlsym(h, "JAWT_GetAWT");
                }
            }
        }
    }
    if (!real_fn) {
        return 0;
    }
    return real_fn(env, awt);
}
