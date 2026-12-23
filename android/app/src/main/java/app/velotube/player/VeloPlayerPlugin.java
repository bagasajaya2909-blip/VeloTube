package app.velotube.player;

import android.app.Activity;
import android.app.PictureInPictureParams;
import android.os.Build;
import android.util.Rational;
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
}
