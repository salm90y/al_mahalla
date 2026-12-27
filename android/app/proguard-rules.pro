# Al-Mahalla Hardened ProGuard / R8 Rules
# Full obfuscation & shrinking enabled for app code (com.almahala.netplay.**)

# Keep Android entry points (names referenced by AndroidManifest.xml)
-keep public class * extends android.app.Activity
-keep public class * extends android.app.Application
-keep public class * extends android.app.Service
-keep public class * extends android.content.BroadcastReceiver
-keep public class * extends android.content.ContentProvider

# Explicit @Keep support
-keep @androidx.annotation.Keep class * { *; }
-keepclassmembers class * {
    @androidx.annotation.Keep <fields>;
    @androidx.annotation.Keep <methods>;
}

# JNI native bridge (matches C++ symbol names in almahala_retro_bridge.cpp)
-keep class com.almahala.netplay.core.NativeCoreBridge {
    native <methods>;
}
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}

# Serializable, Parcelable, and Enum
-keepclassmembers class * implements java.io.Serializable {
    static final long serialVersionUID;
    private static final java.io.ObjectStreamField[] serialPersistentFields;
    !static !transient <fields>;
    private void writeObject(java.io.ObjectOutputStream);
    private void readObject(java.io.ObjectInputStream);
    java.lang.Object writeReplace();
    java.lang.Object readResolve();
}
-keep class * implements android.os.Parcelable {
    public static final ** CREATOR;
}
-keepclassmembers public class * extends java.lang.Enum {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# WebView @JavascriptInterface callbacks
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-keepattributes *Annotation*,JavascriptInterface,InnerClasses,EnclosingMethod,Signature

# Strip verbose/debug/info logs from release builds
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}

# Agora RTC Video & Audio Calling Engine (JNI protection)
-keep class io.agora.** { *; }
-keepclassmembers class io.agora.** { *; }
-dontwarn io.agora.**

# OkHttp / Coroutines / Coil (allow shrinking & obfuscation; suppress harmless warnings)
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn kotlinx.coroutines.**
-dontwarn coil.**
-dontwarn androidx.compose.**
-dontwarn org.webrtc.**

# ZXing QR code core
-keep class com.google.zxing.** { *; }
-dontwarn com.google.zxing.**
