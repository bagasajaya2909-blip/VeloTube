package app.velotube.player;

import android.app.Activity;
import android.app.PictureInPictureParams;
import android.content.Context;
import android.media.AudioManager;
import android.os.Build;
import android.provider.Settings;
import android.util.Rational;
import android.view.Window;
import android.view.WindowManager;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;

@CapacitorPlugin(name = "VeloPlayer")
public class VeloPlayerPlugin extends Plugin {

    public static volatile boolean isVideoPlaying = false;
    public static volatile boolean isWatchVisible = false;
    public static volatile boolean isAudioMode = false;

    @PluginMethod
    public void setPlaybackState(PluginCall call) {
        isVideoPlaying = call.getBoolean("playing", false);
        isWatchVisible = call.getBoolean("watchVisible", false);
        isAudioMode = call.getBoolean("audioMode", false);
        call.resolve();
    }

    @PluginMethod
    public void enterPip(PluginCall call) {
        Activity activity = getActivity();
        if (activity == null) {
            call.reject("Activity tidak tersedia");
            return;
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            call.reject("Picture-in-Picture membutuhkan Android 8.0+");
            return;
        }
        activity.runOnUiThread(() -> {
            try {
                PictureInPictureParams params = new PictureInPictureParams.Builder()
                    .setAspectRatio(new Rational(16, 9))
                    .build();
                boolean entered = activity.enterPictureInPictureMode(params);
                JSObject ret = new JSObject();
                ret.put("entered", entered);
                call.resolve(ret);
            } catch (Exception e) {
                call.reject("Gagal masuk Picture-in-Picture: " + e.getMessage());
            }
        });
    }

    @PluginMethod
    public void setBrightness(PluginCall call) {
        Activity activity = getActivity();
        if (activity == null) {
            call.reject("Activity tidak tersedia");
            return;
        }
        Float raw = call.getFloat("value", -1f);
        float target = raw == null ? -1f : (raw < 0f ? -1f : Math.max(0.05f, Math.min(1f, raw)));

        activity.runOnUiThread(() -> {
            try {
                Window window = activity.getWindow();
                WindowManager.LayoutParams lp = window.getAttributes();
                lp.screenBrightness = target;
                window.setAttributes(lp);
                JSObject ret = new JSObject();
                ret.put("value", target);
                call.resolve(ret);
            } catch (Exception e) {
                call.reject("Gagal mengatur kecerahan: " + e.getMessage());
            }
        });
    }

    @PluginMethod
    public void getBrightness(PluginCall call) {
        Activity activity = getActivity();
        if (activity == null) {
            call.reject("Activity tidak tersedia");
            return;
        }
        activity.runOnUiThread(() -> {
            float current = activity.getWindow().getAttributes().screenBrightness;
            if (current < 0f) {
                try {
                    int sys = Settings.System.getInt(
                        activity.getContentResolver(),
                        Settings.System.SCREEN_BRIGHTNESS,
                        180
                    );
                    current = Math.max(0.05f, Math.min(1f, sys / 255f));
                } catch (Exception ignored) {
                    current = 0.7f;
                }
            }
            JSObject ret = new JSObject();
            ret.put("value", current);
            call.resolve(ret);
        });
    }

    @PluginMethod
    public void setVolume(PluginCall call) {
        Context context = getContext();
        AudioManager audio = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        if (audio == null) {
            call.reject("AudioManager tidak tersedia");
            return;
        }
        int pct = Math.max(0, Math.min(100, call.getInt("value", 75)));
        int max = Math.max(1, audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
        int index = Math.round((pct / 100f) * max);
        try {
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, index, 0);
            JSObject ret = new JSObject();
            ret.put("value", Math.round((index * 100f) / max));
            call.resolve(ret);
        } catch (Exception e) {
            call.reject("Gagal mengatur volume: " + e.getMessage());
        }
    }

    @PluginMethod
    public void getVolume(PluginCall call) {
        Context context = getContext();
        AudioManager audio = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        if (audio == null) {
            call.reject("AudioManager tidak tersedia");
            return;
        }
        int max = Math.max(1, audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
        int current = audio.getStreamVolume(AudioManager.STREAM_MUSIC);
        JSObject ret = new JSObject();
        ret.put("value", Math.round((current * 100f) / max));
        call.resolve(ret);
    }
}
