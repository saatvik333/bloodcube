// Zero-GC Android Camera2 YUV_420_888 -> RGBA8 triple-buffer ring & JNI host command bridge.
//
// Design invariants:
// 1. Camera2 ImageReader callbacks run on a background HandlerThread and pass direct ByteBuffers
//    (planes Y, U, V) to NativeBridge.submitYuv420 with zero Java allocations per frame.
// 2. C23 validates buffer capacities upfront, converts YUV_420_888 (planar I420 or semi-planar
//    NV12/NV21, arbitrary row/pixel strides, BT.601 full-range or limited-range) directly into an
//    upright rotated (0/90/180/270 CW) + optionally mirrored RGBA8 frame inside a pre-allocated
//    3-slot static ring (3.52 MiB in .bss).
// 3. Producer -> consumer handoff uses a wait-free atomic_exchange triple-buffer state word plus an
//    atomic coalescing notification flag (Dekker store/load seq_cst) so BloodView's Vulkan render
//    thread NEVER blocks on Camera2 and Camera2 NEVER blocks on Vulkan.
// 4. Host commands (camera control, torch, voice coach, haptics, system bar icons, screen wake)
//    call Java via a WeakGlobalRef + explicit detachHost guard so Activity teardown never leaks.

#include "camera_jni.h"

#include <android/log.h>
#include <jni.h>
#include <pthread.h>
#include <stdatomic.h>
#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>
#include <string.h>
#include <time.h>

#define BC_LOG_TAG "BloodCubeBridge"

// Maximum supported camera input/output dimensions (640x480 landscape or 480x640 portrait).
#define BC_CAM_MAX_W     640u
#define BC_CAM_MAX_H     480u
#define BC_CAM_MAX_BYTES ((size_t)BC_CAM_MAX_W * (size_t)BC_CAM_MAX_H * 4u)
#define BC_CAM_SLOTS     3u
#define BC_DIRTY_BIT     4u
#define BC_SLOT_MASK     3u

typedef struct CamFrameSlot {
    uint32_t w;
    uint32_t h;
    uint64_t seq;
    uint64_t timestamp_ns;
    alignas(16) uint8_t rgba[BC_CAM_MAX_BYTES];
} CamFrameSlot;

// Static triple-buffer storage: zero malloc/free churn across camera lifecycle.
static CamFrameSlot g_slots[BC_CAM_SLOTS];

// Lock-free handoff state: bits 0..1 = ready slot index (0..2), bit 2 = BC_DIRTY_BIT.
static _Atomic uint32_t g_ready_state = 1u;
// Coalesced EXT_CAM_FRAME notification flag (0 = idle, 1 = notification pending on BloodView).
static _Atomic uint32_t g_notify_pending = 0u;
// Runtime mirror override synchronized from Blood/Java (-1 = follow submitYuv420 arg, 0/1 = override).
static _Atomic int32_t g_mirror_override = -1;

// Producer-only state (serialized ONLY across Camera2 callbacks & resetCameraFrames;
// NEVER acquired by BloodView's render thread).
static pthread_mutex_t g_prod_mu = PTHREAD_MUTEX_INITIALIZER;
static uint32_t g_write_idx = 0u;
static uint64_t g_seq_gen = 0u;

// Consumer-only state (accessed ONLY on BloodView's single serialized render thread).
static uint32_t g_read_idx = 2u;

// JNI host dispatch state (guarded by g_host_mu).
static pthread_mutex_t g_host_mu = PTHREAD_MUTEX_INITIALIZER;
static JavaVM *g_vm = NULL;
static jweak g_host_weak = NULL;
static jmethodID g_host_cmd_mid = NULL;

static inline uint8_t clamp_u8(int32_t v) {
    if (v <= 0) return 0u;
    if (v >= 255) return 255u;
    return (uint8_t)v;
}

