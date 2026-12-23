package app.velotube.player;

import android.app.PictureInPictureParams;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.util.Rational;
import android.webkit.WebSettings;
import android.webkit.WebView;
import androidx.activity.OnBackPressedCallback;
import com.getcapacitor.BridgeActivity;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginHandle;
import ee.forgr.capacitor.social.login.GoogleProvider;
import ee.forgr.capacitor.social.login.ModifiedMainActivityForSocialLoginPlugin;
import ee.forgr.capacitor.social.login.SocialLoginPlugin;

public class MainActivity extends BridgeActivity implements ModifiedMainActivityForSocialLoginPlugin {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        registerPlugin(VeloDownloaderPlugin.class);
        registerPlugin(VeloPlayerPlugin.class);
        super.onCreate(savedInstanceState);

        int darkBg = Color.parseColor("#09090B");
        getWindow().getDecorView().setBackgroundColor(darkBg);

        if (this.bridge != null && this.bridge.getWebView() != null) {
            WebView webView = this.bridge.getWebView();
            webView.setBackgroundColor(darkBg);
            WebSettings settings = webView.getSettings();
            settings.setMediaPlaybackRequiresUserGesture(false);
            settings.setDomStorageEnabled(true);
            settings.setDatabaseEnabled(true);
        }

        // Route Android hardware/gesture Back presses into the web app so modals close,
        // Watch collapses to Mini-Player, and Home requires double-back to minimize.
        getOnBackPressedDispatcher().addCallback(
            this,
            new OnBackPressedCallback(true) {
                @Override
                public void handleOnBackPressed() {
                    WebView webView = bridge != null ? bridge.getWebView() : null;
                    if (webView == null) {
                        moveTaskToBack(true);
                        return;
                    }
                    webView.evaluateJavascript(
                        "(function(){try{return window.__velotubeHandleBack ? Boolean(window.__velotubeHandleBack()) : false;}catch(e){return false;}})()",
                        (result) -> {
                            if (!"true".equals(result)) {
                                moveTaskToBack(true);
                            }
                        }
                    );
                }
            }
        );
    }

    @Override
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            VeloPlayerPlugin.isVideoPlaying &&
            VeloPlayerPlugin.isWatchVisible &&
            !VeloPlayerPlugin.isAudioMode &&
            !isInPictureInPictureMode()
        ) {
            try {
                PictureInPictureParams params = new PictureInPictureParams.Builder()
                    .setAspectRatio(new Rational(16, 9))
                    .build();
                enterPictureInPictureMode(params);
            } catch (Exception ignored) {
                // Device may disallow PiP in certain states
            }
        }
    }

    @Override
    public void onPictureInPictureModeChanged(boolean isInPictureInPictureMode, Configuration newConfig) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig);
        WebView webView = bridge != null ? bridge.getWebView() : null;
        if (webView != null) {
            webView.evaluateJavascript(
                "window.dispatchEvent(new CustomEvent('velotube:pip',{detail:{active:" +
                    (isInPictureInPictureMode ? "true" : "false") +
                    "}}));",
                null
            );
        }
    }

    @Override
    public void onPause() {
        super.onPause();
        // Keep media playback alive in PiP or background Audio Mode
        if (
            (VeloPlayerPlugin.isVideoPlaying && (VeloPlayerPlugin.isAudioMode || isInPictureInPictureMode())) &&
            this.bridge != null &&
            this.bridge.getWebView() != null
        ) {
            this.bridge.getWebView().onResume();
            this.bridge.getWebView().resumeTimers();
        }
    }

    @Override
    public void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (
            requestCode >= GoogleProvider.REQUEST_AUTHORIZE_GOOGLE_MIN &&
            requestCode < GoogleProvider.REQUEST_AUTHORIZE_GOOGLE_MAX
        ) {
            PluginHandle pluginHandle = getBridge().getPlugin("SocialLogin");
            if (pluginHandle == null) return;
            Plugin plugin = pluginHandle.getInstance();
            if (plugin instanceof SocialLoginPlugin) {
                ((SocialLoginPlugin) plugin).handleGoogleLoginIntent(requestCode, data);
            }
        }
    }

    @Override
    public void IHaveModifiedTheMainActivityForTheUseWithSocialLoginPlugin() {
        // Marker interface required by @capgo/capacitor-social-login for custom Google API scopes
    }
}
