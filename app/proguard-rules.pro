# Preserve WebView bridge methods exposed through @JavascriptInterface.
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

# Preserve native methods and JNI-linked names.
-keepclasseswithmembers class * {
    native <methods>;
}

# WireGuard tunnel/backend integration; avoid breaking VPN runtime.
-keep class com.wireguard.** { *; }

-keepattributes *Annotation*

# WireGuard references this compile-time annotation, which is not packaged at runtime.
-dontwarn javax.annotation.Nonnull
