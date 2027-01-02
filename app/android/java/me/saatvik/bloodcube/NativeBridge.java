package me.saatvik.bloodcube;

import java.nio.ByteBuffer;

/**
 * Thin JNI contract matching app/android/android/host/camera_jni.c and app/android/main.blood.
 * Registered via RegisterNatives during JNI_OnLoad (bloodcube_android_init_bridge).
 */
final class NativeBridge {
    private NativeBridge() {}

    // Java -> Blood EV_EXTERNAL (kind = 265) event codes via BloodView.postEvent(code, data).
    static final int EXT_SYSTEM_THEME   = 1; // 1B: 0=Light, 1=Dark
    static final int EXT_CAM_PERMISSION = 2; // 1B: 0=Denied, 1=Granted, 2=PermanentlyDenied, 3=Unavailable
    static final int EXT_CAM_STATE      = 3; // 8B header + optional UTF-8 error
    static final int EXT_CAM_FRAME      = 4; // 0B coalesced trigger to read C23 triple-buffer ring
    static final int EXT_VOICE_DONE     = 5; // 4B u32 LE clip code (0..17 or 254=VOICE_SOLVED)
    static final int EXT_APP_LIFECYCLE  = 6; // 1B: 0=Paused, 1=Resumed

    // Blood -> C23 -> Java host commands via MainActivity.onHostCommand(cmd, arg0, arg1).
    static final int CMD_CAM_START        = 1;  // arg0=facing(0=rear,1=front), arg1=mirror(0|1)
    static final int CMD_CAM_STOP         = 2;
    static final int CMD_CAM_SWITCH       = 3;
    static final int CMD_CAM_SET_TORCH    = 4;  // arg0=0|1
    static final int CMD_CAM_SET_MIRROR   = 5;  // arg0=0|1
    static final int CMD_CAM_REQUEST_PERM = 6;  // arg0=0(request)|1(openSettings)
    static final int CMD_VOICE_PLAY       = 10; // arg0=0..17 or 254(VOICE_SOLVED)
    static final int CMD_VOICE_STOP       = 11;
    static final int CMD_HAPTIC           = 20; // arg0=HAPTIC_*
    static final int CMD_SYSTEM_BARS      = 30; // arg0=effective_dark(0|1)
    static final int CMD_KEEP_SCREEN_ON   = 31; // arg0=0|1
    static final int CMD_EXIT_APP         = 32;
    static final int CMD_OPEN_LINK        = 33; // arg0=0(GitHub)|1(DeveloperSite)

    // Haptic feedback presets (matching pkg/app HapticEvent).
    static final int HAPTIC_TICK          = 1;
    static final int HAPTIC_STEP          = 2;
    static final int HAPTIC_FACE_LOCK     = 3;
    static final int HAPTIC_CUBE_VERIFIED = 4;
    static final int HAPTIC_SOLVE_DONE    = 5;
    static final int HAPTIC_WARNING       = 6;
    static final int HAPTIC_THRESHOLD     = 7;
    static final int HAPTIC_COMMIT        = 8;
    static final int HAPTIC_RELEASE       = 9;

    // Voice clip codes matching pkg/app VOICE_SOLVED / VOICE_STOP.
    static final int VOICE_SOLVED = 254;
    static final int VOICE_STOP   = 255;

    static native void attachHost(Object host);

    static native void detachHost(Object host);

    static native boolean submitYuv420(
            ByteBuffer yBuf,
            int yPos,
            int yRowStride,
            ByteBuffer uBuf,
            int uPos,
            ByteBuffer vBuf,
            int vPos,
            int uvRowStride,
            int uvPixelStride,
            int width,
            int height,
            int rotDeg,
            boolean mirror,
            boolean fullRange,
            long timestampNs);

    static native void setCameraMirror(boolean mirror);

    static native void resetCameraFrames();
}
