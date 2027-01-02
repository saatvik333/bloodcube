package me.saatvik.bloodcube;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.VibrationAttributes;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.provider.Settings;
import android.view.Display;
import android.view.HapticFeedbackConstants;
import android.view.Surface;
import android.view.View;
import android.view.Window;
import android.view.WindowInsetsController;
import android.view.WindowManager;

import org.bloodlang.ui.BloodView;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Pure Blood Vulkan BloodView host Activity for BloodCube (me.saatvik.bloodcube).
 * Handles edge-to-edge system bars, theme/rotation configChanges without Vulkan teardown,
 * Camera2 permission & session lifecycle, offline WAV voice coach, and predefined haptics.
 */
public final class MainActivity extends Activity {
    private static final int REQ_CAMERA_PERMISSION = 1001;

    static {
        System.loadLibrary("bloodcube");
    }

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private BloodView bloodView;
    private CameraController camera;
    private VoiceCoach voice;
    private Vibrator vibrator;
    private boolean supportsPrimitives;
    private boolean supportsThud;
    private long lastHapticNs;
    private int lastHapticKind;
    private int lastHapticTier;
    private long solveDoneUntilNs;
    private boolean askedCameraPermission;
    private boolean attached;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        configureEdgeToEdge();

        vibrator = resolveVibrator();
        probeHapticCapabilities();
        bloodView = new BloodView(this, BloodView.Blending.SRGB);
        bloodView.setId(R.id.blood_view);

        camera = new CameraController(this, new CameraController.Listener() {
            @Override public void onFrameReady() {
                if (bloodView != null) {
                    bloodView.postEvent(NativeBridge.EXT_CAM_FRAME, null);
                }
            }

            @Override public void onCameraState(byte[] payload) {
                if (bloodView != null) {
                    bloodView.postEvent(NativeBridge.EXT_CAM_STATE, payload);
                }
            }
        });
        camera.setDisplayRotationDegrees(currentDisplayRotationDegrees());

        voice = new VoiceCoach(this, clipCode -> {
            if (bloodView != null) {
                byte[] payload = ByteBuffer.allocate(4)
                        .order(ByteOrder.LITTLE_ENDIAN)
                        .putInt(clipCode)
                        .array();
                bloodView.postEvent(NativeBridge.EXT_VOICE_DONE, payload);
            }
        });

        NativeBridge.attachHost(this);

