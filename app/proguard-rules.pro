# Keep Android entry points and VPN services discoverable by the platform.
-keep class ir.lowping.app.MainActivity { *; }
-keep class ir.lowping.app.XrayVpnService { *; }
-keep class ir.lowping.app.** extends android.app.Service { *; }
-keep class ir.lowping.app.** extends android.net.VpnService { *; }

# Preserve JavaScript bridge methods exposed to WebView.
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

# Preserve native methods and JNI-linked names.
-keepclasseswithmembers class * {
    native <methods>;
}

# WireGuard tunnel/backend integration; avoid breaking VPN runtime.
-keep class com.wireguard.** { *; }

# Preserve source file/line info for crash diagnostics without exposing code structure.
-renamesourcefileattribute SourceFile
-keepattributes *Annotation*
