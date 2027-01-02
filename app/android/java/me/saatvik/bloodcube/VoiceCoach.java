package me.saatvik.bloodcube;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.content.res.AssetManager;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Process;
import android.util.Log;

import java.io.IOException;

/**
 * Offline Voice Coach backed by MediaPlayer reading uncompressed APK assets (assets/voice/*.wav)
 * on a dedicated serial HandlerThread. Reports exact playback completion back to Blood so slow
 * learning speeds wait for each spoken instruction before advancing.
 */
final class VoiceCoach {
    private static final String TAG = "BloodCubeVoice";

    interface Listener {
        void onVoiceDone(int clipCode);
    }

    private final AssetManager assets;
    private final AudioManager audioManager;
    private final Listener listener;
    private final AudioAttributes attrs;
    private final AudioFocusRequest focusRequest;
    private final HandlerThread thread;
    private final Handler handler;

    private MediaPlayer player;
    private int playGen;
    private boolean hasFocus;
    private boolean closed;

    VoiceCoach(Context context, Listener listener) {
        this.assets = context.getAssets();
        this.audioManager = context.getSystemService(AudioManager.class);
        this.listener = listener;
        this.attrs = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build();
        this.focusRequest = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(attrs)
                .setAcceptsDelayedFocusGain(false)
                .setWillPauseWhenDucked(false)
                .build();
        this.thread = new HandlerThread("BloodCubeAudio", Process.THREAD_PRIORITY_AUDIO);
        this.thread.start();
        this.handler = new Handler(thread.getLooper());
    }

    void play(int code) {
        if (code == NativeBridge.VOICE_STOP) {
            stop();
            return;
        }
        final String assetPath = assetPathFor(code);
        if (assetPath == null) {
            listener.onVoiceDone(code);
            return;
        }
        handler.post(() -> playLocked(code, assetPath));
    }

    void stop() {
        handler.post(this::stopLocked);
    }

    void shutdown() {
        handler.post(() -> {
            closed = true;
            stopLocked();
            if (player != null) {
                try {
                    player.release();
                } catch (RuntimeException ignored) {
                }
                player = null;
            }
        });
        thread.quitSafely();
    }

    private static String assetPathFor(int code) {
        if (code == NativeBridge.VOICE_SOLVED) {
            return "voice/solved.wav";
        }
        if (code >= 0 && code < 18) {
            return (code < 10) ? ("voice/mv_0" + code + ".wav") : ("voice/mv_" + code + ".wav");
        }
        return null;
    }

    private void playLocked(int code, String assetPath) {
        if (closed) return;
        final int gen = ++playGen;
        resetPlayerLocked();

        if (audioManager != null && !hasFocus) {
            int res = audioManager.requestAudioFocus(focusRequest);
            hasFocus = (res == AudioManager.AUDIOFOCUS_REQUEST_GRANTED);
        }

        try (AssetFileDescriptor afd = assets.openFd(assetPath)) {
            if (player == null) {
                player = new MediaPlayer();
            }
            player.setAudioAttributes(attrs);
            player.setDataSource(afd.getFileDescriptor(), afd.getStartOffset(), afd.getLength());
            player.setOnCompletionListener(mp -> handler.post(() -> finishLocked(gen, code)));
            player.setOnErrorListener((mp, what, extra) -> {
                Log.w(TAG, "MediaPlayer error " + what + "/" + extra + " for " + assetPath);
                handler.post(() -> finishLocked(gen, code));
                return true;
            });
            player.prepare();
            if (closed || gen != playGen) {
                resetPlayerLocked();
                return;
            }
            player.start();
        } catch (IOException | IllegalStateException | IllegalArgumentException ex) {
            Log.w(TAG, "Voice clip failed (" + assetPath + "): " + ex.getMessage());
            finishLocked(gen, code);
        }
    }

    private void finishLocked(int gen, int code) {
        if (gen != playGen) return;
        abandonFocusLocked();
        if (!closed) {
            listener.onVoiceDone(code);
        }
    }

    private void stopLocked() {
        playGen++;
        resetPlayerLocked();
        abandonFocusLocked();
    }

    private void resetPlayerLocked() {
        if (player == null) return;
        try {
            if (player.isPlaying()) player.stop();
        } catch (IllegalStateException ignored) {
        }
        try {
            player.reset();
        } catch (RuntimeException ignored) {
        }
    }

    private void abandonFocusLocked() {
        if (audioManager != null && hasFocus) {
            audioManager.abandonAudioFocusRequest(focusRequest);
            hasFocus = false;
        }
    }
}
