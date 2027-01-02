// Zero-GC Android Camera2 YUV_420_888 -> RGBA8 triple-buffer ring & JNI host command bridge.
// Compiled into libbloodcube.so alongside pkg/ui/android/host/*.c (-std=c23 -DBLOOD_ANDROID_VIEW).
#pragma once

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

// Host commands dispatched from Blood (render thread) -> Java MainActivity.onHostCommand(cmd, arg0, arg1).
#define BLOODCUBE_CMD_CAM_START        1u
#define BLOODCUBE_CMD_CAM_STOP         2u
#define BLOODCUBE_CMD_CAM_SWITCH       3u
#define BLOODCUBE_CMD_CAM_SET_TORCH    4u
#define BLOODCUBE_CMD_CAM_SET_MIRROR   5u
#define BLOODCUBE_CMD_CAM_REQUEST_PERM 6u
#define BLOODCUBE_CMD_VOICE_PLAY       10u
#define BLOODCUBE_CMD_VOICE_STOP       11u
#define BLOODCUBE_CMD_HAPTIC           20u
#define BLOODCUBE_CMD_SYSTEM_BARS      30u
#define BLOODCUBE_CMD_KEEP_SCREEN_ON   31u
#define BLOODCUBE_CMD_EXIT_APP         32u
#define BLOODCUBE_CMD_OPEN_LINK        33u

// Haptic event codes (matching pkg/app HapticEvent).
#define BLOODCUBE_HAPTIC_TICK          1u
#define BLOODCUBE_HAPTIC_STEP          2u
#define BLOODCUBE_HAPTIC_FACE_LOCK     3u
#define BLOODCUBE_HAPTIC_CUBE_VERIFIED 4u
#define BLOODCUBE_HAPTIC_SOLVE_DONE    5u
#define BLOODCUBE_HAPTIC_WARNING       6u
#define BLOODCUBE_HAPTIC_THRESHOLD     7u
#define BLOODCUBE_HAPTIC_COMMIT        8u
#define BLOODCUBE_HAPTIC_RELEASE       9u

// Register me.saatvik.bloodcube.NativeBridge JNI natives and capture JavaVM.
// Called from JNI_OnLoad alongside blood_android_register_view(vm).
// Returns JNI_VERSION_1_6 (0x00010006) on success, JNI_ERR (-1) on failure.
int32_t bloodcube_android_init_bridge(uint64_t java_vm);

// Lock-free wait-free read of the freshest RGBA8 camera frame from the C23 triple-buffer ring.
// Called on the BloodView render thread; never invokes JNI and never blocks on Camera2 callbacks.
// Returns true iff a newer frame was available and copied into dst[0..(*out_w * *out_h * 4)].
bool bloodcube_camera_take_frame(
    uint8_t *dst,
    size_t dst_len,
    uint32_t *out_w,
    uint32_t *out_h,
    uint64_t *out_seq);

// Dispatch a host command to the attached Java host (MainActivity.onHostCommand).
// Safe to call from any thread; no-op if no host is currently attached.
void bloodcube_host_cmd(uint32_t cmd, uint32_t arg0, uint32_t arg1);

// Monotonic clock in nanoseconds (CLOCK_MONOTONIC) fallback when a tick omits now_ns.
uint64_t bloodcube_mono_ns(void);

#ifdef __cplusplus
}
#endif
