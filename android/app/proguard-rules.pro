# Keep Capacitor core, bridge, plugins, and JavaScript interfaces intact under R8 minification
-keep class com.getcapacitor.** { *; }
-keep @com.getcapacitor.annotation.CapacitorPlugin class * { *; }
-keepclassmembers class * {
    @com.getcapacitor.PluginMethod <methods>;
    @android.webkit.JavascriptInterface <methods>;
}
-keep class app.velotube.player.** { *; }
-dontwarn com.getcapacitor.**