static inline void yuv_pixel_to_rgba(
    int32_t y_raw,
    int32_t u_raw,
    int32_t v_raw,
    bool full_range,
    uint8_t *dst) {
    const int32_t u = u_raw - 128;
    const int32_t v = v_raw - 128;
    int32_t r, g, b;
    if (full_range) {
        // BT.601 full-range (JFIF / Android Camera2 YUV_420_888 default).
        r = y_raw + ((359 * v + 128) >> 8);
        g = y_raw - ((88 * u + 183 * v + 128) >> 8);
        b = y_raw + ((454 * u + 128) >> 8);
    } else {
        // BT.601 studio/limited-range (Y in [16..235], U/V in [16..240]).
        int32_t y_adj = y_raw - 16;
        if (y_adj < 0) y_adj = 0;
        const int32_t c = 298 * y_adj;
        r = (c + 409 * v + 128) >> 8;
        g = (c - 100 * u - 208 * v + 128) >> 8;
        b = (c + 516 * u + 128) >> 8;
    }
    dst[0] = clamp_u8(r);
    dst[1] = clamp_u8(g);
    dst[2] = clamp_u8(b);
    dst[3] = 255u;
}

// Specialized rotation loops (0 / 90 / 180 / 270 CW) with output-space horizontal mirror.
// Keeping rotation out of the inner pixel loop lets AArch64 clang auto-vectorize cleanly.
static void convert_yuv420_to_rgba(
    const uint8_t *restrict y_plane,
    uint32_t y_stride,
    const uint8_t *restrict u_plane,
    const uint8_t *restrict v_plane,
    uint32_t uv_stride,
    uint32_t uv_pix_stride,
    uint32_t w,
    uint32_t h,
    int32_t rot_deg,
    bool mirror,
    bool full_range,
    uint8_t *restrict out_rgba,
    uint32_t *out_w,
    uint32_t *out_h) {
    if (rot_deg == 90) {
        const uint32_t dw = h;
        const uint32_t dh = w;
        *out_w = dw;
        *out_h = dh;
        for (uint32_t sy = 0u; sy < h; ++sy) {
            const uint8_t *y_row = y_plane + (size_t)sy * y_stride;
            const uint8_t *u_row = u_plane + (size_t)(sy >> 1u) * uv_stride;
            const uint8_t *v_row = v_plane + (size_t)(sy >> 1u) * uv_stride;
            const uint32_t dx_raw = h - 1u - sy;
            const uint32_t dx = mirror ? (dw - 1u - dx_raw) : dx_raw;
            for (uint32_t sx = 0u; sx < w; ++sx) {
                const size_t uv_off = (size_t)(sx >> 1u) * uv_pix_stride;
                uint8_t *dst = out_rgba + ((size_t)sx * dw + dx) * 4u;
                yuv_pixel_to_rgba(y_row[sx], u_row[uv_off], v_row[uv_off], full_range, dst);
            }
        }
        return;
    }

    if (rot_deg == 270) {
        const uint32_t dw = h;
        const uint32_t dh = w;
        *out_w = dw;
        *out_h = dh;
        for (uint32_t sy = 0u; sy < h; ++sy) {
            const uint8_t *y_row = y_plane + (size_t)sy * y_stride;
            const uint8_t *u_row = u_plane + (size_t)(sy >> 1u) * uv_stride;
            const uint8_t *v_row = v_plane + (size_t)(sy >> 1u) * uv_stride;
            const uint32_t dx = mirror ? (dw - 1u - sy) : sy;
            for (uint32_t sx = 0u; sx < w; ++sx) {
                const size_t uv_off = (size_t)(sx >> 1u) * uv_pix_stride;
                const uint32_t dy = w - 1u - sx;
                uint8_t *dst = out_rgba + ((size_t)dy * dw + dx) * 4u;
                yuv_pixel_to_rgba(y_row[sx], u_row[uv_off], v_row[uv_off], full_range, dst);
            }
        }
        return;
    }

    if (rot_deg == 180) {
        *out_w = w;
        *out_h = h;
        for (uint32_t sy = 0u; sy < h; ++sy) {
            const uint8_t *y_row = y_plane + (size_t)sy * y_stride;
            const uint8_t *u_row = u_plane + (size_t)(sy >> 1u) * uv_stride;
            const uint8_t *v_row = v_plane + (size_t)(sy >> 1u) * uv_stride;
            uint8_t *dst_row = out_rgba + (size_t)(h - 1u - sy) * w * 4u;
            for (uint32_t sx = 0u; sx < w; ++sx) {
                const size_t uv_off = (size_t)(sx >> 1u) * uv_pix_stride;
                const uint32_t dx_raw = w - 1u - sx;
                const uint32_t dx = mirror ? (w - 1u - dx_raw) : dx_raw;
                yuv_pixel_to_rgba(
                    y_row[sx], u_row[uv_off], v_row[uv_off], full_range, dst_row + (size_t)dx * 4u);
            }
        }
        return;
    }

    // Default: 0 degrees.
    *out_w = w;
    *out_h = h;
    for (uint32_t sy = 0u; sy < h; ++sy) {
        const uint8_t *y_row = y_plane + (size_t)sy * y_stride;
        const uint8_t *u_row = u_plane + (size_t)(sy >> 1u) * uv_stride;
        const uint8_t *v_row = v_plane + (size_t)(sy >> 1u) * uv_stride;
        uint8_t *dst_row = out_rgba + (size_t)sy * w * 4u;
        for (uint32_t sx = 0u; sx < w; ++sx) {
            const size_t uv_off = (size_t)(sx >> 1u) * uv_pix_stride;
            const uint32_t dx = mirror ? (w - 1u - sx) : sx;
            yuv_pixel_to_rgba(
                y_row[sx], u_row[uv_off], v_row[uv_off], full_range, dst_row + (size_t)dx * 4u);
        }
    }
}

