# Keep Capacitor core, bridge, plugins, and JavaScript interfaces intact under R8 minification
-keep class com.getcapacitor.** { *; }
-keep @com.getcapacitor.annotation.CapacitorPlugin class * { *; }
-keepclassmembers class * {
    @com.getcapacitor.PluginMethod <methods>;
    @android.webkit.JavascriptInterface <methods>;
}
-keep class app.velotube.player.** { *; }
-dontwarn com.getcapacitor.**

# Keep SocialLogin plugin & Google Credential Manager classes intact under R8
-keep class ee.forgr.capacitor.social.login.** { *; }
-keep class com.google.android.gms.auth.** { *; }
-keep class com.google.android.gms.common.api.ApiException { *; }
-keep class com.google.android.gms.common.api.ResolvableApiException { *; }
-keep class com.google.android.gms.common.api.Status { *; }
-keep class com.google.android.libraries.identity.googleid.** { *; }
-keep class androidx.credentials.** { *; }
-dontwarn com.facebook.**
