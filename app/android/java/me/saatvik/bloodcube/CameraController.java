package me.saatvik.bloodcube;

import android.content.Context;
import android.graphics.ImageFormat;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.media.Image;
import android.media.ImageReader;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Process;
import android.util.Log;
import android.util.Range;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Collections;

/**
 * Zero-GC Android Camera2 controller capturing 640x480 YUV_420_888 frames on a dedicated
 * background HandlerThread and handing direct ByteBuffer pointers to C23 (NativeBridge).
 */
final class CameraController {
    private static final String TAG = "BloodCubeCamera";
    private static final int CAPTURE_W = 640;
    private static final int CAPTURE_H = 480;
    private static final int MAX_IMAGES = 3;

    static final int FACING_REAR = 0;
    static final int FACING_FRONT = 1;

    interface Listener {
        void onFrameReady();
        void onCameraState(byte[] payload);
    }

    private static final class LensSpec {
        final String id;
        final int facing;
        final int sensorOrientation;
        final boolean hasFlash;
        final int afMode; // -1 when AF_MODE_OFF / fixed-focus only
        final int antibandingMode; // -1 when AUTO unavailable
        final boolean hasVideoStabOff;
        final Range<Integer> fpsRange;

        LensSpec(String id, int facing, int sensorOrientation, boolean hasFlash,
                int afMode, int antibandingMode, boolean hasVideoStabOff, Range<Integer> fpsRange) {
            this.id = id;
            this.facing = facing;
            this.sensorOrientation = sensorOrientation;
            this.hasFlash = hasFlash;
            this.afMode = afMode;
            this.antibandingMode = antibandingMode;
            this.hasVideoStabOff = hasVideoStabOff;
            this.fpsRange = fpsRange;
        }
    }

    private final CameraManager manager;
    private final Listener listener;
    private final LensSpec rearLens;
    private final LensSpec frontLens;
    private final HandlerThread thread;
    private final Handler handler;

    // Accessed only on camera handler thread (except displayRotationDeg which is volatile).
    private volatile int displayRotationDeg;
    private CameraDevice device;
    private CameraCaptureSession session;
    private ImageReader reader;
    private CaptureRequest.Builder previewBuilder;
    private LensSpec activeLens;
    private int currentFacing = FACING_REAR;
    private boolean streaming;
    private boolean torchOn;
    private boolean mirrorActive;
    private boolean wantRunning;
    private boolean closed;
    private int openGen;

    CameraController(Context context, Listener listener) {
        this.manager = context.getSystemService(CameraManager.class);
        this.listener = listener;
        LensSpec rear = null;
        LensSpec front = null;
        if (manager != null) {
            try {
                for (String id : manager.getCameraIdList()) {
                    CameraCharacteristics cc = manager.getCameraCharacteristics(id);
                    Integer facingVal = cc.get(CameraCharacteristics.LENS_FACING);
                    if (facingVal == null) continue;
                    if (facingVal == CameraCharacteristics.LENS_FACING_BACK && rear == null) {
                        rear = inspectLens(id, FACING_REAR, cc);
                    } else if (facingVal == CameraCharacteristics.LENS_FACING_FRONT && front == null) {
                        front = inspectLens(id, FACING_FRONT, cc);
                    }
                    if (rear != null && front != null) break;
                }
            } catch (CameraAccessException | SecurityException | IllegalArgumentException ex) {
                Log.w(TAG, "Camera enumeration failed: " + ex.getMessage());
            }
        }
        this.rearLens = rear;
        this.frontLens = front;
        if (rear != null) {
            this.currentFacing = FACING_REAR;
            this.activeLens = rear;
            this.mirrorActive = false;
        } else if (front != null) {
            this.currentFacing = FACING_FRONT;
            this.activeLens = front;
            this.mirrorActive = true;
        }

        this.thread = new HandlerThread("BloodCubeCamera", Process.THREAD_PRIORITY_BACKGROUND);
        this.thread.start();
        this.handler = new Handler(thread.getLooper());
    }