static bool plane_bounds_ok(jlong cap, jint pos, size_t needed) {
    if (cap <= 0 || pos < 0) return false;
    const size_t u_cap = (size_t)cap;
    const size_t u_pos = (size_t)pos;
    if (u_pos > u_cap) return false;
    return needed <= (u_cap - u_pos);
}

static void jni_attach_host(JNIEnv *env, jclass cls, jobject host) {
    (void)cls;
    if (host == NULL) return;
    jclass host_cls = (*env)->GetObjectClass(env, host);
    if (host_cls == NULL) {
        if ((*env)->ExceptionCheck(env)) (*env)->ExceptionClear(env);
        return;
    }
    jmethodID mid = (*env)->GetMethodID(env, host_cls, "onHostCommand", "(III)V");
    (*env)->DeleteLocalRef(env, host_cls);
    if ((*env)->ExceptionCheck(env) || mid == NULL) {
        (*env)->ExceptionClear(env);
        __android_log_print(ANDROID_LOG_ERROR, BC_LOG_TAG, "attachHost: onHostCommand(III)V missing");
        return;
    }
    jweak weak = (*env)->NewWeakGlobalRef(env, host);
    if (weak == NULL) {
        if ((*env)->ExceptionCheck(env)) (*env)->ExceptionClear(env);
        return;
    }

    pthread_mutex_lock(&g_host_mu);
    jweak old_weak = g_host_weak;
    g_host_weak = weak;
    g_host_cmd_mid = mid;
    pthread_mutex_unlock(&g_host_mu);

    if (old_weak != NULL) {
        (*env)->DeleteWeakGlobalRef(env, old_weak);
    }
}

