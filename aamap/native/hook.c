/*
 * Adds the second display to what the car tells the phone. SPDX-License-Identifier: Apache-2.0
 *
 * Only the memory of the running Android Auto app is changed: two entries of the message class's
 * method table. The library file is not touched, and the change is gone when the app restarts.
 *
 * Hardened by Gen5W Launcher contributors: bounded vtable slot verification/scan (2..18) with
 * exact function pointer equality and NULL-terminator stop so unknown memory is never patched.
 */
#include <jni.h>
#include <dlfcn.h>
#include <stdlib.h>
#include <sys/mman.h>
#include "rewrite.h"

#ifdef __ANDROID__
/* Built with newer NDK headers: Android 4.4 KitKat Bionic defines RTLD_NOW as 0 on 32-bit ARM. */
#undef RTLD_NOW
#define RTLD_NOW 0
#endif

typedef int (*size_fn)(const void *);
typedef uint8_t *(*array_fn)(const void *, uint8_t *);

/* Expected word offsets from _ZTV24ServiceDiscoveryResponse and safe bounded scan window. */
enum {
    SLOT_SIZE_EXPECTED = 11,
    SLOT_ARRAY_EXPECTED = 13,
    SLOT_SCAN_MIN = 2,
    SLOT_SCAN_MAX = 18
};

static size_fn real_size;
static array_fn real_array;
static volatile int mode;
static uint8_t ui[UI_ROOM];
static volatile uint32_t ui_size;

static uint8_t *build(const void *message, uint32_t *length) {
    int m = mode;
    if (!m) return 0;
    int n = real_size(message);
    if (n <= 0) return 0;
    uint8_t *in = malloc((size_t)n), *out = malloc((size_t)n + REWRITE_ROOM);
    *length = 0;
    if (in && out && real_array(message, in) == in + n) *length = rewrite(in, (uint32_t)n, out, m, ui, ui_size);
    free(in);
    if (*length) return out;
    free(out);
    return 0;
}

static int hook_size(const void *message) {
    uint32_t n;
    uint8_t *data = build(message, &n);
    if (!data) return real_size(message);
    free(data);
    return (int)n;
}

static uint8_t *hook_array(const void *message, uint8_t *target) {
    uint32_t n;
    uint8_t *data = build(message, &n);
    if (!data) return real_array(message, target);
    memcpy(target, data, n);
    free(data);
    return target + n;
}

/*
 * Locates the ByteSize and SerializeWithCachedSizesToArray slots inside _ZTV24ServiceDiscoveryResponse.
 * Prefers the verified stock slots (11 and 13), and falls back to a bounded scan across [2..18],
 * stopping at the first NULL vtable entry so scanning never crosses into an adjacent class's vtable.
 * Returns 1 only on an unambiguous exact pointer match for both slots; returns 0 otherwise.
 */
static int find_vtable_slots(void *const *table, const void *size, const void *array,
        int *out_size, int *out_array) {
    if (!table || !size || !array || size == array) return 0;
    /* Primary Itanium C++ ABI vtable offset-to-top word is 0. */
    if (table[0] != 0) return 0;

    /* Fast path: check expected stock slots 11 & 13, confirming no NULL separator precedes them. */
    int fast_ok = 1;
    for (int i = SLOT_SCAN_MIN; i <= SLOT_ARRAY_EXPECTED; i++) {
        if (!table[i]) {
            fast_ok = 0;
            break;
        }
    }
    if (fast_ok && table[SLOT_SIZE_EXPECTED] == size && table[SLOT_ARRAY_EXPECTED] == array) {
        *out_size = SLOT_SIZE_EXPECTED;
        *out_array = SLOT_ARRAY_EXPECTED;
        return 1;
    }

    /* Bounded fallback scan across [2..18], stopping at the first NULL word. */
    int found_size = -1, found_array = -1;
    for (int i = SLOT_SCAN_MIN; i <= SLOT_SCAN_MAX; i++) {
        if (!table[i]) break;
        if (table[i] == size) {
            if (found_size >= 0) return 0; /* ambiguous duplicate */
            found_size = i;
        }
        if (table[i] == array) {
            if (found_array >= 0) return 0; /* ambiguous duplicate */
            found_array = i;
        }
    }
    if (found_size < SLOT_SCAN_MIN || found_array < SLOT_SCAN_MIN || found_size == found_array) return 0;
    if (table[found_size] != size || table[found_array] != array) return 0;
    *out_size = found_size;
    *out_array = found_array;
    return 1;
}

static int install(void) {
    if (real_size) return 0;
    void *lib = dlopen("libautoreceiver_infobank.so", RTLD_NOW);
    if (!lib) return 1;
    void **table = dlsym(lib, "_ZTV24ServiceDiscoveryResponse");
    void *size = dlsym(lib, "_ZNK24ServiceDiscoveryResponse8ByteSizeEv");
    void *array = dlsym(lib, "_ZNK6google8protobuf11MessageLite31SerializeWithCachedSizesToArrayEPh");
    if (!table || !size || !array) return 2;

    int slot_size = -1, slot_array = -1;
    if (!find_vtable_slots(table, size, array, &slot_size, &slot_array)) return 3;

    int lo = slot_size < slot_array ? slot_size : slot_array;
    int hi = slot_size > slot_array ? slot_size : slot_array;
    uintptr_t from = (uintptr_t)&table[lo] & ~(uintptr_t)4095;
    size_t span = (size_t)((uintptr_t)&table[hi + 1] - from);
    if (mprotect((void *)from, span, PROT_READ | PROT_WRITE)) return 4;
    real_array = (array_fn)array;
    real_size = (size_fn)size;
    table[slot_size] = (void *)hook_size;
    table[slot_array] = (void *)hook_array;
    mprotect((void *)from, span, PROT_READ);
    return 0;
}

/*
 * How the phone should draw the next session's map; goes out with announce(). margin_x and side
 * are for the left and right edge each, margin_y for the top and bottom one. Everything 0 leaves
 * the phone's own choices alone.
 */
JNIEXPORT void JNICALL Java_com_google_android_projection_protocol_HomeMap_look(JNIEnv *env, jclass cls,
        jint theme, jint own_turns, jint margin_x, jint margin_y, jint side, jint top, jint bottom) {
    (void)env; (void)cls;
    uint32_t margins[4] = {(uint32_t)margin_y, (uint32_t)margin_y, (uint32_t)margin_x, (uint32_t)margin_x};
    uint32_t insets[4] = {(uint32_t)top, (uint32_t)bottom, (uint32_t)side, (uint32_t)side};
    ui_size = 0;
    if (theme || own_turns || side || top || bottom) ui_size = ui_field(ui, theme, own_turns, margins, insets);
}

/* 0 when the hook is in place, otherwise the step that failed. */
JNIEXPORT jint JNICALL Java_com_google_android_projection_protocol_HomeMap_announce(JNIEnv *env, jclass cls, jint m) {
    (void)env; (void)cls;
    int error = install();
    mode = error ? 0 : m;
    return error;
}