    private static LensSpec inspectLens(String id, int facing, CameraCharacteristics cc) {
        Integer orient = cc.get(CameraCharacteristics.SENSOR_ORIENTATION);
        int sensorDeg = orient != null ? orient : (facing == FACING_FRONT ? 270 : 90);
        Boolean flash = cc.get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
        boolean hasFlash = Boolean.TRUE.equals(flash);

        // Guard AF mode strictly against CONTROL_AF_AVAILABLE_MODES (e.g., fixed-focus front lenses report [0] only).
        int afMode = -1;
        int[] afModes = cc.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES);
        if (afModes != null) {
            boolean hasVideo = false;
            boolean hasPicture = false;
            for (int m : afModes) {
                if (m == CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO) hasVideo = true;
                else if (m == CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE) hasPicture = true;
            }
            if (hasVideo) afMode = CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO;
            else if (hasPicture) afMode = CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE;
        }

        Range<Integer> bestFps = null;
        Range<Integer>[] ranges = cc.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES);
        if (ranges != null) {
            // Prefer variable ranges topping out at 30 fps (e.g., [15,30], [5,30]) so dim rooms keep bright exposure,
            // falling back to fixed [30,30].
            int bestScore = Integer.MIN_VALUE;
            for (Range<Integer> r : ranges) {
                if (r == null) continue;
                int lo = r.getLower();
                int hi = r.getUpper();
                if (hi > 30) continue;
                int score = hi * 10;
                if (hi == 30 && lo < 30 && lo >= 5) score += 200 - Math.abs(lo - 15);
                else if (hi == 30 && lo == 30) score += 100;
                if (score > bestScore) {
                    bestScore = score;
                    bestFps = r;
                }
            }
        }
        int antibandingMode = -1;
        int[] abModes = cc.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_ANTIBANDING_MODES);
        if (abModes != null) {
            for (int m : abModes) {
                if (m == CaptureRequest.CONTROL_AE_ANTIBANDING_MODE_AUTO) {
                    antibandingMode = CaptureRequest.CONTROL_AE_ANTIBANDING_MODE_AUTO;
                    break;
                }
            }
        }

        boolean hasVideoStabOff = false;
        int[] vsModes = cc.get(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES);
        if (vsModes != null) {
            for (int m : vsModes) {
                if (m == CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_OFF) {
                    hasVideoStabOff = true;
                    break;
                }
            }
        }

        return new LensSpec(id, facing, sensorDeg, hasFlash, afMode, antibandingMode, hasVideoStabOff, bestFps);
    }

    boolean hasAnyCamera() {
        return rearLens != null || frontLens != null;
    }

    boolean canSwitch() {
        return rearLens != null && frontLens != null;
    }

    void setDisplayRotationDegrees(int deg) {
        displayRotationDeg = deg;
    }

    void publishState() {
        handler.post(() -> emitState(null));
    }

    void start(int requestedFacing, int mirrorArg) {
        handler.post(() -> {
            if (closed) return;
            LensSpec target = pickLens(requestedFacing);
            if (target == null) {
                wantRunning = false;
                streaming = false;
                emitState("No camera hardware available.");
                return;
            }
            boolean nextMirror = mirrorArg >= 0 ? (mirrorArg != 0) : (target.facing == FACING_FRONT);
            if (wantRunning && device != null && activeLens == target) {
                if (mirrorActive != nextMirror) {
                    mirrorActive = nextMirror;
                    NativeBridge.setCameraMirror(mirrorActive);
                    emitState(null);
                }
                return;
            }
            wantRunning = true;
            activeLens = target;
            currentFacing = target.facing;
            mirrorActive = nextMirror;
            if (!target.hasFlash) torchOn = false;
            NativeBridge.resetCameraFrames();
            NativeBridge.setCameraMirror(mirrorActive);
            openActiveLensLocked();
        });
    }

    void stop() {
        handler.post(() -> {
            wantRunning = false;
            closeCameraLocked();
            emitState(null);
        });
    }

    void switchLens() {
        handler.post(() -> {
            if (closed || !canSwitch()) {
                emitState(null);
                return;
            }
            int nextFacing = (currentFacing == FACING_REAR) ? FACING_FRONT : FACING_REAR;
            LensSpec target = pickLens(nextFacing);
            if (target == null) return;
            activeLens = target;
            currentFacing = target.facing;
            torchOn = false;
            mirrorActive = (currentFacing == FACING_FRONT);
            NativeBridge.resetCameraFrames();
            NativeBridge.setCameraMirror(mirrorActive);
            if (wantRunning) {
                openActiveLensLocked();
            } else {
                emitState(null);
            }
        });
    }

    void setTorch(boolean on) {
        handler.post(() -> {
            if (closed) return;
            boolean canTorch = activeLens != null && activeLens.hasFlash;
            boolean next = canTorch && on;
            if (torchOn == next) {
                emitState(null);
                return;
            }
            torchOn = next;
            applyRepeatingRequestLocked();
            emitState(null);
        });
    }

    void setMirror(boolean on) {
        handler.post(() -> {
            if (closed) return;
            mirrorActive = on;
            NativeBridge.setCameraMirror(on);
            emitState(null);
        });
    }

    void shutdown() {
        handler.post(() -> {
            closed = true;
            wantRunning = false;
            closeCameraLocked();
        });
        thread.quitSafely();
    }

    private LensSpec pickLens(int requestedFacing) {
        if (requestedFacing == FACING_FRONT && frontLens != null) return frontLens;
        if (requestedFacing == FACING_REAR && rearLens != null) return rearLens;
        return rearLens != null ? rearLens : frontLens;
    }

    private int computeUprightRotation(LensSpec lens) {
        int displayDeg = displayRotationDeg;
        if (lens.facing == FACING_FRONT) {
            return (lens.sensorOrientation + displayDeg) % 360;
        }
        return (lens.sensorOrientation - displayDeg + 360) % 360;
    }

    private void openActiveLensLocked() {
        closeCameraLocked();
        if (manager == null || activeLens == null || closed || !wantRunning) {
            emitState("Camera service unavailable.");
            return;
        }
        final int gen = ++openGen;
        final LensSpec lens = activeLens;

        reader = ImageReader.newInstance(CAPTURE_W, CAPTURE_H, ImageFormat.YUV_420_888, MAX_IMAGES);
        reader.setOnImageAvailableListener(r -> onImage(r, lens, gen), handler);

        try {
            manager.openCamera(lens.id, new CameraDevice.StateCallback() {
                @Override public void onOpened(CameraDevice cam) {
                    if (closed || !wantRunning || gen != openGen) {
                        safeCloseDevice(cam);
                        return;
                    }
                    device = cam;
                    startSessionLocked(cam, lens, gen);
                }

                @Override public void onDisconnected(CameraDevice cam) {
                    if (device == cam) device = null;
                    safeCloseDevice(cam);
                    if (gen == openGen) {
                        streaming = false;
                        torchOn = false;
                        emitState("Camera disconnected.");
                    }
                }

                @Override public void onError(CameraDevice cam, int error) {
                    if (device == cam) device = null;
                    safeCloseDevice(cam);
                    if (gen == openGen) {
                        streaming = false;
                        torchOn = false;
                        emitState("Camera error (" + error + ").");
                    }
                }
            }, handler);
        } catch (SecurityException ex) {
            closeCameraLocked();
            emitState("Camera permission required.");
        } catch (CameraAccessException | IllegalArgumentException ex) {
            closeCameraLocked();
            emitState("Could not open camera: " + ex.getMessage());
        }
    }

    @SuppressWarnings("deprecation")
    private void startSessionLocked(CameraDevice cam, LensSpec lens, int gen) {
        if (reader == null || closed || !wantRunning || gen != openGen) return;
        try {
            previewBuilder = cam.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
            previewBuilder.addTarget(reader.getSurface());
            previewBuilder.set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO);
            previewBuilder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON);
            previewBuilder.set(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_AUTO);
            if (lens.afMode >= 0) {
                previewBuilder.set(CaptureRequest.CONTROL_AF_MODE, lens.afMode);
            }
            if (lens.antibandingMode >= 0) {
                previewBuilder.set(CaptureRequest.CONTROL_AE_ANTIBANDING_MODE, lens.antibandingMode);
            }
            if (lens.hasVideoStabOff) {
                previewBuilder.set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_OFF);
            }
            if (lens.fpsRange != null) {
                previewBuilder.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, lens.fpsRange);
            }
            previewBuilder.set(
                    CaptureRequest.FLASH_MODE,
                    (torchOn && lens.hasFlash) ? CaptureRequest.FLASH_MODE_TORCH : CaptureRequest.FLASH_MODE_OFF);

            cam.createCaptureSession(
                    Collections.singletonList(reader.getSurface()),
                    new CameraCaptureSession.StateCallback() {
                        @Override public void onConfigured(CameraCaptureSession s) {
                            if (closed || !wantRunning || gen != openGen || device != cam) {
                                safeCloseSession(s);
                                return;
                            }
                            session = s;
                            if (applyRepeatingRequestLocked()) {
                                streaming = true;
                                emitState(null);
                            } else {
                                streaming = false;
                                emitState("Failed to start camera preview.");
                            }
                        }

                        @Override public void onConfigureFailed(CameraCaptureSession s) {
                            safeCloseSession(s);
                            if (gen == openGen) {
                                streaming = false;
                                emitState("Camera session configuration failed.");
                            }
                        }
                    },
                    handler);
        } catch (CameraAccessException | IllegalStateException ex) {
            closeCameraLocked();
            emitState("Camera session error: " + ex.getMessage());
        }
    }

    private boolean applyRepeatingRequestLocked() {
        if (session == null || previewBuilder == null || activeLens == null) return false;
        try {
            previewBuilder.set(
                    CaptureRequest.FLASH_MODE,
                    (torchOn && activeLens.hasFlash)
                            ? CaptureRequest.FLASH_MODE_TORCH
                            : CaptureRequest.FLASH_MODE_OFF);
            session.setRepeatingRequest(previewBuilder.build(), null, handler);
            return true;
        } catch (CameraAccessException | IllegalStateException ex) {
            Log.w(TAG, "setRepeatingRequest failed: " + ex.getMessage());
            return false;
        }
    }

    private void onImage(ImageReader r, LensSpec lens, int gen) {
        Image img = null;
        try {
            img = r.acquireLatestImage();
            if (img == null || closed || !wantRunning || gen != openGen) return;
            Image.Plane[] planes = img.getPlanes();
            if (planes == null || planes.length < 3) return;
            ByteBuffer yBuf = planes[0].getBuffer();
            ByteBuffer uBuf = planes[1].getBuffer();
            ByteBuffer vBuf = planes[2].getBuffer();
            if (yBuf == null || uBuf == null || vBuf == null) return;

            int rotDeg = computeUprightRotation(lens);
            boolean notify = NativeBridge.submitYuv420(
                    yBuf,
                    yBuf.position(),
                    planes[0].getRowStride(),
                    uBuf,
                    uBuf.position(),
                    vBuf,
                    vBuf.position(),
                    planes[1].getRowStride(),
                    planes[1].getPixelStride(),
                    img.getWidth(),
                    img.getHeight(),
                    rotDeg,
                    mirrorActive,
                    true,
                    img.getTimestamp());
            if (notify) {
                listener.onFrameReady();
            }
        } catch (IllegalStateException ignored) {
            // ImageReader closing concurrently during pause/switch.
        } finally {
            if (img != null) {
                try {
                    img.close();
                } catch (RuntimeException ignored) {
                }
            }
        }
    }

    private void closeCameraLocked() {
        openGen++;
        streaming = false;
        torchOn = false;
        previewBuilder = null;
        if (session != null) {
            safeCloseSession(session);
            session = null;
        }
        if (device != null) {
            safeCloseDevice(device);
            device = null;
        }
        if (reader != null) {
            try {
                reader.close();
            } catch (RuntimeException ignored) {
            }
            reader = null;
        }
        NativeBridge.resetCameraFrames();
    }

    private static void safeCloseSession(CameraCaptureSession s) {
        try {
            s.stopRepeating();
        } catch (CameraAccessException | IllegalStateException ignored) {
        }
        try {
            s.close();
        } catch (RuntimeException ignored) {
        }
    }

    private static void safeCloseDevice(CameraDevice d) {
        try {
            d.close();
        } catch (RuntimeException ignored) {
        }
    }

    private void emitState(String error) {
        byte[] errBytes = (error != null && !error.isEmpty())
                ? error.getBytes(StandardCharsets.UTF_8)
                : new byte[0];
        byte[] payload = new byte[8 + errBytes.length];
        payload[0] = (byte) (streaming ? 1 : 0);
        payload[1] = (byte) currentFacing;
        payload[2] = (byte) (canSwitch() ? 1 : 0);
        payload[3] = (byte) (activeLens != null && activeLens.hasFlash ? 1 : 0);
        payload[4] = (byte) (torchOn ? 1 : 0);
        payload[5] = (byte) (mirrorActive ? 1 : 0);
        payload[6] = 0;
        payload[7] = 0;
        if (errBytes.length > 0) {
            System.arraycopy(errBytes, 0, payload, 8, errBytes.length);
        }
        listener.onCameraState(payload);
    }
}