static void jni_detach_host(JNIEnv *env, jclass cls, jobject host) {
    (void)cls;
    jweak to_delete = NULL;
    pthread_mutex_lock(&g_host_mu);
    if (g_host_weak != NULL) {
        if (host == NULL || (*env)->IsSameObject(env, g_host_weak, host) == JNI_TRUE) {
            to_delete = g_host_weak;
            g_host_weak = NULL;
            g_host_cmd_mid = NULL;
        }
    }
    pthread_mutex_unlock(&g_host_mu);
    if (to_delete != NULL) {
        (*env)->DeleteWeakGlobalRef(env, to_delete);
    }
}

static void jni_set_camera_mirror(JNIEnv *env, jclass cls, jboolean mirror) {
    (void)env;
    (void)cls;
    atomic_store_explicit(&g_mirror_override, mirror == JNI_TRUE ? 1 : 0, memory_order_release);
}

static void jni_reset_camera_frames(JNIEnv *env, jclass cls) {
    (void)env;
    (void)cls;
    pthread_mutex_lock(&g_prod_mu);
    atomic_fetch_and_explicit(&g_ready_state, BC_SLOT_MASK, memory_order_acq_rel);
    atomic_store_explicit(&g_notify_pending, 0u, memory_order_release);
    atomic_store_explicit(&g_mirror_override, -1, memory_order_release);
    pthread_mutex_unlock(&g_prod_mu);
}

static jboolean jni_submit_yuv420(
    JNIEnv *env,
    jclass cls,
    jobject y_buf,
    jint y_pos,
    jint y_row_stride,
    jobject u_buf,
    jint u_pos,
    jobject v_buf,
    jint v_pos,
    jint uv_row_stride,
    jint uv_pixel_stride,
    jint width,
    jint height,
    jint rot_deg,
    jboolean mirror,
    jboolean full_range,
    jlong timestamp_ns) {
    (void)cls;
    if (!y_buf || !u_buf || !v_buf) return JNI_FALSE;
    if (width <= 0 || height <= 0) return JNI_FALSE;
    if (y_row_stride < width || uv_row_stride <= 0 || uv_pixel_stride <= 0) return JNI_FALSE;

    const uint32_t w = (uint32_t)width;
    const uint32_t h = (uint32_t)height;
    if ((size_t)w * (size_t)h * 4u > BC_CAM_MAX_BYTES) return JNI_FALSE;

    const uint8_t *y_raw = (const uint8_t *)(*env)->GetDirectBufferAddress(env, y_buf);
    const uint8_t *u_raw = (const uint8_t *)(*env)->GetDirectBufferAddress(env, u_buf);
    const uint8_t *v_raw = (const uint8_t *)(*env)->GetDirectBufferAddress(env, v_buf);
    if (!y_raw || !u_raw || !v_raw) return JNI_FALSE;

    const jlong y_cap = (*env)->GetDirectBufferCapacity(env, y_buf);
    const jlong u_cap = (*env)->GetDirectBufferCapacity(env, u_buf);
    const jlong v_cap = (*env)->GetDirectBufferCapacity(env, v_buf);

    const uint32_t uv_w = (w + 1u) >> 1u;
    const uint32_t uv_h = (h + 1u) >> 1u;
    const size_t y_need = (size_t)(h - 1u) * (size_t)y_row_stride + (size_t)w;
    const size_t uv_need =
        (size_t)(uv_h - 1u) * (size_t)uv_row_stride + (size_t)(uv_w - 1u) * (size_t)uv_pixel_stride + 1u;

    if (!plane_bounds_ok(y_cap, y_pos, y_need) ||
        !plane_bounds_ok(u_cap, u_pos, uv_need) ||
        !plane_bounds_ok(v_cap, v_pos, uv_need)) {
        return JNI_FALSE;
    }

    const uint8_t *y_ptr = y_raw + (size_t)y_pos;
    const uint8_t *u_ptr = u_raw + (size_t)u_pos;
    const uint8_t *v_ptr = v_raw + (size_t)v_pos;

    int32_t norm_rot = rot_deg % 360;
    if (norm_rot < 0) norm_rot += 360;
    if (norm_rot != 0 && norm_rot != 90 && norm_rot != 180 && norm_rot != 270) {
        norm_rot = 0;
    }

    const int32_t ov = atomic_load_explicit(&g_mirror_override, memory_order_acquire);
    const bool eff_mirror = (ov >= 0) ? (ov != 0) : (mirror == JNI_TRUE);

    pthread_mutex_lock(&g_prod_mu);
    CamFrameSlot *slot = &g_slots[g_write_idx];
    uint32_t out_w = 0u;
    uint32_t out_h = 0u;
    convert_yuv420_to_rgba(
        y_ptr,
        (uint32_t)y_row_stride,
        u_ptr,
        v_ptr,
        (uint32_t)uv_row_stride,
        (uint32_t)uv_pixel_stride,
        w,
        h,
        norm_rot,
        eff_mirror,
        full_range == JNI_TRUE,
        slot->rgba,
        &out_w,
        &out_h);
    slot->w = out_w;
    slot->h = out_h;
    slot->seq = ++g_seq_gen;
    slot->timestamp_ns = timestamp_ns > 0 ? (uint64_t)timestamp_ns : 0uLL;

    // Wait-free publish to consumer slot; receive previous unconsumed/idle slot as next write buffer.
    const uint32_t prev = atomic_exchange_explicit(
        &g_ready_state, (g_write_idx & BC_SLOT_MASK) | BC_DIRTY_BIT, memory_order_acq_rel);
    g_write_idx = prev & BC_SLOT_MASK;
    pthread_mutex_unlock(&g_prod_mu);

    // Coalesce EXT_CAM_FRAME notifications so at most one wakeup sits in BloodView's queue.
    const bool should_notify =
        (atomic_exchange_explicit(&g_notify_pending, 1u, memory_order_seq_cst) == 0u);
    return should_notify ? JNI_TRUE : JNI_FALSE;
}

