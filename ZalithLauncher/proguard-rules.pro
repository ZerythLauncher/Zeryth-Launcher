-dontwarn org.slf4j.impl.StaticLoggerBinder
-dontwarn com.github.luben.zstd.**
-dontwarn org.brotli.dec.**
-dontwarn java.lang.management.**
-dontwarn io.ktor.util.debug.**

-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Room
-keepclassmembers class * {
    @androidx.room.* <fields>;
    @androidx.room.* <methods>;
}

# SDL
-keep class org.libsdl.app.** { *; }

# Launcher
-keep class org.lwjgl.glfw.CallbackBridge {
    *;
}
# Starling/Horizon Rust engine shell: the native engine calls these Java
# methods by name via JNI (showTextMirror, setClipboardText, pickFile,
# restart, capturePointer, ...). Without keeping the members R8 renames
# them away and the corresponding engine actions (keyboard, clipboard,
# pickers) silently die in release builds.
-keep class io.github.juanluci.starling.** { *; }

# Zeryth H12: Horizon engine shell (libhorizon.so, NativeActivity). The Rust
# engine calls HorizonActivity.openHubFromNative by name, and the launcher calls
# HorizonActivity's JNI external funs (nativeSendTouchEvent, nativeGetZerythFps,
# ...) whose symbols are named Java_android_zeryth_launcher_engine_HorizonActivity_*;
# without keeping the class and its native members R8 renames/removes them in
# release builds and every call throws UnsatisfiedLinkError.
-keep class android.zeryth.launcher.engine.HorizonActivity { *; }
-keepclasseswithmembernames class android.zeryth.launcher.engine.HorizonActivity {
    native <methods>;
}
-keep class com.oracle.dalvik.VMLauncher {
    *;
}

#
## Hilt
#-keep class dagger.hilt.** { *; }
#-keep class javax.inject.** { *; }
#-keep class * extends dagger.hilt.android.internal.managers.ViewComponentManager$FragmentContextWrapper { *; }
#-keepclasseswithmembers class * {
#    @dagger.hilt.* <methods>;
#}

# Prevent R8 from over-optimizing constructors (causes StackOverflow with Hilt + proguard-android-optimize.txt)
-keepclassmembers,allowobfuscation class * {
    @dagger.hilt.internal.GeneratedEntryPoint <init>(...);
}
-keep,allowobfuscation @dagger.hilt.android.AndroidEntryPoint class *


-keep class android.zeryth.launcher.bridge.** { *; }
-keep class android.zeryth.launcher.utils.device.VulkanChecker {
    *;
}
-keep class android.zeryth.launcher.utils.device.VulkanCapabilities {
    *;
}
-keep interface android.zeryth.launcher.utils.device.VulkanLogCallback {
    *;
}
-keep class android.zeryth.launcher.game.input.CriticalNativeTest {
    *;
}

# Libraries
-keep class com.github.steveice10.opennbt.** { *; }

# RustEngineKind is persisted in version.config by Gson (rustEngineKind).
# Its @SerializedName constants pin the JSON names; this rule also keeps the
# enum constant fields themselves so Gson's EnumTypeAdapter (which enumerates
# them reflectively) never sees a missing constant after R8 shrinking.
-keepclassmembers,allowobfuscation enum android.zeryth.launcher.game.rustengine.RustEngineKind {
    <fields>;
}

# SoraEditor language-textmate
-keep class org.jcodings.** { *; }