        bloodView.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) {
                attached = true;
                syncHostStateToBlood(true);
            }

            @Override public void onViewDetachedFromWindow(View v) {
                attached = false;
            }
        });

        setContentView(bloodView);
        applySystemBarIcons(isSystemNightMode(getResources().getConfiguration()));
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (camera != null) {
            camera.setDisplayRotationDegrees(currentDisplayRotationDegrees());
        }
        if (attached) {
            syncHostStateToBlood(true);
        }
    }

    @Override
    protected void onPause() {
        cancelPendingHaptics();
        if (attached && bloodView != null) {
            bloodView.postEvent(NativeBridge.EXT_APP_LIFECYCLE, new byte[] { 0 });
        }
        if (camera != null) {
            camera.stop();
        }
        if (voice != null) {
            voice.stop();
        }
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        cancelPendingHaptics();
        NativeBridge.detachHost(this);
        if (camera != null) {
            camera.shutdown();
            camera = null;
        }
        if (voice != null) {
            voice.shutdown();
            voice = null;
        }
        super.onDestroy();
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (camera != null) {
            camera.setDisplayRotationDegrees(currentDisplayRotationDegrees());
        }
        if (attached && bloodView != null) {
            boolean night = isSystemNightMode(newConfig);
            bloodView.postEvent(NativeBridge.EXT_SYSTEM_THEME, new byte[] { (byte) (night ? 1 : 0) });
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_CAMERA_PERMISSION && attached) {
            postCameraPermission();
        }
    }

    /**
     * Invoked from C23 (camera_jni.c) on BloodView's render thread when draining HostCmds.
     * Hops to the appropriate thread immediately so the Vulkan render thread never stalls.
     */
    @SuppressWarnings("unused")
    void onHostCommand(int cmd, int arg0, int arg1) {
        switch (cmd) {
            case NativeBridge.CMD_CAM_START:
                if (camera != null && hasCameraPermission()) {
                    camera.start(arg0, arg1);
                } else {
                    mainHandler.post(this::postCameraPermission);
                }
                break;
            case NativeBridge.CMD_CAM_STOP:
                if (camera != null) camera.stop();
                break;
            case NativeBridge.CMD_CAM_SWITCH:
                if (camera != null) camera.switchLens();
                break;
            case NativeBridge.CMD_CAM_SET_TORCH:
                if (camera != null) camera.setTorch(arg0 != 0);
                break;
            case NativeBridge.CMD_CAM_SET_MIRROR:
                if (camera != null) camera.setMirror(arg0 != 0);
                break;
            case NativeBridge.CMD_CAM_REQUEST_PERM:
                mainHandler.post(() -> {
                    if (arg0 == 1) {
                        openAppSettings();
                    } else {
                        askedCameraPermission = true;
                        requestPermissions(new String[] { Manifest.permission.CAMERA }, REQ_CAMERA_PERMISSION);
                    }
                });
                break;
            case NativeBridge.CMD_VOICE_PLAY:
                if (voice != null) voice.play(arg0);
                break;
            case NativeBridge.CMD_VOICE_STOP:
                if (voice != null) voice.stop();
                break;
            case NativeBridge.CMD_HAPTIC:
                mainHandler.post(() -> performHaptic(arg0));
                break;
            case NativeBridge.CMD_SYSTEM_BARS:
                mainHandler.post(() -> applySystemBarIcons(arg0 != 0));
                break;
            case NativeBridge.CMD_KEEP_SCREEN_ON:
                mainHandler.post(() -> setKeepScreenOn(arg0 != 0));
                break;
            case NativeBridge.CMD_EXIT_APP:
                mainHandler.post(this::finish);
                break;
            case NativeBridge.CMD_OPEN_LINK:
                mainHandler.post(() -> openExternalUrl(
                        arg0 == 1 ? "https://saatvik.me" : "https://github.com/saatvik333/bloodcube"));
                break;
            default:
                break;
        }
    }

    private void syncHostStateToBlood(boolean resumed) {
        if (bloodView == null) return;
        boolean night = isSystemNightMode(getResources().getConfiguration());
        bloodView.postEvent(NativeBridge.EXT_SYSTEM_THEME, new byte[] { (byte) (night ? 1 : 0) });
        postCameraPermission();
        if (camera != null) {
            camera.publishState();
        }
        bloodView.postEvent(NativeBridge.EXT_APP_LIFECYCLE, new byte[] { (byte) (resumed ? 1 : 0) });
    }

    private boolean hasCameraPermission() {
        return checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED;
    }

    private void postCameraPermission() {
        if (bloodView == null) return;
        byte state;
        if (camera == null || !camera.hasAnyCamera()) {
            state = 3; // Unavailable
        } else if (hasCameraPermission()) {
            state = 1; // Granted
        } else if (askedCameraPermission
                && !shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)) {
            state = 2; // PermanentlyDenied
        } else {
            state = 0; // Denied
        }
        bloodView.postEvent(NativeBridge.EXT_CAM_PERMISSION, new byte[] { state });
    }

    private void openExternalUrl(String url) {
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
        } catch (RuntimeException ignored) {
        }
    }

    private void openAppSettings() {
        try {
            Intent intent = new Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", getPackageName(), null));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
        } catch (RuntimeException ignored) {
        }
    }

    @SuppressWarnings("deprecation")
    private void configureEdgeToEdge() {
        Window win = getWindow();
        if (win == null) return;
        if (Build.VERSION.SDK_INT >= 30) {
            win.setDecorFitsSystemWindows(false);
        } else {
            View decor = win.getDecorView();
            if (decor != null) {
                decor.setSystemUiVisibility(
                        View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
            }
        }
    }

    @SuppressWarnings("deprecation")
    private void applySystemBarIcons(boolean darkTheme) {
        boolean darkIcons = !darkTheme;
        if (bloodView != null) {
            bloodView.setDarkStatusBarIcons(darkIcons);
        }
        Window win = getWindow();
        if (win == null) return;
        if (Build.VERSION.SDK_INT >= 30) {
            // Ensure PhoneWindow's DecorView is installed before querying WindowInsetsController (Android 16 / API 36).
            if (win.getDecorView() == null) return;
            WindowInsetsController ctrl = win.getInsetsController();
            if (ctrl != null) {
                int mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                ctrl.setSystemBarsAppearance(darkIcons ? mask : 0, mask);
            }
        } else {
            View decor = win.getDecorView();
            if (decor != null) {
                int flags = decor.getSystemUiVisibility();
                int mask = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                decor.setSystemUiVisibility(darkIcons ? (flags | mask) : (flags & ~mask));
            }
        }
    }

    private void setKeepScreenOn(boolean on) {
        Window win = getWindow();
        if (win == null) return;
        if (on) {
            win.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            win.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
    }

    private static boolean isSystemNightMode(Configuration cfg) {
        return cfg != null && (cfg.uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
    }

    @SuppressWarnings("deprecation")
    private int currentDisplayRotationDegrees() {
        Display d = null;
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                d = getDisplay();
            } catch (UnsupportedOperationException ignored) {
            }
        }
        if (d == null) {
            WindowManager wm = getWindowManager();
            if (wm != null) d = wm.getDefaultDisplay();
        }
        if (d == null) return 0;
        switch (d.getRotation()) {
            case Surface.ROTATION_90:  return 90;
            case Surface.ROTATION_180: return 180;
            case Surface.ROTATION_270: return 270;
            default:                   return 0;
        }
    }

    @SuppressWarnings("deprecation")
    private Vibrator resolveVibrator() {
        if (Build.VERSION.SDK_INT >= 31) {
            VibratorManager vm = getSystemService(VibratorManager.class);
            if (vm != null) return vm.getDefaultVibrator();
        }
        return getSystemService(Vibrator.class);
    }

    private void probeHapticCapabilities() {
        supportsPrimitives = false;
        supportsThud = false;
        if (Build.VERSION.SDK_INT >= 31 && vibrator != null && vibrator.hasVibrator()) {
            try {
                supportsPrimitives = vibrator.areAllPrimitivesSupported(
                        VibrationEffect.Composition.PRIMITIVE_LOW_TICK,
                        VibrationEffect.Composition.PRIMITIVE_TICK,
                        VibrationEffect.Composition.PRIMITIVE_CLICK);
                supportsThud = vibrator.areAllPrimitivesSupported(
                        VibrationEffect.Composition.PRIMITIVE_THUD);
            } catch (RuntimeException ignored) {
                supportsPrimitives = false;
                supportsThud = false;
            }
        }
    }

    private void cancelPendingHaptics() {
        mainHandler.removeCallbacks(solveBeat2);
        mainHandler.removeCallbacks(solveBeat3);
        solveDoneUntilNs = 0L;
    }

    private static int hapticTier(int kind) {
        switch (kind) {
            case NativeBridge.HAPTIC_TICK:
            case NativeBridge.HAPTIC_RELEASE:
                return 0;
            case NativeBridge.HAPTIC_THRESHOLD:
            case NativeBridge.HAPTIC_STEP:
                return 1;
            case NativeBridge.HAPTIC_COMMIT:
            case NativeBridge.HAPTIC_FACE_LOCK:
                return 2;
            case NativeBridge.HAPTIC_CUBE_VERIFIED:
            case NativeBridge.HAPTIC_SOLVE_DONE:
            case NativeBridge.HAPTIC_WARNING:
                return 3;
            default:
                return -1;
        }
    }

    /**
     * Hardware-calibrated haptics across API 28-36 with priority-tiered anti-collision coalescing.
     * Uses sculpted VibrationEffect.Composition primitives when supported (Pixel/Samsung/OnePlus),
     * and non-overlapping predefined ROM effects on prebaked-only devices (e.g. Nothing A001 where
     * each prebaked slot occupies ~135 ms and supportedPrimitives is empty).
     */
    private void performHaptic(int kind) {
        int tier = hapticTier(kind);
        if (tier < 0) return;

        long nowNs = System.nanoTime();
        long elapsedMs = (lastHapticNs == 0L) ? Long.MAX_VALUE : (nowNs - lastHapticNs) / 1_000_000L;

        // Protect active 3-beat solve celebration from lower-tier trailing ticks.
        if (nowNs < solveDoneUntilNs && tier < 3) return;

        // Priority-tiered coalescing prevents HAL slot cancellation and chainsaw buzz.
        if (tier == 0 && elapsedMs < 28L) return;
        if (tier == 1 && tier <= lastHapticTier && elapsedMs < 24L) return;
        if (tier < lastHapticTier && elapsedMs < 60L) return;
        if (tier == 2 && kind == lastHapticKind && elapsedMs < 50L) return;

        mainHandler.removeCallbacks(solveBeat2);
        mainHandler.removeCallbacks(solveBeat3);
        solveDoneUntilNs = 0L;
        lastHapticNs = nowNs;
        lastHapticKind = kind;
        lastHapticTier = tier;

        if (supportsPrimitives && Build.VERSION.SDK_INT >= 31) {
            performPrimitiveHaptic(kind, nowNs);
            return;
        }

        switch (kind) {
            case NativeBridge.HAPTIC_TICK:
                if (bloodView != null) {
                    int c = (Build.VERSION.SDK_INT >= 34)
                            ? HapticFeedbackConstants.SEGMENT_FREQUENT_TICK
                            : HapticFeedbackConstants.CLOCK_TICK;
                    bloodView.performHapticFeedback(c);
                }
                break;
            case NativeBridge.HAPTIC_RELEASE:
                if (bloodView != null) {
                    int c = (Build.VERSION.SDK_INT >= 34)
                            ? HapticFeedbackConstants.GESTURE_THRESHOLD_DEACTIVATE
                            : HapticFeedbackConstants.CLOCK_TICK;
                    bloodView.performHapticFeedback(c);
                }
                break;
            case NativeBridge.HAPTIC_THRESHOLD:
                if (Build.VERSION.SDK_INT >= 34 && bloodView != null) {
                    bloodView.performHapticFeedback(HapticFeedbackConstants.GESTURE_THRESHOLD_ACTIVATE);
                } else {
                    vibratePredefined(VibrationEffect.EFFECT_TICK, 10L);
                }
                break;
            case NativeBridge.HAPTIC_STEP:
                vibratePredefined(VibrationEffect.EFFECT_CLICK, 12L);
                break;
            case NativeBridge.HAPTIC_COMMIT:
                if (Build.VERSION.SDK_INT >= 30 && bloodView != null) {
                    bloodView.performHapticFeedback(HapticFeedbackConstants.CONFIRM);
                } else {
                    vibratePredefined(VibrationEffect.EFFECT_CLICK, 16L);
                }
                break;
            case NativeBridge.HAPTIC_FACE_LOCK:
                vibratePredefined(VibrationEffect.EFFECT_HEAVY_CLICK, 22L);
                break;
            case NativeBridge.HAPTIC_CUBE_VERIFIED:
                vibratePredefined(VibrationEffect.EFFECT_DOUBLE_CLICK, 36L);
                break;
            case NativeBridge.HAPTIC_SOLVE_DONE:
                // Spaced past Nothing HAL's ~135 ms prebaked slot so beats never cancel mid-impulse.
                solveDoneUntilNs = nowNs + 340_000_000L;
                vibratePredefined(VibrationEffect.EFFECT_TICK, 10L);
                mainHandler.postDelayed(solveBeat2, 145L);
                mainHandler.postDelayed(solveBeat3, 300L);
                break;
            case NativeBridge.HAPTIC_WARNING:
                if (Build.VERSION.SDK_INT >= 30 && bloodView != null) {
                    bloodView.performHapticFeedback(HapticFeedbackConstants.REJECT);
                } else {
                    vibratePredefined(VibrationEffect.EFFECT_DOUBLE_CLICK, 25L);
                }
                break;
            default:
                break;
        }
    }

    private void performPrimitiveHaptic(int kind, long nowNs) {
        if (Build.VERSION.SDK_INT < 31) return;
        VibrationEffect.Composition comp = VibrationEffect.startComposition();
        switch (kind) {
            case NativeBridge.HAPTIC_TICK:
                comp.addPrimitive(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, 0.42f);
                break;
            case NativeBridge.HAPTIC_RELEASE:
                comp.addPrimitive(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, 0.30f);
                break;
            case NativeBridge.HAPTIC_THRESHOLD:
                comp.addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, 0.65f);
                break;
            case NativeBridge.HAPTIC_STEP:
                comp.addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, 0.85f);
                break;
            case NativeBridge.HAPTIC_COMMIT:
                comp.addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.80f);
                break;
            case NativeBridge.HAPTIC_FACE_LOCK:
                comp.addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 1.00f);
                break;
            case NativeBridge.HAPTIC_CUBE_VERIFIED:
                comp.addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, 0.65f);
                comp.addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 1.00f, 65);
                break;
            case NativeBridge.HAPTIC_SOLVE_DONE:
                solveDoneUntilNs = nowNs + 240_000_000L;
                comp.addPrimitive(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, 0.50f);
                comp.addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.75f, 75);
                comp.addPrimitive(
                        supportsThud
                                ? VibrationEffect.Composition.PRIMITIVE_THUD
                                : VibrationEffect.Composition.PRIMITIVE_CLICK,
                        supportsThud ? 0.95f : 1.00f,
                        95);
                break;
            case NativeBridge.HAPTIC_WARNING:
                comp.addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.85f);
                comp.addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.85f, 70);
                break;
            default:
                return;
        }
        vibrateEffect(comp.compose());
    }

    private final Runnable solveBeat2 = () -> vibratePredefined(VibrationEffect.EFFECT_CLICK, 16L);
    private final Runnable solveBeat3 = () -> vibratePredefined(VibrationEffect.EFFECT_HEAVY_CLICK, 28L);

    @SuppressWarnings("deprecation")
    private void vibratePredefined(int effectId, long fallbackMs) {
        VibrationEffect effect = (Build.VERSION.SDK_INT >= 29)
                ? VibrationEffect.createPredefined(effectId)
                : VibrationEffect.createOneShot(fallbackMs, VibrationEffect.DEFAULT_AMPLITUDE);
        vibrateEffect(effect);
    }

    @SuppressWarnings("deprecation")
    private void vibrateEffect(VibrationEffect effect) {
        if (vibrator == null || !vibrator.hasVibrator() || effect == null) return;
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                VibrationAttributes attrs = new VibrationAttributes.Builder()
                        .setUsage(VibrationAttributes.USAGE_TOUCH)
                        .build();
                vibrator.vibrate(effect, attrs);
            } else {
                int enabled = Settings.System.getInt(
                        getContentResolver(), Settings.System.HAPTIC_FEEDBACK_ENABLED, 1);
                if (enabled != 0) {
                    vibrator.vibrate(effect);
                }
            }
        } catch (RuntimeException ignored) {
        }
    }
}