__attribute__((visibility("default")))
int32_t bloodcube_android_init_bridge(uint64_t java_vm) {
    JavaVM *vm = (JavaVM *)(uintptr_t)java_vm;
    if (vm == NULL) return JNI_ERR;
    JNIEnv *env = NULL;
    if ((*vm)->GetEnv(vm, (void **)&env, JNI_VERSION_1_6) != JNI_OK || env == NULL) {
        return JNI_ERR;
    }
    jclass cls = (*env)->FindClass(env, "me/saatvik/bloodcube/NativeBridge");
    if (cls == NULL) {
        if ((*env)->ExceptionCheck(env)) (*env)->ExceptionClear(env);
        return JNI_ERR;
    }
    const JNINativeMethod methods[] = {
        {"attachHost", "(Ljava/lang/Object;)V", (void *)jni_attach_host},
        {"detachHost", "(Ljava/lang/Object;)V", (void *)jni_detach_host},
        {
            "submitYuv420",
            "(Ljava/nio/ByteBuffer;IILjava/nio/ByteBuffer;ILjava/nio/ByteBuffer;IIIIIIZZJ)Z",
            (void *)jni_submit_yuv420,
        },
        {"setCameraMirror", "(Z)V", (void *)jni_set_camera_mirror},
        {"resetCameraFrames", "()V", (void *)jni_reset_camera_frames},
    };
    const jint rc = (*env)->RegisterNatives(
        env, cls, methods, (jint)(sizeof(methods) / sizeof(methods[0])));
    (*env)->DeleteLocalRef(env, cls);
    if (rc != JNI_OK) {
        if ((*env)->ExceptionCheck(env)) (*env)->ExceptionClear(env);
        return JNI_ERR;
    }

    pthread_mutex_lock(&g_host_mu);
    g_vm = vm;
    pthread_mutex_unlock(&g_host_mu);
    return JNI_VERSION_1_6;
}

__attribute__((visibility("default")))
bool bloodcube_camera_take_frame(
    uint8_t *dst,
    size_t dst_len,
    uint32_t *out_w,
    uint32_t *out_h,
    uint64_t *out_seq) {
    if (!dst || !out_w || !out_h || !out_seq) return false;

    // Dekker order: clear coalescing flag BEFORE checking dirty bit so concurrent frames
    // arriving right after this clear never lose their wakeup notification.
    atomic_store_explicit(&g_notify_pending, 0u, memory_order_seq_cst);
    const uint32_t state = atomic_load_explicit(&g_ready_state, memory_order_seq_cst);
    if ((state & BC_DIRTY_BIT) == 0u) return false;

    const uint32_t prev = atomic_exchange_explicit(
        &g_ready_state, g_read_idx & BC_SLOT_MASK, memory_order_acq_rel);
    if ((prev & BC_DIRTY_BIT) == 0u) {
        g_read_idx = prev & BC_SLOT_MASK;
        return false;
    }
    g_read_idx = prev & BC_SLOT_MASK;

    const CamFrameSlot *slot = &g_slots[g_read_idx];
    if (slot->w == 0u || slot->h == 0u) return false;
    const size_t bytes = (size_t)slot->w * (size_t)slot->h * 4u;
    if (bytes > dst_len || bytes > BC_CAM_MAX_BYTES) return false;

    memcpy(dst, slot->rgba, bytes);
    *out_w = slot->w;
    *out_h = slot->h;
    *out_seq = slot->seq;
    return true;
}

__attribute__((visibility("default")))
void bloodcube_host_cmd(uint32_t cmd, uint32_t arg0, uint32_t arg1) {
    if (cmd == BLOODCUBE_CMD_CAM_SET_MIRROR) {
        atomic_store_explicit(&g_mirror_override, arg0 != 0u ? 1 : 0, memory_order_release);
    }

    JavaVM *vm = NULL;
    jweak host_weak = NULL;
    jmethodID mid = NULL;

    pthread_mutex_lock(&g_host_mu);
    vm = g_vm;
    host_weak = g_host_weak;
    mid = g_host_cmd_mid;
    pthread_mutex_unlock(&g_host_mu);

    if (vm == NULL || host_weak == NULL || mid == NULL) return;

    JNIEnv *env = NULL;
    bool did_attach = false;
    const jint env_rc = (*vm)->GetEnv(vm, (void **)&env, JNI_VERSION_1_6);
    if (env_rc == JNI_EDETACHED) {
        if ((*vm)->AttachCurrentThread(vm, &env, NULL) != JNI_OK || env == NULL) return;
        did_attach = true;
    } else if (env_rc != JNI_OK || env == NULL) {
        return;
    }

    jobject host_local = NULL;
    pthread_mutex_lock(&g_host_mu);
    if (g_host_weak != NULL && g_host_cmd_mid != NULL) {
        host_local = (*env)->NewLocalRef(env, g_host_weak);
        mid = g_host_cmd_mid;
    }
    pthread_mutex_unlock(&g_host_mu);

    if (host_local != NULL) {
        (*env)->CallVoidMethod(env, host_local, mid, (jint)cmd, (jint)arg0, (jint)arg1);
        if ((*env)->ExceptionCheck(env)) {
            (*env)->ExceptionDescribe(env);
            (*env)->ExceptionClear(env);
        }
        (*env)->DeleteLocalRef(env, host_local);
    }

    if (did_attach) {
        (*vm)->DetachCurrentThread(vm);
    }
}

__attribute__((visibility("default")))
uint64_t bloodcube_mono_ns(void) {
    struct timespec ts;
    if (clock_gettime(CLOCK_MONOTONIC, &ts) != 0) return 0uLL;
    if (ts.tv_sec < 0 || ts.tv_nsec < 0) return 0uLL;
    return (uint64_t)ts.tv_sec * 1000000000uLL + (uint64_t)ts.tv_nsec;
}
